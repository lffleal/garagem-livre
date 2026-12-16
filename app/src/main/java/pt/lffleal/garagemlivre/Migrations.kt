package pt.lffleal.garagemlivre

/**
 * Alterações automáticas aos dados quando a app muda. Correm ao abrir a app e ao importar uma cópia,
 * e só uma vez cada ([Settings.dataVersion]).
 */
object Migrations {
    const val CURRENT = 1
    private const val DAY = 86_400_000L

    fun apply(d: AppData): AppData {
        var x = d
        if (x.trips.isNotEmpty()) x = tripsToReadings(x)
        if (x.settings.dataVersion < 1) x = electricMaintenance(x)
        if (x.settings.dataVersion < CURRENT) x = x.copy(settings = x.settings.copy(dataVersion = CURRENT))
        return x
    }

    /**
     * As "viagens longas" deixaram de existir. As viagens de cada carro num mesmo período passam a uma só
     * leitura de km estimada no fim do último dia da última delas: km da leitura anterior + km das viagens
     * + média diária nos outros dias (o valor que a app já calculava). Assim os km de cada período ficam
     * iguais, e as leituras de cada mês passam a apanhar qualquer viagem. Se uma só leitura mudasse os km
     * de algum período, fica uma por viagem. Uma viagem sem leitura depois dela fica como está.
     */
    internal fun tripsToReadings(d: AppData): AppData {
        val sd = d.settings.cycleStartDay
        fun endOf(t: Trip) = t.to + DAY - 60_000L // 23:59 do último dia: os km da viagem ficam todos antes
        fun readingsFor(trips: List<Trip>, already: List<KmReading>): List<KmReading> {
            val out = ArrayList<KmReading>()
            for (t in trips) {
                val date = endOf(t)
                val at = Calc.kmAt(d, t.carId, date) ?: continue
                val near = (already + out).any { it.carId == t.carId && kotlin.math.abs(Calc.kmDate(it, sd) - date) <= DAY }
                if (!near) out.add(KmReading(newId(), t.carId, "", date, Math.round(at.km).toInt()))
            }
            return out
        }
        val convertible = d.trips.filter { Calc.kmAt(d, it.carId, endOf(it)) != null }
        val keep = d.trips - convertible.toSet()
        // Uma leitura por carro e por período: a da viagem que acaba mais tarde.
        val last = convertible.groupBy { it.carId to Cycles.of(endOf(it).toDate(), sd).key }.values.map { g -> g.maxBy { it.to } }
        val few = d.copy(km = d.km + readingsFor(last.sortedBy { it.to }, d.km), trips = keep)
        if (sameKm(d, few)) return few
        return d.copy(km = d.km + readingsFor(convertible.sortedBy { it.to }, d.km), trips = keep)
    }

    /** Os km de cada carro em cada período são os mesmos (até 1 km de arredondamento). */
    private fun sameKm(a: AppData, b: AppData): Boolean = a.cars.all { c ->
        Cycles.all(a).all { cy ->
            val x = Calc.kmFor(a, c.id, cy)?.km
            val y = Calc.kmFor(b, c.id, cy)?.km
            (x == null && y == null) || (x != null && y != null && kotlin.math.abs(x - y) <= 1)
        }
    }

    /**
     * Itens de origem antigos → pensados para elétricos (e inspeção pela regra portuguesa).
     * Só mexe em itens que ainda têm o nome e os intervalos de origem (o que foi mudado à mão fica).
     */
    internal fun electricMaintenance(d: AppData): AppData {
        val elec = d.cars.filter { it.type == CarType.ELETRICO }.map { it.id }.toSet()
        val withRecords = d.maintRecords.map { it.itemId }.toSet()
        val items = d.maintItems.mapNotNull { i ->
            val e = i.carId in elec
            fun was(name: String, km: Int?, months: Int?) = i.name == name && i.everyKm == km && i.everyMonths == months && i.rule.isEmpty()
            when {
                was("Inspeção", null, 24) -> i.copy(everyMonths = null, rule = MaintItem.IPO)
                !e -> i
                was("Calços e discos", 60000, null) -> i.copy(name = "Travões (verificar e limpar)", everyKm = null, everyMonths = 12)
                was("Óleo dos travões", null, 24) && i.firstMonths == null -> i.copy(firstMonths = 36)
                was("Pneus (troca)", 40000, null) -> i.copy(everyKm = 30000)
                was("Rotação de pneus", 10000, null) && i.id !in withRecords -> null
                was("Bateria 12 V", null, 60) -> i.copy(name = "Bateria 12 V (testar)", everyMonths = 24)
                else -> i
            }
        }
        val ac = elec.filter { c ->
            items.any { it.carId == c } && items.none { it.carId == c && "ar condicionado" in it.name.lowercase() }
        }.map { Defaults.airCon(it) }
        return d.copy(maintItems = items + ac)
    }
}
