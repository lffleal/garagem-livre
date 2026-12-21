package pt.lffleal.garagemlivre

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

fun newId(): String = UUID.randomUUID().toString()

enum class CarType(val label: String) { ELETRICO("Elétrico"), GASOLEO("Gasóleo"), GASOLINA("Gasolina") }

/** Um carro da família. [refName]/[refConsumption] = carro a combustão usado para medir a poupança. */
data class Car(
    val id: String,
    val name: String,
    val type: CarType,
    val refName: String,
    val refConsumption: Double,
    val active: Boolean = true,
    /** Dia em que o carro chegou (início do histórico). 0 = desconhecido. */
    val since: Long = 0,
    /** Data da matrícula (para as inspeções). 0 = igual a [since] (carro novo). */
    val registered: Long = 0,
)

/** Carregamento. source = "CASA" (vindo da V2C) ou "FORA" (registado à mão). */
data class Session(
    val id: String,
    val carId: String,
    val start: Long,
    val end: Long,
    val kwh: Double,
    val kwhSolar: Double? = null,
    val v2cCost: Double? = null,
    val manualCost: Double? = null,
    val source: String = "CASA",
    val note: String = "",
    val raw: String = "",
    /** Nome do ficheiro do print guardado na app (pasta "fotos"), se houver. */
    val photo: String = "",
    /** false = carregamento de casa ainda sem carro escolhido (há mais de um elétrico). */
    val assigned: Boolean = true,
)

/**
 * Leitura do conta-quilómetros num dia qualquer ([date]). Os km de cada mês calculam-se entre leituras.
 * [cycleKey] só existe em leituras antigas (v1.0.0), que valiam para o fim desse ciclo.
 */
data class KmReading(val id: String, val carId: String, val cycleKey: String, val date: Long, val km: Int)

/**
 * Viagem longa: os seus km ficam nesses dias; o resto dos km entre duas leituras reparte-se por igual pelos dias.
 * [from] e [to] = início do primeiro e do último dia.
 */
data class Trip(val id: String, val carId: String, val name: String, val from: Long, val to: Long, val km: Int)

/**
 * Item de manutenção. Sem registos, o prazo conta desde a chegada do carro.
 * [firstMonths] = prazo da primeira vez, se for diferente (ex.: óleo dos travões aos 3 anos e depois de 2 em 2).
 * [rule] = "IPO": inspeção periódica pela regra portuguesa (4 anos, depois de 2 em 2 até aos 8, depois todos os anos).
 */
data class MaintItem(
    val id: String,
    val carId: String,
    val name: String,
    val everyKm: Int?,
    val everyMonths: Int?,
    val firstMonths: Int? = null,
    val rule: String = "",
) {
    companion object { const val IPO = "IPO" }
}

data class MaintRecord(
    val id: String,
    val carId: String,
    val itemId: String,
    val date: Long,
    val km: Int?,
    val cost: Double?,
    val place: String,
    val note: String,
)

data class Settings(
    val apiKey: String = "",
    val deviceId: String = "",
    val priceKwh: Double = 0.0,
    val solarCostKwh: Double = 0.0,
    /** Usar o custo de cada carregamento calculado pela V2C (preço exato da EDP e desconto do sol). */
    val useV2cCost: Boolean = true,
    val dieselMode: String = "BP_MISTO", // SIMPLES, ESPECIAL, MEDIA, BP_MISTO, MANUAL
    val dieselManual: Double? = null,
    val dieselSimples: Double? = null,
    val dieselEspecial: Double? = null,
    val dieselSimplesBp: Double? = null,
    val dieselEspecialBp: Double? = null,
    /** Parte das vezes em que se metia especial (o resto, simples), no modo BP misto. */
    val bpEspecialShare: Double = 0.5,
    val dieselDate: Long = 0,
    val dieselMsg: String = "",
    val lastSync: Long = 0,
    val lastSyncMsg: String = "",
    val historyFrom: Long = 0,
    val historyFmt: String = "",
    val historyMsg: String = "",
    val cycleStartDay: Int = 21,
    val notifiedKm: String = "",
    val notifiedFora: String = "",
    val notifiedMaint: String = "",
    val notifiedUpdate: String = "",
    /** A configuração inicial (carro, carregador, preço) já foi feita. */
    val setupDone: Boolean = false,
    /** Até que alteração automática dos dados já se fez (ver Migrations). */
    val dataVersion: Int = 0,
    /** Perguntar o carro depois de cada carregamento em casa, mesmo com um só carro elétrico. */
    val askCarAlways: Boolean = true,
    /** Os carregamentos dos últimos dias já foram postos "por escolher" uma vez (1.9.3). */
    val askMigrated: Boolean = false,
)

