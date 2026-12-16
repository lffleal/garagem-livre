package pt.lffleal.garagemlivre

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Todos os dados num único ficheiro JSON no telemóvel. O ecrã observa [data]. */
object Store {
    private val lock = Any()
    private var file: File? = null
    private val _data = MutableStateFlow(AppData())
    val data: StateFlow<AppData> = _data

    /** Aviso para mostrar ao abrir a app (por exemplo: o ficheiro estava estragado e foi recuperada uma cópia). */
    val notice = MutableStateFlow<String?>(null)

    /** true = não se conseguiu pôr de parte um ficheiro estragado: não se grava por cima dele. */
    @Volatile private var blocked = false

    /**
     * Última resposta da V2C (só para consulta nas Definições). Fica num ficheiro à parte para não
     * engordar os dados, as cópias automáticas e as exportações.
     */
    private var rawFile: File? = null

    fun saveLastRaw(raw: String) {
        runCatching { rawFile?.writeText(raw.take(20000)) }
    }

    fun lastRaw(): String = runCatching { rawFile?.takeIf { it.exists() }?.readText() }.getOrNull() ?: ""

    fun init(ctx: Context) {
        synchronized(lock) {
            if (file != null) return
            val f = File(ctx.filesDir, "garagem.json")
            file = f
            rawFile = File(ctx.filesDir, "v2c-ultima-resposta.json")
            Backup.init(ctx.filesDir)
            val loaded = load(f)
            // Instalações anteriores à configuração inicial já tinham carro: não voltam a perguntar.
            val start = loaded?.let { if (!it.settings.setupDone && it.cars.isNotEmpty()) it.copy(settings = it.settings.copy(setupDone = true)) else it }
                ?: Defaults.firstRun()
            _data.value = Migrations.apply(start)
            // Primeira vez, dados recuperados de uma cópia ou acabados de atualizar: grava já o ficheiro principal.
            if (loaded == null || !f.exists() || _data.value !== start) save()
            askRecent(ctx.applicationContext)
        }
    }

    /** Uma vez: os carregamentos em casa dos últimos 3 dias passam a "carro por escolher" e chega a pergunta. */
    private fun askRecent(ctx: Context) {
        val d = _data.value
        if (d.settings.askMigrated || !d.settings.askCarAlways) return
        val since = System.currentTimeMillis() - 3 * 86_400_000L
        val ids = d.sessions.filter { it.source != "FORA" && it.start >= since }.map { it.id }.toSet()
        _data.value = d.copy(
            sessions = d.sessions.map { if (it.id in ids) it.copy(assigned = false) else it },
            settings = d.settings.copy(askMigrated = true),
        )
        save()
        val cars = d.cars.filter { it.active && it.type == CarType.ELETRICO }
        if (cars.isNotEmpty()) _data.value.sessions.filter { it.id in ids }.sortedBy { it.start }.takeLast(3)
            .forEach { runCatching { Notif.askCar(ctx, it, cars) } }
    }

    /**
     * Lê o ficheiro de dados. Nunca grava por cima de um ficheiro que não se conseguiu ler:
     * esse fica guardado à parte e a app tenta a cópia automática mais recente.
     */
    private fun load(f: File): AppData? {
        val tmp = File(f.parentFile, f.name + ".tmp")
        if (!f.exists()) {
            // A gravação foi interrompida entre escrever o temporário e trocá-lo pelo ficheiro.
            if (tmp.exists()) runCatching { Json.decode(tmp.readText()) }.getOrNull()?.let { return it }
            // Sem ficheiro mas com cópias: o ficheiro desapareceu (não é a primeira vez que a app abre).
            return Backup.newestValid()?.let { (b, d) ->
                notice.value = "O ficheiro de dados não existia. Foi recuperada a cópia automática de ${b.label}."
                d
            }
        }
        val text = runCatching { f.readText() }.getOrNull()
        text?.let { t -> runCatching { Json.decode(t) }.getOrNull()?.let { return it } }
        // Estragado: põe-no de parte antes de qualquer gravação.
        val bad = File(f.parentFile, "garagem-estragado-" + System.currentTimeMillis() + ".json")
        if (!f.renameTo(bad) && runCatching { f.copyTo(bad, overwrite = true) }.isFailure) {
            blocked = true
            notice.value = "Não consegui ler o ficheiro de dados nem guardá-lo à parte. A app não vai gravar nada " +
                "para não o estragar mais. Importa uma cópia em Definições ou contacta quem te ajuda com a app."
            return null
        }
        val rec = Backup.newestValid()
        notice.value = if (rec != null)
            "O ficheiro de dados estava estragado e não se conseguiu ler (ficou guardado como ${bad.name}). " +
                "Foi recuperada a cópia automática de ${rec.first.label}. As alterações feitas depois disso perderam-se."
        else
            "O ficheiro de dados estava estragado e não se conseguiu ler (ficou guardado como ${bad.name}). " +
                "Não há cópias automáticas: a app começa vazia. Se tiveres uma cópia exportada, importa-a em Definições."
        return rec?.second
    }

