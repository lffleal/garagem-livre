package pt.lffleal.garagemlivre

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.File
import java.time.LocalDate

/** Dados lidos de um print de carregamento. Qualquer campo pode faltar. */
data class ReceiptData(val kwh: Double?, val eur: Double?, val date: LocalDate?, val operator: String?)

object Receipt {
    private const val DIR = "fotos"

    fun file(ctx: Context, name: String): File = File(File(ctx.filesDir, DIR), name)

    /**
     * Copia o print (imagem) ou a fatura (PDF, primeira página) para dentro da app como JPG,
     * para não depender da galeria ou do email. Devolve o nome do ficheiro.
     */
    fun save(ctx: Context, uri: Uri): String? = runCatching {
        val dir = File(ctx.filesDir, DIR).apply { mkdirs() }
        val type = ctx.contentResolver.getType(uri) ?: ""
        val isPdf = type == "application/pdf" || uri.toString().lowercase().endsWith(".pdf")
        val bmp = if (isPdf) renderPdf(ctx, uri) else decodeImage(ctx, uri)
        bmp ?: return null
        val name = (if (isPdf) "fatura-" else "print-") + System.currentTimeMillis() + ".jpg"
        File(dir, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        name
    }.getOrNull()

    private fun decodeImage(ctx: Context, uri: Uri): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        var sample = 1
        while (maxOf(opts.outWidth, opts.outHeight) / sample > 2400) sample *= 2
        return ctx.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        }
    }

    /** Desenha a primeira página do PDF (e a segunda, se houver) numa imagem branca, larga o suficiente para ler o texto. */
    private fun renderPdf(ctx: Context, uri: Uri): Bitmap? {
        val pfd = ctx.contentResolver.openFileDescriptor(uri, "r") ?: return null
        pfd.use {
            PdfRenderer(it).use { r ->
                if (r.pageCount == 0) return null
                val pages = (0 until minOf(2, r.pageCount)).map { i ->
                    r.openPage(i).use { pg ->
                        val w = 1600
                        val h = (w.toFloat() * pg.height / pg.width).toInt().coerceAtLeast(1)
                        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        b.eraseColor(Color.WHITE)
                        pg.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        b
                    }
                }
                val out = Bitmap.createBitmap(pages.maxOf { p -> p.width }, pages.sumOf { p -> p.height }, Bitmap.Config.ARGB_8888)
                val c = Canvas(out)
                c.drawColor(Color.WHITE)
                var y = 0f
                for (p in pages) { c.drawBitmap(p, 0f, y, null); y += p.height; p.recycle() }
                return out
            }
        }
    }

    fun delete(ctx: Context, name: String) {
        if (name.isNotBlank()) runCatching { file(ctx, name).delete() }
    }

    /** Apaga o print só se nenhum carregamento (além de [except]) o usar: um print pode ter vários carregamentos. */
    fun release(ctx: Context, name: String, except: String? = null) {
        if (name.isBlank()) return
        if (Store.current.sessions.none { it.photo == name && it.id != except }) delete(ctx, name)
    }

    /** Lê o texto do print com o serviço de OCR do Android (Play Services; na 1.ª vez pode precisar de internet) e tenta tirar kWh, €, data e operador. */
    fun read(ctx: Context, name: String, onDone: (ReceiptData, String) -> Unit) {
        val img = runCatching { InputImage.fromFilePath(ctx, Uri.fromFile(file(ctx, name))) }.getOrNull()
        if (img == null) {
            onDone(ReceiptData(null, null, null, null), "")
            return
        }
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).process(img)
            .addOnSuccessListener { t -> onDone(parse(t.text), t.text) }
            .addOnFailureListener { onDone(ReceiptData(null, null, null, null), "") }
    }

    private fun num(s: String): Double? {
        var t = s.trim()
        // "1.234,56" → "1234.56"; "12,5" → "12.5"
        if (t.contains(',') && t.contains('.')) t = t.replace(".", "")
        return t.replace(",", ".").toDoubleOrNull()
    }

    private val OPERATORS = listOf(
        "Atlante", "Electroverse", "Ionity", "Tesla", "Powerdot", "Mobi.e", "MOBI.E", "Miio", "Galp", "Prio", "EDP",
        "Iberdrola", "Repsol", "BP Pulse", "Shell Recharge", "Fastned", "Zunder", "Endesa", "Lidl", "Continente", "Via Verde",
        "Plugsurfing", "Chargemap", "Allego", "Wenea", "Moeve", "Cepsa", "Kempower", "Electra",
    )

    private val MONTHS = mapOf(
        "jan" to 1, "fev" to 2, "feb" to 2, "mar" to 3, "abr" to 4, "apr" to 4, "mai" to 5, "may" to 5, "jun" to 6,
        "jul" to 7, "ago" to 8, "aug" to 8, "set" to 9, "sep" to 9, "out" to 10, "oct" to 10, "nov" to 11, "dez" to 12, "dec" to 12,
    )

    fun parse(text: String): ReceiptData {
        val t = text.replace('\n', ' ')

        // kWh carregados: números seguidos de "kWh" que não sejam preço por kWh ("0,45 €/kWh").
        val kwhRe = Regex("""(\d{1,3}(?:[.,]\d{1,3})?)\s*kWh""", RegexOption.IGNORE_CASE)
        val kwhs = kwhRe.findAll(t).mapNotNull { m ->
            val before = t.substring(maxOf(0, m.range.first - 3), m.range.first)
            if (before.contains("/")) return@mapNotNull null
            val after = t.substring(m.range.last + 1, minOf(t.length, m.range.last + 3))
            if (after.trimStart().startsWith("/")) return@mapNotNull null
            num(m.groupValues[1])?.takeIf { it in 0.5..200.0 }
        }.toList()
        val kwh = kwhs.maxOrNull()

        // Valor pago: prefere linhas com "total"; ignora preços por kWh/minuto.
        val eurRe = Regex("""(?:€\s*(\d{1,4}[.,]\d{2}))|(?:(\d{1,4}[.,]\d{2})\s*(?:€|EUR))""", RegexOption.IGNORE_CASE)
        fun amounts(s: String) = eurRe.findAll(s).mapNotNull { m ->
            val after = s.substring(m.range.last + 1, minOf(s.length, m.range.last + 6)).lowercase()
            if (after.trimStart().startsWith("/")) return@mapNotNull null
            num(m.groupValues[1].ifEmpty { m.groupValues[2] })?.takeIf { it in 0.2..400.0 }
        }.toList()
        val totalLines = text.lines().filter { l -> listOf("total", "pago", "valor", "custo", "amount", "cost").any { l.lowercase().contains(it) } }
        val eur = totalLines.flatMap { amounts(it) }.maxOrNull() ?: amounts(t).maxOrNull()

        // Data: 11/12/2026, 11-12-26, 2026-12-11 ou "11 dez 2026".
        var date: LocalDate? = null
        Regex("""\b(\d{4})-(\d{1,2})-(\d{1,2})\b""").find(t)?.let { m ->
            date = runCatching { LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt()) }.getOrNull()
        }
        if (date == null) Regex("""\b(\d{1,2})[/.-](\d{1,2})[/.-](\d{2,4})\b""").find(t)?.let { m ->
            var y = m.groupValues[3].toInt(); if (y < 100) y += 2000
            date = runCatching { LocalDate.of(y, m.groupValues[2].toInt(), m.groupValues[1].toInt()) }.getOrNull()
        }
        if (date == null) Regex("""\b(\d{1,2})\s+(?:de\s+)?([A-Za-zçÇ]{3})[a-zç]*\.?\s+(?:de\s+)?(\d{4})\b""").find(t)?.let { m ->
            val mo = MONTHS[m.groupValues[2].lowercase().take(3)]
            if (mo != null) date = runCatching { LocalDate.of(m.groupValues[3].toInt(), mo, m.groupValues[1].toInt()) }.getOrNull()
        }
        val today = LocalDate.now(ZONE)
        val d = date?.takeIf { !it.isAfter(today.plusDays(1)) && it.isAfter(today.minusYears(2)) }

        val op = OPERATORS.firstOrNull { t.contains(it, ignoreCase = true) }
        return ReceiptData(kwh, eur, d, op)
    }
}
