package pt.lffleal.garagemlivre

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * Contas da poupança, com valores calculados à mão (explicados em cada teste).
 * Só usam períodos passados, por isso não dependem do dia em que correm.
 */
class CalcTest {
    private val sd = 21 // ciclo da EDP: 21 a 20
    private fun day(y: Int, m: Int, d: Int) = LocalDate.of(y, m, d)
    /** Leituras de km são registadas às 20h do dia escolhido (como no diálogo «Registar km»). */
    private fun at20(y: Int, m: Int, d: Int) = day(y, m, d).toMillis() + 20 * 3_600_000L
    private fun reading(car: String, y: Int, m: Int, d: Int, km: Int) = KmReading("$car-$y$m$d", car, "", at20(y, m, d), km)

    private val id4 = Car("a", "ID.4", CarType.ELETRICO, "Diesel 5,5", 5.5, since = day(2026, 7, 21).toMillis())
    private val ev2 = Car("b", "Outro", CarType.ELETRICO, "Diesel 6", 6.0)
    private val cycleJulAgo = Cycles.ofKey("2026-08", sd) // 21 jul a 20 ago
    private val cycleAgoSet = Cycles.ofKey("2026-09", sd)
    private val cycleSetOut = Cycles.ofKey("2026-10", sd)
    private val viagens = listOf(
        Trip("t1", "a", "Aguiar da Beira (ida e volta)", day(2026, 8, 1).toMillis(), day(2026, 8, 1).toMillis(), 300),
        Trip("t2", "a", "Algarve", day(2026, 8, 8).toMillis(), day(2026, 8, 15).toMillis(), 1300),
    )

    private fun data(
        cars: List<Car> = listOf(id4),
        km: List<KmReading> = emptyList(),
        trips: List<Trip> = emptyList(),
        sessions: List<Session> = emptyList(),
        settings: Settings = Settings(priceKwh = 0.2, useV2cCost = true, dieselMode = "SIMPLES"),
        fuelByCycle: Map<String, Double> = emptyMap(),
    ) = AppData(settings = settings, cars = cars, sessions = sessions, km = km, trips = trips, fuelByCycle = fuelByCycle)

    // ---------- períodos ----------

    @Test
    fun cycleGoesFromThe21stToThe20th() {
        val c = Cycles.ofKey("2026-12", sd)
        assertEquals(day(2026, 11, 21), c.start)
        assertEquals(day(2026, 12, 20), c.end)
        assertEquals("2026-12", Cycles.of(day(2026, 12, 20), sd).key)
        assertEquals("2027-01", Cycles.of(day(2026, 12, 21), sd).key)
        assertEquals("2026-11", c.prev(sd).key)
        assertEquals("Nov – Dez 2026", c.title)
        assertEquals("Dez 2026 – Jan 2027", Cycles.ofKey("2027-01", sd).title)
    }

    @Test
    fun cycleStartDayIsKeptBetween2And28() {
        // Dia 1 daria um ciclo do dia 1 ao dia 0; dia 30 não existe em fevereiro.
        assertEquals(day(2026, 2, 2), Cycles.ofKey("2026-03", 1).start)
        assertEquals(day(2026, 2, 28), Cycles.ofKey("2026-03", 30).start)
        assertEquals(day(2026, 3, 27), Cycles.ofKey("2026-03", 30).end)
    }

    // ---------- custo de cada carregamento ----------

    @Test
    fun sessionCost() {
        val st = Settings(priceKwh = 0.2, solarCostKwh = 0.05, useV2cCost = false)
        // Fora: o que se pagou.
        assertEquals(7.5, Calc.cost(Session("f", "a", 0, 0, 30.0, manualCost = 7.5, source = "FORA"), st).cost!!, 1e-9)
        // Casa com sol: 15 kWh da rede × 0,20 + 5 kWh do sol × 0,05 = 3,25 €.
        assertEquals(3.25, Calc.cost(Session("s", "a", 0, 0, 20.0, kwhSolar = 5.0, v2cCost = 9.0), st).cost!!, 1e-9)
        // Com «usar o custo da V2C»: o valor da V2C.
        assertEquals(9.0, Calc.cost(Session("s", "a", 0, 0, 20.0, kwhSolar = 5.0, v2cCost = 9.0), st.copy(useV2cCost = true)).cost!!, 1e-9)
        // Sem sol e sem custo da V2C: kWh × preço.
        assertEquals(4.0, Calc.cost(Session("s", "a", 0, 0, 20.0), st).cost!!, 1e-9)
        // Sem preço: não se inventa um custo.
        assertNull(Calc.cost(Session("s", "a", 0, 0, 20.0), st.copy(priceKwh = 0.0)).cost)
    }

