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
    fun toSession(o: JSONObject, deviceId: String, carId: String): Session? {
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
            val multi = cur.cars.count { it.active && it.type == CarType.ELETRICO } > 1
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
        if (cars.size < 2) return
        val recent = System.currentTimeMillis() - 3 * 86_400_000L
        news.filter { !it.assigned && it.start >= recent }.sortedBy { it.start }.takeLast(3).forEach { Notif.askCar(ctx, it, cars) }
    }

    /**
     * Vai buscar os carregamentos desde [from] (ex.: dia da compra), mês a mês.
     * Primeiro descobre que formato de data a V2C aceita: um formato só serve se devolver
     * carregamentos que caem dentro do intervalo pedido.
     */
    fun importHistory(from: java.time.LocalDate): String {
        val d = Store.current
        val key = d.settings.apiKey.trim()
        if (key.isEmpty()) return "Falta o token da V2C."
        val car = d.cars.firstOrNull { it.active && it.type == CarType.ELETRICO } ?: return "Não há carro elétrico ativo."
        val device = d.settings.deviceId.ifBlank { runCatching { V2c.deviceIds(key).firstOrNull() }.getOrNull() ?: "" }
        val today = java.time.LocalDate.now(ZONE)
        val msg = try {
            // Talvez o pedido sem filtros já traga tudo.
            val all = V2c.statsGlobal(key)
            val plain = V2c.sessionsIn(all, device, car.id)
            var added = merge(plain, all).size
            val covered = plain.minOfOrNull { it.start }?.let { it <= from.plusDays(3).toMillis() } == true

            var fmtOk = d.settings.historyFmt
            var calls = 1
            if (!covered) {
                var m = from
                while (!m.isAfter(today) && calls < 60) {
                    val end = minOf(m.plusMonths(1).minusDays(1), today)
                    val fromMs = m.toMillis(); val toMs = end.plusDays(1).toMillis()
                    val formats = if (fmtOk.isNotBlank()) listOf(fmtOk) else V2c.DATE_FORMATS
                    for (f in formats) {
                        calls++
                        val body = runCatching { V2c.statsGlobalRange(key, m, end, f) }.getOrNull() ?: continue
                        val got = V2c.sessionsIn(body, device, car.id)
                        val inside = got.filter { it.start in (fromMs - 86_400_000L)..(toMs + 86_400_000L) }
                        // Formato certo: tudo o que veio está dentro do mês pedido.
                        if (got.isNotEmpty() && inside.size == got.size) {
                            fmtOk = f
                            added += merge(got, body).size
                            break
                        }
                        if (fmtOk.isNotBlank()) { added += merge(inside, body).size; break }
                    }
                    m = end.plusDays(1)
                }
            }
            Store.update { it.copy(settings = it.settings.copy(historyFmt = fmtOk, historyFrom = from.toMillis())) }
            val oldest = Store.current.sessions.filter { it.source == "CASA" }.minOfOrNull { it.start }
            "$added carregamento(s) importado(s). O mais antigo é de ${oldest?.let { fmtDate(it) } ?: "—"}."
        } catch (e: Exception) {
            "Erro: ${e.message ?: e.javaClass.simpleName}"
        }
        Store.update { it.copy(settings = it.settings.copy(historyMsg = msg)) }
        return msg
    }

    /** Vai à V2C, junta sessões novas e atualiza as existentes. Devolve a mensagem de estado. */
    fun run(ctx: Context? = null): String {
        val d = Store.current
        val key = d.settings.apiKey.trim()
        if (key.isEmpty()) return "Falta o token da V2C (Definições)."
        val car = d.cars.firstOrNull { it.active && it.type == CarType.ELETRICO }
            ?: return "Não há nenhum carro elétrico ativo."
        val msg = try {
            var device = d.settings.deviceId
            if (device.isBlank()) {
                device = V2c.deviceIds(key).firstOrNull() ?: throw V2c.ApiException("Não encontrei nenhum carregador nesta conta V2C.")
                Store.update { it.copy(settings = it.settings.copy(deviceId = device)) }
            }
            var raw = V2c.statsGlobal(key)
            var found = V2c.sessionsIn(raw, device, car.id)
            if (found.isEmpty()) {
                raw = V2c.statsDevice(key, device)
                found = V2c.sessionsIn(raw, device, car.id)
            }
            val news = merge(found, raw)
            askCar(ctx, news)
            val added = news.size
            when {
                found.isEmpty() -> "Ligação OK, mas não reconheci carregamentos na resposta. Envia-me os Dados em bruto."
                added == 0 -> "Sem carregamentos novos (${found.size} lidos)."
                else -> "$added carregamento(s) novo(s)."
            }
        } catch (e: Exception) {
            "Erro: ${e.message ?: e.javaClass.simpleName}"
        }
        Store.update { it.copy(settings = it.settings.copy(lastSync = System.currentTimeMillis(), lastSyncMsg = msg)) }
        // Na primeira ligação que corre bem, vai buscar sozinha todo o histórico desde a compra do carro.
        if (!msg.startsWith("Erro") && Store.current.settings.historyFrom == 0L) {
            val hist = importHistory(historyStart())
            return "$msg Histórico: $hist"
        }
        return msg
    }

    /** O histórico automático começa no dia em que chegou o primeiro carro elétrico (ou há 6 meses). */
    fun historyStart(): java.time.LocalDate {
        val since = Store.current.cars.filter { it.type == CarType.ELETRICO && it.since > 0 }.minOfOrNull { it.since }
        return since?.toDate() ?: java.time.LocalDate.now(ZONE).minusMonths(6)
    }
}
