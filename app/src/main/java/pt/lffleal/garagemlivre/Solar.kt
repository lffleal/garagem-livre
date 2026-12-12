package pt.lffleal.garagemlivre

import android.content.Context
import android.net.Uri
import android.util.Xml
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.time.LocalDate
import java.util.zip.ZipInputStream

/**
 * Energia da casa num dia. Valores em kWh.
 * prod/imp/exp/car vêm do registo das pinças da V2C (estimativa, de 15 em 15 min).
 * eImp/eExp vêm do ficheiro da E-Redes (exatos), quando importado.
 */
data class EnergyDay(
    val date: String,
    val prod: Double = 0.0,
    val imp: Double = 0.0,
    val exp: Double = 0.0,
    val car: Double = 0.0,
    val minutes: Int = 0,
    val eImp: Double? = null,
    val eExp: Double? = null,
) {
    /** Importação/excedente: E-Redes se houver, senão a estimativa das pinças. */
    val gridIn get() = eImp ?: imp
    val gridOut get() = eExp ?: exp
    /** Consumo total da casa (com o carro) = produção + importação − excedente. */
    val house get() = (prod + gridIn - gridOut).coerceAtLeast(0.0)
    val selfUse get() = (prod - gridOut).coerceAtLeast(0.0)
    val exact get() = eImp != null || eExp != null

    fun toJson(): JSONObject = JSONObject().put("date", date).put("prod", prod).put("imp", imp).put("exp", exp)
        .put("car", car).put("minutes", minutes).apply {
            if (eImp != null) put("eImp", eImp)
            if (eExp != null) put("eExp", eExp)
        }

    companion object {
        fun from(o: JSONObject) = EnergyDay(
            o.optString("date"), o.optDouble("prod", 0.0), o.optDouble("imp", 0.0), o.optDouble("exp", 0.0),
            o.optDouble("car", 0.0), o.optInt("minutes", 0),
            if (o.has("eImp")) o.optDouble("eImp") else null,
            if (o.has("eExp")) o.optDouble("eExp") else null,
        )
    }
}

/** Valores do momento lidos às pinças do Trydan (kW). grid > 0 = a comprar à rede; grid < 0 = a injetar. */
data class PowerNow(val sun: Double?, val grid: Double?, val car: Double?, val at: Long)

object Solar {
    private const val MAX_GAP = 20 * 60_000L
    private const val DEFAULT_GAP = 15 * 60_000L

    private fun kw(v: Any?): Double? {
        val d = when (v) {
            is Number -> v.toDouble()
            is String -> v.trim().replace(",", ".").toDoubleOrNull()
            else -> null
        } ?: return null
        return if (kotlin.math.abs(d) > 60) d / 1000.0 else d // veio em W
    }

    /** Procura no JSON (de qualquer profundidade) as potências solar, da rede e do carro. */
    fun parsePowers(body: String): PowerNow {
        var sun: Double? = null
        var grid: Double? = null
        var car: Double? = null
        V2c.walk(V2c.parse(body)) { o ->
            for (k in o.keys()) {
                val lk = k.lowercase()
                when {
                    sun == null && (lk == "sun_power" || lk == "fvpower" || lk == "fv_power" || lk == "sunpower" || lk == "pvpower") -> sun = kw(o.opt(k))
                    grid == null && (lk == "house_power" || lk == "housepower" || lk == "grid_power" || lk == "gridpower") -> grid = kw(o.opt(k))
                    car == null && (lk == "power" || lk == "chargepower" || lk == "charge_power") -> car = kw(o.opt(k))
                }
            }
        }
        return PowerNow(sun, grid, car, System.currentTimeMillis())
    }

