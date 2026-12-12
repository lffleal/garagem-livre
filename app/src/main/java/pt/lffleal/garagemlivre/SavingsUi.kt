@file:OptIn(ExperimentalMaterial3Api::class)

package pt.lffleal.garagemlivre

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
    var showReadings by remember { mutableStateOf(false) }
    val elec = d.cars.filter { it.active && it.type == CarType.ELETRICO }
    val cycles = Cycles.all(d)
    val total = Calc.totalSaving(d)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            InfoCard("Poupança acumulada", highlight = true) {
                Text(fmtEur(total), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                val withSaving = cycles.count { cy -> elec.any { Calc.month(d, it, cy).saving != null } }
                if (withSaving > 0) Hint("Média de ${fmtEur(total / withSaving)} por mês ($withSaving meses com km registados).")
                val price = Calc.dieselNow(d.settings)
                Hint("Gasóleo de referência agora: ${price?.let { fmtNum(it, 3) + " €/L" } ?: "sem preço (Definições)"}")
                androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { kmDialog = null to null }) { Text("Registar km") }
                    androidx.compose.material3.OutlinedButton(onClick = { showReadings = true }) { Text("Leituras (${d.km.size})") }
                }
            }
        }
        if (elec.isEmpty()) item { Hint("Não há carros elétricos ativos (Definições → Carros).") }
        items(cycles, key = { it.key }) { cy ->
            CycleCard(d, cy, elec) { carId -> kmDialog = carId to null }
        }
        item {
            Hint("A poupança de cada mês compara o custo dos carregamentos com o gasóleo que o carro de referência " +
                "gastaria nos mesmos km. Cada período vai de 21 a 20, como a fatura da EDP. Podes registar os km em qualquer dia: " +
                "os km de cada período calculam-se entre leituras («estimado» quando não há leitura perto do dia 20).")
        }
    }

    kmDialog?.let { (carId, edit) -> KmDialog(d, carId, edit) { kmDialog = null } }
    if (showReadings) ReadingsDialog(d, onEdit = { r -> showReadings = false; kmDialog = r.carId to r }) { showReadings = false }
}

@Composable
private fun CycleCard(d: AppData, cy: Cycle, cars: List<Car>, onKm: (String) -> Unit) {
    val isCurrent = cy.key == Cycles.current(d.settings.cycleStartDay).key
    InfoCard("${cy.title}${if (isCurrent) " (em curso)" else ""}") {
        Hint(cy.label)
        cars.forEachIndexed { i, car ->
            if (i > 0) HorizontalDivider()
            val m = Calc.month(d, car, cy)
            if (cars.size > 1) Text(car.name, fontWeight = FontWeight.SemiBold)
            Column(Modifier.fillMaxWidth().clickable { onKm(car.id) }) {
                val ki = m.kmInfo
                val kmTxt = when {
                    ki == null -> "registar →"
                    ki.partial -> "${ki.km} km (até agora)"
                    ki.estimated -> "${ki.km} km (estimado)"
                    else -> "${ki.km} km"
                }
                StatRow("Km", kmTxt, color = if (ki == null) MaterialTheme.colorScheme.primary else Color.Unspecified)
            }
            val kwhTxt = buildString {
                append(fmtKwh(m.kwhTotal))
                if (m.kwhSolar > 0.05) append(" · ☀ ${fmtNum(m.kwhSolar)}")
                if (m.kwhOut > 0) append(" · fora ${fmtNum(m.kwhOut)}")
            }
            StatRow("Energia", kwhTxt)
            StatRow("Custo elétrico", fmtEur(m.costTotal))
            m.combustionCost?.let {
                StatRow("Em gasóleo (${fmtNum(car.refConsumption)} L/100 · ${fmtNum(m.fuelPrice ?: 0.0, 3)} €/L do mês)", fmtEur(it))
            }
            m.saving?.let { StatRow("Poupança", fmtEur(it), bold = true, color = if (it >= 0) Green else MaterialTheme.colorScheme.error) }
            if (m.eurPer100 != null) StatRow("Custo por 100 km", "${fmtEur(m.eurPer100)} · ${fmtNum(m.kwhPer100 ?: 0.0)} kWh")
            if (m.suspectMissingOutside) Hint("Poucos kWh para estes km: falta algum carregamento fora?", warn = true)
            if (m.splitEstimated && cars.size > 1) Hint("Inclui carregamentos sem carro escolhido, divididos pelos km (estimado). Escolhe o carro em Energia.", warn = true)
            if (m.missingCost) Hint("Há carregamentos sem custo (falta o preço do kWh).", warn = true)
            if (m.km != null && m.fuelPrice == null) Hint("Falta o preço do gasóleo para calcular a poupança.", warn = true)
        }
    }
}

@Composable
fun KmDialog(d: AppData, carIdIn: String?, edit: KmReading?, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val sd = d.settings.cycleStartDay
    val cars = d.cars.filter { it.active }.ifEmpty { d.cars }
    var carId by remember { mutableStateOf(edit?.carId ?: carIdIn ?: cars.firstOrNull()?.id ?: "") }
    var date by remember { mutableStateOf(fmtDate(edit?.let { Calc.kmDate(it, sd) } ?: System.currentTimeMillis())) }
    var km by remember { mutableStateOf(edit?.km?.toString() ?: "") }
    val last = d.km.filter { it.carId == carId }.maxByOrNull { Calc.kmDate(it, sd) }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (edit == null) "Registar km" else "Editar leitura") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (cars.size > 1) ChipChoice(cars.map { it.id }, carId, { id -> cars.first { it.id == id }.name }) { carId = it }
                TextField1("Data da leitura (dd/mm/aaaa)", date, { date = it })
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
