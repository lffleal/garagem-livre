package pt.lffleal.garagemlivre

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

val ZONE: ZoneId = ZoneId.of("Europe/Lisbon")
private val PT = Locale("pt", "PT")

fun Long.toDate(): LocalDate = Instant.ofEpochMilli(this).atZone(ZONE).toLocalDate()
fun LocalDate.toMillis(): Long = atStartOfDay(ZONE).toInstant().toEpochMilli()

fun fmtEur(v: Double?): String = if (v == null) "—" else String.format(PT, "%,.2f €", v) // 1 005,86 €
fun fmtKwh(v: Double?): String = if (v == null) "—" else (if (kotlin.math.abs(v) >= 100) fmtInt(Math.round(v).toInt()) else fmtNum(v)) + " kWh"
fun fmtKm(v: Int?): String = if (v == null) "—" else fmtInt(v) + " km"

/** "daqui a 7 meses", "daqui a 12 dias", "há 3 dias" (atrasado), "hoje". */
fun relDays(days: Long): String {
    val a = kotlin.math.abs(days)
    val txt = when {
        a == 0L -> return "hoje"
        a == 1L -> return if (days > 0) "amanhã" else "ontem"
        a < 45 -> "$a dias"
        a < 365 * 2 -> "${Math.round(a / 30.44)} meses"
        else -> { val y = a / 365.25; if (y < 10 && y % 1 >= 0.25) fmtNum(y, 1).replace(",0", "") + " anos" else "${Math.round(y)} anos" }
    }
    return if (days > 0) "daqui a $txt" else "há $txt"
}

/** "jul. 2027" */
fun fmtMonthYear(d: LocalDate): String = DateTimeFormatter.ofPattern("MMM yyyy", PT).format(d)
fun fmtEur0(v: Double): String = String.format(PT, "%,.0f €", v).replace(",", " ")
fun fmtInt(v: Int): String = String.format(PT, "%,d", v).replace(",", " ")
fun fmtNum(v: Double, dec: Int = 1): String = String.format(PT, "%.${dec}f", v)
fun fmtDate(ms: Long): String = DateTimeFormatter.ofPattern("dd/MM/yyyy", PT).format(ms.toDate())
fun fmtDateTime(ms: Long): String =
    DateTimeFormatter.ofPattern("dd/MM HH:mm", PT).format(Instant.ofEpochMilli(ms).atZone(ZONE))

/** Lê números escritos à portuguesa ("0,1834") ou à inglesa. */
/** "21 a 20" para um ciclo que começa no dia 21. */
fun cyclePeriod(startDay: Int): String = "$startDay a ${startDay - 1}" // o dia de início vai de 2 a 28

fun parseNum(s: String): Double? = s.trim().replace("€", "").replace(" ", "").replace(",", ".").toDoubleOrNull()

fun parseDate(s: String): LocalDate? {
    val t = s.trim()
    for (p in listOf("d/M/yyyy", "d-M-yyyy", "yyyy-MM-dd", "d/M/yy")) {
        runCatching { return LocalDate.parse(t, DateTimeFormatter.ofPattern(p)) }
    }
    return null
}

/**
 * Ciclo de faturação: do dia [startDay] de um mês ao dia anterior do mês seguinte (21→20 na EDP).
 * A chave é o mês em que o ciclo termina: "2026-12" = 21 nov a 20 dez.
 */
