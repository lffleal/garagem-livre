package pt.lffleal.garagemlivre

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Proteção dos dados: ficheiro estragado, importação, cópias automáticas e exportação. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class DataSafetyTest {
    private lateinit var ctx: Context
    private lateinit var dir: File
    private val main get() = File(dir, "garagem.json")
    private val copies get() = File(dir, "copias")

    private fun sample(n: Int = 3): AppData {
        val car = Car("c1", "ID.4", CarType.ELETRICO, "Diesel", 5.5, since = LocalDate.of(2026, 7, 21).toMillis())
        val sessions = (1..n).map { i ->
            Session("v2c-$i", "c1", LocalDate.of(2026, 9, i).toMillis(), LocalDate.of(2026, 9, i).toMillis() + 3_600_000, 10.0 + i)
        }
        // dataVersion/askMigrated para o arranque não mexer nos dados de teste.
        return AppData(
            settings = Settings(apiKey = "token", setupDone = true, dataVersion = Migrations.CURRENT, askMigrated = true),
            cars = listOf(car), sessions = sessions,
            km = listOf(KmReading("k1", "c1", "", LocalDate.of(2026, 9, 1).toMillis(), 1000)),
        )
    }

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        dir = ctx.filesDir
        dir.listFiles()?.forEach { it.deleteRecursively() }
        Store.resetForTests()
    }

    @After
    fun tearDown() {
        Store.resetForTests()
    }

    private fun start() {
        Store.init(ctx)
        Store.flush()
    }

    // ---------- arranque ----------

    @Test
    fun loadsValidFile() {
        main.writeText(Json.encode(sample()))
        start()
        assertEquals(3, Store.current.sessions.size)
        assertNull(Store.notice.value)
    }

    @Test
    fun oldDataIsUpdatedOnceAndSaved() {
        // Dados da 1.12: viagem longa e itens de origem antigos.
        val old = sample().let {
            it.copy(
                settings = it.settings.copy(dataVersion = 0),
                km = it.km + KmReading("k2", "c1", "", LocalDate.of(2026, 10, 20).toMillis(), 4000),
                trips = listOf(Trip("t", "c1", "Algarve", LocalDate.of(2026, 9, 8).toMillis(), LocalDate.of(2026, 9, 15).toMillis(), 1300)),
                maintItems = listOf(MaintItem("i", "c1", "Inspeção", null, 24)),
            )
        }
        main.writeText(Json.encode(old))
        start()
        assertTrue(Store.current.trips.isEmpty())
        assertEquals(3, Store.current.km.size)
        assertEquals(MaintItem.IPO, Store.current.maintItems.first { it.id == "i" }.rule)
        // Ficou gravado: ao reabrir já não há nada a mudar.
        val saved = Json.decode(main.readText())
        assertEquals(Migrations.CURRENT, saved.settings.dataVersion)
        assertTrue(saved.trips.isEmpty())
    }

    @Test
    fun corruptFileIsKeptAndBackupIsRestored() {
        copies.mkdirs()
        File(copies, "garagem-2026-12-10.json").writeText(Json.encode(sample(2)))
        val broken = Json.encode(sample(5)).dropLast(40)
        main.writeText(broken)

        start()

        assertEquals("recuperou a cópia automática", 2, Store.current.sessions.size)
        val kept = dir.listFiles()!!.single { it.name.startsWith("garagem-estragado-") }
        assertEquals("o ficheiro estragado fica intacto", broken, kept.readText())
        assertNotNull(Store.notice.value)
        assertTrue(Store.notice.value!!.contains(kept.name))
        assertEquals("o ficheiro principal volta a existir", 2, Json.decode(main.readText()).sessions.size)

        // Ao abrir outra vez, já não há aviso.
        Store.resetForTests()
        start()
        assertNull(Store.notice.value)
        assertEquals(2, Store.current.sessions.size)
    }

    @Test
    fun corruptFileWithoutBackupStartsEmptyButKeepsTheFile() {
        val broken = "{ isto não é json"
        main.writeText(broken)

        start()

        assertTrue(Store.current.sessions.isEmpty())
        val kept = dir.listFiles()!!.single { it.name.startsWith("garagem-estragado-") }
        assertEquals(broken, kept.readText())
        assertNotNull(Store.notice.value)
        // O novo ficheiro (vazio) é válido e não é o estragado.
        assertNull(Json.problem(main.readText()))
    }

    @Test
    fun interruptedSaveIsRecoveredFromTempFile() {
        File(dir, "garagem.json.tmp").writeText(Json.encode(sample(4)))
        start()
        assertEquals(4, Store.current.sessions.size)
    }

    @Test
    fun oldFormatStillLoadsAndRawIsCompacted() {
        // Ficheiro da versão anterior: sem "app"/"formato" e com a resposta da V2C com espaços.
        val o = JSONObject(Json.encode(sample(1)))
        o.remove("app"); o.remove("formato")
        val raw = JSONObject().put("id", 1).put("energy", 11.0).toString(2)
        o.getJSONArray("sessions").getJSONObject(0).put("raw", raw)
        main.writeText(o.toString())

        start()

        val s = Store.current.sessions.single()
        assertFalse(s.raw.contains('\n'))
        assertEquals(11.0, JSONObject(s.raw).getDouble("energy"), 0.0)
    }

    // ---------- validação ----------

    @Test
    fun rejectsWhatIsNotAGaragemCopy() {
        assertNotNull(Json.problem("{}"))
        assertNotNull(Json.problem("[1,2,3]"))
        assertNotNull(Json.problem("olá"))
        assertNotNull(Json.problem("""{"app":"outra","settings":{},"cars":[]}"""))
        assertNotNull(Json.problem("""{"app":"garagem-livre","formato":99,"settings":{},"cars":[]}"""))
        assertNull(Json.problem(Json.encode(sample())))
        assertNull(Json.problem("""{"settings":{},"cars":[]}""")) // cópia antiga
    }

    @Test
    fun badImportLeavesDataUntouched() {
        main.writeText(Json.encode(sample()))
        start()
        val r = Backup.readText("{}")
        assertNull(r.incoming)
        assertNotNull(r.error)
        assertEquals(3, Store.current.sessions.size)
    }

    // ---------- cópias ----------

    @Test
    fun importKeepsACopyOfTheCurrentData() {
        main.writeText(Json.encode(sample(3)))
        start()

        val inc = Backup.readText(Json.encode(sample(1))).incoming!!
        Backup.apply(ctx, inc, "importar")

        assertEquals(1, Store.current.sessions.size)
        assertEquals(1, Json.decode(main.readText()).sessions.size)
        val before = Backup.list().first { it.file.name.startsWith("antes-importar-") }
        assertEquals("a cópia tem os dados de antes", 3, Json.decode(before.file.readText()).sessions.size)
    }

    @Test
    fun firstSaveOfTheDayKeepsYesterdaysFile() {
        main.writeText(Json.encode(sample(3)))
        start()
        Store.update { it.copy(sessions = it.sessions.drop(1)) }
        Store.flush()

        val today = File(copies, "garagem-${LocalDate.now(ZONE)}.json")
        assertTrue(today.exists())
        assertEquals("a cópia é do estado anterior", 3, Json.decode(today.readText()).sessions.size)
        assertEquals(2, Json.decode(main.readText()).sessions.size)

        // Segunda alteração no mesmo dia: a cópia do dia não muda.
        Store.update { it.copy(sessions = it.sessions.drop(1)) }
        Store.flush()
        assertEquals(3, Json.decode(today.readText()).sessions.size)
    }

    @Test
    fun keepsOnlySevenDailyCopies() {
        copies.mkdirs()
        for (i in 1..10) File(copies, "garagem-2026-11-%02d.json".format(i)).writeText(Json.encode(sample(1)))
        main.writeText(Json.encode(sample()))
        start()
        Store.update { it.copy(trips = emptyList()) }
        Store.flush()
        val daily = copies.listFiles()!!.filter { it.name.matches(Regex("""garagem-\d{4}-\d{2}-\d{2}\.json""")) }
        assertEquals(7, daily.size)
        assertTrue("fica a de hoje", daily.any { it.name.contains(LocalDate.now(ZONE).toString()) })
    }

    // ---------- exportar / importar ----------

    @Test
    fun exportThenImportZipKeepsDataAndPhotos() {
        val d = sample(2).let { a -> a.copy(sessions = a.sessions + Session("fora-1", "c1", 1L, 1L, 20.0, manualCost = 9.0, source = "FORA", photo = "print-1.jpg")) }
        main.writeText(Json.encode(d))
        start()
        Receipt.file(ctx, "print-1.jpg").apply { parentFile!!.mkdirs(); writeBytes(byteArrayOf(1, 2, 3)) }

        val out = ByteArrayOutputStream()
        Backup.exportZip(ctx, out, Store.current)
        val zip = File(ctx.cacheDir, "copia.zip").apply { writeBytes(out.toByteArray()) }

        // Noutro telemóvel: sem dados e sem o print.
        Receipt.file(ctx, "print-1.jpg").delete()
        val r = Backup.readFile(ctx, Uri.fromFile(zip))
        assertNull(r.error)
        assertEquals(3, r.incoming!!.data.sessions.size)
        assertEquals(setOf("print-1.jpg"), r.incoming!!.photos.keys)

        Backup.apply(ctx, r.incoming!!, "importar")
        assertEquals(3, Store.current.sessions.size)
        assertTrue(Receipt.file(ctx, "print-1.jpg").readBytes().contentEquals(byteArrayOf(1, 2, 3)))
    }

    @Test
    fun zipCannotWriteOutsideTheAppFolder() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            z.putNextEntry(ZipEntry("garagem.json")); z.write(Json.encode(sample(1)).toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("fotos/../../garagem.json")); z.write("mau".toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("fotos/sub/x.jpg")); z.write("mau".toByteArray()); z.closeEntry()
        }
        val zip = File(ctx.cacheDir, "mau.zip").apply { writeBytes(out.toByteArray()) }
        val r = Backup.readFile(ctx, Uri.fromFile(zip))
        assertNull(r.error)
        assertTrue(r.incoming!!.photos.isEmpty())
        r.incoming!!.discard()
    }

    @Test
    fun oldTextCopyCanBeImportedFromFile() {
        val txt = File(ctx.cacheDir, "copia.txt").apply { writeText(Json.encode(sample(2))) }
        val r = Backup.readFile(ctx, Uri.fromFile(txt))
        assertNull(r.error)
        assertEquals(2, r.incoming!!.data.sessions.size)
    }
}
