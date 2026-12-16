package pt.lffleal.garagemlivre

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Viagens → leituras, itens de manutenção para elétricos e prazos contados desde a chegada do carro. */
class MigrationsTest {
    private val sd = 21
    private fun day(y: Int, m: Int, d: Int) = LocalDate.of(y, m, d)
    private fun at20(y: Int, m: Int, d: Int) = day(y, m, d).toMillis() + 20 * 3_600_000L
    private val id4 = Car("a", "ID.4", CarType.ELETRICO, "Passat", 7.0, since = day(2026, 7, 21).toMillis())
    private val viagens = listOf(
        Trip("t1", "a", "Aguiar da Beira", day(2026, 8, 1).toMillis(), day(2026, 8, 1).toMillis(), 300),
        Trip("t2", "a", "Algarve", day(2026, 8, 8).toMillis(), day(2026, 8, 15).toMillis(), 1300),
    )
    private val cycles = listOf("2026-08", "2026-09", "2026-10").map { Cycles.ofKey(it, sd) }

    @Test fun viagensPassamALeiturasSemMudarOsKmDeCadaPeriodo() {
        val before = AppData(
            cars = listOf(id4), trips = viagens,
            km = listOf(KmReading("k0", "a", "", at20(2026, 7, 21), 0), KmReading("k1", "a", "", at20(2026, 10, 20), 6000)),
        )
        val after = Migrations.apply(before)
        assertTrue(after.trips.isEmpty())
        // Uma só leitura estimada, a 15/08: 0 + 300 + 1300 + média diária × dias normais.
        // Média: (6000 − 1600) km em 82 dias sem viagem (91 − 9) = 53,66/dia. De 21/07 às 20h ao fim de 15/08
        // vão 25,17 dias, 9 deles de viagem → 16,17 × 53,66 = 868 km.
        val added = after.km - before.km.toSet()
        assertEquals(listOf(day(2026, 8, 15)), added.map { it.date.toDate() })
        assertEquals(1600 + 868, added.single().km, 2.0)
        // Os km de cada período ficam iguais (2727, 1663 e 1610; no máximo 1 km de arredondamento).
        for (c in cycles) {
            val a = Calc.kmFor(before, "a", c)!!.km
            val b = Calc.kmFor(after, "a", c)!!.km
            assertTrue("${c.key}: $a → $b", kotlin.math.abs(a - b) <= 1)
        }
        assertEquals(2727, Calc.kmFor(after, "a", cycles[0])!!.km, 1.0)
    }

    private fun assertEquals(expected: Int, actual: Int, delta: Double) = assertEquals(expected.toDouble(), actual.toDouble(), delta)

    @Test fun viagemSemLeituraDepoisFicaComoEsta() {
        val d = AppData(cars = listOf(id4), trips = viagens, km = listOf(KmReading("k0", "a", "", at20(2026, 7, 21), 0)))
        val after = Migrations.apply(d)
        assertEquals(2, after.trips.size)
        assertEquals(1, after.km.size)
    }

    @Test fun soCorreUmaVez() {
        val once = Migrations.apply(AppData(cars = listOf(id4), maintItems = Defaults.itemsFor("a", CarType.GASOLEO)))
        assertEquals(Migrations.CURRENT, once.settings.dataVersion)
        assertSame(once, Migrations.apply(once))
    }

    @Test fun itensAntigosDoElectricoSaoAtualizadosMasNaoOsMudadosAMao() {
        fun old(id: String, n: String, km: Int?, m: Int?, car: String = "a") = MaintItem(id, car, n, km, m)
        val diesel = Car("p", "Passat", CarType.GASOLEO, "", 0.0)
        val d = AppData(
            cars = listOf(id4, diesel),
            maintItems = listOf(
                old("1", "Calços e discos", 60000, null), old("2", "Óleo dos travões", null, 24),
                old("3", "Pneus (troca)", 40000, null), old("4", "Rotação de pneus", 10000, null),
                old("5", "Bateria 12 V", null, 60), old("6", "Inspeção", null, 24),
                old("7", "Revisão", 20000, 12), // mudado à mão
                old("8", "Inspeção", null, 24, car = "p"), old("9", "Calços e discos", 60000, null, car = "p"),
            ),
        )
        val m = Migrations.apply(d).maintItems.associateBy { it.id }
        assertEquals("Travões (verificar e limpar)", m["1"]!!.name); assertNull(m["1"]!!.everyKm); assertEquals(12, m["1"]!!.everyMonths)
        assertEquals(36, m["2"]!!.firstMonths)
        assertEquals(30000, m["3"]!!.everyKm)
        assertFalse("rotação sai (medidas diferentes à frente e atrás)", "4" in m)
        assertEquals("Bateria 12 V (testar)", m["5"]!!.name); assertEquals(24, m["5"]!!.everyMonths)
        assertEquals(MaintItem.IPO, m["6"]!!.rule)
        assertEquals(MaintItem(id = "7", carId = "a", name = "Revisão", everyKm = 20000, everyMonths = 12), m["7"])
        // Carro a gasóleo: só a inspeção muda.
        assertEquals(MaintItem.IPO, m["8"]!!.rule)
        assertEquals(60000, m["9"]!!.everyKm)
        // Ar condicionado / bomba de calor acrescentado só ao elétrico.
        assertEquals(listOf("a"), m.values.filter { "Ar condicionado" in it.name }.map { it.carId })
    }

