package pt.lffleal.garagemlivre

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.mutableStateOf
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.coroutines.resume
import kotlin.math.abs

/** Uma linha de texto lida do print, com a sua posição na imagem. */
data class OLine(val text: String, val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val h: Int get() = (bottom - top).coerceAtLeast(1)
    val cy: Double get() = (top + bottom) / 2.0
}

/** Um carregamento encontrado num print. */
data class Found(val start: Long, val end: Long, val kwh: Double, val eur: Double, val note: String)

/**
 * Lê listas de carregamentos de prints (My Atlante, Electroverse e semelhantes):
 * cada valor em € é emparelhado com o valor em kWh mais próximo, e a data vem da linha "15/08 23:16 - 23:40"
 * (Atlante) ou do cabeçalho "15 de agosto de 2026" com a hora "20:23 / 23.49kWh" (Electroverse).
 */
object Prints {
    private val EUR = Regex("""€\s*(\d{1,4}[.,]\d{2})(?!\s*/)|(\d{1,4}[.,]\d{2})\s*€(?!\s*/)""")
    private val KWH = Regex("""(\d{1,3}(?:[.,]\d{1,3})?)\s*kWh(?!\s*/)""", RegexOption.IGNORE_CASE)
    private val DT = Regex("""(\d{1,2})/(\d{1,2})(?:/(\d{2,4}))?\s+(\d{1,2}):(\d{2})(?:\s*[-–]\s*(\d{1,2}):(\d{2}))?""")
    private val TIME = Regex("""(\d{1,2}):(\d{2})""")
    private val DAYH = Regex("""(\d{1,2})\s+de\s+([A-Za-zçÇ]+)\s+de\s+(\d{4})""", RegexOption.IGNORE_CASE)
    private val MONH = Regex("""\b([A-Za-zçÇ]{4,9})\s+(\d{4})\b""")
    private val MONTHS = listOf("jan", "fev", "mar", "abr", "mai", "jun", "jul", "ago", "set", "out", "nov", "dez")
    private val MONTHS_EN = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private val OPS = listOf(
        "Atlante", "Electroverse", "Ionity", "Tesla", "Powerdot", "Mobi.e", "Miio", "Galp", "Prio", "EDP", "Iberdrola",
        "Repsol", "BP Pulse", "Shell Recharge", "Fastned", "Zunder", "Endesa", "Lidl", "Continente", "Via Verde",
        "Plugsurfing", "Chargemap", "Allego", "Wenea", "Kempower", "Electra",
    )

    private fun month(s: String): Int? {
        val k = s.lowercase().replace('ç', 'c').take(3)
        val i = MONTHS.indexOf(k).takeIf { it >= 0 } ?: MONTHS_EN.indexOf(k).takeIf { it >= 0 } ?: return null
        return i + 1
    }

    private fun num(s: String): Double? {
        var t = s.trim()
        if (t.contains(',') && t.contains('.')) t = t.replace(".", "")
        return t.replace(",", ".").toDoubleOrNull()
    }

    private fun letters(s: String) = s.filter { it.isLetterOrDigit() }.lowercase()

    private class Cand(
        val start: LocalDateTime, val end: LocalDateTime?, val kwh: Double, val eur: Double,
        val top: Int, val bottom: Int, val h: Int, val left: Int,
    )

