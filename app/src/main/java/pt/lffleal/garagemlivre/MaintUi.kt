@file:OptIn(ExperimentalMaterial3Api::class)

package pt.lffleal.garagemlivre

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CarRepair
import androidx.compose.material.icons.filled.DiscFull
import androidx.compose.material.icons.filled.FactCheck
import androidx.compose.material.icons.filled.OilBarrel
import androidx.compose.material.icons.filled.Receipt
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.TireRepair
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.LocalDate

/** Ícone de cada item de manutenção, pelo nome. */
fun maintIcon(name: String): androidx.compose.ui.graphics.vector.ImageVector {
    val n = name.lowercase()
    return when {
        "pneu" in n -> Icons.Filled.TireRepair
        "óleo" in n || "oleo" in n -> Icons.Filled.OilBarrel
        "travõ" in n || "travo" in n || "calço" in n || "disco" in n -> Icons.Filled.DiscFull
        "ar condicionado" in n || "bomba de calor" in n -> Icons.Filled.AcUnit
        "revis" in n -> Icons.Filled.Build
        "bateria" in n -> Icons.Filled.BatteryChargingFull
        "filtro" in n -> Icons.Filled.Air
        "escova" in n -> Icons.Filled.WaterDrop
        "inspe" in n -> Icons.Filled.FactCheck
        "seguro" in n -> Icons.Filled.Shield
        "iuc" in n -> Icons.Filled.Receipt
        "distribui" in n -> Icons.Filled.Settings
        else -> Icons.Filled.CarRepair
    }
}

@Composable
fun MaintScreen(d: AppData) {
    val cars = d.cars.filter { it.active }.ifEmpty { d.cars }
    val tabs = CarFilter.show(d)
    var carId by rememberSaveable { mutableStateOf(cars.firstOrNull()?.id ?: "") }
    if (tabs) carId = CarFilter.selected.value // "" = Total
    else if (cars.none { it.id == carId }) carId = cars.firstOrNull()?.id ?: ""
    val ids = if (carId.isBlank()) cars.map { it.id }.toSet() else setOf(carId)
    val total = carId.isBlank()
    var recordFor by remember { mutableStateOf<Pair<MaintItem, MaintRecord?>?>(null) }
    var editItem by remember { mutableStateOf<MaintItem?>(null) }
    var newItem by rememberSaveable { mutableStateOf(false) }

    val items = d.maintItems.filter { it.carId in ids }
    val dues = items.map { Calc.due(d, it) }
        .sortedWith(compareBy<Calc.Due>({ !it.overdue }, { !it.soon }, { it.daysLeft ?: Long.MAX_VALUE }))
    val records = d.maintRecords.filter { it.carId in ids }.sortedByDescending { it.date }
    val year = LocalDate.now(ZONE).year
    val yearCost = records.filter { it.date.toDate().year == year }.sumOf { it.cost ?: 0.0 }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (cars.size > 1 && !tabs) item {
            ChipChoice(cars.map { it.id }, carId, { id -> cars.first { it.id == id }.name }) { carId = it }
        }
        item {
            InfoCard(if (total) "Todos os carros" else cars.firstOrNull { it.id == carId }?.name ?: "Carro", highlight = true) {
                if (total) cars.forEach { c -> StatRow(c.name, fmtKm(Calc.latestKm(d, c.id))) }
                else StatRow("Km atuais (último registo)", fmtKm(Calc.latestKm(d, carId)))
                StatRow("Gasto em manutenção em $year", fmtEur(yearCost), bold = true)
                Hint("Toca num item para registar que foi feito; o lápis muda o nome e os intervalos.")
            }
        }
        val (soon, later) = dues.partition { it.overdue || it.soon || (it.daysLeft ?: Long.MAX_VALUE) <= 90 || (it.kmLeft ?: Int.MAX_VALUE) <= 3000 }
        for ((title, group) in listOf("Em breve" to soon, "Mais tarde" to later)) {
            if (group.isEmpty()) continue
            item(key = "h-$title") { SectionTitle(title, group.size) }
            items(group, key = { it.item.id }) { du ->
                DueRow(du, carName = if (total && cars.size > 1) cars.firstOrNull { it.id == du.item.carId }?.name else null,
                    onDone = { recordFor = du.item to null }, onEdit = { editItem = du.item })
            }
        }
        item {
            OutlinedButton(onClick = { newItem = true }) {
                Icon(Icons.Filled.Add, null); Spacer(Modifier.width(4.dp)); Text("Novo item")
            }
        }
        if (records.isNotEmpty()) item {
            Text("Histórico", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 8.dp))
        }
        items(records, key = { it.id }) { r ->
            val item = d.maintItems.firstOrNull { it.id == r.itemId }
            Card(Modifier.fillMaxWidth().clickable { if (item != null) recordFor = item to r }) {
                Column(Modifier.padding(12.dp)) {
                    Row {
                        Text(item?.name ?: "Item apagado", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                        Text(fmtEur(r.cost))
                    }
                    val parts = listOfNotNull(fmtDate(r.date), r.km?.let { fmtKm(it) }, r.place.ifBlank { null }, r.note.ifBlank { null })
                    Hint(parts.joinToString(" · "))
                }
            }
        }
    }

    recordFor?.let { (item, rec) -> RecordDialog(d, item, rec) { recordFor = null } }
    if (editItem != null || newItem) ItemDialog(carId.ifBlank { cars.firstOrNull()?.id ?: "" }, editItem) { editItem = null; newItem = false }
}

