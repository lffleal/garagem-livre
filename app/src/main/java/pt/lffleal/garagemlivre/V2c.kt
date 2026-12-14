package pt.lffleal.garagemlivre

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import android.content.Context
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

/**
 * Cliente da API oficial V2C Cloud (https://api.v2charge.com).
 * Limite: 1000 pedidos por dia; a app faz uma sincronização por hora (2–3 pedidos).
 *
 * A documentação não mostra os campos das estatísticas, por isso a leitura das sessões
 * procura os nomes prováveis e guarda sempre a resposta em bruto (Definições → Dados em bruto).
 */
object V2c {
    private const val BASE = "https://v2c.cloud/kong/v2c_service"

    class ApiException(msg: String) : Exception(msg)

    fun call(method: String, path: String, apiKey: String): String {
        val c = URL(BASE + path).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 20000
            c.readTimeout = 30000
            c.setRequestProperty("apikey", apiKey)
            c.setRequestProperty("Accept", "application/json")
            if (method == "POST") {
                c.doOutput = true
                c.outputStream.use { }
            }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code == 401 || code == 403) throw ApiException("Token recusado pela V2C (HTTP $code). Confirma o token em Definições.")
            if (code == 429) throw ApiException("Limite diário de pedidos da V2C atingido. Volta a tentar amanhã.")
            if (code !in 200..299) throw ApiException("V2C respondeu HTTP $code: ${body.take(200)}")
            return body
        } finally {
            c.disconnect()
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    fun deviceIds(apiKey: String): List<String> {
        val body = call("GET", "/pairings/me", apiKey)
        val out = LinkedHashSet<String>()
        walk(parse(body)) { o ->
            for (k in o.keys()) {
                val lk = k.lowercase()
                if (lk == "deviceid" || lk == "device_id" || lk == "iddevice") {
                    o.optString(k).takeIf { it.isNotBlank() && it != "null" }?.let { out.add(it) }
                }
            }
        }
        return out.toList()
    }

    fun statsGlobal(apiKey: String): String = call("GET", "/stadistic/global/me", apiKey)

    /** Formatos de data a experimentar nos filtros do histórico (a documentação não diz qual é). */
    val DATE_FORMATS = listOf("yyyy-MM-dd", "yyyy-MM-dd'T'HH:mm:ss", "dd/MM/yyyy", "epoch")

    fun fmtParam(d: java.time.LocalDate, fmt: String, endOfDay: Boolean): String =
        if (fmt == "epoch") {
            val t = if (endOfDay) d.plusDays(1).toMillis() - 1 else d.toMillis()
            t.toString()
        } else {
            val dt = if (endOfDay) d.atTime(23, 59, 59) else d.atStartOfDay()
            DateTimeFormatter.ofPattern(fmt).format(dt)
        }

    fun statsGlobalRange(apiKey: String, from: java.time.LocalDate, to: java.time.LocalDate, fmt: String): String =
        call("GET", "/stadistic/global/me?endChargeDateStart=${enc(fmtParam(from, fmt, false))}" +
            "&endChargeDateEnd=${enc(fmtParam(to, fmt, true))}", apiKey)
    fun statsDevice(apiKey: String, deviceId: String): String = call("GET", "/stadistic/device?deviceId=${enc(deviceId)}", apiKey)

    /** Carregamentos do carregador entre duas datas (AAAA-MM-DD). A V2C devolve no máximo 5 por pedido. */
    fun statsDeviceRange(apiKey: String, deviceId: String, from: java.time.LocalDate, to: java.time.LocalDate): String =
        call("GET", "/stadistic/device?deviceId=${enc(deviceId)}&chargeDateStart=$from&chargeDateEnd=$to", apiKey)

    /** Número de registos na resposta (contam também as ligações sem energia, que ocupam lugar nos 5). */
    fun itemCount(body: String): Int = when (val n = parse(body)) {
        is JSONArray -> n.length()
        is JSONObject -> n.optJSONArray("data")?.length() ?: 1
        else -> 0
    }
    fun reported(apiKey: String, deviceId: String): String = call("GET", "/device/reported?deviceId=${enc(deviceId)}", apiKey)

    // ---------- leitura tolerante do JSON ----------

    fun parse(body: String): Any? = runCatching { JSONTokener(body).nextValue() }.getOrNull()

    fun walk(node: Any?, fn: (JSONObject) -> Unit) {
        when (node) {
            is JSONObject -> {
                fn(node)
                for (k in node.keys()) walk(node.opt(k), fn)
            }
            is JSONArray -> for (i in 0 until node.length()) walk(node.opt(i), fn)
        }
    }

    private fun num(v: Any?): Double? = when (v) {
        is Number -> v.toDouble()
        is String -> v.trim().replace(",", ".").toDoubleOrNull()
        else -> null
    }

    private fun keyMatch(o: JSONObject, exact: List<String>, contains: List<String>, exclude: List<String> = emptyList()): String? {
        val keys = o.keys().asSequence().toList()
        keys.firstOrNull { k -> exact.any { it == k.lowercase() } }?.let { return it }
        return keys.firstOrNull { k ->
            val lk = k.lowercase()
            contains.any { lk.contains(it) } && exclude.none { lk.contains(it) }
        }
    }

    fun parseTime(v: Any?): Long? {
        when (v) {
            null, JSONObject.NULL -> return null
            is Number -> {
                val n = v.toLong()
                if (n <= 0) return null
                return if (n > 100_000_000_000L) n else n * 1000
            }
            is String -> {
                val t = v.trim()
                if (t.isEmpty()) return null
                t.toLongOrNull()?.let { return parseTime(it) }
                runCatching { return Instant.parse(t).toEpochMilli() }
                runCatching { return OffsetDateTime.parse(t).toInstant().toEpochMilli() }
                runCatching { return LocalDateTime.parse(t).atZone(ZONE).toInstant().toEpochMilli() }
                for (p in listOf("yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm", "dd/MM/yyyy HH:mm:ss", "dd/MM/yyyy HH:mm", "dd-MM-yyyy HH:mm:ss")) {
                    runCatching { return LocalDateTime.parse(t, DateTimeFormatter.ofPattern(p)).atZone(ZONE).toInstant().toEpochMilli() }
                }
                return null
            }
            else -> return null
        }
    }

    private val SOLAR = listOf("fv", "solar", "sun", "photovolt", "pv")

    /** Transforma um objeto JSON numa sessão, se tiver energia e uma data. */
    /**
     * Formato real das estatísticas V2C (confirmado em dez/2026):
     * {"id":41931608,"deviceId":"MFC8DB","startChargeDate":"2026-12-11T21:37:51","endChargeDate":"…",
     *  "energy":17.898,"cost":3.12573,"costFv":3.12573,"coCost":5.54652,…}
     * cost = custo sem sol; costFv = custo depois do sol (o que se pagou). A diferença é a poupança solar,
     * e daí sai a energia que veio do sol: energy × (1 − costFv / cost).
     */
    private fun v2cSession(o: JSONObject, deviceId: String, carId: String): Session? {
        if (!o.has("energy") || !o.has("startChargeDate")) return null
        val kwh = num(o.opt("energy")) ?: return null
        if (kwh < 0.05) return null
        val start = parseTime(o.opt("startChargeDate")) ?: return null
        val end = parseTime(o.opt("endChargeDate")) ?: start
        val cost = num(o.opt("cost"))
        val costFv = num(o.opt("costFv"))
        val solar = if (cost != null && costFv != null && cost > 0.0001) (kwh * (1 - costFv / cost)).coerceIn(0.0, kwh) else null
        val id = o.opt("id")?.toString()?.takeIf { it.isNotBlank() && it != "null" } ?: "$deviceId-$start"
        return Session(
            id = "v2c-$id", carId = carId, start = start, end = maxOf(end, start), kwh = kwh,
            kwhSolar = solar, v2cCost = costFv ?: cost, source = "CASA", raw = o.toString(2),
        )
    }

    fun toSession(o: JSONObject, deviceId: String, carId: String): Session? {
        if (o.has("startChargeDate")) return v2cSession(o, deviceId, carId)
        val energyKey = keyMatch(
            o,
            exact = listOf("energy", "energia", "kwh", "chargeenergy", "totalenergy", "energycharged", "chargedenergy"),
            contains = listOf("energy", "energia", "kwh"),
            exclude = SOLAR + listOf("byhour", "price", "cost", "grid", "house", "max", "min", "limit", "until"),
        ) ?: return null
        var kwh = num(o.opt(energyKey)) ?: return null
        if (kwh > 300) kwh /= 1000.0 // veio em Wh
        if (kwh < 0.05) return null

        val startKey = keyMatch(o, listOf("startcharge", "datestart", "startdate", "start", "init", "inicio", "chargedatestart"),
            listOf("start", "inicio", "begin", "init"), listOf("energy", "kwh"))
        val endKey = keyMatch(o, listOf("endcharge", "dateend", "enddate", "end", "fin", "chargedateend", "endchargedate"),
            listOf("end", "fin", "stop"), listOf("energy", "kwh", "send"))
        val anyDateKey = keyMatch(o, listOf("datetime", "date", "timestamp", "createdat", "created_at", "fecha"),
            listOf("date", "time", "fecha"), listOf("update", "seconds", "minutes"))
        val start = startKey?.let { parseTime(o.opt(it)) } ?: anyDateKey?.let { parseTime(o.opt(it)) } ?: return null
        val end = endKey?.let { parseTime(o.opt(it)) } ?: start

        val solarKey = o.keys().asSequence().firstOrNull { k ->
            val lk = k.lowercase()
            SOLAR.any { lk.contains(it) } && (lk.contains("energy") || lk.contains("kwh") || lk.contains("energia"))
        }
        var solar = solarKey?.let { num(o.opt(it)) }
        if (solar != null && solar > 300) solar /= 1000.0

        val costKey = keyMatch(o, listOf("cost", "coste", "importe", "amount", "totalcost", "chargecost", "price_total"),
            listOf("cost", "coste", "importe", "amount"), listOf("kwh", "unit"))
        val cost = costKey?.let { num(o.opt(it)) }

        val idKey = keyMatch(o, listOf("idcharge", "chargeid", "id", "_id", "sessionid"), emptyList())
        val id = idKey?.let { o.optString(it).takeIf { s -> s.isNotBlank() && s != "null" } } ?: "$deviceId-$start"

        return Session(
            id = "v2c-$id", carId = carId, start = start, end = maxOf(end, start), kwh = kwh,
            kwhSolar = solar?.coerceIn(0.0, kwh), v2cCost = cost, source = "CASA", raw = o.toString(2),
        )
    }

    /** Horas de início de todos os registos, mesmo os sem energia (ocupam lugar nos 5). */
    fun rawStarts(body: String): List<Long> {
        val out = ArrayList<Long>()
        walk(parse(body)) { o -> if (o.has("startChargeDate")) parseTime(o.opt("startChargeDate"))?.let { out.add(it) } }
        return out
    }

    fun sessionsIn(body: String, deviceId: String, carId: String): List<Session> {
        val out = LinkedHashMap<String, Session>()
        walk(parse(body)) { o -> toSession(o, deviceId, carId)?.let { out[it.id] = it } }
        // Se um objeto e um filho deram a mesma sessão (mesma hora), fica o primeiro.
        return out.values.distinctBy { it.start / 60000 }
    }
}