    @Test fun rotacaoComRegistosNaoSeApaga() {
        val d = AppData(
            cars = listOf(id4), maintItems = listOf(MaintItem("4", "a", "Rotação de pneus", 10000, null)),
            maintRecords = listOf(MaintRecord("r", "a", "4", day(2026, 9, 1).toMillis(), 5000, null, "", "")),
        )
        assertEquals(1, Migrations.apply(d).maintItems.count { it.id == "4" })
    }

    // ---------- prazos ----------

    private fun item(n: String, km: Int?, m: Int?, first: Int? = null, rule: String = "") = MaintItem(n, "a", n, km, m, first, rule)
    private val today = day(2026, 12, 16)
    private val base = AppData(cars = listOf(id4), km = listOf(KmReading("k0", "a", "", at20(2026, 7, 21), 12), KmReading("k1", "a", "", at20(2026, 12, 1), 9000)))

    @Test fun semRegistosContaDesdeAChegada() {
        val rev = Calc.due(base, item("Revisão", 30000, 24), today)
        assertEquals(day(2028, 7, 21), rev.dueDate)
        assertEquals(30012, rev.dueKm) // km da entrega + 30 000
        assertEquals(30012 - 9000, rev.kmLeft)
        assertEquals(day(2026, 7, 21), rev.base)
        // Óleo dos travões: primeira aos 3 anos, depois de 2 em 2.
        assertEquals(day(2029, 7, 21), Calc.due(base, item("Óleo", null, 24, first = 36), today).dueDate)
        val withRec = base.copy(maintRecords = listOf(MaintRecord("r", "a", "Óleo", day(2029, 7, 1).toMillis(), null, null, "", "")))
        assertEquals(day(2031, 7, 1), Calc.due(withRec, item("Óleo", null, 24, first = 36), today).dueDate)
    }

    @Test fun inspecaoSegueARegraPortuguesa() {
        val ipo = item("Inspeção", null, null, rule = MaintItem.IPO)
        val first = Calc.due(base, ipo, today)
        assertEquals(day(2030, 7, 21), first.dueDate) // 4 anos (não 2)
        assertFalse(first.soon || first.overdue)
        fun after(y: Int, m: Int, d: Int) = Calc.due(
            base.copy(maintRecords = listOf(MaintRecord("r", "a", "Inspeção", day(y, m, d).toMillis(), null, null, "", ""))), ipo, today,
        ).dueDate
        assertEquals(day(2032, 7, 21), after(2030, 6, 10)) // feita um pouco antes → 6 anos
        assertEquals(day(2034, 7, 21), after(2032, 7, 21)) // 8 anos
        assertEquals(day(2035, 7, 21), after(2034, 7, 1))  // a partir dos 8: todos os anos
        assertEquals(day(2036, 7, 21), after(2035, 7, 15))
        // Carro usado: conta da matrícula.
        val used = base.copy(cars = listOf(id4.copy(registered = day(2020, 3, 10).toMillis())))
        assertEquals(day(2028, 3, 10), Calc.due(used, ipo, today).dueDate)
    }

    @Test fun eletricosNovosTemALista() {
        val names = Defaults.itemsFor("x", CarType.ELETRICO).map { it.name }
        assertTrue("Travões (verificar e limpar)" in names)
        assertTrue("Ar condicionado / bomba de calor" in names)
        assertFalse(names.any { "Rotação" in it || "Calços" in it || "IUC" in it || "Óleo e filtro" in it })
        assertEquals(1, Defaults.itemsFor("x", CarType.ELETRICO).count { it.rule == MaintItem.IPO })
    }
}
