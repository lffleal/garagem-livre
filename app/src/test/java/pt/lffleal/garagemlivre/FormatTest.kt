package pt.lffleal.garagemlivre

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

/** Números e prazos como aparecem nos ecrãs. */
class FormatTest {
    private val nb = ' ' // espaço que não parte a linha, usado nos milhares

    @Test fun numerosComEspacoNosMilhares() {
        assertEquals("1${nb}005,86 €", fmtEur(1005.86))
        assertEquals("8,50 €", fmtEur(8.5))
        assertEquals("1${nb}404 kWh", fmtKwh(1404.0))
        assertEquals("84,5 kWh", fmtKwh(84.5))
        assertEquals("21${nb}412 km", fmtKm(21412))
    }

    @Test fun prazosEmPalavras() {
        assertEquals("hoje", relDays(0))
        assertEquals("amanhã", relDays(1))
        assertEquals("daqui a 12 dias", relDays(12))
        assertEquals("daqui a 7 meses", relDays(217))
        assertEquals("daqui a 2,6 anos", relDays(948))
        assertEquals("daqui a 4 anos", relDays(1461))
        assertEquals("há 3 dias", relDays(-3))
    }

    private fun due(days: Long?, km: Int?, date: LocalDate? = LocalDate.of(2027, 7, 21)) =
        Calc.Due(MaintItem("i", "a", "X", null, null), null, null, date, km, days)

    @Test fun oQueFaltaNumaFrase() {
        assertEquals("Daqui a 7 meses · jul. 2027", dueText(due(217, null)))
        assertEquals("Faltam 3${nb}000 km", dueText(due(400, 3000))) // 3000 km chegam antes de 400 dias
        assertEquals("Atrasado · era jul. 2027", dueText(due(-5, null)))
        assertEquals("Passou 200 km", dueText(due(null, -200, null)))
        assertEquals("Sem prazo definido", dueText(due(null, null, null)))
    }
}