object Sync {
    /** Junta as sessões lidas às guardadas. Devolve as que são novas. */
    private fun merge(found: List<Session>, raw: String): List<Session> {
        val news = ArrayList<Session>()
        Store.update { cur ->
            val multi = cur.cars.count { it.active && it.type == CarType.ELETRICO } > 1 || cur.settings.askCarAlways
            val byId = cur.sessions.associateBy { it.id }.toMutableMap()
            for (s in found) {
                val old = byId[s.id]
                if (old == null) {
                    val n = s.copy(assigned = !multi)
                    byId[s.id] = n
                    news.add(n)
                } else {
                    byId[s.id] = s.copy(carId = old.carId, note = old.note, assigned = old.assigned)
                }
            }
            cur.copy(sessions = byId.values.sortedByDescending { it.start }, settings = cur.settings.copy(lastRaw = raw.take(20000)))
        }
        return news
    }

    /** Pergunta "que carro?" para os carregamentos novos dos últimos dias (não para o histórico antigo). */
    private fun askCar(ctx: Context?, news: List<Session>) {
        if (ctx == null) return
        val cars = Store.current.cars.filter { it.active && it.type == CarType.ELETRICO }
        if (cars.isEmpty() || (cars.size < 2 && !Store.current.settings.askCarAlways)) return
        val recent = System.currentTimeMillis() - 3 * 86_400_000L
        news.filter { !it.assigned && it.start >= recent }.sortedBy { it.start }.takeLast(3).forEach { Notif.askCar(ctx, it, cars) }
    }

