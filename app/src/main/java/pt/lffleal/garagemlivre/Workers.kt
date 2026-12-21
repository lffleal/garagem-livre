package pt.lffleal.garagemlivre

import android.Manifest
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.util.concurrent.TimeUnit

class GaragemApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Store.init(this)
        Notif.channels(this)
        Work.schedule(this)
    }
}

object Work {
    fun schedule(ctx: Context) {
        val net = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        val wm = WorkManager.getInstance(ctx)
        wm.enqueueUniquePeriodicWork(
            "sync-v2c", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<SyncWorker>(1, TimeUnit.HOURS).setConstraints(net).build(),
        )
        // A leitura das pinças (separador Solar) foi retirada: cancela o trabalho de quem tinha a 1.3.0.
        wm.cancelUniqueWork("solar")
        // A deteção de ligar/desligar o carro (1.9.0) foi retirada.
        wm.cancelUniqueWork("estado")
        wm.enqueueUniquePeriodicWork(
            "diario", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<DailyWorker>(6, TimeUnit.HOURS).build(),
        )
    }
}

class SyncWorker(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        Store.init(applicationContext)
        Sync.run(applicationContext)
        Store.flush()
        Result.success()
    }
}

/** Corre algumas vezes por dia: preço do gasóleo, fecho de ciclos, lembretes. */
class DailyWorker(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val ctx = applicationContext
        Store.init(ctx)
        val today = LocalDate.now(ZONE)

        // 1) Gasóleo: no máximo uma vez por dia.
        val s0 = Store.current.settings
        // Também quando ainda não há o histórico diário da DGEG (primeira vez depois de atualizar a app).
        val noHistory = Store.current.fuelNatSimples.isEmpty() || Store.current.fuelNatEspecial.isEmpty()
        if (noHistory || System.currentTimeMillis() - s0.dieselDate > 20 * 3600_000L) runCatching { Dgeg.refresh() }

        // 2) O preço de cada dia fica registado (Dgeg.refresh): cada ciclo usa a média dos seus dias.
        val sd = Store.current.settings.cycleStartDay

        // 3) Lembrete dos km: do dia de fecho até 6 dias depois, enquanto não houver leitura.
        val d = Store.current
        val cars = d.cars.filter { it.active }
        val endingCycle = Reminders.cycleToClose(today, sd)
        if (endingCycle != null) {
            val since = endingCycle.end.toMillis() - 3 * 86_400_000L
            val missing = cars.filter { c -> d.km.none { it.carId == c.id && Calc.kmDate(it, sd) >= since } }
            val tag = endingCycle.key + "@" + today
            if (missing.isNotEmpty() && d.settings.notifiedKm != tag) {
                Notif.show(ctx, 10, "Quilómetros do mês",
                    "Regista os km de ${missing.joinToString { it.name }} para fechar ${endingCycle.monthName}.", "poupanca")
                Store.update { it.copy(settings = it.settings.copy(notifiedKm = tag)) }
            }
        }

        // 4) Carregamentos fora em falta (consumo impossível de baixo).
        val prev = Cycles.current(sd).prev(sd)
        for (c in cars.filter { it.type == CarType.ELETRICO }) {
            val m = Calc.month(Store.current, c, prev)
            val tag = prev.key + ":" + c.id
            if (m.suspectMissingOutside && !Store.current.settings.notifiedFora.split(",").contains(tag)) {
                Notif.show(ctx, 11, "Carregaste fora este mês?",
                    "${c.name}: ${m.km} km com só ${fmtKwh(m.kwhTotal)} em ${prev.monthName}. Regista os carregamentos fora.", "energia")
                Store.update { it.copy(settings = it.settings.copy(notifiedFora = (it.settings.notifiedFora + "," + tag).takeLast(500))) }
            }
        }

        // 5) Manutenção a vencer: uma notificação por semana no máximo.
        val week = today.toString().substring(0, 7) + "-w" + (today.dayOfMonth / 7)
        if (Store.current.settings.notifiedMaint != week) {
            val dues = Store.current.maintItems
                .filter { item -> cars.any { it.id == item.carId } }
                .map { Calc.due(Store.current, it) }
                .filter { it.overdue || it.soon }
            if (dues.isNotEmpty()) {
                Notif.show(ctx, 12, "Manutenção",
                    dues.take(4).joinToString(", ") { it.item.name } + if (dues.size > 4) "…" else "", "manutencao")
                Store.update { it.copy(settings = it.settings.copy(notifiedMaint = week)) }
            }
        }
        // 6) Versão nova da app: avisa uma vez por versão.
        runCatching { Updater.check() }.getOrNull()?.let { r ->
            if (Store.current.settings.notifiedUpdate != r.version) {
                Notif.show(ctx, 13, "Garagem Livre ${r.version}", "Há uma versão nova. Abre a app para atualizar.", "energia")
                Store.update { it.copy(settings = it.settings.copy(notifiedUpdate = r.version)) }
            }
        }
        Store.flush()
        Result.success()
    }
}

