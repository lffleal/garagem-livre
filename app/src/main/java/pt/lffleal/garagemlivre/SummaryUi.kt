@file:OptIn(ExperimentalMaterial3Api::class)

package pt.lffleal.garagemlivre

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** Totais e médias de um carro elétrico, só com os períodos que têm km (para as médias serem comparáveis). */
/**
 * Totais e médias de um carro elétrico.
 * Totais: todos os períodos com km (incluindo o que está em curso). Médias: só os meses completos com km.
 */
private class Totals(val months: List<Pair<Cycle, Calc.CarMonth>>) {
    private val withKm = months.filter { it.second.km != null }
    private val complete = withKm.filter { it.second.kmInfo?.partial != true }
    val km = withKm.sumOf { it.second.km ?: 0 }
    val kwhHome = months.sumOf { it.second.kwhHome }
    val kwhOut = months.sumOf { it.second.kwhOut }
    val costAll = months.sumOf { it.second.costTotal }
    val diesel = withKm.sumOf { it.second.combustionCost ?: 0.0 }
    val saving = withKm.sumOf { it.second.saving ?: 0.0 }

    val n = complete.size
    private val cKm = complete.sumOf { it.second.km ?: 0 }
    private val cKwh = complete.sumOf { it.second.kwhTotal }
    private val cCost = complete.sumOf { it.second.costTotal }
    private val cDiesel = complete.sumOf { it.second.combustionCost ?: 0.0 }
    private val cSaving = complete.sumOf { it.second.saving ?: 0.0 }
    val kwhPer100 = if (cKm > 0) cKwh / cKm * 100 else null
    val eurPer100 = if (cKm > 0) cCost / cKm * 100 else null
    val dieselPer100 = if (cKm > 0) cDiesel / cKm * 100 else null
    val kmMonth = if (n > 0) cKm / n else 0
    val kwhMonth = if (n > 0) cKwh / n else 0.0
    val costMonth = if (n > 0) cCost / n else 0.0
    val savingMonth = if (n > 0) cSaving / n else 0.0
}

@Composable
fun SummaryScreen(d: AppData) {
    val cars = d.cars.filter { it.active && it.type == CarType.ELETRICO }
    val cycles = Cycles.all(d)
    val current = Cycles.current(d.settings.cycleStartDay).key
    val maintTotal = d.maintRecords.sumOf { it.cost ?: 0.0 }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (cars.isEmpty()) item { Hint("Não há carros elétricos ativos (Definições → Carros).") }
        cars.forEach { car ->
            val t = Totals(cycles.reversed().map { it to Calc.month(d, car, it) })
            item(key = "tot-" + car.id) {
                InfoCard(if (cars.size > 1) car.name else "Desde o início", highlight = true) {
                    StatRow("Poupança total", fmtEur(t.saving), bold = true, color = Green)
                    StatRow("Km feitos", "${t.km} km")
                    StatRow("Energia (casa + fora)", fmtKwh(t.kwhHome + t.kwhOut))
                    if (t.kwhOut > 0) Hint("Em casa ${fmtKwh(t.kwhHome)} · fora ${fmtKwh(t.kwhOut)}")
                    StatRow("Gasto em eletricidade", fmtEur(t.costAll))
                    StatRow("Teria gasto em gasóleo", fmtEur(t.diesel))
                    if (maintTotal > 0 && cars.size == 1) StatRow("Gasto em manutenção", fmtEur(maintTotal))
                }
            }
            item(key = "med-" + car.id) {
                InfoCard("Médias") {
                    StatRow("Consumo", t.kwhPer100?.let { fmtNum(it) + " kWh/100 km" } ?: "—", bold = true)
                    StatRow("Custo elétrico", t.eurPer100?.let { fmtEur(it) + " /100 km" } ?: "—")
                    StatRow("Em gasóleo seria", t.dieselPer100?.let { fmtEur(it) + " /100 km" } ?: "—")
                    if (t.n > 0) {
                        HorizontalDivider()
                        Text("Por mês (${t.n} meses completos)", fontWeight = FontWeight.SemiBold)
                        StatRow("Km", "${t.kmMonth} km")
                        StatRow("Energia", fmtKwh(t.kwhMonth))
                        StatRow("Custo elétrico", fmtEur(t.costMonth))
                        StatRow("Poupança", fmtEur(t.savingMonth), bold = true, color = Green)
                    } else {
                        Hint("As médias aparecem quando houver pelo menos um mês completo com km registados.")
                    }
                }
            }
            item(key = "tab-" + car.id) {
                InfoCard("Mês a mês") {
                    TableRow("Período", "Km", "kWh/100", "€/100", "Poupança", header = true)
                    HorizontalDivider()
                    t.months.reversed().forEach { (cy, m) ->
                        val partial = cy.key == current || m.kmInfo?.partial == true
                        TableRow(
                            cy.title.replace(" 20", " '").replace(" – ", "–") + if (partial) "*" else "",
                            m.km?.toString() ?: "—",
                            m.kwhPer100?.let { fmtNum(it) } ?: "—",
                            m.eurPer100?.let { fmtNum(it, 2) } ?: "—",
                            m.saving?.let { fmtNum(it, 0) + " €" } ?: "—",
                        )
                    }
                    Hint("* período em curso. «—» = sem km registados nesse período.")
                }
            }
        }
    }
}

@Composable
private fun TableRow(a: String, b: String, c: String, d: String, e: String, header: Boolean = false) {
    val style = if (header) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodySmall
    val w = if (header) FontWeight.SemiBold else FontWeight.Normal
    Row(Modifier.fillMaxWidth()) {
        Text(a, Modifier.weight(1.6f), style = style, fontWeight = w)
        Text(b, Modifier.weight(0.9f), style = style, fontWeight = w, textAlign = TextAlign.End)
        Text(c, Modifier.weight(1f), style = style, fontWeight = w, textAlign = TextAlign.End)
        Text(d, Modifier.weight(0.9f), style = style, fontWeight = w, textAlign = TextAlign.End)
        Text(e, Modifier.weight(1.2f), style = style, fontWeight = w, textAlign = TextAlign.End)
    }
}