data class Cycle(val key: String, val start: LocalDate, val end: LocalDate) {
    val label: String
        get() {
            val f = DateTimeFormatter.ofPattern("d MMM", PT)
            return "${f.format(start)} – ${f.format(end)}"
        }
    val monthName: String
        get() {
            val ym = YearMonth.parse(key)
            val n = ym.month.getDisplayName(java.time.format.TextStyle.FULL, PT)
            return n.replaceFirstChar { it.uppercase(PT) } + " " + ym.year
        }
    /** Título com os dois meses do período, ex.: "Jul – Ago 2026" (21 jul a 20 ago). */
    val title: String
        get() {
            fun m(d: LocalDate) = d.month.getDisplayName(java.time.format.TextStyle.SHORT, PT).replace(".", "")
                .replaceFirstChar { it.uppercase(PT) }
            return if (start.year == end.year) "${m(start)} – ${m(end)} ${end.year}"
            else "${m(start)} ${start.year} – ${m(end)} ${end.year}"
        }
    fun contains(d: LocalDate) = !d.isBefore(start) && !d.isAfter(end)
    fun contains(ms: Long) = contains(ms.toDate())
    fun prev(startDay: Int) = Cycles.ofKey(YearMonth.parse(key).minusMonths(1).toString(), startDay)
}

object Cycles {
    fun ofKey(key: String, startDay: Int): Cycle {
        val ym = YearMonth.parse(key)
        val prev = ym.minusMonths(1)
        val sd = startDay.coerceIn(2, 28)
        return Cycle(key, prev.atDay(sd), ym.atDay(sd - 1))
    }

    fun of(d: LocalDate, startDay: Int): Cycle {
        val sd = startDay.coerceIn(2, 28)
        val ym = YearMonth.from(d)
        val key = if (d.dayOfMonth >= sd) ym.plusMonths(1) else ym
        return ofKey(key.toString(), sd)
    }

    fun current(startDay: Int) = of(LocalDate.now(ZONE), startDay)

    /** Ciclos entre o primeiro dado registado e o atual, do mais recente para o mais antigo. */
    fun all(d: AppData): List<Cycle> = Calc.index(d).cycles

    internal fun compute(d: AppData): List<Cycle> {
        val sd = d.settings.cycleStartDay
        val dates = d.sessions.map { it.start.toDate() } + d.km.map { Calc.kmDate(it, sd).toDate() }
        val cur = current(sd)
        val first = dates.minOrNull()?.let { of(it, sd) } ?: cur
        val out = ArrayList<Cycle>()
        var c = cur
        var guard = 0
        while (guard++ < 240) {
            out.add(c)
            if (c.key <= first.key) break
            c = c.prev(sd)
        }
        return out
    }
}

/**
 * Médias mensais oficiais da DGEG (média nacional, €/L). Só servem enquanto a app ainda não foi buscar
 * à DGEG as médias de cada dia (sem rede na primeira vez, por exemplo).
 */
object FuelHistory {
    val SIMPLES = mapOf(
        "2026-07" to 1.880,
        "2026-08" to 2.031,
        "2026-09" to 2.135,
        "2026-10" to 2.165,
        "2026-11" to 2.108,
    )
    val ESPECIAL = mapOf(
        "2026-07" to 1.906,
        "2026-08" to 2.056,
        "2026-09" to 2.156,
        "2026-10" to 2.189,
        "2026-11" to 2.129,
    )
}

/** Preços de cada dia ("AAAA-MM-DD") de um tipo de gasóleo, com o que fazer nos dias sem preço. */
internal class FuelSeries(val byDay: Map<String, Double>, private val official: Map<String, Double>) {
    private val months: Map<String, List<Double>> = byDay.entries.groupBy({ it.key.take(7) }, { it.value })

    /** Preço do dia; senão a média do mês (se tiver 5 dias ou mais); senão a média oficial do mês; senão o que houver. */
    fun at(day: String): Double? {
        byDay[day]?.let { return it }
        val m = day.take(7)
        val l = months[m]
        if (l != null && l.size >= 5) return l.average()
        return official[m] ?: l?.average()
    }
}

/**
 * Todos os preços do gasóleo que a app tem:
 * - médias nacionais de cada dia, da DGEG (o histórico vem desde julho de 2026);
 * - preços do distrito do Porto registados pela app (só para os dias que ainda não têm a média nacional);
 * - preços BP do distrito do Porto registados pela app.
 * Nos dias sem preço BP, a BP é estimada: média do dia + a diferença que a BP costuma ter (últimos 60 dias).
 */
