package pt.lffleal.garagemlivre

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import kotlin.math.roundToInt

/**
 * Ligar/desligar o carro: a cada 15 min a app vê o estado do Trydan na V2C.
 * Ao ligar pede os km e a % de bateria; ao desligar pede a % final (com uma estimativa pronta a confirmar).
 * Com isso calcula o consumo real (pela bateria) entre carregamentos e por semana.
 */
object Plugs {
    /** Rendimento do carregamento AC: dos kWh medidos na parede, ~90% chegam à bateria. */
    const val AC_EFF = 0.90
    /** Carregamentos rápidos (DC) fora: ~95%. */
    const val DC_EFF = 0.95

    data class St(val state: Int?, val energy: Double?)

    /** Estado do carregador: 0 = sem carro, 1 = carro ligado, 2 = a carregar. Aceita vários formatos. */
    fun parseState(body: String): St {
        var state: Int? = null
        var energy: Double? = null
        fun visit(v: Any?) {
            when (v) {
                is JSONObject -> for (k in v.keys()) {
                    val x = v.opt(k)
                    val key = k.lowercase().replace("_", "")
                    if (state == null && (key == "chargestate" || key == "carstate" || key == "state" && x is Number)) {
                        state = when (x) {
                            is Number -> x.toInt()
                            is String -> x.trim().toIntOrNull() ?: when {
                                x.contains("charg", true) && !x.contains("dis", true) -> 2
                                x.contains("connect", true) && !x.contains("dis", true) -> 1
                                x.contains("dis", true) || x.contains("idle", true) || x.contains("free", true) -> 0
                                else -> null
                            }
                            else -> null
                        }
                    }
                    if (energy == null && key == "chargeenergy") energy = (x as? Number)?.toDouble() ?: (x as? String)?.replace(",", ".")?.toDoubleOrNull()
                    visit(x)
                }
                is JSONArray -> for (i in 0 until v.length()) visit(v.opt(i))
                is String -> if (v.trim().startsWith("{") || v.trim().startsWith("[")) visit(runCatching { JSONTokener(v).nextValue() }.getOrNull())
            }
        }
        visit(runCatching { JSONTokener(body).nextValue() }.getOrNull())
        return St(state?.takeIf { it in 0..9 }?.let { if (it > 2) 2 else it }, energy)
    }

    private fun car(d: AppData) = d.cars.firstOrNull { it.active && it.type == CarType.ELETRICO }

    /** Uma passagem: lê o estado e reage a ligar/desligar. */
    fun check(ctx: Context) {
        val s = Store.current.settings
        if (!s.askSoc || s.apiKey.isBlank() || s.deviceId.isBlank()) return
        val body = runCatching { V2c.reported(s.apiKey, s.deviceId) }.getOrNull() ?: return
        val st = parseState(body)
        Store.update { it.copy(settings = it.settings.copy(lastState = body.take(3000))) }
        val now = st.state ?: return
        val prev = s.lastChargeState
        Store.update { it.copy(settings = it.settings.copy(lastChargeState = now)) }
        if (prev == -1) return // primeira leitura: não sabemos se acabou de ligar
        val c = car(Store.current) ?: return
        if (prev == 0 && now >= 1) {
            val p = Plug(newId(), c.id, System.currentTimeMillis())
            Store.update { it.copy(plugs = it.plugs + p, settings = it.settings.copy(openPlugId = p.id)) }
            askStart(ctx, p)
        } else if (prev >= 1 && now == 0) {
            val id = Store.current.settings.openPlugId
            val p = Store.current.plugs.firstOrNull { it.id == id } ?: return
            val closed = p.copy(unplugAt = System.currentTimeMillis())
            Store.update { a -> a.copy(plugs = a.plugs.map { if (it.id == p.id) closed else it }, settings = a.settings.copy(openPlugId = "")) }
            runCatching { Sync.run(ctx) } // traz já o carregamento, para a estimativa
            askEnd(ctx, closed)
        }
    }

    /** kWh medidos na parede durante a ligação. */
    fun kwhDuring(d: AppData, p: Plug): Double {
        val end = p.unplugAt ?: System.currentTimeMillis()
        return d.sessions.filter { it.source != "FORA" && it.start >= p.plugAt - 10 * 60_000L && it.start <= end }.sumOf { it.kwh }
    }

