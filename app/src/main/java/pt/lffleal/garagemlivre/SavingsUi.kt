@file:OptIn(ExperimentalMaterial3Api::class)

package pt.lffleal.garagemlivre

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.LocalDate

@Composable
fun SavingsScreen(d: AppData) {
    var kmDialog by remember { mutableStateOf<Pair<String?, KmReading?>?>(null) } // (carId, leitura a editar)
    var showReadings by rememberSaveable { mutableStateOf(false) }
    var tripDialog by remember { mutableStateOf<Trip?>(null) }
    var newTrip by rememberSaveable { mutableStateOf(false) }
    val cars = CarFilter.cars(d)
    val cycles = Cycles.all(d)
    val aggs = remember(d, cars, cycles) { cycles.map { it to Calc.agg(d, cars, it) } }
    val total = aggs.sumOf { it.second.saving ?: 0.0 }
    val withSaving = aggs.count { it.second.saving != null && !it.second.kmPartial }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Card(
                Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
            ) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val on = MaterialTheme.colorScheme.onPrimaryContainer
                    Text("Poupança acumulada", color = on, style = MaterialTheme.typography.bodyMedium)
                    Text(fmtEur(total), color = on, style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.SemiBold)
                    if (withSaving > 0) {
                        val complete = aggs.filter { it.second.saving != null && !it.second.kmPartial }.sumOf { it.second.saving ?: 0.0 }
                        Text("≈ ${fmtEur0(complete / withSaving)} por mês ($withSaving meses completos)", color = on, style = MaterialTheme.typography.bodySmall)
                    }
                    val price = Calc.dieselNow(d.settings)
                    Text("Gasóleo de referência hoje: ${price?.let { fmtNum(it, 3) + " €/L" } ?: "sem preço"}", color = on,
                        style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { kmDialog = cars.singleOrNull()?.id to null }) { Text("Registar km") }
                        androidx.compose.material3.OutlinedButton(onClick = { showReadings = true }) { Text("Leituras (${d.km.size})") }
                    }
                }
            }
        }
        if (cars.isEmpty()) item { Hint("Não há carros elétricos ativos (Definições → Carros).") }
        items(aggs, key = { it.first.key }) { (cy, a) ->
            CycleCard(d, cy, a) { kmDialog = cars.singleOrNull()?.id to null }
        }
        item { TripsCard(d) { t -> if (t == null) newTrip = true else tripDialog = t } }
        item {
            Hint("Cada período vai de ${cyclePeriod(d.settings.cycleStartDay)}, como a fatura da eletricidade, e compara o que gastaste em eletricidade com o gasóleo " +
                "que o carro antigo gastaria nos mesmos km. «≈» = km estimados entre leituras. Toca nos km para registar uma leitura.")
        }
    }

    kmDialog?.let { (carId, edit) -> KmDialog(d, carId, edit) { kmDialog = null } }
    if (newTrip || tripDialog != null) TripDialog(d, tripDialog) { newTrip = false; tripDialog = null }
    if (showReadings) ReadingsDialog(d, onEdit = { r -> showReadings = false; kmDialog = r.carId to r }) { showReadings = false }
}

