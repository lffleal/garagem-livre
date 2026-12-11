package pt.lffleal.garagemlivre

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Preço médio do gasóleo a partir do site oficial da DGEG (precoscombustiveis.dgeg.gov.pt),
 * com os preços que cada posto comunica. Média dos postos do distrito do Porto.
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

    private fun priceOf(o: JSONObject): Double? {
        for (k in o.keys()) {
            if (k.equals("Preco", true)) {
                val cleaned = o.optString(k).replace("€", "").replace("/l", "").trim().replace(" ", "").replace(",", ".")
                return cleaned.toDoubleOrNull()
            }
        }
        return null
    }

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
            val today = java.time.LocalDate.now(ZONE).toString()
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
            if (sBp == null && eBp == null) "Atualizado (distrito do Porto); sem preços BP nesta resposta." else "Atualizado (distrito do Porto, com BP)."
        } catch (ex: Exception) {
            "Não consegui obter da DGEG (${ex.message}). Uso o último valor ou o manual."
        }
        Store.update { it.copy(settings = it.settings.copy(dieselMsg = msg)) }
        return msg
    }
}