/** "A cada 2 mil km ou 24 meses (a primeira aos 36)"; inspeção pela regra legal. */
fun intervalText(i: MaintItem): String {
    if (i.rule == MaintItem.IPO) return "Inspeção periódica: aos 4 anos, depois de 2 em 2, todos os anos a partir dos 8"
    val every = listOfNotNull(i.everyKm?.let { "${fmtInt(it)} km" }, i.everyMonths?.let { "$it meses" })
    if (every.isEmpty()) return "Sem intervalo definido"
    return "A cada " + every.joinToString(" ou ") + (i.firstMonths?.let { " (a primeira aos $it meses)" } ?: "")
}

@Composable
private fun SectionTitle(title: String, count: Int) {
    Text("$title · $count", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp, start = 4.dp))
}

/** O que falta, numa frase: "daqui a 7 meses · jul. 2027" ou "faltam 21 412 km" (o que chegar primeiro). */
fun dueText(du: Calc.Due): String {
    val byKmFirst = du.kmLeft != null && (du.daysLeft == null || du.kmLeft / 50.0 < du.daysLeft)
    return when {
        du.dueDate == null && du.kmLeft == null -> "Sem prazo definido"
        byKmFirst && du.kmLeft!! <= 0 -> "Passou ${fmtInt(-du.kmLeft)} km"
        byKmFirst -> "Faltam ${fmtKm(du.kmLeft)}"
        du.daysLeft!! < 0 -> "Atrasado · era ${fmtMonthYear(du.dueDate!!)}"
        else -> relDays(du.daysLeft).replaceFirstChar { it.uppercase() } + " · " + fmtMonthYear(du.dueDate!!)
    }
}