    /** % final estimada: % inicial + energia que entrou na bateria. */
    fun estimateEnd(d: AppData, p: Plug): Int? {
        val s0 = p.socStart ?: return null
        return (s0 + kwhDuring(d, p) * AC_EFF / d.settings.batteryKwh * 100).roundToInt().coerceIn(0, 100)
    }

    /** "7850 35" / "35% 7850" → (km, %) */
    fun parseReply(t: String): Pair<Int?, Int?> {
        val nums = Regex("""\d[\d.\s]*""").findAll(t).map { it.value.replace(".", "").replace(" ", "").toIntOrNull() }.filterNotNull().toList()
        val soc = nums.firstOrNull { it in 0..100 }
        val km = nums.firstOrNull { it > 100 }
        return km to soc
    }

    /** Guarda os km da ligação também como leitura de km (melhora as contas mensais). */
    fun saveKm(a: AppData, carId: String, ms: Long, km: Int): AppData {
        val day = Instant.ofEpochMilli(ms).atZone(ZONE).toLocalDate()
        val keep = a.km.filter { !(it.carId == carId && Instant.ofEpochMilli(it.date).atZone(ZONE).toLocalDate() == day) }
        return a.copy(km = keep + KmReading(newId(), carId, "", day.toMillis(), km))
    }

    fun setStart(ctx: Context, plugId: String, km: Int?, soc: Int?, energyNow: Double?) {
        Store.update { a ->
            val p = a.plugs.firstOrNull { it.id == plugId } ?: return@update a
            // O pedido chega até 15 min depois de ligar: desconta o que já entrou na bateria.
            val fixed = soc?.let { s -> (s - (energyNow ?: 0.0) * AC_EFF / a.settings.batteryKwh * 100).roundToInt().coerceIn(0, 100) }
            val np = p.copy(socStart = fixed ?: p.socStart, km = km ?: p.km)
            val b = a.copy(plugs = a.plugs.map { if (it.id == plugId) np else it })
            if (km != null) saveKm(b, p.carId, p.plugAt, km) else b
        }
    }

    fun setEnd(plugId: String, soc: Int) {
        Store.update { a -> a.copy(plugs = a.plugs.map { if (it.id == plugId) it.copy(socEnd = soc.coerceIn(0, 100)) else it }) }
    }

    // ---------- Notificações ----------

    private const val CH = "lembretes"
    private fun nid(p: Plug, end: Boolean) = 5000 + (p.id.hashCode() and 0x3FFF) * 2 + if (end) 1 else 0