    // ---------- km entre leituras ----------

    @Test
    fun kmBetweenReadingsAreSpreadEvenly() {
        // 1000 km a 1/9 e 2000 km a 11/9: a 6/9 está a meio caminho.
        val d = data(km = listOf(reading("a", 2026, 9, 1, 1000), reading("a", 2026, 9, 11, 2000)))
        val m = Calc.kmAt(d, "a", at20(2026, 9, 6))!!
        assertEquals(1500.0, m.km, 1e-6)
        assertFalse(m.exact)
        // No próprio dia da leitura (ou no dia ao lado) é exato.
        assertTrue(Calc.kmAt(d, "a", at20(2026, 9, 11))!!.exact)
        // Antes da primeira leitura não se sabe.
        assertNull(Calc.kmAt(d, "a", at20(2026, 8, 20)))
    }

    @Test
    fun longTripsStayInTheirDays() {
        // O caso real: carro entregue a 21/07 com 0 km, leitura seguinte a 20/10 com 6000 km (91 dias).
        // Viagens: 300 km a 1/8 e 1300 km de 8 a 15/8 (9 dias de viagem, 1600 km).
        // Os outros 4400 km repartem-se pelos 82 dias sem viagem.
        val d = data(km = listOf(reading("a", 2026, 7, 21, 0), reading("a", 2026, 10, 20, 6000)), trips = viagens)

        // 21/7 a 20/8: 21 dias normais + as duas viagens → 4400 × 21/82 + 1600 = 2726,8 km.
        val jul = Calc.kmFor(d, "a", cycleJulAgo)!!
        assertEquals(2727, jul.km)
        assertTrue("estimado entre leituras", jul.estimated)
        // 21/8 a 20/9: 31 dias normais → 4400 × 31/82 = 1663,4 km.
        assertEquals(1663, Calc.kmFor(d, "a", cycleAgoSet)!!.km)
        // 21/9 a 20/10: 30 dias normais → 1609,8 km.
        assertEquals(1610, Calc.kmFor(d, "a", cycleSetOut)!!.km)

        // Sem as viagens, os km repartiam-se por igual pelos 91 dias e o primeiro mês ficava só com 30/91.
        val sem = data(km = d.km)
        assertEquals(1978, Calc.kmFor(sem, "a", cycleJulAgo)!!.km) // 6000 × 30/91 = 1978,0
    }

    @Test
    fun tripsLongerThanTheReadingsAreScaledDown() {
        // Viagens com mais km do que os feitos entre leituras: ficam reduzidas ao total (e nada para o resto).
        val d = data(km = listOf(reading("a", 2026, 7, 21, 0), reading("a", 2026, 10, 20, 800)), trips = viagens)
        val total = Calc.kmFor(d, "a", cycleJulAgo)!!.km + Calc.kmFor(d, "a", cycleAgoSet)!!.km + Calc.kmFor(d, "a", cycleSetOut)!!.km
        assertEquals(800, total)
        assertEquals(800, Calc.kmFor(d, "a", cycleJulAgo)!!.km)
    }

    @Test
    fun kmOfAPeriodWithReadingsOnTheExactDays() {
        // Leituras a 20/8 e 20/9: o período 21/8 a 20/9 tem exatamente a diferença.
        val d = data(km = listOf(reading("a", 2026, 8, 20, 3000), reading("a", 2026, 9, 20, 4500)))
        val k = Calc.kmFor(d, "a", cycleAgoSet)!!
        assertEquals(1500, k.km)
        assertFalse(k.estimated)
        assertFalse(k.partial)
    }

