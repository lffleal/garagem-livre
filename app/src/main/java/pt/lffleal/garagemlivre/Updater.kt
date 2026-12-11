package pt.lffleal.garagemlivre

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Atualização da app a partir das versões publicadas no GitHub (repositório público lffleal/garagem-livre).
 * O Android pede sempre confirmação antes de instalar: a app descarrega e abre o instalador.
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

    fun download(ctx: Context, r: Release): File {
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val out = File(dir, "GaragemLivre-${r.version}.apk")
        var url = URL(r.apkUrl)
        var hops = 0
        while (true) {
            val c = url.openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 20000
            c.readTimeout = 60000
            val code = c.responseCode
            if (code in 300..399 && hops++ < 5) {
                url = URL(url, c.getHeaderField("Location"))
                c.disconnect()
                continue
            }
            if (code !in 200..299) throw IllegalStateException("download HTTP $code")
            c.inputStream.use { inp -> out.outputStream().use { inp.copyTo(it) } }
            c.disconnect()
            return out
        }
    }

    /** Abre o instalador do Android. Se faltar a autorização "instalar apps desconhecidas", abre essa definição. */
    fun install(ctx: Context, apk: File): Boolean {
        if (Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) {
            ctx.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.packageName))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return false
        }
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", apk)
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        return true
    }
}