object Reminders {
    /** Ciclo a fechar entre o dia de fecho e 6 dias depois (ex.: com início a 21, de 20 a 26). */
    fun cycleToClose(today: LocalDate, startDay: Int): Cycle? {
        val cur = Cycles.of(today, startDay)
        // No dia de fecho (o último do ciclo) o ciclo atual é o que acaba hoje.
        if (today == cur.end) return cur
        val prev = cur.prev(startDay)
        val daysAfter = java.time.temporal.ChronoUnit.DAYS.between(prev.end, today)
        return if (daysAfter in 1..6) prev else null
    }

    /** Ciclo sugerido quando se regista uma leitura hoje. */
    fun suggestedCycle(today: LocalDate, startDay: Int): Cycle = cycleToClose(today, startDay) ?: Cycles.of(today, startDay)
}

/** Botão "ID.4" / "ID.3"… numa notificação de carregamento: atribui o carro sem abrir a app. */
class AssignCarReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val sid = intent.getStringExtra("session") ?: return
        val cid = intent.getStringExtra("car") ?: return
        Store.init(ctx.applicationContext)
        Store.update { a ->
            a.copy(sessions = a.sessions.map { if (it.id == sid) it.copy(carId = cid, assigned = true) else it })
        }
        NotificationManagerCompat.from(ctx).cancel(intent.getIntExtra("notif", 0))
        // O Android pode terminar o processo logo a seguir: a escolha tem de ficar gravada.
        val pr = goAsync()
        Thread { Store.flush(); pr.finish() }.start()
    }
}

object Notif {
    private const val CH = "lembretes"

    fun askCar(ctx: Context, s: Session, cars: List<Car>) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val nid = 1000 + (s.id.hashCode() and 0xFFFF)
        val open = PendingIntent.getActivity(
            ctx, nid, Intent(ctx, MainActivity::class.java).putExtra("tab", "energia")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val b = NotificationCompat.Builder(ctx, CH)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle("Que carro carregou?")
            .setContentText("${fmtDateTime(s.start)} · ${fmtKwh(s.kwh)}")
            .setContentIntent(open)
            .setAutoCancel(true)
        cars.take(3).forEachIndexed { i, c ->
            val act = Intent(ctx, AssignCarReceiver::class.java)
                .putExtra("session", s.id).putExtra("car", c.id).putExtra("notif", nid)
            val pi = PendingIntent.getBroadcast(ctx, nid * 4 + i, act, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            b.addAction(0, c.name, pi)
        }
        try {
            NotificationManagerCompat.from(ctx).notify(nid, b.build())
        } catch (_: SecurityException) {
        }
    }

    fun channels(ctx: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CH, "Lembretes", NotificationManager.IMPORTANCE_DEFAULT))
        }
    }

    fun show(ctx: Context, id: Int, title: String, text: String, tab: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val intent = Intent(ctx, MainActivity::class.java).putExtra("tab", tab)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pi = PendingIntent.getActivity(ctx, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(ctx, CH)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(ctx).notify(id, n)
        } catch (_: SecurityException) {
        }
    }
}
