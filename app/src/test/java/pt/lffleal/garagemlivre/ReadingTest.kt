package pt.lffleal.garagemlivre

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Leitura de prints (listas de carregamentos) e de faturas, a partir do texto que o Android reconhece. */
class ReadingTest {
    private val today = LocalDate.of(2026, 12, 16)
    private fun ms(y: Int, mo: Int, d: Int, h: Int, mi: Int) = LocalDateTime.of(y, mo, d, h, mi).atZone(ZONE).toInstant().toEpochMilli()

    /**
     * Monta as linhas de um print: cada [row] é uma linha do ecrã (40 px de altura), com um ou mais textos
     * (o primeiro à esquerda, os outros à direita, como o valor em €).
     */
    private fun screen(vararg rows: List<String>): List<OLine> {
        var y = 100
        return rows.flatMap { texts ->
            texts.mapIndexed { i, t -> val left = if (i == 0) 40 else 600; OLine(t, left, y, left + 300, y + 40) }.also { y += 50 }
        }
    }
    private fun row(vararg texts: String) = texts.toList()

    // ---------- prints ----------

    @Test
    fun atlanteList() {
        // My Atlante: cabeçalho do mês e, por carregamento, "dia/mês hora - hora", local, kWh e valor.
        val lines = screen(
            row("Agosto 2026"),
            row("15/08 23:16 - 23:40", "8,95 €"), row("Atlante Penafiel"), row("23,49 kWh"),
            row("02/08 10:05 - 10:50", "12,40 €"), row("Atlante Guarda"), row("31,2 kWh"),
        )
        val f = Prints.parse(lines, today).sortedBy { it.start }
        assertEquals(2, f.size)

        assertEquals(ms(2026, 8, 2, 10, 5), f[0].start)
        assertEquals(ms(2026, 8, 2, 10, 50), f[0].end)
        assertEquals(31.2, f[0].kwh, 1e-9)
        assertEquals(12.40, f[0].eur, 1e-9)
        assertTrue(f[0].note, f[0].note.startsWith("Atlante"))

        assertEquals(ms(2026, 8, 15, 23, 16), f[1].start)
        assertEquals(23.49, f[1].kwh, 1e-9)
        assertEquals(8.95, f[1].eur, 1e-9)
    }

    @Test
    fun electroverseList() {
        // Electroverse: cabeçalho "15 de agosto de 2026" e, por carregamento, "hora / kWh" e o valor.
        val lines = screen(
            row("15 de agosto de 2026"),
            row("Ionity Mealhada"), row("20:23 / 23.49kWh", "€9.12"),
        )
        val f = Prints.parse(lines, today).single()
        assertEquals(ms(2026, 8, 15, 20, 23), f.start)
        assertEquals(23.49, f.kwh, 1e-9)
        assertEquals(9.12, f.eur, 1e-9)
        assertTrue(f.note, f.note.contains("Ionity"))
    }

    @Test
    fun pricePerKwhIsNotAChargeOrAnAmount() {
        // "0,59 €/kWh" é o preço, não o valor pago nem a energia.
        val lines = screen(
            row("Agosto 2026"),
            row("10/08 14:00 - 14:30", "11,80 €"), row("Powerdot Porto"), row("20,00 kWh", "0,59 €/kWh"),
        )
        val f = Prints.parse(lines, today).single()
        assertEquals(20.0, f.kwh, 1e-9)
        assertEquals(11.80, f.eur, 1e-9)
    }

    @Test
    fun dayWithoutYearInTheFutureIsLastYear() {
        // Sem cabeçalho com o ano: "20/12" visto a 16/12/2026 só pode ser de 2025.
        val lines = screen(row("20/12 09:00", "5,00 €"), row("12,0 kWh"))
        val f = Prints.parse(lines, today).single()
        assertEquals(ms(2025, 12, 20, 9, 0), f.start)
    }

    @Test
    fun screenWithoutChargesGivesNothing() {
        assertTrue(Prints.parse(screen(row("Definições"), row("Perfil")), today).isEmpty())
        // Valor sem data: não se inventa o dia.
        assertTrue(Prints.parse(screen(row("12,0 kWh", "5,00 €")), today).isEmpty())
    }

    // ---------- faturas ----------

    private val recent = LocalDate.now(ZONE).minusDays(10)
    private fun dmy(d: LocalDate) = d.format(DateTimeFormatter.ofPattern("dd/MM/yyyy"))

    @Test
    fun invoice() {
        val text = """
            MOBI.E · Fatura simplificada
            Data: ${dmy(recent)}
            Energia: 35,6 kWh
            Preço: 0,45 €/kWh
            Tarifa de acesso 1,20 €
            Total a pagar: 17,22 €
        """.trimIndent()
        val r = Receipt.parse(text)
        assertEquals(35.6, r.kwh!!, 1e-9)
        assertEquals("o total, não uma parcela nem o preço por kWh", 17.22, r.eur!!, 1e-9)
        assertEquals(recent, r.date)
        assertEquals("Mobi.e", r.operator)
    }

    @Test
    fun invoiceWithIsoDateAndThousands() {
        val iso = recent.toString() // AAAA-MM-DD
        val r = Receipt.parse("Ionity GmbH $iso Charged energy 52.3 kWh Amount EUR 1.234,50 Total €38.90")
        assertEquals(52.3, r.kwh!!, 1e-9)
        assertEquals(38.90, r.eur!!, 1e-9) // 1 234,50 está fora do intervalo plausível de um carregamento
        assertEquals(recent, r.date)
    }

    @Test
    fun oldOrFutureDatesAreIgnored() {
        assertNull(Receipt.parse("Total 10,00 € 15 kWh 01/01/2019").date)
        assertNull(Receipt.parse("Total 10,00 € 15 kWh ${dmy(LocalDate.now(ZONE).plusDays(10))}").date)
    }
}