    fun parse(raw: List<OLine>, today: LocalDate): List<Found> {
        val lines = raw.filter { it.text.isNotBlank() }.sortedBy { it.top }
        val kws = lines.flatMap { l -> KWH.findAll(l.text).mapNotNull { m -> num(m.groupValues[1])?.takeIf { it in 0.3..200.0 }?.let { l to it } } }
        val used = BooleanArray(kws.size)

        // Cabeçalho "Agosto 2026" (Atlante) dá o ano às datas "15/08".
        var monh: Pair<Int, Int>? = null
        for (l in lines) {
            if (DAYH.containsMatchIn(l.text)) continue
            val m = MONH.find(l.text) ?: continue
            val mo = month(m.groupValues[1]) ?: continue
            if (m.groupValues[1].length >= 4) monh = mo to m.groupValues[2].toInt()
        }

        val cands = mutableListOf<Cand>()
        for (l in lines) for (m in EUR.findAll(l.text)) {
            val eur = num(m.groupValues[1].ifEmpty { m.groupValues[2] }) ?: continue
            if (eur !in 0.1..500.0) continue
            var bi = -1
            var bd = Double.MAX_VALUE
            kws.forEachIndexed { i, (k, _) ->
                val dd = abs(k.cy - l.cy)
                if (!used[i] && dd <= 3 * l.h && dd < bd) { bd = dd; bi = i }
            }
            if (bi < 0) continue
            used[bi] = true
            val (kl, kwh) = kws[bi]

            // Data e hora.
            val dl = lines.filter { q -> DT.containsMatchIn(q.text) && q.top <= l.bottom + l.h / 2 && l.cy - q.cy <= 3 * l.h }
                .minByOrNull { abs(it.cy - l.cy) }
            var start: LocalDateTime? = null
            var end: LocalDateTime? = null
            if (dl != null) {
                val g = DT.find(dl.text)!!.groupValues
                var y = g[3].toIntOrNull() ?: monh?.second ?: today.year
                if (y < 100) y += 2000
                start = runCatching { LocalDateTime.of(y, g[2].toInt(), g[1].toInt(), g[4].toInt(), g[5].toInt()) }.getOrNull()
                if (start != null && g[3].isEmpty() && monh == null && start.toLocalDate().isAfter(today)) start = start.minusYears(1)
                if (start != null && g[6].isNotEmpty()) {
                    end = runCatching { start!!.withHour(g[6].toInt()).withMinute(g[7].toInt()) }.getOrNull()
                    if (end != null && end.isBefore(start)) end = end.plusDays(1)
                }
            } else {
                val hdr = lines.lastOrNull { q -> DAYH.containsMatchIn(q.text) && q.bottom <= l.top + l.h / 2 }
                if (hdr != null) {
                    val g = DAYH.find(hdr.text)!!.groupValues
                    val t = TIME.find(kl.text) ?: TIME.find(l.text)
                    val mo = month(g[2])
                    if (mo != null) start = runCatching {
                        LocalDateTime.of(g[3].toInt(), mo, g[1].toInt(), t?.groupValues?.get(1)?.toInt() ?: 12, t?.groupValues?.get(2)?.toInt() ?: 0)
                    }.getOrNull()
                }
            }
            if (start == null) continue
            val d = start.toLocalDate()
            if (d.isAfter(today.plusDays(1)) || d.isBefore(today.minusYears(2))) continue
            val parts = listOfNotNull(l, kl, dl)
            cands += Cand(start, end, kwh, eur, parts.minOf { it.top }, parts.maxOf { it.bottom }, kl.h, parts.minOf { it.left })
        }

        cands.sortBy { it.top }
        return cands.mapIndexed { n, c ->
            val a = maxOf(if (n > 0) cands[n - 1].bottom.toDouble() else -1e9, c.top - 2.0 * c.h)
            val b = minOf(if (n + 1 < cands.size) cands[n + 1].top - 2.0 * cands[n + 1].h else 1e9, c.bottom + 4.5 * c.h)
            val pieces = lines.filter { q ->
                q.cy in a..b && !DAYH.containsMatchIn(q.text) &&
                    !(MONH.find(q.text)?.let { month(it.groupValues[1]) != null } ?: false) &&
                    (q.left >= c.left - c.h || q.cy in c.top.toDouble()..c.bottom.toDouble())
            }.mapNotNull { q ->
                var t = q.text
                for (r in listOf(EUR, KWH, DT)) t = r.replace(t, " ")
                t = Regex("""\d{1,2}:\d{2}\s*/?""").replace(t, " ")
                t = Regex("""[<>|›]""").replace(t, " ")
                t = Regex("""\s+""").replace(t, " ").trim(' ', '-', '/', ',', '.')
                t.takeIf { s -> s.count { it.isLetter() } >= 3 }
            }
            var op: String? = null
            for (p in pieces) OPS.firstOrNull { letters(it) == letters(p) }?.let { op = it }
            if (op == null) op = pieces.firstOrNull { p -> OPS.any { p.contains(it, ignoreCase = true) && p.length <= it.length + 12 } }
            val place = pieces.filter { it != op && letters(it) != letters(op ?: "") }.joinToString(", ")
            val note = listOfNotNull(op, place.ifBlank { null }).joinToString(" · ").take(90)
            val ms = c.start.atZone(ZONE).toInstant().toEpochMilli()
            val me = c.end?.atZone(ZONE)?.toInstant()?.toEpochMilli() ?: ms
            Found(ms, me, c.kwh, c.eur, note)
        }
    }
}