    /** Lê as pinças agora (V2C Cloud) e soma a energia desde a última leitura ao dia de hoje. */
    fun sample(): String {
        val d = Store.current
        val key = d.settings.apiKey.trim()
        val dev = d.settings.deviceId
        if (key.isBlank() || dev.isBlank()) return "Falta o token da V2C."
        val body = try {
            V2c.currentState(key, dev)
        } catch (e: Exception) {
            runCatching { V2c.reported(key, dev) }.getOrElse { return "Erro: ${e.message}" }
        }
        val p = parsePowers(body)
        if (p.sun == null && p.grid == null) {
            Store.update { it.copy(settings = it.settings.copy(solarRaw = body.take(6000), solarMsg = "A V2C não devolveu valores das pinças.")) }
            return "A V2C não devolveu valores das pinças."
        }
        Store.update { a ->
            val now = p.at
            val last = a.settings.solarLast
            val gap = if (last in 1 until now) minOf(now - last, MAX_GAP) else DEFAULT_GAP
            val h = gap / 3_600_000.0
            val day = now.toDate().toString()
            val cur = a.energy[day] ?: EnergyDay(day)
            val sun = (p.sun ?: 0.0).coerceAtLeast(0.0)
            val grid = p.grid ?: 0.0
            val upd = cur.copy(
                prod = cur.prod + sun * h,
                imp = cur.imp + grid.coerceAtLeast(0.0) * h,
                exp = cur.exp + (-grid).coerceAtLeast(0.0) * h,
                car = cur.car + (p.car ?: 0.0).coerceAtLeast(0.0) * h,
                minutes = cur.minutes + (gap / 60_000L).toInt(),
            )
            a.copy(
                energy = a.energy + (day to upd),
                settings = a.settings.copy(
                    solarLast = now, solarRaw = body.take(6000),
                    solarNow = JSONObject().put("sun", p.sun ?: JSONObject.NULL).put("grid", p.grid ?: JSONObject.NULL)
                        .put("car", p.car ?: JSONObject.NULL).put("at", now).toString(),
                    solarMsg = "",
                ),
            )
        }
        return "OK"
    }

    fun now(s: Settings): PowerNow? = runCatching {
        val o = JSONObject(s.solarNow)
        fun g(k: String) = if (o.isNull(k)) null else o.optDouble(k)
        PowerNow(g("sun"), g("grid"), g("car"), o.optLong("at"))
    }.getOrNull()

    // ---------- E-Redes ----------

    /** Lê o ficheiro do Balcão Digital (Excel .xlsx ou CSV) e devolve kWh por dia: data → (consumo, injeção). */
    fun readEredes(ctx: Context, uri: Uri): Map<String, Pair<Double, Double>> {
        val name = (uri.lastPathSegment ?: "").lowercase()
        val type = ctx.contentResolver.getType(uri) ?: ""
        val rows = if (name.endsWith(".csv") || type.contains("csv") || type.startsWith("text")) readCsv(ctx, uri) else readXlsx(ctx, uri)
        return toDays(rows)
    }

    private fun readCsv(ctx: Context, uri: Uri): List<List<String>> {
        val text = ctx.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: return emptyList()
        val sep = if (text.count { it == ';' } > text.count { it == ',' } / 3) ';' else ','
        return text.lines().map { l -> l.split(sep).map { it.trim().trim('"') } }
    }

    private fun colIndex(ref: String): Int {
        var n = 0
        for (ch in ref) { if (ch.isLetter()) n = n * 26 + (ch.uppercaseChar() - 'A' + 1) else break }
        return n - 1
    }