internal class FuelData(d: AppData) {
    val simples = FuelSeries(d.fuelLogSimples + d.fuelNatSimples, FuelHistory.SIMPLES)
    val especial = FuelSeries(d.fuelLogEspecial + d.fuelNatEspecial, FuelHistory.ESPECIAL)
    private val logSimplesBp = d.fuelLogSimplesBp
    private val logEspecialBp = d.fuelLogEspecialBp
    val marginSimplesBp: Double? = margin(logSimplesBp, simples)
    val marginEspecialBp: Double? = margin(logEspecialBp, especial)

    fun simplesBp(day: String): Double? = logSimplesBp[day] ?: marginSimplesBp?.let { m -> simples.at(day)?.plus(m) }
    fun especialBp(day: String): Double? = logEspecialBp[day] ?: marginEspecialBp?.let { m -> especial.at(day)?.plus(m) }
    fun bpEstimated(day: String): Boolean = day !in logSimplesBp || day !in logEspecialBp

    private companion object {
        fun margin(bp: Map<String, Double>, base: FuelSeries): Double? =
            bp.keys.sorted().takeLast(60).mapNotNull { k -> base.byDay[k]?.let { bp.getValue(k) - it } }
                .takeIf { it.isNotEmpty() }?.average()
    }
}

object Calc {
    /**
     * Resultados já calculados para um [AppData]. Os dados são imutáveis e o Store troca o objeto a cada
     * alteração, por isso basta comparar a identidade (e o dia de hoje, por causa do ciclo em curso).
     * Assim os ecrãs podem pedir o mesmo período várias vezes sem refazer as contas.
     */
    internal class Index(val d: AppData, val today: LocalDate) {
        val sd = d.settings.cycleStartDay
        val cycles: List<Cycle> by lazy { Cycles.compute(d) }
        /** Carregamentos por ciclo (chave do ciclo). */
        val sessionsByCycle: Map<String, List<Session>> by lazy { d.sessions.groupBy { Cycles.of(it.start.toDate(), sd).key } }
        /** Leituras de cada carro (instante, km), por ordem de data. */
        val readings: Map<String, List<Pair<Long, Int>>> by lazy {
            d.km.groupBy { it.carId }.mapValues { (_, l) -> l.map { kmDate(it, sd) to it.km }.sortedBy { it.first } }
        }
        /** Instante da leitura mais recente de cada carro. */
        val lastReading: Map<String, KmReading> by lazy {
            d.km.groupBy { it.carId }.mapValues { (_, l) -> l.maxBy { kmDate(it, sd) } }
        }
        val elec: List<Car> by lazy { d.cars.filter { it.active && it.type == CarType.ELETRICO } }
        val kmFor = java.util.concurrent.ConcurrentHashMap<Pair<String, Cycle>, Opt<KmInfo>>()
        val fuel: FuelData by lazy { FuelData(d) }
        val dieselMonth = java.util.concurrent.ConcurrentHashMap<String, Opt<Double>>()
        val dieselFor = java.util.concurrent.ConcurrentHashMap<Cycle, Opt<Double>>()
        val month = java.util.concurrent.ConcurrentHashMap<Pair<Car, Cycle>, CarMonth>()
        val latestKm = java.util.concurrent.ConcurrentHashMap<String, Opt<Int>>()
    }

    /** Embrulho para guardar null nos mapas concorrentes. */
    internal class Opt<T>(val v: T?)

    @Volatile private var lastIndex: Index? = null

    internal fun index(d: AppData): Index {
        val today = LocalDate.now(ZONE)
        lastIndex?.let { if (it.d === d && it.today == today) return it }
        return Index(d, today).also { lastIndex = it }
    }

