package pt.lffleal.garagemlivre

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import java.io.File

/**
 * Prints e faturas dos carregamentos fora: guarda uma cópia (imagem, ou 1.ª página do PDF) junto do carregamento.
 * Não lê texto das imagens: o reconhecimento de texto (ML Kit) fazia o Play Protect bloquear a app.
 */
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
}