@Composable
private fun DueRow(du: Calc.Due, carName: String?, onDone: () -> Unit, onEdit: () -> Unit) {
    // Quanto do prazo já passou (0 = acabou de ser feito, 1 = está na hora)
    val usedKm = if (du.kmLeft != null && du.item.everyKm != null) 1f - du.kmLeft.toFloat() / du.item.everyKm else null
    val usedDays = if (du.daysLeft != null && du.spanDays != null && du.spanDays > 0) 1f - du.daysLeft.toFloat() / du.spanDays else null
    val used = listOfNotNull(usedKm, usedDays).maxOrNull()?.coerceIn(0f, 1f)
    val accent = when {
        du.overdue -> Palette.Red600
        du.soon -> Palette.Amber600
        else -> MaterialTheme.colorScheme.primary
    }
    val bg = when {
        du.overdue -> MaterialTheme.colorScheme.errorContainer
        du.soon -> MaterialTheme.colorScheme.tertiaryContainer
        else -> MaterialTheme.colorScheme.surfaceContainer
    }
    Card(Modifier.fillMaxWidth().clickable(onClick = onDone), colors = CardDefaults.cardColors(containerColor = bg), shape = MaterialTheme.shapes.medium) {
        Row(Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(36.dp).clip(androidx.compose.foundation.shape.CircleShape).background(accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) { Icon(maintIcon(du.item.name), null, tint = accent, modifier = Modifier.size(20.dp)) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(du.item.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                Text(dueText(du), style = MaterialTheme.typography.bodySmall,
                    color = if (du.overdue || du.soon) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = if (du.overdue || du.soon) FontWeight.SemiBold else FontWeight.Normal)
                if (used != null) Box(
                    Modifier.fillMaxWidth().padding(top = 3.dp).height(4.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(2.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                ) {
                    Box(Modifier.fillMaxWidth(used.coerceAtLeast(0.02f)).height(4.dp)
                        .clip(androidx.compose.foundation.shape.RoundedCornerShape(2.dp)).background(accent))
                }
                val extra = listOfNotNull(carName, du.last?.let { "feito em ${fmtDate(it.date)}" })
                if (extra.isNotEmpty()) Hint(extra.joinToString(" · "))
            }
            IconButton(onClick = onEdit) { Icon(Icons.Filled.Edit, contentDescription = "Editar", modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

@Composable
private fun RecordDialog(d: AppData, item: MaintItem, rec: MaintRecord?, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var date by rememberSaveable { mutableStateOf(fmtDate(rec?.date ?: System.currentTimeMillis())) }
    var km by rememberSaveable { mutableStateOf(rec?.km?.toString() ?: Calc.latestKm(d, item.carId)?.toString() ?: "") }
    var cost by rememberSaveable { mutableStateOf((rec?.cost).str(2)) }
    var place by rememberSaveable { mutableStateOf(rec?.place ?: "") }
    var note by rememberSaveable { mutableStateOf(rec?.note ?: "") }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(item.name) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (rec == null) {
                    val du = Calc.due(d, item)
                    Hint(intervalText(item))
                    Hint("Próximo: " + dueText(du).replaceFirstChar { it.lowercase() } +
                        (du.last?.let { " · último em ${fmtDate(it.date)}" } ?: du.base?.let { " · conta desde ${fmtDate(it.toMillis())}" } ?: ""))
                }
                DateField("Data", date, { date = it })
                NumField("Km", km, { km = it.filter { c -> c.isDigit() } }, decimal = false)
                NumField("Custo (€)", cost, { cost = it })
                TextField1("Oficina / loja", place, { place = it })
                TextField1("Notas (marca, referência…)", note, { note = it })
            }
        },
        confirmButton = {
            TextButton(onClick = save@{
                val day = parseDate(date)
                if (day == null) {
                    Toast.makeText(ctx, "Data inválida.", Toast.LENGTH_LONG).show()
                    return@save
                }
                val r = MaintRecord(rec?.id ?: newId(), item.carId, item.id, day.toMillis() + 12 * 3600_000L,
                    km.toIntOrNull(), parseNum(cost), place.trim(), note.trim())
                Store.update { a -> a.copy(maintRecords = a.maintRecords.filter { it.id != r.id } + r) }
                onClose()
            }) { Text("Guardar") }
        },
        dismissButton = {
            Row {
                if (rec != null) TextButton(onClick = {
                    Store.update { a -> a.copy(maintRecords = a.maintRecords.filter { it.id != rec.id }) }
                    onClose()
                }) { Text("Apagar", color = MaterialTheme.colorScheme.error) }
                TextButton(onClick = onClose) { Text("Cancelar") }
            }
        },
    )
}

@Composable
private fun ItemDialog(carId: String, item: MaintItem?, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var name by rememberSaveable { mutableStateOf(item?.name ?: "") }
    var everyKm by rememberSaveable { mutableStateOf(item?.everyKm?.toString() ?: "") }
    var everyMonths by rememberSaveable { mutableStateOf(item?.everyMonths?.toString() ?: "") }
    var firstMonths by rememberSaveable { mutableStateOf(item?.firstMonths?.toString() ?: "") }
    val ipo = item?.rule == MaintItem.IPO
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (item == null) "Novo item" else "Editar item") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TextField1("Nome", name, { name = it })
                if (ipo) Hint(intervalText(item!!) + ". As datas contam da matrícula do carro (Definições → Carros).")
                else {
                    NumField("A cada quantos km (vazio = não conta)", everyKm, { everyKm = it.filter { c -> c.isDigit() } }, decimal = false)
                    NumField("A cada quantos meses (vazio = não conta)", everyMonths, { everyMonths = it.filter { c -> c.isDigit() } }, decimal = false)
                    NumField("A primeira vez aos quantos meses (vazio = igual)", firstMonths, { firstMonths = it.filter { c -> c.isDigit() } }, decimal = false)
                    Hint("Sem registos, o prazo conta desde o dia em que o carro chegou.")
                }
            }
        },
        confirmButton = {
            TextButton(onClick = save@{
                if (name.isBlank()) {
                    Toast.makeText(ctx, "Dá um nome ao item.", Toast.LENGTH_LONG).show()
                    return@save
                }
                val it2 = if (ipo) item!!.copy(name = name.trim()) else MaintItem(item?.id ?: newId(), item?.carId ?: carId, name.trim(),
                    everyKm.toIntOrNull()?.takeIf { it > 0 }, everyMonths.toIntOrNull()?.takeIf { it > 0 },
                    firstMonths.toIntOrNull()?.takeIf { it > 0 })
                Store.update { a -> a.copy(maintItems = a.maintItems.filter { it.id != it2.id } + it2) }
                onClose()
            }) { Text("Guardar") }
        },
        dismissButton = {
            Row {
                if (item != null) TextButton(onClick = {
                    Store.update { a ->
                        a.copy(
                            maintItems = a.maintItems.filter { it.id != item.id },
                            maintRecords = a.maintRecords.filter { it.itemId != item.id },
                        )
                    }
                    onClose()
                }) { Text("Apagar", color = MaterialTheme.colorScheme.error) }
                TextButton(onClick = onClose) { Text("Cancelar") }
            }
        },
    )
}
