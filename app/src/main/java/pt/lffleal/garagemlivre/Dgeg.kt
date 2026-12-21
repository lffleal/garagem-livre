package pt.lffleal.garagemlivre

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate

/**
 * Preço médio do gasóleo a partir do site oficial da DGEG (precoscombustiveis.dgeg.gov.pt),
 * com os preços que cada posto comunica:
 * - hoje: média dos postos do distrito do Porto e média só dos postos BP;
 * - histórico: média nacional de cada dia (a mesma que a DGEG publica em "Preço médio diário").
 * Se falhar, a app continua com o último valor obtido ou com o valor manual.
 */
object Dgeg {
    private const val BASE = "https://precoscombustiveis.dgeg.gov.pt/api/PrecoComb"
    private const val DISTRITO_PORTO = 13

    // Identificadores usados no site da DGEG (confirmados pela lista de tipos quando disponível).
    private const val FALLBACK_SIMPLES = 2101
    private const val FALLBACK_ESPECIAL = 2105

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 20000
            c.readTimeout = 30000
            c.setRequestProperty("Accept", "application/json")
            c.setRequestProperty("User-Agent", "GaragemLivre/1.0 (Android)")
            val code = c.responseCode
            val body = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) throw IllegalStateException("DGEG HTTP $code")
            return body
        } finally {
            c.disconnect()
        }
    }

    private fun norm(s: String) = s.lowercase()
        .replace("ó", "o").replace("é", "e").replace("á", "a").replace("ã", "a")

    /** Procura na lista de combustíveis da DGEG os ids de "gasóleo simples" e "gasóleo especial". */
    private fun fuelIds(): Pair<Int, Int> {
        return runCatching {
            var simples: Int? = null
            var especial: Int? = null
            V2c.walk(V2c.parse(get("$BASE/GetTiposCombustiveis"))) { o ->
                val name = norm(o.optString("Descritivo", o.optString("descritivo", o.optString("Nome", ""))))
                val id = o.optInt("Id", o.optInt("id", 0))
                if (id > 0 && name.contains("gasoleo") && !name.contains("colorido") && !name.contains("aquecimento")) {
                    if (name.contains("simples") && simples == null) simples = id
                    if ((name.contains("especial") || name.contains("aditivado")) && especial == null) especial = id
                }
            }
            (simples ?: FALLBACK_SIMPLES) to (especial ?: FALLBACK_ESPECIAL)
        }.getOrDefault(FALLBACK_SIMPLES to FALLBACK_ESPECIAL)
    }

    /** "1,767 €" → 1.767 */
    internal fun euros(s: String): Double? =
        s.replace("€", "").replace("/l", "").replace("\u00a0", "").replace(" ", "").trim().replace(",", ".").toDoubleOrNull()

    private fun priceOf(o: JSONObject): Double? {
        for (k in o.keys()) if (k.equals("Preco", true)) return euros(o.optString(k))
        return null
    }

    /** Médias nacionais de cada dia entre [from] e [to] ("AAAA-MM-DD" → €/L), em blocos de 6 meses. */
    private fun dailyAverages(fuelId: Int, from: LocalDate, to: LocalDate): Map<String, Double> {
        val out = HashMap<String, Double>()
        var a = from
        while (!a.isAfter(to)) {
            val b = minOf(a.plusDays(179), to)
            val url = "$BASE/PMD?idsTiposComb=$fuelId&dataIni=$a&dataFim=$b&qtdPorPagina=400&pagina=1&orderDesc=0"
            out.putAll(parseDaily(get(url)))
            a = b.plusDays(1)
        }
        return out
    }

    internal fun parseDaily(body: String): Map<String, Double> {
        val out = HashMap<String, Double>()
        V2c.walk(V2c.parse(body)) { o ->
            val day = o.optString("Data").take(10)
            val p = euros(o.optString("PrecoMedio"))?.takeIf { it in 0.8..4.0 } ?: return@walk
            if (runCatching { LocalDate.parse(day) }.isSuccess) out[day] = p
        }
        return out
    }

    /**
     * Desde quando é preciso o histórico: o início do ciclo dos dados mais antigos (carros elétricos,
     * carregamentos, leituras de km), nunca antes de julho de 2026. Se já houver histórico, só os últimos
     * dias (a DGEG ainda pode acertar os valores mais recentes).
     */
    internal fun historyFrom(d: AppData, today: LocalDate): LocalDate {
        d.fuelNatSimples.keys.maxOrNull()?.let { last ->
            if (d.fuelNatEspecial.isNotEmpty()) return minOf(LocalDate.parse(last).minusDays(7), today)
        }
        val firsts = d.cars.filter { it.type == CarType.ELETRICO && it.since > 0 }.map { it.since } +
            d.sessions.map { it.start } + d.km.map { it.date }
        val first = firsts.filter { it > 0 }.minOrNull()?.toDate() ?: today
        val start = Cycles.of(first, d.settings.cycleStartDay).start
        return maxOf(minOf(start, today), HISTORY_START)
    }

    private val HISTORY_START: LocalDate = LocalDate.of(2026, 7, 1)

    private fun brandOf(o: JSONObject): String {
        for (k in o.keys()) if (k.equals("Marca", true)) return o.optString(k)
        return ""
    }

    private fun trimmedAvg(prices: List<Double>, min: Int): Double? {
        if (prices.size < min) return null
        val sorted = prices.sorted()
        val cut = sorted.size / 20 // tira 5% de cada ponta (postos com preços desatualizados)
        return sorted.subList(cut, sorted.size - cut).average()
    }

    /** Média de todos os postos do distrito e média só dos postos BP. */
    private fun average(fuelId: Int): Pair<Double?, Double?> {
        val url = "$BASE/PesquisarPostos?idsTiposComb=$fuelId&idMarca=&idTipoPosto=&idDistrito=$DISTRITO_PORTO" +
            "&idsMunicipios=&qtdPorPagina=2000&pagina=1"
        val all = ArrayList<Double>()
        val bp = ArrayList<Double>()
        V2c.walk(V2c.parse(get(url))) { o ->
            val p = priceOf(o)?.takeIf { it in 0.8..4.0 } ?: return@walk
            all.add(p)
            if (brandOf(o).trim().equals("BP", true)) bp.add(p)
        }
        return trimmedAvg(all, 3) to trimmedAvg(bp, 2)
    }

    /** Atualiza os preços guardados. Devolve a mensagem de estado. */
    fun refresh(): String {
        val msg = try {
            val (idS, idE) = fuelIds()
            val (s, sBp) = average(idS)
            val (e, eBp) = average(idE)
            if (s == null && e == null) throw IllegalStateException("resposta sem preços")
            val today = LocalDate.now(ZONE).toString()
            fun log(m: Map<String, Double>, v: Double?) = if (v != null) m + (today to v) else m
            Store.update {
                it.copy(
                    settings = it.settings.copy(
                        dieselSimples = s ?: it.settings.dieselSimples,
                        dieselEspecial = e ?: it.settings.dieselEspecial,
                        dieselSimplesBp = sBp ?: it.settings.dieselSimplesBp,
                        dieselEspecialBp = eBp ?: it.settings.dieselEspecialBp,
                        dieselDate = System.currentTimeMillis(),
                    ),
                    // Guarda o preço do dia: a app vai criando o seu próprio histórico (também da BP).
                    fuelLogSimples = log(it.fuelLogSimples, s),
                    fuelLogEspecial = log(it.fuelLogEspecial, e),
                    fuelLogSimplesBp = log(it.fuelLogSimplesBp, sBp),
                    fuelLogEspecialBp = log(it.fuelLogEspecialBp, eBp),
                )
            }
            val hist = history(idS, idE)
            (if (sBp == null && eBp == null) "Atualizado (distrito do Porto); sem preços BP nesta resposta." else "Atualizado (distrito do Porto, com BP).") +
                (hist?.let { " $it" } ?: "")
        } catch (ex: Exception) {
            "Não consegui obter da DGEG (${ex.message}). Uso o último valor ou o manual."
        }
        Store.update { it.copy(settings = it.settings.copy(dieselMsg = msg)) }
        return msg
    }

    /** Vai buscar as médias nacionais de cada dia que faltam. Devolve uma nota para a mensagem de estado. */
    private fun history(idS: Int, idE: Int): String? = try {
        val today = LocalDate.now(ZONE)
        val from = historyFrom(Store.current, today)
        val s = dailyAverages(idS, from, today)
        val e = dailyAverages(idE, from, today)
        Store.update { it.copy(fuelNatSimples = it.fuelNatSimples + s, fuelNatEspecial = it.fuelNatEspecial + e) }
        val last = Store.current.fuelNatSimples.keys.maxOrNull()
        last?.let { "Médias diárias da DGEG até ${java.time.format.DateTimeFormatter.ofPattern("dd/MM").format(LocalDate.parse(it))}." }
    } catch (ex: Exception) {
        "Sem o histórico diário da DGEG (${ex.message})."
    }
}
