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

    fun init(ctx: Context) {
        synchronized(lock) {
            if (file != null) return
            val f = File(ctx.filesDir, "garagem.json")
            file = f
            val loaded = if (f.exists()) runCatching { Json.decode(f.readText()) }.getOrNull() else null
            // Instalações anteriores à configuração inicial já tinham carro: não voltam a perguntar.
            _data.value = loaded?.let { if (!it.settings.setupDone && it.cars.isNotEmpty()) it.copy(settings = it.settings.copy(setupDone = true)) else it }
                ?: Defaults.firstRun()
            if (loaded == null) save()
            seedTrips()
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
     * Viagens de agosto de 2026 indicadas pelo utilizador (uma vez só): Aguiar da Beira (1/8, ida e volta)
     * e Algarve (8 a 15/8). Km aproximados por estrada desde Penafiel; podem ser corrigidos em Poupança → Viagens.
     */
    private fun seedTrips() {
        val d = _data.value
        if (d.settings.tripsSeeded) return
        val car = d.cars.firstOrNull { it.type == CarType.ELETRICO && it.since in 1..java.time.LocalDate.of(2026, 8, 1).toMillis() }
        val trips = if (car == null) d.trips else d.trips + listOf(
            Trip(newId(), car.id, "Aguiar da Beira (ida e volta)", java.time.LocalDate.of(2026, 8, 1).toMillis(), java.time.LocalDate.of(2026, 8, 1).toMillis(), 300),
            Trip(newId(), car.id, "Algarve", java.time.LocalDate.of(2026, 8, 8).toMillis(), java.time.LocalDate.of(2026, 8, 15).toMillis(), 1300),
        )
        _data.value = d.copy(trips = trips, settings = d.settings.copy(tripsSeeded = true))
        save()
    }

    val current: AppData get() = _data.value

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
        if (file == null) return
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
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(Json.encode(d))
        if (!tmp.renameTo(f)) {
            f.writeText(tmp.readText())
            tmp.delete()
        }
    }

    fun exportJson(): String = Json.encode(_data.value)

    fun importJson(text: String) {
        val d = Json.decode(text)
        update { d }
    }
}

object Defaults {
    const val ID4 = "id4"

    /** Arranque: sem carros. O ecrã de configuração inicial pergunta qual é o carro. */
    fun firstRun(): AppData = AppData(settings = Settings(priceKwh = 0.1759)) // fatura EDP nov 2026: 0,1671 − 15% + IEC, IVA 23%

    /** Itens de manutenção de origem. Os intervalos são pontos de partida e editam-se na app. */
    fun itemsFor(carId: String, type: CarType): List<MaintItem> {
        val common = listOf(
            "Revisão" to (30000 to 24),
            "Óleo dos travões" to (null to 24),
            "Calços e discos" to (60000 to null),
            "Pneus (troca)" to (40000 to null),
            "Rotação de pneus" to (10000 to null),
            "Filtro do habitáculo" to (null to 24),
            "Bateria 12 V" to (null to 60),
            "Escovas" to (null to 12),
            "Inspeção" to (null to 24),
            "Seguro" to (null to 12),
        )
        val combustion = if (type == CarType.ELETRICO) emptyList() else listOf(
            "Óleo e filtro" to (15000 to 12),
            "Filtro de ar" to (30000 to 24),
            "Filtro de gasóleo" to (60000 to 48),
            "Correia de distribuição" to (120000 to 60),
            "IUC" to (null to 12),
        )
        return (common + combustion).map { (n, iv) -> MaintItem(newId(), carId, n, iv.first, iv.second) }
    }
}