    /** Marca da forma de importar: se mudar, a app volta a ir buscar o histórico todo uma vez. */
    private const val HISTORY_V = "device-dias-2"
    private const val PAGE = 5          // a V2C devolve no máximo 5 carregamentos por pedido
    private const val MAX_CALLS = 700   // limite diário da V2C: 1000 pedidos

    /** Contadores da última importação (para a mensagem do histórico). */
    private var cappedDays = 0
    private var recovered = 0

    private fun dayOf(ms: Long): java.time.LocalDate = java.time.Instant.ofEpochMilli(ms).atZone(ZONE).toLocalDate()

    private fun query(key: String, device: String, start: String, end: String, calls: IntArray): String? {
        if (calls[0] >= MAX_CALLS) return null
        calls[0]++
        return try {
            V2c.call("GET", "/stadistic/device?deviceId=${java.net.URLEncoder.encode(device, "UTF-8")}" +
                "&chargeDateStart=${java.net.URLEncoder.encode(start, "UTF-8")}&chargeDateEnd=${java.net.URLEncoder.encode(end, "UTF-8")}", key)
        } catch (e: V2c.ApiException) {
            if (e.message?.contains("HTTP 4") == true && e.message?.contains("401") != true && e.message?.contains("403") != true &&
                e.message?.contains("429") != true) null else throw e
        }
    }

