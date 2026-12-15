package pt.lffleal.garagemlivre

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Cópias de segurança.
 *
 * - Automáticas, dentro da app (pasta "copias"): uma por dia nos últimos [KEEP_DAILY] dias com alterações,
 *   e uma antes de cada importação ou restauro. Protegem contra um ficheiro estragado ou uma importação errada.
 * - Exportadas pelo utilizador para fora do telemóvel (Drive, email…): um ficheiro .zip com os dados e os prints.
 *   Só estas sobrevivem a desinstalar a app ou a trocar de telemóvel.
 */
object Backup {
    private const val DIR = "copias"
    private const val KEEP_DAILY = 7
    private const val KEEP_SNAPSHOTS = 5
    private const val DATA_ENTRY = "garagem.json"
    private const val PHOTOS = "fotos"
    private val DAILY = Regex("""garagem-(\d{4}-\d{2}-\d{2})\.json""")
    private val SNAP = Regex("""antes-(.+)-(\d+)\.json""")

    private var root: File? = null
    private fun dir(): File? = root?.let { File(it, DIR).apply { mkdirs() } }

    fun init(filesDir: File) {
        root = filesDir
    }

    /** Uma cópia guardada dentro da app. */
    class Copy(val file: File, val label: String, val time: Long)

    /** Antes da primeira gravação do dia: o ficheiro atual (estado do último dia com alterações) fica como cópia. */
    fun daily(current: File) {
        val d = dir() ?: return
        if (!current.exists() || current.length() == 0L) return
        val today = LocalDate.now(ZONE).toString()
        val target = File(d, "garagem-$today.json")
        if (target.exists()) return
        // Só se copia um ficheiro que se consegue ler: uma cópia estragada não serve de nada.
        val text = current.readText()
        if (Json.problem(text) != null) return
        writeAtomic(target, text)
        prune()
    }

    /** Cópia dos dados atuais antes de os substituir (importar ou restaurar). */
    fun snapshot(json: String, why: String) {
        val d = dir() ?: return
        val tag = why.lowercase().filter { it.isLetterOrDigit() }.ifBlank { "alteracao" }
        writeAtomic(File(d, "antes-$tag-${System.currentTimeMillis()}.json"), json)
        prune()
    }