@Composable
private fun CycleCard(d: AppData, cy: Cycle, m: Calc.Agg, onKm: () -> Unit) {
    val isCurrent = cy.key == Cycles.current(d.settings.cycleStartDay).key
    Card(
        Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(cy.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Hint(cy.label + if (isCurrent) " · em curso" else "")
                }
                m.saving?.let { v ->
                    Box(
                        Modifier.clip(RoundedCornerShape(50)).background(if (v >= 0) Palette.Teal50 else Palette.Red50)
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text((if (v >= 0) "+" else "") + fmtEur0(v), color = if (v >= 0) Palette.Teal800 else Palette.Red600,
                            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                }
            }
            // Gasóleo vs elétrico
            val diesel = m.combustion
            if (diesel != null && diesel > 0) {
                val maxV = maxOf(diesel, m.costTotal).coerceAtLeast(0.01)
                CompareBar("Gasóleo", diesel, maxV, Palette.Amber600)
                CompareBar("Elétrico", m.costTotal, maxV, Palette.Teal400)
            } else {
                Text("Elétrico: ${fmtEur(m.costTotal)}", style = MaterialTheme.typography.bodyMedium)
            }
            // Indicadores
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val kmTxt = when {
                    m.km == null -> "km?"
                    m.kmPartial -> "${fmtInt(m.km)} km*"
                    m.kmEstimated -> "≈${fmtInt(m.km)} km"
                    else -> "${fmtInt(m.km)} km"
                }
                Pill(kmTxt, Modifier.weight(1f).clickable { onKm() })
                Pill(m.kwhPer100?.let { fmtNum(it) + " kWh/100" } ?: "— kWh/100", Modifier.weight(1f))
                Pill(m.eurPer100?.let { fmtNum(it, 2) + " €/100" } ?: "— €/100", Modifier.weight(1f))
            }
            val kwhTxt = buildString {
                append(fmtKwh(m.kwhTotal))
                if (m.kwhSolar > 0.05) append(" · ☀ ${fmtNum(m.kwhSolar)}")
                if (m.kwhOut > 0) append(" · fora ${fmtNum(m.kwhOut)}")
                m.fuelPrice?.let { append(" · gasóleo ${fmtNum(it, 3)} €/L") }
            }
            Hint(kwhTxt)
            if (m.kmPartial) Hint("* até à última leitura de km.")
            if (m.km == null) Hint("Regista os km para ver a poupança deste período.", warn = true)
            if (m.suspect) Hint("Poucos kWh para estes km: falta algum carregamento fora?", warn = true)
            if (m.split) Hint("Inclui carregamentos sem carro escolhido, divididos pelos km (estimado).", warn = true)
            if (m.missingCost) Hint("Há carregamentos sem custo (falta o preço do kWh).", warn = true)
            if (m.km != null && m.fuelPrice == null) Hint("Falta o preço do gasóleo para calcular a poupança.", warn = true)
        }
    }
}

@Composable
private fun CompareBar(label: String, v: Double, max: Double, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(72.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Box(Modifier.weight(1f).height(14.dp)) {
            Box(Modifier.fillMaxWidth((v / max).toFloat().coerceIn(0.02f, 1f)).height(14.dp).clip(RoundedCornerShape(7.dp)).background(color))
        }
        Text(fmtEur(v), Modifier.width(84.dp), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
            textAlign = androidx.compose.ui.text.style.TextAlign.End)
    }
}

@Composable
private fun Pill(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier.clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold) }
}

@Composable
fun KmDialog(d: AppData, carIdIn: String?, edit: KmReading?, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val sd = d.settings.cycleStartDay
    val cars = d.cars.filter { it.active }.ifEmpty { d.cars }
    var carId by rememberSaveable { mutableStateOf(edit?.carId ?: carIdIn ?: cars.firstOrNull()?.id ?: "") }
    var date by rememberSaveable { mutableStateOf(fmtDate(edit?.let { Calc.kmDate(it, sd) } ?: System.currentTimeMillis())) }
    var km by rememberSaveable { mutableStateOf(edit?.km?.toString() ?: "") }
    val last = d.km.filter { it.carId == carId }.maxByOrNull { Calc.kmDate(it, sd) }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (edit == null) "Registar km" else "Editar leitura") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (cars.size > 1) ChipChoice(cars.map { it.id }, carId, { id -> cars.first { it.id == id }.name }) { carId = it }
                DateField("Data da leitura", date, { date = it })
                NumField("Conta-quilómetros (km)", km, { km = it.filter { c -> c.isDigit() } }, decimal = false)
                last?.let { Hint("Última leitura: ${it.km} km a ${fmtDate(Calc.kmDate(it, sd))}.") }
                Hint("Para os meses desde a compra, regista também os km da entrega (ex.: 21/07/2026).")
            }
        },
        confirmButton = {
            TextButton(onClick = save@{
                val v = km.toIntOrNull()
                val day = parseDate(date)
                if (v == null || v < 0 || day == null) {
                    Toast.makeText(ctx, "Confirma a data e os km.", Toast.LENGTH_LONG).show()
                    return@save
                }
                val ms = day.toMillis() + 20 * 3600_000L
                val r = KmReading(edit?.id ?: newId(), carId, "", ms, v)
                Store.update { a ->
                    // Uma leitura por carro e por dia: a nova substitui a desse dia.
                    a.copy(km = a.km.filter { it.id != r.id && !(it.carId == carId && Calc.kmDate(it, sd).toDate() == day) } + r)
                }
                onClose()
            }) { Text("Guardar") }
        },
        dismissButton = {
            if (edit != null) TextButton(onClick = {
                Store.update { a -> a.copy(km = a.km.filter { it.id != edit.id }) }
                onClose()
            }) { Text("Apagar", color = MaterialTheme.colorScheme.error) }
            else TextButton(onClick = onClose) { Text("Cancelar") }
        },
    )
}