    /**
     * Junta todos os carregamentos entre [from] e [to].
     * A V2C só devolve os 5 registos MAIS RECENTES de cada pedido (contam também as ligações sem energia),
     * e não se sabe se o dia final entra. Por isso: pede [from, to+1] e fica só com os dias pedidos;
     * se vier cheio, parte ao meio; se um só dia vier cheio (dias de sol com muitos arranques), recua no
     * tempo pedindo "até à hora do mais antigo recebido".
     */
    private fun fetchRange(
        key: String, device: String, carId: String,
        from: java.time.LocalDate, to: java.time.LocalDate,
        out: MutableList<Session>, calls: IntArray, raw: StringBuilder,
    ) {
        if (calls[0] >= MAX_CALLS || from.isAfter(to)) return
        val body = query(key, device, from.toString(), to.plusDays(1).toString(), calls) ?: return
        val got = V2c.sessionsIn(body, device, carId).filter { val d = dayOf(it.start); !d.isBefore(from) && !d.isAfter(to) }
        if (raw.isEmpty() || got.isNotEmpty()) { raw.setLength(0); raw.append(body) }
        if (V2c.itemCount(body) < PAGE) { out.addAll(got); return }
        if (from.isBefore(to)) {
            val days = java.time.temporal.ChronoUnit.DAYS.between(from, to)
            val mid = from.plusDays(days / 2)
            fetchRange(key, device, carId, from, mid, out, calls, raw)
            fetchRange(key, device, carId, mid.plusDays(1), to, out, calls, raw)
        } else {
            out.addAll(got)
            fetchDay(key, device, carId, from, out, calls)
        }
    }

    /** Um dia com 5 ou mais registos: vai recuando pela hora do registo mais antigo já recebido. */
    private fun fetchDay(key: String, device: String, carId: String, d: java.time.LocalDate, out: MutableList<Session>, calls: IntArray) {
        cappedDays++
        val seen = HashSet(out.map { it.id })
        val starts = ArrayList<Long>()
        fun take(body: String) {
            V2c.rawStarts(body).filter { dayOf(it) == d }.let { starts.addAll(it) }
            for (s in V2c.sessionsIn(body, device, carId)) if (dayOf(s.start) == d && seen.add(s.id)) { out.add(s); recovered++ }
        }
        // O próprio dia, caso o fim seja inclusivo.
        query(key, device, d.toString(), d.toString(), calls)?.let { take(it) }
        query(key, device, d.toString(), d.plusDays(1).toString(), calls)?.let { take(it) }
        val fmts = listOf("yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd HH:mm:ss")
        var fi = 0
        var cursor: Long? = null
        repeat(12) {
            val earliest = starts.minOrNull() ?: return
            if (cursor != null && earliest >= cursor!!) {
                // A V2C ignorou a hora: experimenta o outro formato uma vez.
                if (fi + 1 < fmts.size) fi++ else return
            }
            cursor = earliest
            val t = java.time.Instant.ofEpochMilli(earliest - 1000).atZone(ZONE).toLocalDateTime()
            val end = java.time.format.DateTimeFormatter.ofPattern(fmts[fi]).format(t)
            val body = query(key, device, d.toString(), end, calls) ?: run { if (fi + 1 < fmts.size) { fi++; return@repeat } else return }
            val before = starts.size
            take(body)
            if (V2c.itemCount(body) < PAGE && starts.size > before) return
        }
    }

