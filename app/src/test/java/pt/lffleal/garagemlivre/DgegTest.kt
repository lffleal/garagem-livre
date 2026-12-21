package pt.lffleal.garagemlivre

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

/** Leitura do histórico diário da DGEG e de desde quando ir buscá-lo. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class DgegTest {
    // Resposta real (encurtada) de api/PrecoComb/PMD.
    private val real = """{"status":true,"mensagem":"sucesso","resultado":[
        {"Data":"2026-07-01","TipoCombustivel":"Gasóleo simples","UnidadeMedida":"litro","NumPostos":1888,
         "PrecoMedio":"1,767 €","PrecoMedioSDesc":"1,825 €","DescPadrao":"0,072 €","PrecoMin":"1,641 €","PrecoMax":"2,029 €","PrecoMedioC4":"1,7665 €"},
        {"Data":"2026-07-02","TipoCombustivel":"Gasóleo simples","UnidadeMedida":"litro","NumPostos":1587,
         "PrecoMedio":"1,768 €","PrecoMedioSDesc":"1,826 €","DescPadrao":"0,077 €","PrecoMin":"1,641 €","PrecoMax":"2,029 €","PrecoMedioC4":"1,7676 €"},
        {"Data":"","PrecoMedio":"1,9 €"},
        {"Data":"2026-07-03","PrecoMedio":"—"}
      ],"token":null}"""

    @Test fun readsTheDailyAverage() {
        val m = Dgeg.parseDaily(real)
        assertEquals(2, m.size)
        assertEquals(1.767, m["2026-07-01"]!!, 1e-9) // o preço médio, não o "sem desconto"
        assertEquals(1.768, m["2026-07-02"]!!, 1e-9)
    }

    @Test fun historyStartsAtTheFirstCycleButNeverBeforeJuly2026() {
        val today = LocalDate.of(2026, 12, 21)
        val car = Car("a", "ID.4", CarType.ELETRICO, "Diesel", 5.5, since = LocalDate.of(2026, 7, 21).toMillis())
        assertEquals(LocalDate.of(2026, 7, 21), Dgeg.historyFrom(AppData(cars = listOf(car)), today))
        val old = car.copy(since = LocalDate.of(2025, 3, 1).toMillis())
        assertEquals(LocalDate.of(2026, 7, 1), Dgeg.historyFrom(AppData(cars = listOf(old)), today))
        // Já com histórico: só a última semana (a DGEG ainda pode acertar os dias mais recentes).
        val d = AppData(cars = listOf(car), fuelNatSimples = mapOf("2026-12-20" to 1.95), fuelNatEspecial = mapOf("2026-12-20" to 1.97))
        assertEquals(LocalDate.of(2026, 12, 13), Dgeg.historyFrom(d, today))
    }

    @Test fun nationalHistoryIsSaved() {
        val d = AppData(fuelNatSimples = mapOf("2026-07-01" to 1.767), fuelNatEspecial = mapOf("2026-07-01" to 1.79))
        val back = Json.decode(Json.encode(d))
        assertEquals(d.fuelNatSimples, back.fuelNatSimples)
        assertEquals(d.fuelNatEspecial, back.fuelNatEspecial)
    }
}