    /** Carregamentos que começaram no ciclo, pela ordem em que estão guardados. */
    fun sessionsIn(d: AppData, cycle: Cycle): List<Session> =
        if (cycle == Cycles.ofKey(cycle.key, d.settings.cycleStartDay)) index(d).sessionsByCycle[cycle.key] ?: emptyList()
        else d.sessions.filter { cycle.contains(it.start) }

    /** Mistura simples/especial na proporção [shareEspecial]; se faltar um, usa o outro. */
    private fun mix(simples: Double?, especial: Double?, shareEspecial: Double): Double? = when {
        simples != null && especial != null -> simples * (1 - shareEspecial) + especial * shareEspecial
        else -> especial ?: simples
    }

    private fun pick(mode: String, sim: Double?, esp: Double?, simBp: Double?, espBp: Double?, share: Double): Double? = when (mode) {
        "SIMPLES" -> sim
        "ESPECIAL" -> esp
        "MEDIA" -> mix(sim, esp, 0.5)
        "BP_MISTO" -> mix(simBp ?: sim, espBp ?: esp, share.coerceIn(0.0, 1.0))
        else -> null
    }

    val MODES = listOf("BP_MISTO", "MEDIA", "SIMPLES", "ESPECIAL", "MANUAL")

    fun modeLabel(m: String, share: Double = 0.5): String = when (m) {
        "BP_MISTO" -> "BP misto (${Math.round(share * 100)}% especial)"
        "MEDIA" -> "Média simples/especial"
        "SIMPLES" -> "Simples"
        "ESPECIAL" -> "Especial"
        else -> "Manual"
    }

    fun dieselNow(s: Settings): Double? =
        pick(s.dieselMode, s.dieselSimples, s.dieselEspecial, s.dieselSimplesBp, s.dieselEspecialBp, s.bpEspecialShare)
            ?: s.dieselManual
            ?: mix(s.dieselSimples, s.dieselEspecial, 0.5)

    /**
     * Preço do gasóleo num dia, segundo o modo escolhido. Ver [FuelData] para de onde vem cada preço.
     * No modo BP misto, se a app ainda não tiver nenhum preço BP, usa o gasóleo especial.
     */
    private fun dieselDay(d: AppData, fd: FuelData, day: LocalDate): Double? {
        val s = d.settings
        if (s.dieselMode == "MANUAL") return s.dieselManual ?: dieselNow(s)
        val k = day.toString()
        val sim = fd.simples.at(k)
        val esp = fd.especial.at(k)
        val simBp = fd.simplesBp(k)
        val espBp = fd.especialBp(k)
        if (s.dieselMode == "BP_MISTO" && simBp == null && espBp == null && esp != null) return esp
        return pick(s.dieselMode, sim, esp, simBp, espBp, s.bpEspecialShare) ?: dieselNow(s)
    }

    /** Média dos preços de cada dia, de [from] até [to] (sem passar de hoje, se o período já começou). */
    private fun dieselAvg(d: AppData, from: LocalDate, to: LocalDate): Double? {
        val ix = index(d)
        val last = if (to.isAfter(ix.today) && !from.isAfter(ix.today)) ix.today else to
        var day = from
        var sum = 0.0
        var n = 0
        while (!day.isAfter(last)) {
            val p = dieselDay(d, ix.fuel, day) ?: return dieselNow(d.settings)
            sum += p; n++
            day = day.plusDays(1)
        }
        return if (n > 0) sum / n else dieselNow(d.settings)
    }

    /** Preço médio do gasóleo num mês ("AAAA-MM"): média dos dias do mês. */
    fun dieselMonth(d: AppData, month: String): Double? =
        index(d).dieselMonth.getOrPut(month) {
            val ym = YearMonth.parse(month)
            Opt(dieselAvg(d, ym.atDay(1), ym.atEndOfMonth()))
        }.v

    /** Preço do gasóleo de um ciclo: média dos preços de cada dia do ciclo (até hoje). Um valor fixado à mão manda. */
    fun dieselFor(d: AppData, cycle: Cycle): Double? {
        val ix = index(d)
        return ix.dieselFor.getOrPut(cycle) { Opt(d.fuelByCycle[cycle.key] ?: dieselAvg(d, cycle.start, cycle.end)) }.v
    }

