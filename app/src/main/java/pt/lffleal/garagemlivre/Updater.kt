package pt.lffleal.garagemlivre

import android.content.Context
import android.content.Intent
import android.net.Uri
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Atualização da app a partir das versões publicadas no GitHub (repositório público lffleal/garagem-livre).
 * A app descarrega o APK e abre o ecrã de instalação do Android (como a TV Livre).
 */
object Updater {
    private const val LATEST = "https://api.github.com/repos/lffleal/garagem-livre/releases/latest"

    data class Release(val version: String, val apkUrl: String, val notes: String)

    /** "v1.2.0-5" → [1, 2, 0] */
    private fun parts(v: String): List<Int> =
        v.removePrefix("v").substringBefore("-").split(".").map { it.toIntOrNull() ?: 0 }

    fun isNewer(remote: String, local: String): Boolean {
        val a = parts(remote); val b = parts(local)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** Devolve a versão publicada se for mais recente do que a instalada. */
    fun check(): Release? {
        val c = URL(LATEST).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15000
            c.readTimeout = 20000
            c.setRequestProperty("Accept", "application/vnd.github+json")
            if (c.responseCode !in 200..299) return null
            val o = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            val tag = o.optString("tag_name")
            val assets = o.optJSONArray("assets") ?: return null
            var url: String? = null
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.optString("name").endsWith(".apk")) url = a.optString("browser_download_url")
            }
            if (url == null || !isNewer(tag, BuildConfig.VERSION_NAME)) return null
            return Release(tag.removePrefix("v").substringBefore("-"), url, o.optString("body"))
        } finally {
            c.disconnect()
        }
    }

    /** Descarrega o APK para a cache da app (sem permissões de armazenamento). [progress] recebe 0..1 ou -1. */
    fun download(ctx: Context, r: Release, progress: (Float) -> Unit): java.io.File {
        val dir = java.io.File(ctx.cacheDir, "updates").apply { mkdirs() }
        val out = java.io.File(dir, "garagem-livre.apk")
        var url = URL(r.apkUrl)
        var c: HttpURLConnection
        var hops = 0
        while (true) {
            c = url.openConnection() as HttpURLConnection
            c.connectTimeout = 20000
            c.readTimeout = 60000
            c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", "GaragemLivre")
            val code = c.responseCode
            if (code in 300..399 && hops < 5) {
                val loc = c.getHeaderField("Location") ?: error("Redireção sem destino")
                c.disconnect(); url = URL(url, loc); hops++; continue
            }
            if (code !in 200..299) { c.disconnect(); error("HTTP $code") }
            break
        }
        try {
            val total = c.contentLengthLong
            c.inputStream.use { input ->
                out.outputStream().use { sink ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        sink.write(buf, 0, n)
                        done += n
                        progress(if (total > 0) done.toFloat() / total else -1f)
                    }
                }
            }
        } finally {
            c.disconnect()
        }
        return out
    }

    /** Entrega o APK ao instalador do Android (ecrã normal de "Atualizar"; os dados mantêm-se). */
    fun install(ctx: Context, apk: java.io.File) {
        val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", apk)
        val i = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
        }
        ctx.startActivity(i)
    }

    /** Plano B: abrir o link do APK no browser. */
    fun openDownload(ctx: Context, r: Release) {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(r.apkUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