    private fun allowed(ctx: Context) = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun openApp(ctx: Context, code: Int) = PendingIntent.getActivity(
        ctx, code, Intent(ctx, MainActivity::class.java).putExtra("tab", "energia")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun reply(ctx: Context, p: Plug, kind: String, code: Int, label: String, hint: String): NotificationCompat.Action {
        val ri = RemoteInput.Builder("txt").setLabel(hint).build()
        val i = Intent(ctx, PlugReceiver::class.java).putExtra("plug", p.id).putExtra("kind", kind).putExtra("notif", code)
        val pi = PendingIntent.getBroadcast(ctx, code * 3 + 1, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
        return NotificationCompat.Action.Builder(0, label, pi).addRemoteInput(ri).build()
    }

    fun askStart(ctx: Context, p: Plug) {
        if (!allowed(ctx)) return
        val code = nid(p, false)
        val n = NotificationCompat.Builder(ctx, CH)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle("Ligaste o carro 🔌")
            .setContentText("Quantos km e que % de bateria? (ex.: 7850 35)")
            .setContentIntent(openApp(ctx, code))
            .addAction(reply(ctx, p, "start", code, "Responder", "km e % (ex.: 7850 35)"))
            .setAutoCancel(true)
            .build()
        try { NotificationManagerCompat.from(ctx).notify(code, n) } catch (_: SecurityException) {}
    }

    fun askEnd(ctx: Context, p: Plug) {
        if (!allowed(ctx)) return
        val code = nid(p, true)
        val est = estimateEnd(Store.current, p)
        val b = NotificationCompat.Builder(ctx, CH)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle("Desligaste o carro")
            .setContentText(if (est != null) "Ficou com ≈ $est%? Confirma ou escreve a % certa." else "Com que % de bateria ficou?")
            .setContentIntent(openApp(ctx, code))
            .setAutoCancel(true)
        if (est != null) {
            val i = Intent(ctx, PlugReceiver::class.java).putExtra("plug", p.id).putExtra("kind", "end").putExtra("soc", est).putExtra("notif", code)
            b.addAction(0, "Sim, $est%", PendingIntent.getBroadcast(ctx, code * 3 + 2, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        }
        b.addAction(reply(ctx, p, "end", code, "Outra %", "% de bateria (ex.: 80)"))
        try { NotificationManagerCompat.from(ctx).notify(code, b.build()) } catch (_: SecurityException) {}
    }

    // ---------- Consumo pela bateria ----------

    /** Troço entre dois carregamentos: km e energia gasta da bateria. */
    data class Leg(val from: Long, val to: Long, val km: Int, val kwh: Double) {
        val per100: Double get() = kwh / km * 100
    }

    fun legs(d: AppData, carId: String? = null): List<Leg> {
        val cap = d.settings.batteryKwh
        val out = mutableListOf<Leg>()
        d.plugs.groupBy { it.carId }.filter { carId == null || it.key == carId }.forEach { (cid, ps) ->
            val list = ps.sortedBy { it.plugAt }
            for (i in 1 until list.size) {
                val a = list[i - 1]; val b = list[i]
                val endA = a.socEnd ?: continue; val kmA = a.km ?: continue
                val startB = b.socStart ?: continue; val kmB = b.km ?: continue
                val km = kmB - kmA
                if (km <= 0 || km > 3000) continue
                val t0 = a.unplugAt ?: continue
                val outside = d.sessions.filter { it.source == "FORA" && it.carId == cid && it.start in t0..b.plugAt }.sumOf { it.kwh } * DC_EFF
                val kwh = (endA - startB) / 100.0 * cap + outside
                if (kwh <= 0) continue
                out += Leg(t0, b.plugAt, km, kwh)
            }
        }
        return out.sortedBy { it.to }
    }

    data class Week(val monday: LocalDate, val km: Int, val kwh: Double) {
        val per100: Double get() = kwh / km * 100
    }

    /** Soma os troços por semana (segunda a domingo), pela data em que o troço acaba. */
    fun weeks(d: AppData, carId: String? = null): List<Week> =
        legs(d, carId).groupBy { Instant.ofEpochMilli(it.to).atZone(ZONE).toLocalDate().with(DayOfWeek.MONDAY) }
            .map { (m, ls) -> Week(m, ls.sumOf { it.km }, ls.sumOf { it.kwh }) }
            .sortedByDescending { it.monday }
}

class StateWorker(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        Store.init(applicationContext)
        runCatching { Plugs.check(applicationContext) }
        Result.success()
    }
}

class PlugReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val app = ctx.applicationContext
        val plugId = intent.getStringExtra("plug") ?: return
        val kind = intent.getStringExtra("kind") ?: return
        val notif = intent.getIntExtra("notif", 0)
        val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence("txt")?.toString()
        Store.init(app)
        val pending = goAsync()
        Thread {
            try {
                if (kind == "start") {
                    val (km, soc) = Plugs.parseReply(text ?: "")
                    val s = Store.current.settings
                    val energy = if (soc != null) runCatching { Plugs.parseState(V2c.reported(s.apiKey, s.deviceId)).energy }.getOrNull() else null
                    Plugs.setStart(app, plugId, km, soc, energy)
                } else {
                    val soc = if (intent.hasExtra("soc")) intent.getIntExtra("soc", -1) else Plugs.parseReply(text ?: "").second
                    if (soc != null && soc >= 0) Plugs.setEnd(plugId, soc)
                }
                NotificationManagerCompat.from(app).cancel(notif)
            } finally {
                pending.finish()
            }
        }.start()
    }
}