/** Lê vários prints/PDFs de uma vez e regista sozinho todos os carregamentos encontrados. */
object Importer {
    data class Result(val added: List<Session>, val dupes: Int, val failed: Int, val files: Int)

    val running = mutableStateOf(false)
    val progress = mutableStateOf("")
    val result = mutableStateOf<Result?>(null)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private suspend fun ocr(ctx: Context, name: String): Pair<String, List<OLine>> = suspendCancellableCoroutine { cont ->
        val img = runCatching { InputImage.fromFilePath(ctx, Uri.fromFile(Receipt.file(ctx, name))) }.getOrNull()
        if (img == null) { cont.resume("" to emptyList()); return@suspendCancellableCoroutine }
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).process(img)
            .addOnSuccessListener { t ->
                val ls = t.textBlocks.flatMap { b -> b.lines }.mapNotNull { l ->
                    val r = l.boundingBox ?: return@mapNotNull null
                    OLine(l.text, r.left, r.top, r.right, r.bottom)
                }
                if (cont.isActive) cont.resume(t.text to ls)
            }
            .addOnFailureListener { if (cont.isActive) cont.resume("" to emptyList()) }
    }

    private fun carFor(d: AppData, ms: Long): String {
        val elec = d.cars.filter { it.active && it.type == CarType.ELETRICO }.ifEmpty { d.cars }
        return (elec.firstOrNull { it.since == 0L || it.since <= ms } ?: elec.firstOrNull())?.id ?: ""
    }

    fun start(context: Context, uris: List<Uri>) {
        if (uris.isEmpty() || running.value) return
        val ctx = context.applicationContext
        running.value = true
        scope.launch {
            val today = LocalDate.now(ZONE)
            val added = mutableListOf<Session>()
            var dupes = 0
            var failed = 0
            uris.forEachIndexed { i, uri ->
                progress.value = "A ler ${i + 1} de ${uris.size}…"
                val name = withContext(Dispatchers.IO) { Receipt.save(ctx, uri) }
                if (name == null) { failed++; return@forEachIndexed }
                val (text, lines) = ocr(ctx, name)
                var found = if (name.startsWith("fatura-")) emptyList() else Prints.parse(lines, today)
                if (found.isEmpty()) {
                    val r = Receipt.parse(text)
                    if (r.kwh != null && r.eur != null && r.date != null) {
                        val ms = r.date.toMillis() + 12 * 3600_000L
                        found = listOf(Found(ms, ms, r.kwh, r.eur, r.operator ?: ""))
                    }
                }
                if (found.isEmpty()) { failed++; Receipt.delete(ctx, name); return@forEachIndexed }
                val existing = Store.current.sessions.filter { it.source == "FORA" } + added
                var usedFile = false
                for (f in found) {
                    val dup = existing.any { abs(it.start - f.start) <= 2 * 60_000L && abs(it.kwh - f.kwh) < 0.05 } ||
                        added.any { abs(it.start - f.start) <= 2 * 60_000L && abs(it.kwh - f.kwh) < 0.05 }
                    if (dup) { dupes++; continue }
                    added += Session(
                        id = "fora-" + newId(), carId = carFor(Store.current, f.start), start = f.start, end = f.end,
                        kwh = f.kwh, manualCost = f.eur, source = "FORA", note = f.note, photo = name,
                    )
                    usedFile = true
                }
                if (!usedFile) Receipt.delete(ctx, name)
            }
            if (added.isNotEmpty()) Store.update { a -> a.copy(sessions = (a.sessions + added).sortedByDescending { it.start }) }
            result.value = Result(added.sortedByDescending { it.start }, dupes, failed, uris.size)
            running.value = false
            progress.value = ""
        }
    }

    /** Desfaz a última leitura (apaga os carregamentos acabados de juntar). */
    fun undo(ctx: Context, r: Result) {
        val ids = r.added.map { it.id }.toSet()
        Store.update { a -> a.copy(sessions = a.sessions.filter { it.id !in ids }) }
        r.added.map { it.photo }.distinct().forEach { Receipt.release(ctx, it) }
    }
}