data class AppData(
    val settings: Settings = Settings(),
    val cars: List<Car> = emptyList(),
    val sessions: List<Session> = emptyList(),
    val km: List<KmReading> = emptyList(),
    val trips: List<Trip> = emptyList(),
    val maintItems: List<MaintItem> = emptyList(),
    val maintRecords: List<MaintRecord> = emptyList(),
    /** Preço do gasóleo fixado à mão para um ciclo (sobrepõe-se ao cálculo). */
    val fuelByCycle: Map<String, Double> = emptyMap(),
    /** Preços médios diários obtidos da DGEG ("AAAA-MM-DD" → €/L), para a app ter o seu próprio histórico. */
    val fuelLogSimples: Map<String, Double> = emptyMap(),
    val fuelLogEspecial: Map<String, Double> = emptyMap(),
    val fuelLogSimplesBp: Map<String, Double> = emptyMap(),
    val fuelLogEspecialBp: Map<String, Double> = emptyMap(),
    /** Médias nacionais de cada dia publicadas pela DGEG ("AAAA-MM-DD" → €/L). */
    val fuelNatSimples: Map<String, Double> = emptyMap(),
    val fuelNatEspecial: Map<String, Double> = emptyMap(),
)

// ---------- JSON ----------

private fun JSONObject.optDoubleOrNull(k: String): Double? =
    if (has(k) && !isNull(k)) optDouble(k).takeIf { !it.isNaN() } else null

private fun JSONObject.optIntOrNull(k: String): Int? =
    if (has(k) && !isNull(k)) optInt(k) else null

private fun JSONObject.putOpt2(k: String, v: Any?): JSONObject {
    if (v != null) put(k, v)
    return this
}

object Json {
    /** Marca e versão do formato do ficheiro (para reconhecer uma cópia da Garagem Livre ao importar). */
    const val APP = "garagem-livre"
    const val FORMAT = 1