@Composable
private fun ReadingsDialog(d: AppData, onEdit: (KmReading) -> Unit, onClose: () -> Unit) {
    val sd = d.settings.cycleStartDay
    val list = d.km.sortedByDescending { Calc.kmDate(it, sd) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Leituras de km") },
        text = {
            Column(
                Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (list.isEmpty()) Hint("Ainda não há leituras.")
                list.forEach { r ->
                    val car = d.cars.firstOrNull { it.id == r.carId }?.name ?: ""
                    Column(Modifier.fillMaxWidth().clickable { onEdit(r) }) {
                        StatRow(fmtDate(Calc.kmDate(r, sd)), "${r.km} km")
                        if (d.cars.size > 1) Hint(car)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Fechar") } },
    )
}


/**
 * Viagens longas: os km de cada viagem ficam nesses dias, e o resto dos km entre duas leituras reparte-se
 * pelos outros dias. Assim os meses com viagens não "emprestam" km aos meses vizinhos.
 */
@Composable
private fun TripsCard(d: AppData, onOpen: (Trip?) -> Unit) {
    val cars = d.cars.associateBy { it.id }
    InfoCard("Viagens longas") {
        Hint("Os km de cada viagem contam nesses dias. O resto dos km entre duas leituras reparte-se pelos outros dias.")
        if (d.trips.isEmpty()) Hint("Nenhuma viagem registada.")
        d.trips.sortedByDescending { it.from }.forEach { t ->
            val days = if (t.from == t.to) fmtDate(t.from) else "${fmtDate(t.from)} a ${fmtDate(t.to)}"
            Column(Modifier.fillMaxWidth().clickable { onOpen(t) }.padding(vertical = 4.dp)) {
                StatRow(t.name.ifBlank { "Viagem" }, "${fmtInt(t.km)} km")
                Hint(days + if (cars.size > 1) " · ${cars[t.carId]?.name ?: ""}" else "")
            }
        }
        androidx.compose.material3.OutlinedButton(onClick = { onOpen(null) }) { Text("Nova viagem") }
    }
}

@Composable
private fun TripDialog(d: AppData, edit: Trip?, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val cars = d.cars.filter { it.active }.ifEmpty { d.cars }
    var name by rememberSaveable { mutableStateOf(edit?.name ?: "") }
    var carId by rememberSaveable { mutableStateOf(edit?.carId ?: CarFilter.cars(d).singleOrNull()?.id ?: cars.firstOrNull()?.id ?: "") }
    var from by rememberSaveable { mutableStateOf(edit?.let { fmtDate(it.from) } ?: "") }
    var to by rememberSaveable { mutableStateOf(edit?.let { fmtDate(it.to) } ?: "") }
    var km by rememberSaveable { mutableStateOf(edit?.km?.toString() ?: "") }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (edit == null) "Nova viagem" else "Editar viagem") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TextField1("Nome (ex.: Algarve)", name, { name = it })
                if (cars.size > 1) ChipChoice(cars.map { it.id }, carId, { id -> cars.first { it.id == id }.name }) { carId = it }
                DateField("Primeiro dia", from, { from = it; if (to.isBlank()) to = it })
                DateField("Último dia", to, { to = it })
                NumField("Km da viagem (aproximados)", km, { km = it.filter { c -> c.isDigit() } }, decimal = false)
            }
        },
        confirmButton = {
            TextButton(onClick = save@{
                val a = parseDate(from)
                val b = parseDate(to) ?: a
                val k = km.toIntOrNull()
                if (a == null || b == null || k == null || k <= 0 || carId.isBlank()) {
                    Toast.makeText(ctx, "Confirma as datas e os km.", Toast.LENGTH_LONG).show()
                    return@save
                }
                if (b.isBefore(a)) {
                    Toast.makeText(ctx, "O último dia é antes do primeiro.", Toast.LENGTH_LONG).show()
                    return@save
                }
                val t = Trip(edit?.id ?: newId(), carId, name.trim(), a.toMillis(), b.toMillis(), k)
                Store.update { s -> s.copy(trips = s.trips.filter { it.id != t.id } + t) }
                onClose()
            }) { Text("Guardar") }
        },
        dismissButton = {
            if (edit != null) TextButton(onClick = {
                Store.update { s -> s.copy(trips = s.trips.filter { it.id != edit.id }) }
                onClose()
            }) { Text("Apagar", color = MaterialTheme.colorScheme.error) }
            else TextButton(onClick = onClose) { Text("Cancelar") }
        },
    )
}