    @Test
    fun periodWithoutClosingReadingCountsUntilTheLastOne() {
        // Leitura a 20/8 e a 5/9, nenhuma depois: o período 21/8 a 20/9 conta só até 5/9 («até agora»),
        // e a energia também só conta até esse dia.
        val d = data(
            km = listOf(reading("a", 2026, 8, 20, 3000), reading("a", 2026, 9, 5, 3400)),
            sessions = listOf(
                Session("s1", "a", at20(2026, 9, 1), at20(2026, 9, 1), 30.0, v2cCost = 6.0),
                Session("s2", "a", at20(2026, 9, 15), at20(2026, 9, 15), 40.0, v2cCost = 8.0), // depois da última leitura
            ),
        )
        val k = Calc.kmFor(d, "a", cycleAgoSet)!!
        assertEquals(400, k.km)
        assertTrue(k.partial)
        val m = Calc.month(d, id4, cycleAgoSet)
        assertEquals(30.0, m.kwhTotal, 1e-9)
        assertEquals(6.0, m.costTotal, 1e-9)
    }

    // ---------- preço do gasóleo ----------

    @Test
    fun dieselPriceOfAMonth() {
        // Sem preços nenhuns: média oficial da DGEG desse mês.
        assertEquals(2.031, Calc.dieselMonth(data(), "2026-08")!!, 1e-9)
        // Com 5 ou mais dias registados: esses dias valem o seu preço e os outros a média deles.
        val log = (1..5).associate { "2026-08-%02d".format(it) to 2.0 + it / 100.0 } // 2,01 … 2,05
        assertEquals(2.03, Calc.dieselMonth(data().copy(fuelLogSimples = log), "2026-08")!!, 1e-9)
        // Com menos de 5 dias: esses dias com o seu preço, os outros com a média oficial.
        val four = log.entries.take(4).associate { it.toPair() }
        assertEquals((8.10 + 27 * 2.031) / 31, Calc.dieselMonth(data().copy(fuelLogSimples = four), "2026-08")!!, 1e-9)
        // BP misto sem nenhum preço BP: gasóleo especial (média oficial do especial).
        val bp = data(settings = Settings(dieselMode = "BP_MISTO"))
        assertEquals(2.056, Calc.dieselMonth(bp, "2026-08")!!, 1e-9)
        // Manual: o valor escrito.
        assertEquals(1.75, Calc.dieselMonth(data(settings = Settings(dieselMode = "MANUAL", dieselManual = 1.75)), "2026-08")!!, 1e-9)
    }

    private fun days(from: LocalDate, to: LocalDate, price: (LocalDate) -> Double): Map<String, Double> =
        generateSequence(from) { it.plusDays(1) }.takeWhile { !it.isAfter(to) }.associate { it.toString() to price(it) }

    @Test
    fun dieselUsesTheNationalAverageOfEachDay() {
        // Médias nacionais diárias: 1,90 até 31/7 e 2,00 em agosto.
        val nat = days(LocalDate.of(2026, 7, 1), LocalDate.of(2026, 8, 31)) { if (it.monthValue == 7) 1.90 else 2.00 }
        val d = data(settings = Settings(dieselMode = "SIMPLES")).copy(fuelNatSimples = nat)
        assertEquals((11 * 1.90 + 20 * 2.00) / 31, Calc.dieselFor(d, cycleJulAgo)!!, 1e-9)
        // A média nacional manda sobre o registo do Porto no mesmo dia.
        val porto = mapOf("2026-08-01" to 2.50)
        assertEquals(2.00, Calc.dieselMonth(d.copy(fuelLogSimples = porto), "2026-08")!!, 1e-9)
        // Especial: a sua própria média diária, não o simples + 5 cêntimos.
        val esp = days(LocalDate.of(2026, 8, 1), LocalDate.of(2026, 8, 31)) { 2.02 }
        val e = data(settings = Settings(dieselMode = "ESPECIAL")).copy(fuelNatSimples = nat, fuelNatEspecial = esp)
        assertEquals(2.02, Calc.dieselMonth(e, "2026-08")!!, 1e-9)
    }