    /** O preço BP do ciclo é (em parte) estimado: há dias sem preço BP registado pela app. */
    fun dieselEstimated(d: AppData, cycle: Cycle): Boolean {
        if (d.settings.dieselMode != "BP_MISTO" || cycle.key in d.fuelByCycle) return false
        val ix = index(d)
        val last = if (cycle.end.isAfter(ix.today)) ix.today else cycle.end
        var day = cycle.start
        while (!day.isAfter(last)) {
            if (ix.fuel.bpEstimated(day.toString())) return true
            day = day.plusDays(1)
        }
        return false
    }

    /** Diferença média dos preços BP (Porto) para a média de cada dia: (simples, especial). */
    fun bpMargins(d: AppData): Pair<Double?, Double?> = index(d).fuel.let { it.marginSimplesBp to it.marginEspecialBp }

    data class SessionCost(val cost: Double?, val how: String)

    /** Custo de um carregamento. Em casa: rede × preço + sol × custo do sol; se a V2C não der o sol, usa o custo da V2C. */
    fun cost(s: Session, st: Settings): SessionCost {
        if (s.source == "FORA") return SessionCost(s.manualCost, "pago fora")
        if (st.useV2cCost && s.v2cCost != null) return SessionCost(s.v2cCost, "valor da V2C")
        val solar = s.kwhSolar
        if (solar != null && st.priceKwh > 0) {
            val grid = (s.kwh - solar).coerceAtLeast(0.0)
            return SessionCost(grid * st.priceKwh + solar.coerceAtMost(s.kwh) * st.solarCostKwh, "rede × preço")
        }
        if (s.v2cCost != null) return SessionCost(s.v2cCost, "valor da V2C")
        if (st.priceKwh > 0) return SessionCost(s.kwh * st.priceKwh, "kWh × preço")
        return SessionCost(null, "falta o preço do kWh")
    }

    /** Momento a que a leitura se refere (as leituras antigas valiam para o fim do ciclo). */
    fun kmDate(r: KmReading, startDay: Int): Long =
        if (r.cycleKey.isNotBlank()) runCatching { Cycles.ofKey(r.cycleKey, startDay).end.toMillis() + 20 * 3600_000L }.getOrDefault(r.date)
        else r.date

    private const val DAY = 86_400_000L

    /** Km no instante [ms]: leitura desse dia, ou interpolação linear entre a leitura anterior e a seguinte. */
    data class KmAt(val km: Double, val exact: Boolean)

    fun kmAt(d: AppData, carId: String, ms: Long): KmAt? {
        val rs = index(d).readings[carId] ?: return null
        if (rs.isEmpty()) return null
        rs.firstOrNull { kotlin.math.abs(it.first - ms) <= DAY }?.let { return KmAt(it.second.toDouble(), true) }
        val before = rs.lastOrNull { it.first <= ms } ?: return null
        val after = rs.firstOrNull { it.first > ms } ?: return null
        val t0 = before.first; val t1 = after.first
        val total = (after.second - before.second).toDouble()
        val trips = d.trips.filter { it.carId == carId && it.to + DAY > t0 && it.from < t1 }
        if (trips.isEmpty()) return KmAt(before.second + (ms - t0).toDouble() / (t1 - t0) * total, false)
        // Viagens: os seus km ficam nos dias da viagem. O resto (dia a dia) reparte-se por igual pelos outros dias,
        // porque nos dias de viagem não houve o percurso habitual.
        fun overlap(a: Long, b: Long, lo: Long, hi: Long) = (minOf(b, hi) - maxOf(a, lo)).coerceAtLeast(0L)
        fun tripKm(until: Long): Double = trips.sumOf { t -> t.km * overlap(t.from, t.to + DAY, t0, until).toDouble() / (t.to + DAY - t.from) }
        fun normal(until: Long): Double = ((until - t0) - trips.sumOf { t -> overlap(t.from, t.to + DAY, t0, until) }).toDouble().coerceAtLeast(0.0)
        val tripsAll = tripKm(t1)
        val scale = if (tripsAll > total) total / tripsAll else 1.0
        val base = total - tripsAll * scale
        val normAll = normal(t1).coerceAtLeast(1.0)
        return KmAt(before.second + base * normal(ms) / normAll + tripKm(ms) * scale, false)
    }

