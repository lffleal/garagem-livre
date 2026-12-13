@file:OptIn(ExperimentalMaterial3Api::class)

package pt.lffleal.garagemlivre

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ElectricCar
import androidx.compose.material.icons.filled.Euro
import androidx.compose.material.icons.filled.EvStation
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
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
private class Totals(val months: List<Pair<Cycle, Calc.Agg>>) {
    private val withKm = months.filter { it.second.km != null }
    private val complete = withKm.filter { !it.second.kmPartial }
    val km = withKm.sumOf { it.second.km ?: 0 }
    val kwhHome = months.sumOf { it.second.kwhHome }
    val kwhOut = months.sumOf { it.second.kwhOut }
    val costAll = months.sumOf { it.second.costTotal }
    val diesel = withKm.sumOf { it.second.combustion ?: 0.0 }
    val saving = withKm.sumOf { it.second.saving ?: 0.0 }
    private val wKwh = withKm.sumOf { it.second.kwhTotal }
    private val wCost = withKm.sumOf { it.second.costTotal }
    /** Médias de todo o período com km (desde a primeira leitura até à última). */
    val allKwhPer100 = if (km > 0) wKwh / km * 100 else null
    val allEurPer100 = if (km > 0) wCost / km * 100 else null

    val n = complete.size
    private val cKm = complete.sumOf { it.second.km ?: 0 }
    private val cKwh = complete.sumOf { it.second.kwhTotal }
    private val cCost = complete.sumOf { it.second.costTotal }
    private val cDiesel = complete.sumOf { it.second.combustion ?: 0.0 }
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
fun SummaryScreen(d: AppData, onNav: (String) -> Unit) {
    val elec = d.cars.filter { it.active && it.type == CarType.ELETRICO }
    val cars = CarFilter.cars(d)
    val cycles = Cycles.all(d)
    val current = Cycles.current(d.settings.cycleStartDay).key
    val t = Totals(cycles.reversed().map { it to Calc.agg(d, cars, it) })
    var kmOpen by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (cars.isEmpty()) {
            item { Hint("Não há carros elétricos ativos (Definições → Carros).") }
            return@LazyColumn
        }
        // Cabeçalho do carro (toca para trocar de carro / total, quando há mais de um)
        item {
            val one = cars.singleOrNull()
            val km = one?.let { Calc.latestKm(d, it.id) }
            Box {
                Row(
                    Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
                        .clickable(enabled = elec.size > 1) { menu = true }.padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.ElectricCar, null, tint = MaterialTheme.colorScheme.onPrimaryContainer) }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(one?.name ?: "Todos os carros", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        val sub = listOfNotNull(
                            km?.let { "${fmtInt(it)} km" },
                            one?.since?.takeIf { it > 0 }?.let { "desde ${fmtDate(it)}" },
                        ).joinToString(" · ")
                        if (sub.isNotBlank()) Hint(sub)
                    }
                    if (elec.size > 1) Icon(Icons.Filled.ExpandMore, null)
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Todos os carros") }, onClick = { CarFilter.selected.value = ""; menu = false })
                    elec.forEach { c ->
                        DropdownMenuItem(text = { Text(c.name) }, onClick = { CarFilter.selected.value = c.id; menu = false })
                    }
                }
            }
        }
        // Destaque: poupança
        item {
            Card(
                Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
            ) {
                Column(Modifier.padding(20.dp)) {
                    Text("Já poupaste", color = MaterialTheme.colorScheme.onPrimaryContainer, style = MaterialTheme.typography.bodyMedium)
                    Text(fmtEur0(t.saving), color = MaterialTheme.colorScheme.onPrimaryContainer,
                        style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.SemiBold)
                    val ref = cars.singleOrNull()?.refName?.substringBefore("(")?.trim()?.takeIf { it.isNotBlank() }
                    Text(
                        if (t.n > 0) "≈ ${fmtEur0(t.savingMonth)} por mês" + (ref?.let { " face ao $it" } ?: "")
                        else "Regista os km para ver a poupança de cada mês.",
                        color = MaterialTheme.colorScheme.onPrimaryContainer, style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
        // 4 indicadores
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (t.n > 0) "Médias dos ${t.n} meses completos" else "Médias",
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Tile(Icons.Filled.Bolt, "Consumo", t.kwhPer100?.let { fmtNum(it) } ?: "—", "kWh/100", Modifier.weight(1f))
                    Tile(Icons.Filled.Euro, "Custo", t.eurPer100?.let { fmtNum(it, 2) + " €" } ?: "—", "/100 km", Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Tile(Icons.Filled.LocalGasStation, "Em gasóleo", t.dieselPer100?.let { fmtNum(it, 1) + " €" } ?: "—", "/100 km", Modifier.weight(1f))
                    Tile(Icons.Filled.Speed, "Por mês", if (t.n > 0) fmtInt(t.kmMonth) else "—", "km", Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Tile(Icons.Filled.EvStation, "Energia por mês", if (t.n > 0) fmtNum(t.kwhMonth, 0) else "—", "kWh", Modifier.weight(1f))
                    Tile(Icons.Filled.Euro, "Gasto por mês", if (t.n > 0) fmtNum(t.costMonth, 0) + " €" else "—", "eletricidade", Modifier.weight(1f))
                }
            }
        }
        // Consumo semanal pela bateria (ligar/desligar com % e km)
        val weeks = Plugs.weeks(d, cars.singleOrNull()?.id).take(6)
        if (weeks.isNotEmpty()) item {
            InfoCard("Consumo por semana") {
                Hint("Pela bateria (% e km ao ligar e desligar), como no painel do carro.")
                weeks.forEach { w ->
                    val end = w.monday.plusDays(6)
                    StatRow(
                        "${w.monday.dayOfMonth}–${fmtDate(end.toMillis()).substring(0, 5)}",
                        "${fmtInt(w.km)} km · ${fmtNum(w.per100)} kWh/100",
                    )
                }
            }
        }
        // Desde o início (0 km) até à última leitura
        item {
            InfoCard("Desde o início") {
                val since = cars.singleOrNull()?.since?.takeIf { it > 0 }
                if (since != null) Hint("De ${fmtDate(since)} até hoje")
                StatRow("Km feitos", "${fmtInt(t.km)} km")
                StatRow("Energia", fmtKwh(t.kwhHome + t.kwhOut) + if (t.kwhOut > 0) " · fora ${fmtNum(t.kwhOut)}" else "")
                StatRow("Consumo médio", t.allKwhPer100?.let { fmtNum(it) + " kWh/100 km" } ?: "—")
                StatRow("Gasto em eletricidade", fmtEur(t.costAll))
                StatRow("Custo médio", t.allEurPer100?.let { fmtEur(it) + " /100 km" } ?: "—")
                StatRow("Teria gasto em gasóleo", fmtEur(t.diesel))
                StatRow("Poupança", fmtEur(t.saving), bold = true, color = Green)
            }
        }
        // Gráfico da poupança por mês
        item {
            val bars = t.months.takeLast(6).map { (cy, m) -> Triple(cy, m.saving ?: 0.0, cy.key == current || m.kmPartial) }
            if (bars.any { it.second > 0 }) InfoCard("Poupança por mês") {
                val max = bars.maxOf { it.second }.coerceAtLeast(1.0)
                Row(Modifier.fillMaxWidth().height(120.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
                    bars.forEach { (_, v, partial) ->
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            if (v > 0) Text(fmtNum(v, 0), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Box(
                                Modifier.fillMaxWidth().height((96 * (v / max)).coerceAtLeast(3.0).dp)
                                    .clip(RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp, bottomStart = 3.dp, bottomEnd = 3.dp))
                                    .background(if (partial) Palette.Teal100 else Palette.Teal200),
                            )
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    bars.forEach { (cy, _, partial) ->
                        Text(cy.end.month.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale("pt", "PT"))
                            .replace(".", "").replaceFirstChar { it.uppercase() } + if (partial) "*" else "",
                            Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        // Ações rápidas
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { kmOpen = true }, modifier = Modifier.weight(1f).height(52.dp), shape = MaterialTheme.shapes.medium) {
                    Icon(Icons.Filled.Speed, null); Spacer(Modifier.width(6.dp)); Text("Registar km")
                }
                OutlinedButton(onClick = { Incoming.openOutside.value = true; onNav("energia") }, modifier = Modifier.weight(1f).height(52.dp), shape = MaterialTheme.shapes.medium) {
                    Icon(Icons.Filled.EvStation, null); Spacer(Modifier.width(6.dp)); Text("Carregar fora")
                }
            }
        }
        // Próxima manutenção
        val next = d.maintItems.filter { i -> cars.any { it.id == i.carId } }.map { Calc.due(d, it) }
            .filter { it.kmLeft != null || it.daysLeft != null }
            .minByOrNull { du -> minOf(du.kmLeft?.let { it / 50.0 } ?: Double.MAX_VALUE, du.daysLeft?.toDouble() ?: Double.MAX_VALUE) }
        if (next != null) item {
            val txt = buildString {
                append(next.item.name)
                when {
                    next.overdue -> append(" — já passou")
                    next.kmLeft != null && (next.daysLeft == null || next.kmLeft / 50.0 < next.daysLeft) -> append(" daqui a ${fmtInt(next.kmLeft)} km")
                    next.daysLeft != null -> append(" daqui a ${next.daysLeft} dias")
                }
            }
            Row(
                Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
                    .background(if (next.overdue) Palette.Red50 else Palette.Amber50)
                    .clickable { onNav("manutencao") }.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(maintIcon(next.item.name), null, tint = if (next.overdue) Palette.Red600 else Palette.Amber600)
                Spacer(Modifier.width(10.dp))
                Text(txt, Modifier.weight(1f), color = if (next.overdue) Palette.Red600 else Palette.Amber800, style = MaterialTheme.typography.bodyMedium)
                Icon(Icons.Filled.ChevronRight, null, tint = Palette.Amber600)
            }
        }
        // Tabela
        item {
            InfoCard("Mês a mês") {
                TableRow("Período", "Km", "kWh/100", "€/100", "Poupança", header = true)
                HorizontalDivider()
                t.months.reversed().forEach { (cy, m) ->
                    val partial = cy.key == current || m.kmPartial
                    TableRow(
                        cy.title.replace(" 20", " '").replace(" – ", "–") + if (partial) "*" else "",
                        m.km?.toString() ?: "—",
                        m.kwhPer100?.let { fmtNum(it) } ?: "—",
                        m.eurPer100?.let { fmtNum(it, 2) } ?: "—",
                        m.saving?.let { fmtNum(it, 0) + " €" } ?: "—",
                    )
                }
                Hint("* período em curso: conta só até à última leitura de km. «—» = sem km registados nesse período.")
            }
        }
    }

    if (kmOpen) KmDialog(d, cars.singleOrNull()?.id, null) { kmOpen = false }
}

@Composable
private fun Tile(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, value: String, unit: String, modifier: Modifier) {
    Column(
        modifier.clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceContainer).padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(4.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(4.dp))
            Text(unit, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 3.dp))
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