    @Test
    fun bpIsEstimatedFromTheAverageWhereThereIsNoBpPrice() {
        val nat = days(LocalDate.of(2026, 7, 1), LocalDate.of(2026, 12, 31)) { 2.00 }
        val esp = days(LocalDate.of(2026, 7, 1), LocalDate.of(2026, 12, 31)) { 2.02 }
        // A app só registou a BP em dezembro: simples +0,05, especial +0,15 em relação à média do dia.
        val bpS = days(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 10)) { 2.05 }
        val bpE = days(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 10)) { 2.17 }
        val d = data(settings = Settings(dieselMode = "BP_MISTO", bpEspecialShare = 0.5))
            .copy(fuelNatSimples = nat, fuelNatEspecial = esp, fuelLogSimplesBp = bpS, fuelLogEspecialBp = bpE)
        val (mS, mE) = Calc.bpMargins(d)
        assertEquals(0.05, mS!!, 1e-9)
        assertEquals(0.15, mE!!, 1e-9)
        // Agosto (sem BP): (2,00 + 0,05) × 0,5 + (2,02 + 0,15) × 0,5 = 2,11.
        assertEquals(2.11, Calc.dieselFor(d, cycleJulAgo)!!, 1e-9)
        assertTrue(Calc.dieselEstimated(d, cycleJulAgo))
        // Preço fixado à mão: nem é estimado.
        assertFalse(Calc.dieselEstimated(d.copy(fuelByCycle = mapOf(cycleJulAgo.key to 1.9)), cycleJulAgo))
        // Noutros modos não há estimativa da BP.
        assertFalse(Calc.dieselEstimated(d.copy(settings = Settings(dieselMode = "SIMPLES")), cycleJulAgo))
    }

    @Test
    fun dieselPriceOfAPeriodAcrossTwoMonths() {
        // 21/7 a 20/8: 11 dias de julho a 1,880 e 20 dias de agosto a 2,031 → 61,30 / 31 = 1,97742 €/L.
        assertEquals((11 * 1.880 + 20 * 2.031) / 31, Calc.dieselFor(data(), cycleJulAgo)!!, 1e-9)
        // Preço fixado à mão para esse período: manda.
        assertEquals(1.9, Calc.dieselFor(data(fuelByCycle = mapOf("2026-08" to 1.9)), cycleJulAgo)!!, 1e-9)
    }

    // ---------- poupança de um período ----------

    @Test
    fun savingOfAPeriod() {
        // 1000 km a 5,5 L/100 com gasóleo a 2,00 € = 110 € em gasóleo.
        // Eletricidade: 150 kWh em casa (15 € pela V2C) + 20 kWh fora (10 €) = 25 €. Poupança: 85 €.
        val d = data(
            km = listOf(reading("a", 2026, 8, 20, 3000), reading("a", 2026, 9, 20, 4000)),
            sessions = listOf(
                Session("h", "a", at20(2026, 9, 1), at20(2026, 9, 1), 150.0, kwhSolar = 30.0, v2cCost = 15.0),
                Session("f", "a", at20(2026, 9, 2), at20(2026, 9, 2), 20.0, manualCost = 10.0, source = "FORA"),
                Session("x", "a", at20(2026, 9, 25), at20(2026, 9, 25), 99.0, v2cCost = 99.0), // já é do período seguinte
            ),
            fuelByCycle = mapOf("2026-09" to 2.0),
        )
        val m = Calc.month(d, id4, cycleAgoSet)
        assertEquals(1000, m.km)
        assertEquals(150.0, m.kwhHome, 1e-9)
        assertEquals(30.0, m.kwhSolar, 1e-9)
        assertEquals(20.0, m.kwhOut, 1e-9)
        assertEquals(25.0, m.costTotal, 1e-9)
        assertEquals(110.0, m.combustionCost!!, 1e-9)
        assertEquals(85.0, m.saving!!, 1e-9)
        assertEquals(17.0, m.kwhPer100!!, 1e-9)
        assertEquals(2.5, m.eurPer100!!, 1e-9)
        assertFalse(m.suspectMissingOutside)
        assertFalse(m.missingCost)
    }

    @Test
    fun tooFewKwhForTheKmIsFlagged() {
        // 1000 km com só 100 kWh = 10 kWh/100 km: impossível num ID.4, falta algum carregamento fora.
        val d = data(
            km = listOf(reading("a", 2026, 8, 20, 3000), reading("a", 2026, 9, 20, 4000)),
            sessions = listOf(Session("h", "a", at20(2026, 9, 1), at20(2026, 9, 1), 100.0, v2cCost = 10.0)),
            fuelByCycle = mapOf("2026-09" to 2.0),
        )
        assertTrue(Calc.month(d, id4, cycleAgoSet).suspectMissingOutside)
    }

    @Test
    fun withoutKmThereIsNoSaving() {
        val d = data(sessions = listOf(Session("h", "a", at20(2026, 9, 1), at20(2026, 9, 1), 50.0, v2cCost = 5.0)))
        val m = Calc.month(d, id4, cycleAgoSet)
        assertNull(m.km)
        assertNull(m.saving)
        assertEquals(5.0, m.costTotal, 1e-9)
    }

    // ---------- dois carros ----------

    @Test
    fun unassignedChargeIsSplitByKm() {
        // Carregamento em casa sem carro escolhido (100 kWh, 20 €). No período, o ID.4 fez 300 km e o outro 100 km:
        // fica 75 % no ID.4 e 25 % no outro.
        val d = data(
            cars = listOf(id4, ev2),
            km = listOf(
                reading("a", 2026, 8, 20, 1000), reading("a", 2026, 9, 20, 1300),
                reading("b", 2026, 8, 20, 5000), reading("b", 2026, 9, 20, 5100),
            ),
            sessions = listOf(Session("h", "a", at20(2026, 9, 1), at20(2026, 9, 1), 100.0, v2cCost = 20.0, assigned = false)),
        )
        val a = Calc.month(d, id4, cycleAgoSet)
        val b = Calc.month(d, ev2, cycleAgoSet)
        assertEquals(75.0, a.kwhHome, 1e-9)
        assertEquals(25.0, b.kwhHome, 1e-9)
        assertEquals(15.0, a.costHome, 1e-9)
        assertEquals(5.0, b.costHome, 1e-9)
        assertTrue(a.splitEstimated)
        // O total dos dois carros é o carregamento inteiro.
        val t = Calc.agg(d, listOf(id4, ev2), cycleAgoSet)
        assertEquals(100.0, t.kwhHome, 1e-9)
        assertEquals(400, t.km)
    }

    @Test
    fun assignedChargeCountsOnlyForItsCar() {
        val d = data(
            cars = listOf(id4, ev2),
            km = listOf(reading("a", 2026, 8, 20, 1000), reading("a", 2026, 9, 20, 1300)),
            sessions = listOf(Session("h", "b", at20(2026, 9, 1), at20(2026, 9, 1), 100.0, v2cCost = 20.0)),
        )
        assertEquals(0.0, Calc.month(d, id4, cycleAgoSet).kwhHome, 1e-9)
        assertEquals(100.0, Calc.month(d, ev2, cycleAgoSet).kwhHome, 1e-9)
        // Um carro sem km: o total dos dois não tem km (nem poupança), em vez de uma poupança errada.
        val t = Calc.agg(d, listOf(id4, ev2), cycleAgoSet)
        assertNull(t.km)
        assertNull(t.saving)
    }

    // ---------- manutenção ----------

    @Test
    fun maintenanceDue() {
        val today = LocalDate.now(ZONE)
        val oil = MaintItem("i1", "a", "Revisão", everyKm = 15000, everyMonths = null)
        val insp = MaintItem("i2", "a", "Inspeção", everyKm = null, everyMonths = 12)
        val d = data(km = listOf(KmReading("k", "a", "", today.minusDays(1).toMillis(), 24000))).copy(
            maintItems = listOf(oil, insp),
            maintRecords = listOf(
                MaintRecord("r1", "a", "i1", today.minusYears(1).toMillis(), 10000, 200.0, "", ""),
                MaintRecord("r2", "a", "i2", today.minusMonths(13).toMillis(), null, 40.0, "", ""),
            ),
        )
        // Revisão: feita aos 10 000 km, de 15 000 em 15 000 → aos 25 000; o carro tem 24 000 → faltam 1000 km (em breve).
        val o = Calc.due(d, oil)
        assertEquals(25000, o.dueKm)
        assertEquals(1000, o.kmLeft)
        assertTrue(o.soon)
        assertFalse(o.overdue)
        // Inspeção: feita há 13 meses, de 12 em 12 meses → passou há um mês.
        val i = Calc.due(d, insp)
        assertNotNull(i.daysLeft)
        assertTrue(i.overdue)
    }
}
