package pt.lffleal.garagemlivre

import android.content.Context
import android.content.Intent
import android.net.Uri
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Atualização da app a partir das versões publicadas no GitHub (repositório público lffleal/garagem-livre).
 * A app só avisa e abre o link do APK no browser; a instalação faz-se como sempre.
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

    /**
     * Abre o link do APK no browser: o Android descarrega e o utilizador instala por cima.
     * (A app não descarrega nem instala nada sozinha — isso fazia o Play Protect bloqueá-la.)
     */
    fun openDownload(ctx: Context, r: Release) {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(r.apkUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