    data class KmInfo(val km: Int, val estimated: Boolean, val partial: Boolean)

    /** Km feitos no ciclo. No ciclo em curso conta até à última leitura ("até agora"). */
    fun kmFor(d: AppData, carId: String, cycle: Cycle): KmInfo? =
        index(d).kmFor.getOrPut(carId to cycle) { Opt(kmForRaw(d, carId, cycle)) }.v

    private fun kmForRaw(d: AppData, carId: String, cycle: Cycle): KmInfo? {
        val sd = d.settings.cycleStartDay
        val startMs = cycle.prev(sd).end.toMillis() + 20 * 3600_000L
        val endMs = cycle.end.toMillis() + 20 * 3600_000L
        val a = kmAt(d, carId, startMs) ?: return null
        var partial = false
        val b = kmAt(d, carId, endMs) ?: run {
            val last = index(d).lastReading[carId] ?: return null
            val lastMs = kmDate(last, sd)
            if (lastMs <= startMs + DAY || lastMs > endMs) return null
            partial = true
            KmAt(last.km.toDouble(), true)
        }
        val km = Math.round(b.km - a.km).toInt()
        if (km < 0) return null
        return KmInfo(km, !(a.exact && b.exact), partial)
    }

    data class CarMonth(
        val car: Car,
        val kmInfo: KmInfo?,
        val kwhHome: Double,
        val kwhSolar: Double,
        val kwhOut: Double,
        val costHome: Double,
        val costOut: Double,
        val missingCost: Boolean,
        val fuelPrice: Double?,
        /** Há carregamentos sem carro escolhido, divididos pelos km. */
        val splitEstimated: Boolean = false,
    ) {
        val km: Int? get() = kmInfo?.km
        val kwhTotal get() = kwhHome + kwhOut
        val costTotal get() = costHome + costOut
        val combustionCost: Double? get() {
            val k = km ?: return null
            val p = fuelPrice ?: return null
            return k * car.refConsumption / 100.0 * p
        }
        val saving: Double? get() = combustionCost?.let { it - costTotal }
        val eurPer100: Double? get() = km?.takeIf { it > 0 }?.let { costTotal / it * 100 }
        val kwhPer100: Double? get() = km?.takeIf { it > 0 }?.let { kwhTotal / it * 100 }
        /** Menos de 13 kWh/100 km é impossível num ID.4: provavelmente faltam carregamentos fora. */
        val suspectMissingOutside: Boolean get() = kmInfo?.partial != true && (kwhPer100 ?: 99.0) < 13.0 && (km ?: 0) > 100
    }

    /**
     * Parte de um carregamento de casa ainda sem carro escolhido que cabe a [car]:
     * proporcional aos km de cada carro elétrico nesse ciclo; sem km, fica todo no carro provisório.
     */
    private fun shareOf(s: Session, car: Car, elec: List<Car>, kms: () -> Map<String, Int>): Double {
        if (s.assigned || s.source == "FORA" || elec.size < 2) return if (s.carId == car.id) 1.0 else 0.0
        val k = kms()
        val total = k.values.sum()
        if (total <= 0) return if (s.carId == car.id) 1.0 else 0.0
        return (k[car.id] ?: 0).toDouble() / total
    }

    fun month(d: AppData, car: Car, cycle: Cycle): CarMonth =
        index(d).month.getOrPut(car to cycle) { monthRaw(d, car, cycle) }

