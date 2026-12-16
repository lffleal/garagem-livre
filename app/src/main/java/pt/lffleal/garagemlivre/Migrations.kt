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
     * As "viagens longas" deixaram de existir. Cada viagem passa a uma leitura de km estimada no último dia
     * dela, com o valor que a app já calculava. Assim os km de cada período ficam iguais (as leituras
     * seguintes de cada mês já apanham qualquer viagem). Uma viagem sem leitura depois dela fica como está.
     */
    internal fun tripsToReadings(d: AppData): AppData {
        val sd = d.settings.cycleStartDay
        val add = ArrayList<KmReading>()
        val keep = ArrayList<Trip>()
        for (t in d.trips.sortedBy { it.to }) {
            // No fim do último dia da viagem (23:59), para os km da viagem ficarem todos antes da leitura.
            val date = t.to + DAY - 60_000L
            val at = Calc.kmAt(d, t.carId, date)
            if (at == null) { keep.add(t); continue }
            val near = (d.km + add).any { it.carId == t.carId && kotlin.math.abs(Calc.kmDate(it, sd) - date) <= DAY }
            if (!near) add.add(KmReading(newId(), t.carId, "", date, Math.round(at.km).toInt()))
        }
        return d.copy(km = d.km + add, trips = keep)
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