    fun encode(d: AppData): String {
        val o = JSONObject()
        o.put("app", APP).put("formato", FORMAT)
        val s = d.settings
        o.put("settings", JSONObject()
            .put("apiKey", s.apiKey).put("deviceId", s.deviceId)
            .put("priceKwh", s.priceKwh).put("solarCostKwh", s.solarCostKwh).put("useV2cCost", s.useV2cCost)
            .put("dieselMode", s.dieselMode).putOpt2("dieselManual", s.dieselManual)
            .putOpt2("dieselSimples", s.dieselSimples).putOpt2("dieselEspecial", s.dieselEspecial)
            .putOpt2("dieselSimplesBp", s.dieselSimplesBp).putOpt2("dieselEspecialBp", s.dieselEspecialBp)
            .put("bpEspecialShare", s.bpEspecialShare)
            .put("dieselDate", s.dieselDate).put("dieselMsg", s.dieselMsg)
            .put("lastSync", s.lastSync).put("lastSyncMsg", s.lastSyncMsg)
            .put("historyFrom", s.historyFrom).put("historyFmt", s.historyFmt).put("historyMsg", s.historyMsg)
            .put("cycleStartDay", s.cycleStartDay)
            .put("notifiedKm", s.notifiedKm).put("notifiedFora", s.notifiedFora).put("notifiedMaint", s.notifiedMaint).put("notifiedUpdate", s.notifiedUpdate).put("setupDone", s.setupDone).put("dataVersion", s.dataVersion).put("askCarAlways", s.askCarAlways).put("askMigrated", s.askMigrated))
        o.put("cars", JSONArray(d.cars.map {
            JSONObject().put("id", it.id).put("name", it.name).put("type", it.type.name)
                .put("refName", it.refName).put("refConsumption", it.refConsumption).put("active", it.active)
                .put("since", it.since).put("registered", it.registered)
        }))
        o.put("sessions", JSONArray(d.sessions.map {
            JSONObject().put("id", it.id).put("carId", it.carId).put("start", it.start).put("end", it.end)
                .put("kwh", it.kwh).putOpt2("kwhSolar", it.kwhSolar).putOpt2("v2cCost", it.v2cCost)
                .putOpt2("manualCost", it.manualCost).put("source", it.source).put("note", it.note).put("raw", it.raw).put("photo", it.photo).put("assigned", it.assigned)
        }))
        o.put("km", JSONArray(d.km.map {
            JSONObject().put("id", it.id).put("carId", it.carId).put("cycleKey", it.cycleKey)
                .put("date", it.date).put("km", it.km)
        }))
        o.put("trips", JSONArray(d.trips.map {
            JSONObject().put("id", it.id).put("carId", it.carId).put("name", it.name).put("from", it.from).put("to", it.to).put("km", it.km)
        }))
        o.put("maintItems", JSONArray(d.maintItems.map {
            JSONObject().put("id", it.id).put("carId", it.carId).put("name", it.name)
                .putOpt2("everyKm", it.everyKm).putOpt2("everyMonths", it.everyMonths)
                .putOpt2("firstMonths", it.firstMonths).put("rule", it.rule)
        }))
        o.put("maintRecords", JSONArray(d.maintRecords.map {
            JSONObject().put("id", it.id).put("carId", it.carId).put("itemId", it.itemId).put("date", it.date)
                .putOpt2("km", it.km).putOpt2("cost", it.cost).put("place", it.place).put("note", it.note)
        }))
        val f = JSONObject()
        d.fuelByCycle.forEach { (k, v) -> f.put(k, v) }
        o.put("fuelByCycle", f)
        o.put("fuelLogSimples", JSONObject(d.fuelLogSimples as Map<*, *>))
        o.put("fuelLogEspecial", JSONObject(d.fuelLogEspecial as Map<*, *>))
        o.put("fuelLogSimplesBp", JSONObject(d.fuelLogSimplesBp as Map<*, *>))
        o.put("fuelLogEspecialBp", JSONObject(d.fuelLogEspecialBp as Map<*, *>))
        o.put("fuelNatSimples", JSONObject(d.fuelNatSimples as Map<*, *>))
        o.put("fuelNatEspecial", JSONObject(d.fuelNatEspecial as Map<*, *>))
        return o.toString()
    }

    private inline fun <T> JSONArray?.mapObj(fn: (JSONObject) -> T): List<T> {
        if (this == null) return emptyList()
        val out = ArrayList<T>()
        for (i in 0 until length()) {
            val o = optJSONObject(i) ?: continue
            runCatching { fn(o) }.getOrNull()?.let { out.add(it) }
        }
        return out
    }

    /**
     * Confirma que o texto é uma cópia da Garagem Livre (e não outro JSON qualquer, que daria dados vazios).
     * Devolve null se estiver bem, ou a razão em português.
     */
    fun problem(text: String): String? {
        val o = runCatching { JSONObject(text.trim()) }.getOrNull() ?: return "Não é um ficheiro de dados válido (JSON)."
        if (o.has("app") && o.optString("app") != APP) return "Este ficheiro é de outra app («${o.optString("app")}»)."
        if (o.optInt("formato", 1) > FORMAT) return "Esta cópia foi feita por uma versão mais recente da app. Atualiza a app primeiro."
        if (o.optJSONObject("settings") == null || o.optJSONArray("cars") == null) return "Não parece uma cópia da Garagem Livre (faltam as definições ou os carros)."
        return null
    }

    /** As respostas da V2C antigas eram guardadas com espaços e quebras de linha; ficam compactas. */
    private fun compact(raw: String): String =
        if (raw.contains('\n')) runCatching { JSONObject(raw).toString() }.getOrDefault(raw) else raw