    private fun monthRaw(d: AppData, car: Car, cycle: Cycle): CarMonth {
        val elec = index(d).elec
        // Km de cada elétrico no ciclo: só preciso se houver carregamentos sem carro escolhido.
        val kms by lazy { elec.associate { it.id to (kmFor(d, it.id, cycle)?.km ?: 0) } }
        var kwhHome = 0.0; var solar = 0.0; var kwhOut = 0.0; var costHome = 0.0; var costOut = 0.0
        var missing = false; var split = false
        val kmInfo = kmFor(d, car.id, cycle)
        // Período em curso: os km só vão até à última leitura, por isso a energia também só conta até esse dia.
        val until = if (kmInfo?.partial == true)
            index(d).lastReading[car.id]?.let { kmDate(it, d.settings.cycleStartDay) }?.plus(DAY) else null
        for (s in sessionsIn(d, cycle)) {
            if (until != null && s.start >= until) continue
            val f = shareOf(s, car, elec) { kms }
            if (f <= 0.0) continue
            if (f < 1.0 || !s.assigned) split = true
            val c = cost(s, d.settings)
            if (c.cost == null) missing = true
            if (s.source == "FORA") { kwhOut += s.kwh * f; costOut += (c.cost ?: 0.0) * f }
            else { kwhHome += s.kwh * f; solar += (s.kwhSolar ?: 0.0) * f; costHome += (c.cost ?: 0.0) * f }
        }
        return CarMonth(car, kmInfo, kwhHome, solar, kwhOut, costHome, costOut, missing, dieselFor(d, cycle), split)
    }

    /**
     * Soma de um período para vários carros (ou um só). Km e gasóleo só existem se todos os carros tiverem km.
     */
    data class Agg(
        val km: Int?,
        val kmEstimated: Boolean,
        val kmPartial: Boolean,
        val kwhHome: Double,
        val kwhSolar: Double,
        val kwhOut: Double,
        val costHome: Double,
        val costOut: Double,
        val combustion: Double?,
        val fuelPrice: Double?,
        val refLabel: String,
        val missingCost: Boolean,
        val split: Boolean,
        val suspect: Boolean,
    ) {
        val kwhTotal get() = kwhHome + kwhOut
        val costTotal get() = costHome + costOut
        val saving: Double? get() = combustion?.let { it - costTotal }
        val eurPer100: Double? get() = km?.takeIf { it > 0 }?.let { costTotal / it * 100 }
        val kwhPer100: Double? get() = km?.takeIf { it > 0 }?.let { kwhTotal / it * 100 }
    }

    fun agg(d: AppData, cars: List<Car>, cycle: Cycle): Agg {
        val ms = cars.map { month(d, it, cycle) }
        val allKm = ms.isNotEmpty() && ms.all { it.km != null }
        return Agg(
            km = if (allKm) ms.sumOf { it.km ?: 0 } else null,
            kmEstimated = ms.any { it.kmInfo?.estimated == true },
            kmPartial = ms.any { it.kmInfo?.partial == true },
            kwhHome = ms.sumOf { it.kwhHome },
            kwhSolar = ms.sumOf { it.kwhSolar },
            kwhOut = ms.sumOf { it.kwhOut },
            costHome = ms.sumOf { it.costHome },
            costOut = ms.sumOf { it.costOut },
            combustion = if (allKm && ms.all { it.combustionCost != null }) ms.sumOf { it.combustionCost ?: 0.0 } else null,
            fuelPrice = ms.firstOrNull()?.fuelPrice,
            refLabel = if (cars.size == 1) "${fmtNum(cars[0].refConsumption)} L/100" else "carros de referência",
            missingCost = ms.any { it.missingCost },
            split = ms.any { it.splitEstimated },
            suspect = ms.any { it.suspectMissingOutside },
        )
    }