    private fun writeAtomic(target: File, text: String) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(target)) {
            target.writeText(text)
            tmp.delete()
        }
    }

    private fun prune() {
        val d = dir() ?: return
        val files = d.listFiles()?.toList() ?: return
        files.filter { DAILY.matches(it.name) }.sortedByDescending { it.name }.drop(KEEP_DAILY).forEach { it.delete() }
        files.filter { SNAP.matches(it.name) }.sortedByDescending { it.lastModified() }.drop(KEEP_SNAPSHOTS).forEach { it.delete() }
    }

    /** Cópias automáticas, da mais recente para a mais antiga. */
    fun list(): List<Copy> {
        val d = dir() ?: return emptyList()
        return (d.listFiles()?.toList() ?: emptyList()).mapNotNull { f ->
            DAILY.matchEntire(f.name)?.let { m ->
                val day = runCatching { LocalDate.parse(m.groupValues[1]) }.getOrNull() ?: return@mapNotNull null
                // A cópia do dia D tem os dados tal como estavam antes das alterações desse dia.
                return@mapNotNull Copy(f, "antes das alterações de ${fmtDate(day.toMillis())}", day.toMillis())
            }
            SNAP.matchEntire(f.name)?.let { m ->
                val t = m.groupValues[2].toLongOrNull() ?: f.lastModified()
                val why = when (m.groupValues[1]) {
                    "importar" -> "antes de importar"
                    "restaurar" -> "antes de restaurar"
                    else -> "antes de " + m.groupValues[1]
                }
                return@mapNotNull Copy(f, "$why (${fmtDateTime(t)})", t)
            }
            null
        }.sortedByDescending { it.time }
    }

    /** A cópia mais recente que se consegue ler, para recuperar de um ficheiro estragado. */
    fun newestValid(): Pair<Copy, AppData>? {
        for (c in list()) {
            val d = runCatching { Json.decode(c.file.readText()) }.getOrNull() ?: continue
            return c to d
        }
        return null
    }

    // ---------- exportar / importar ----------

    /** Nome sugerido para o ficheiro exportado. */
    fun exportName(): String = "garagem-livre-${LocalDate.now(ZONE)}.zip"

    /** Escreve um .zip com os dados (garagem.json) e os prints guardados (fotos/…). */
    fun exportZip(ctx: Context, out: OutputStream, d: AppData) {
        ZipOutputStream(out.buffered()).use { zip ->
            zip.putNextEntry(ZipEntry(DATA_ENTRY))
            zip.write(Json.encode(d).toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            val used = d.sessions.map { it.photo }.filter { it.isNotBlank() }.toSet()
            for (name in used) {
                val f = Receipt.file(ctx, name)
                if (!f.isFile) continue
                zip.putNextEntry(ZipEntry("$PHOTOS/$name"))
                f.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    /** O que se leu de um ficheiro a importar, antes de confirmar. */
    class Incoming(val data: AppData, val photos: Map<String, File>, val tempDir: File?) {
        fun discard() {
            tempDir?.deleteRecursively()
        }
    }

    /** Resultado da leitura de um ficheiro: os dados prontos a importar, ou a razão por que não serve. */
    class Read(val incoming: Incoming?, val error: String?)

    /** Lê texto colado (cópias antigas, exportadas como texto). */
    fun readText(text: String): Read {
        Json.problem(text)?.let { return Read(null, it) }
        val d = runCatching { Json.decode(text) }.getOrElse { return Read(null, "Não consegui ler a cópia (${it.message}).") }
        return Read(Incoming(d, emptyMap(), null), null)
    }

    /** Lê um ficheiro escolhido pelo utilizador: .zip exportado pela app ou o .json/texto antigo. */
    fun readFile(ctx: Context, uri: Uri): Read {
        val bytes = runCatching { ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
            ?: return Read(null, "Não consegui abrir o ficheiro.")
        val isZip = bytes.size >= 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()
        if (!isZip) return readText(String(bytes, Charsets.UTF_8))
        return readZip(ctx, bytes.inputStream())
    }

    private fun readZip(ctx: Context, input: InputStream): Read {
        val tmp = File(ctx.cacheDir, "importar-" + System.currentTimeMillis()).apply { mkdirs() }
        var json: String? = null
        val photos = HashMap<String, File>()
        try {
            ZipInputStream(input).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    val name = e.name
                    when {
                        e.isDirectory -> {}
                        name == DATA_ENTRY -> json = zip.readBytes().toString(Charsets.UTF_8)
                        name.startsWith("$PHOTOS/") -> {
                            // Só nomes simples: nada de pastas nem "..", para não escrever fora da pasta temporária.
                            val base = name.removePrefix("$PHOTOS/")
                            if (base.isNotBlank() && !base.contains('/') && !base.contains('\\') && !base.startsWith(".")) {
                                val f = File(tmp, base)
                                f.outputStream().use { zip.copyTo(it) }
                                photos[base] = f
                            }
                        }
                    }
                    zip.closeEntry()
                }
            }
        } catch (e: Exception) {
            tmp.deleteRecursively()
            return Read(null, "O ficheiro .zip está estragado (${e.message}).")
        }
        val text = json ?: run { tmp.deleteRecursively(); return Read(null, "O .zip não tem os dados da Garagem Livre ($DATA_ENTRY).") }
        val r = readText(text)
        if (r.incoming == null) { tmp.deleteRecursively(); return r }
        return Read(Incoming(r.incoming.data, photos, tmp), null)
    }

    /** Lê uma cópia automática. */
    fun readCopy(c: Copy): Read = runCatching { readText(c.file.readText()) }.getOrElse { Read(null, "Não consegui ler esta cópia.") }

    /** Resumo do conteúdo, para o utilizador confirmar antes de substituir os dados. */
    fun summary(d: AppData): String {
        val first = (d.sessions.map { it.start } + d.km.map { it.date }).filter { it > 0 }.minOrNull()
        val last = (d.sessions.map { it.start } + d.km.map { it.date }).maxOrNull()
        val period = if (first != null && last != null) " De ${fmtDate(first)} a ${fmtDate(last)}." else ""
        return "${d.cars.size} carro(s), ${d.sessions.size} carregamento(s), ${d.km.size} leitura(s) de km, " +
            "${d.trips.size} viagem(ns), ${d.maintRecords.size} registo(s) de manutenção.$period"
    }

    /** Substitui os dados atuais pelos importados (com cópia dos atuais antes) e junta os prints que faltem. */
    fun apply(ctx: Context, inc: Incoming, why: String) {
        try {
            for ((name, f) in inc.photos) {
                val dest = Receipt.file(ctx, name)
                if (!dest.exists()) {
                    dest.parentFile?.mkdirs()
                    f.copyTo(dest)
                }
            }
            Store.replaceAll(inc.data, why)
        } finally {
            inc.discard()
        }
    }
}