    private fun device(key: String): String {
        val d = Store.current.settings.deviceId
        if (d.isNotBlank()) return d
        val found = V2c.deviceIds(key).firstOrNull() ?: throw V2c.ApiException("Não encontrei nenhum carregador nesta conta V2C.")
        Store.update { it.copy(settings = it.settings.copy(deviceId = found)) }
        return found
    }

    /** Vai buscar os carregamentos de [from] até hoje, semana a semana. Devolve (novos, lidos, pedidos). */
    private fun pull(ctx: Context?, from: java.time.LocalDate, ask: Boolean): Triple<Int, Int, Int> {
        val d = Store.current
        val key = d.settings.apiKey.trim()
        val car = d.cars.firstOrNull { it.active && it.type == CarType.ELETRICO }
            ?: throw V2c.ApiException("Não há nenhum carro elétrico ativo.")
        val dev = device(key)
        val today = java.time.LocalDate.now(ZONE)
        val found = ArrayList<Session>()
        val calls = IntArray(1)
        val raw = StringBuilder()
        var w = from
        while (!w.isAfter(today) && calls[0] < MAX_CALLS) {
            val end = minOf(w.plusDays(6), today)
            fetchRange(key, dev, car.id, w, end, found, calls, raw)
            w = end.plusDays(1)
        }
        val unique = found.associateBy { it.id }.values.toList()
        val news = merge(unique, raw.toString())
        if (ask) askCar(ctx, news)
        return Triple(news.size, unique.size, calls[0])
    }

    /** Importa tudo desde [from] (dia em que chegou o carro). */
    fun importHistory(from: java.time.LocalDate, ctx: Context? = null): String {
        if (Store.current.settings.apiKey.isBlank()) return "Falta o token da V2C."
        val msg = try {
            cappedDays = 0; recovered = 0
            val (added, read, calls) = pull(ctx, from, ask = false)
            Store.update { it.copy(settings = it.settings.copy(historyFrom = from.toMillis(), historyFmt = HISTORY_V)) }
            val oldest = Store.current.sessions.filter { it.source == "CASA" }.minOfOrNull { it.start }
            val home = Store.current.sessions.filter { it.source == "CASA" && it.start >= from.toMillis() }.sumOf { it.kwh }
            "$added novo(s) de $read lidos em $calls pedidos ($cappedDays dias cheios, $recovered recuperados). " +
                "Total em casa desde ${fmtDate(from.toMillis())}: ${fmtNum(home, 2)} kWh (compara com a app V2C). " +
                "O mais antigo é de ${oldest?.let { fmtDate(it) } ?: "—"}."
        } catch (e: Exception) {
            "Erro: ${e.message ?: e.javaClass.simpleName}"
        }
        Store.update { it.copy(settings = it.settings.copy(historyMsg = msg)) }
        return msg
    }

    /** Sincronização normal: os últimos dias (desde o último carregamento conhecido, com margem). */
    fun run(ctx: Context? = null): String {
        val s = Store.current.settings
        if (s.apiKey.isBlank()) return "Falta o token da V2C (Definições)."
        // Primeira vez: o histórico todo desde a chegada do carro.
        if (s.historyFrom == 0L || s.historyFmt != HISTORY_V) {
            val m = importHistory(historyStart(), ctx)
            Store.update { it.copy(settings = it.settings.copy(lastSync = System.currentTimeMillis(), lastSyncMsg = m)) }
            return m
        }
        val last = Store.current.sessions.filter { it.source == "CASA" }.maxOfOrNull { it.start }
        val from = (last?.toDate() ?: java.time.LocalDate.now(ZONE).minusDays(14)).minusDays(2)
        val msg = try {
            val (added, read, _) = pull(ctx, from, ask = true)
            when {
                added > 0 -> "$added carregamento(s) novo(s)."
                read > 0 -> "Sem carregamentos novos ($read lidos)."
                else -> "Ligação OK, sem carregamentos nos últimos dias."
            }
        } catch (e: Exception) {
            "Erro: ${e.message ?: e.javaClass.simpleName}"
        }
        Store.update { it.copy(settings = it.settings.copy(lastSync = System.currentTimeMillis(), lastSyncMsg = msg)) }
        return msg
    }

    /** O histórico automático começa no dia em que chegou o primeiro carro elétrico (ou há 6 meses). */
    fun historyStart(): java.time.LocalDate {
        val since = Store.current.cars.filter { it.type == CarType.ELETRICO && it.since > 0 }.minOfOrNull { it.since }
        return since?.toDate() ?: java.time.LocalDate.now(ZONE).minusMonths(6)
    }
}