    val current: AppData get() = _data.value

    /** Só para os testes: esquece o ficheiro e os dados em memória, para voltar a correr [init]. */
    @androidx.annotation.VisibleForTesting
    internal fun resetForTests() {
        synchronized(lock) {
            flush()
            file = null
            blocked = false
            _data.value = AppData()
            notice.value = null
        }
    }

    fun update(fn: (AppData) -> AppData) {
        synchronized(lock) {
            _data.value = fn(_data.value)
            save()
        }
    }

    /**
     * Gravação em segundo plano, numa só thread, sempre com o estado mais recente: o ecrã não espera pelo disco
     * e várias alterações seguidas dão uma só escrita.
     */
    private val writer = Executors.newSingleThreadExecutor { r -> Thread(r, "garagem-save").apply { isDaemon = true } }
    private val pending = AtomicBoolean(false)

    private fun save() {
        if (file == null || blocked) return
        if (pending.compareAndSet(false, true)) writer.execute {
            pending.set(false)
            runCatching { write(_data.value) }
        }
    }

    /** Espera que a última alteração esteja no disco (antes de um processo em segundo plano terminar). */
    fun flush() {
        runCatching { writer.submit {}.get(10, TimeUnit.SECONDS) }
    }

    private fun write(d: AppData) {
        val f = file ?: return
        if (blocked) return
        // Antes da primeira gravação do dia, o ficheiro de ontem fica como cópia automática.
        runCatching { Backup.daily(f) }
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(Json.encode(d))
        if (!tmp.renameTo(f)) {
            f.writeText(tmp.readText())
            tmp.delete()
        }
    }

    /**
     * Substitui todos os dados por [d] (importação ou cópia automática).
     * Antes disso guarda uma cópia dos dados atuais, para se poder voltar atrás.
     */
    fun replaceAll(d: AppData, why: String) {
        flush()
        runCatching { Backup.snapshot(Json.encode(_data.value), why) }
        blocked = false
        update { Migrations.apply(d) }
        flush()
    }
}

object Defaults {
    /** Arranque: sem carros. O ecrã de configuração inicial pergunta qual é o carro. */
    fun firstRun(): AppData = AppData(settings = Settings(priceKwh = 0.1759)) // fatura EDP nov 2026: 0,1671 − 15% + IEC, IVA 23%

    /**
     * Itens de manutenção de origem. Os intervalos são pontos de partida e editam-se na app.
     * Elétricos: os travões quase não gastam (o motor trava a recuperar energia), o risco é a ferrugem por
     * pouco uso, por isso verificam-se por tempo; os pneus gastam mais (peso e binário). Sem rotação de pneus,
     * porque muitos têm medidas diferentes à frente e atrás (acrescenta-se à mão se fizer sentido).
     */
    fun itemsFor(carId: String, type: CarType): List<MaintItem> {
        fun m(n: String, km: Int?, months: Int?, first: Int? = null) = MaintItem(newId(), carId, n, km, months, first)
        val inspection = MaintItem(newId(), carId, "Inspeção", null, null, rule = MaintItem.IPO)
        if (type == CarType.ELETRICO) return listOf(
            m("Revisão", 30000, 24),
            m("Óleo dos travões", null, 24, first = 36),
            m("Travões (verificar e limpar)", null, 12),
            m("Pneus (troca)", 30000, null),
            m("Filtro do habitáculo", null, 24),
            m("Bateria 12 V (testar)", null, 24),
            m("Escovas", null, 12),
            airCon(carId),
            inspection,
            m("Seguro", null, 12),
        )
        return listOf(
            m("Revisão", 30000, 24),
            m("Óleo dos travões", null, 24),
            m("Calços e discos", 60000, null),
            m("Pneus (troca)", 40000, null),
            m("Rotação de pneus", 10000, null),
            m("Filtro do habitáculo", null, 24),
            m("Bateria 12 V", null, 60),
            m("Escovas", null, 12),
            inspection,
            m("Seguro", null, 12),
            m("Óleo e filtro", 15000, 12),
            m("Filtro de ar", 30000, 24),
            m("Filtro de gasóleo", 60000, 48),
            m("Correia de distribuição", 120000, 60),
            m("IUC", null, 12),
        )
    }

    fun airCon(carId: String) = MaintItem(newId(), carId, "Ar condicionado / bomba de calor", null, 24)
}