    fun totalSaving(d: AppData): Double {
        val cars = d.cars.filter { it.active && it.type == CarType.ELETRICO }
        return Cycles.all(d).sumOf { cy -> cars.sumOf { month(d, it, cy).saving ?: 0.0 } }
    }

    // ---------- manutenção ----------

    /**
     * Estado de um item. [base] = de onde se conta (último registo ou, sem registos, chegada do carro);
     * [spanDays] = duração do prazo atual (para a barra).
     */
    data class Due(
        val item: MaintItem, val last: MaintRecord?, val dueKm: Int?, val dueDate: LocalDate?, val kmLeft: Int?, val daysLeft: Long?,
        val base: LocalDate? = null, val spanDays: Long? = null,
    ) {
        val overdue get() = (kmLeft != null && kmLeft <= 0) || (daysLeft != null && daysLeft <= 0)
        val soon get() = !overdue && ((kmLeft != null && kmLeft <= 1500) || (daysLeft != null && daysLeft <= 30))
    }

    /** Prazos legais da inspeção periódica de um ligeiro de passageiros: 4, 6 e 8 anos, e depois todos os anos. */
    fun inspectionDates(registered: LocalDate): Sequence<LocalDate> =
        sequenceOf(4L, 6L).map { registered.plusYears(it) } + generateSequence(8L) { it + 1 }.map { registered.plusYears(it) }

    fun latestKm(d: AppData, carId: String): Int? =
        index(d).latestKm.getOrPut(carId) { Opt(latestKmRaw(d, carId)) }.v

    private fun latestKmRaw(d: AppData, carId: String): Int? {
        val a = d.km.filter { it.carId == carId }.maxOfOrNull { it.km }
        val b = d.maintRecords.filter { it.carId == carId }.mapNotNull { it.km }.maxOrNull()
        return listOfNotNull(a, b).maxOrNull()
    }

    fun due(d: AppData, item: MaintItem, today: LocalDate = LocalDate.now(ZONE)): Due {
        val last = d.maintRecords.filter { it.itemId == item.id }.maxByOrNull { it.date }
        val car = d.cars.firstOrNull { it.id == item.carId }
        val delivered = car?.since?.takeIf { it > 0 }?.toDate()
        val curKm = latestKm(d, item.carId)
        val base = last?.date?.toDate() ?: delivered
        var dueKm: Int? = null
        val dueDate: LocalDate?
        val from: LocalDate?
        if (item.rule == MaintItem.IPO) {
            // Inspeção: datas fixas contadas da matrícula; a seguinte é a primeira depois da última feita.
            val reg = (car?.registered?.takeIf { it > 0 } ?: car?.since?.takeIf { it > 0 })?.toDate()
            // Sem registo: a primeira data depois de o carro chegar (num carro usado, as anteriores já passaram).
            val after = last?.date?.toDate()?.plusMonths(6) ?: delivered ?: reg
            dueDate = if (reg == null || after == null) null else inspectionDates(reg).first { it.isAfter(after) }
            from = if (reg == null || dueDate == null) null else inspectionDates(reg).takeWhile { it.isBefore(dueDate) }.lastOrNull() ?: reg
        } else {
            val months = if (last == null && item.firstMonths != null) item.firstMonths else item.everyMonths
            dueDate = if (months != null && base != null) base.plusMonths(months.toLong()) else null
            from = base
            val baseKm = if (last != null) last.km else index(d).readings[item.carId]?.firstOrNull()?.second
            if (item.everyKm != null && baseKm != null) dueKm = baseKm + item.everyKm
        }
        val kmLeft = if (dueKm != null && curKm != null) dueKm - curKm else null
        val daysLeft = dueDate?.let { java.time.temporal.ChronoUnit.DAYS.between(today, it) }
        val span = if (from != null && dueDate != null) java.time.temporal.ChronoUnit.DAYS.between(from, dueDate) else null
        return Due(item, last, dueKm, dueDate, kmLeft, daysLeft, from, span)
    }
}
