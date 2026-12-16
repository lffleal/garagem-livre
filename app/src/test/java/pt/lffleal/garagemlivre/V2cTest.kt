package pt.lffleal.garagemlivre

import android.app.Application
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Leitura das respostas da V2C e textos do ciclo. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class V2cTest {
    private val real = """{"data":[
        {"id":41931608,"deviceId":"MFC8DB","startChargeDate":"2026-12-11T21:37:51","endChargeDate":"2026-12-12T02:10:00",
         "energy":17.898,"cost":3.12573,"costFv":2.5,"coCost":5.54652},
        {"id":41931609,"deviceId":"MFC8DB","startChargeDate":"2026-12-12T08:00:00","endChargeDate":"2026-12-12T08:01:00","energy":0.0}
      ],
      "summary":{"energy":17.898,"date":"2026-12-12","cost":3.12}}"""

    @Test fun formatoRealDaV2c() {
        val s = V2c.sessionsIn(real, "MFC8DB", "c1")
        assertEquals(1, s.size) // a ligação sem energia não conta
        val x = s[0]
        assertEquals("v2c-41931608", x.id)
        assertEquals(17.898, x.kwh, 1e-9)
        assertEquals(2.5, x.v2cCost!!, 1e-9) // o que se pagou (depois do sol)
        assertEquals(17.898 * (1 - 2.5 / 3.12573), x.kwhSolar!!, 1e-9)
        assertTrue(x.end > x.start)
    }

    @Test fun objetosQueNaoSaoCarregamentosSaoIgnorados() {
        // O resumo tem "energy" e "date", mas não é um carregamento: antes podia virar uma sessão falsa.
        val s = V2c.sessionsIn(real, "MFC8DB", "c1")
        assertFalse(s.any { it.id.contains("summary") || it.kwh == 17.898 && it.id != "v2c-41931608" })
        assertEquals(0, V2c.sessionsIn("""{"energy":12.0,"date":"2026-12-01"}""", "D", "c1").size)
    }

    @Test fun aRespostaDaV2cNaoVaiParaOsDados() {
        val enc = JSONObject(Json.encode(AppData()))
        assertFalse(enc.getJSONObject("settings").has("lastRaw"))
        // Ficheiros antigos com lastRaw continuam a abrir.
        val old = enc.apply { getJSONObject("settings").put("lastRaw", "x".repeat(5000)) }.toString()
        assertEquals(AppData().settings, Json.decode(old).settings)
    }

    @Test fun textoDoCicloSegueODiaEscolhido() {
        assertEquals("21 a 20", cyclePeriod(21))
        assertEquals("15 a 14", cyclePeriod(15))
    }
}