    private fun readXlsx(ctx: Context, uri: Uri): List<List<String>> {
        var shared: ByteArray? = null
        var sheet: ByteArray? = null
        ctx.contentResolver.openInputStream(uri)?.use { ins ->
            ZipInputStream(ins).use { zip ->
                var e = zip.nextEntry
                while (e != null) {
                    when {
                        e.name == "xl/sharedStrings.xml" -> shared = zip.readBytes()
                        e.name == "xl/worksheets/sheet1.xml" -> sheet = zip.readBytes()
                        sheet == null && e.name.startsWith("xl/worksheets/sheet") && e.name.endsWith(".xml") -> sheet = zip.readBytes()
                    }
                    e = zip.nextEntry
                }
            }
        }
        val strings = ArrayList<String>()
        shared?.let { bytes ->
            val p = Xml.newPullParser()
            p.setInput(bytes.inputStream(), "UTF-8")
            val sb = StringBuilder()
            var inT = false
            var ev = p.eventType
            while (ev != XmlPullParser.END_DOCUMENT) {
                when (ev) {
                    XmlPullParser.START_TAG -> { if (p.name == "si") sb.setLength(0); if (p.name == "t") inT = true }
                    XmlPullParser.TEXT -> if (inT) sb.append(p.text)
                    XmlPullParser.END_TAG -> { if (p.name == "t") inT = false; if (p.name == "si") strings.add(sb.toString()) }
                }
                ev = p.next()
            }
        }
        val rows = ArrayList<List<String>>()
        val bytes = sheet ?: return rows
        val p = Xml.newPullParser()
        p.setInput(bytes.inputStream(), "UTF-8")
        var row = ArrayList<String>()
        var col = 0
        var cType = ""
        var value = StringBuilder()
        var inV = false
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            when (ev) {
                XmlPullParser.START_TAG -> when (p.name) {
                    "row" -> row = ArrayList()
                    "c" -> {
                        col = p.getAttributeValue(null, "r")?.let { colIndex(it) } ?: row.size
                        cType = p.getAttributeValue(null, "t") ?: ""
                        value = StringBuilder()
                    }
                    "v", "t" -> inV = true
                }
                XmlPullParser.TEXT -> if (inV) value.append(p.text)
                XmlPullParser.END_TAG -> when (p.name) {
                    "v", "t" -> inV = false
                    "c" -> {
                        val raw = value.toString()
                        val v = if (cType == "s") raw.toIntOrNull()?.let { strings.getOrNull(it) } ?: raw else raw
                        while (row.size < col) row.add("")
                        if (row.size == col) row.add(v) else row[col] = v
                    }
                    "row" -> rows.add(row)
                }
            }
            ev = p.next()
        }
        return rows
    }

    private fun norm(s: String) = s.lowercase().replace("ç", "c").replace("ã", "a").replace("á", "a").replace("é", "e").replace("í", "i")

    private fun parseDay(s: String): LocalDate? {
        val t = s.trim()
        t.replace(",", ".").toDoubleOrNull()?.let { n -> if (n > 30000 && n < 80000) return LocalDate.of(1899, 12, 30).plusDays(n.toLong()) }
        val datePart = t.split(" ", "T").first()
        for (pat in listOf("yyyy/MM/dd", "yyyy-MM-dd", "dd/MM/yyyy", "dd-MM-yyyy", "d/M/yyyy")) {
            runCatching { return LocalDate.parse(datePart, java.time.format.DateTimeFormatter.ofPattern(pat)) }
        }
        return null
    }

    /** Valores do diagrama de carga: potência média (kW) por 15 min → kWh = kW × 0,25. Se a coluna disser kWh, soma direto. */
    private fun toDays(rows: List<List<String>>): Map<String, Pair<Double, Double>> {
        val hi = rows.indexOfFirst { r -> r.any { norm(it).contains("data") } && r.any { norm(it).contains("consumo") || norm(it).contains("inje") } }
        if (hi < 0) return emptyMap()
        val h = rows[hi].map { norm(it) }
        val cDate = h.indexOfFirst { it.contains("data") }
        val cCons = h.indexOfFirst { it.contains("consumo") && it.contains("regist") }.takeIf { it >= 0 } ?: h.indexOfFirst { it.contains("consumo") }
        val cInj = h.indexOfFirst { it.contains("inje") && it.contains("regist") }.takeIf { it >= 0 } ?: h.indexOfFirst { it.contains("inje") }
        val consKwh = cCons >= 0 && h[cCons].contains("kwh")
        val injKwh = cInj >= 0 && h[cInj].contains("kwh")
        val out = HashMap<String, Pair<Double, Double>>()
        for (r in rows.drop(hi + 1)) {
            val day = r.getOrNull(cDate)?.let { parseDay(it) } ?: continue
            fun v(c: Int) = if (c < 0) 0.0 else r.getOrNull(c)?.trim()?.replace(",", ".")?.toDoubleOrNull() ?: 0.0
            val cons = v(cCons) * (if (consKwh) 1.0 else 0.25)
            val inj = v(cInj) * (if (injKwh) 1.0 else 0.25)
            val k = day.toString()
            val prev = out[k] ?: (0.0 to 0.0)
            out[k] = (prev.first + cons) to (prev.second + inj)
        }
        return out
    }

    /** Junta os valores da E-Redes aos dias (sobrepõem-se à estimativa das pinças). */
    fun applyEredes(days: Map<String, Pair<Double, Double>>) {
        Store.update { a ->
            val m = a.energy.toMutableMap()
            for ((k, v) in days) m[k] = (m[k] ?: EnergyDay(k)).copy(eImp = v.first, eExp = v.second)
            a.copy(energy = m)
        }
    }
}