    /** Lê o ficheiro. Lança uma exceção se o texto não for uma cópia da Garagem Livre. */
    fun decode(text: String): AppData {
        problem(text)?.let { throw IllegalArgumentException(it) }
        val o = JSONObject(text.trim())
        val so = o.optJSONObject("settings") ?: JSONObject()
        val s = Settings(
            apiKey = so.optString("apiKey"), deviceId = so.optString("deviceId"),
            priceKwh = so.optDouble("priceKwh", 0.0), solarCostKwh = so.optDouble("solarCostKwh", 0.0),
            useV2cCost = so.optBoolean("useV2cCost", true),
            dieselMode = so.optString("dieselMode", "BP_MISTO"), dieselManual = so.optDoubleOrNull("dieselManual"),
            dieselSimples = so.optDoubleOrNull("dieselSimples"), dieselEspecial = so.optDoubleOrNull("dieselEspecial"),
            dieselSimplesBp = so.optDoubleOrNull("dieselSimplesBp"), dieselEspecialBp = so.optDoubleOrNull("dieselEspecialBp"),
            bpEspecialShare = so.optDouble("bpEspecialShare", 0.5),
            dieselDate = so.optLong("dieselDate"), dieselMsg = so.optString("dieselMsg"),
            lastSync = so.optLong("lastSync"), lastSyncMsg = so.optString("lastSyncMsg"),
            historyFrom = so.optLong("historyFrom"), historyFmt = so.optString("historyFmt"), historyMsg = so.optString("historyMsg"),
            cycleStartDay = so.optInt("cycleStartDay", 21),
            notifiedKm = so.optString("notifiedKm"), notifiedFora = so.optString("notifiedFora"),
            notifiedMaint = so.optString("notifiedMaint"), notifiedUpdate = so.optString("notifiedUpdate"),
            setupDone = so.optBoolean("setupDone", false),
            dataVersion = so.optInt("dataVersion", 0),
            askCarAlways = so.optBoolean("askCarAlways", true),
            askMigrated = so.optBoolean("askMigrated", false),
        )
        val cars = o.optJSONArray("cars").mapObj {
            Car(it.getString("id"), it.optString("name"), runCatching { CarType.valueOf(it.optString("type")) }.getOrDefault(CarType.ELETRICO),
                it.optString("refName"), it.optDouble("refConsumption", 0.0), it.optBoolean("active", true), it.optLong("since", 0),
                it.optLong("registered", 0))
        }
        val sessions = o.optJSONArray("sessions").mapObj {
            Session(it.getString("id"), it.optString("carId"), it.optLong("start"), it.optLong("end"), it.optDouble("kwh", 0.0),
                it.optDoubleOrNull("kwhSolar"), it.optDoubleOrNull("v2cCost"), it.optDoubleOrNull("manualCost"),
                it.optString("source", "CASA"), it.optString("note"), compact(it.optString("raw")), it.optString("photo"), it.optBoolean("assigned", true))
        }
        val km = o.optJSONArray("km").mapObj {
            KmReading(it.getString("id"), it.optString("carId"), it.optString("cycleKey"), it.optLong("date"), it.optInt("km"))
        }
        val trips = o.optJSONArray("trips").mapObj {
            Trip(it.getString("id"), it.optString("carId"), it.optString("name"), it.optLong("from"), it.optLong("to"), it.optInt("km"))
        }
        val items = o.optJSONArray("maintItems").mapObj {
            MaintItem(it.getString("id"), it.optString("carId"), it.optString("name"), it.optIntOrNull("everyKm"), it.optIntOrNull("everyMonths"),
                it.optIntOrNull("firstMonths"), it.optString("rule"))
        }
        val recs = o.optJSONArray("maintRecords").mapObj {
            MaintRecord(it.getString("id"), it.optString("carId"), it.optString("itemId"), it.optLong("date"),
                it.optIntOrNull("km"), it.optDoubleOrNull("cost"), it.optString("place"), it.optString("note"))
        }
        val fuel = HashMap<String, Double>()
        o.optJSONObject("fuelByCycle")?.let { fo -> fo.keys().forEach { k -> fuel[k] = fo.optDouble(k) } }
        fun dmap(k: String): Map<String, Double> {
            val m = HashMap<String, Double>()
            o.optJSONObject(k)?.let { fo -> fo.keys().forEach { key -> fo.optDouble(key).takeIf { !it.isNaN() }?.let { m[key] = it } } }
            return m
        }
        return AppData(s, cars, sessions, km, trips, items, recs, fuel, dmap("fuelLogSimples"), dmap("fuelLogEspecial"),
            dmap("fuelLogSimplesBp"), dmap("fuelLogEspecialBp"), dmap("fuelNatSimples"), dmap("fuelNatEspecial"))
    }
}
