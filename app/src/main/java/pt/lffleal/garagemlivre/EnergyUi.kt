@file:OptIn(ExperimentalMaterial3Api::class)

package pt.lffleal.garagemlivre

import android.widget.Toast
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

@Composable
fun EnergyScreen(d: AppData) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var editOut by remember { mutableStateOf<Session?>(null) }
    var addOut by rememberSaveable { mutableStateOf(false) }
    var detail by remember { mutableStateOf<Session?>(null) }

    var open by remember { mutableStateOf(setOf<String>()) }
    var src by rememberSaveable { mutableStateOf("todos") } // todos / casa / fora
    fun pick(x: Session) = CarFilter.matches(d, x) && when (src) { "casa" -> x.source != "FORA"; "fora" -> x.source == "FORA"; else -> true }
    val sd = d.settings.cycleStartDay
    val current = Cycles.current(sd).key
    val elec = d.cars.filter { it.active && it.type == CarType.ELETRICO }
    val cycles = Cycles.all(d)
    // Carregamentos de cada período (já filtrados e ordenados), só refeitos quando os dados ou os filtros mudam.
    val byCycle = remember(d, cycles, src, CarFilter.selected.value) {
        cycles.associate { cy -> cy.key to Calc.sessionsIn(d, cy).filter { pick(it) }.sortedByDescending { it.start } }
    }
    val maxKwh = byCycle.values.maxOfOrNull { l -> l.sumOf { it.kwh } }?.coerceAtLeast(1.0) ?: 1.0

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(
                    enabled = !busy,
                    onClick = {
                        busy = true
                        scope.launch {
                            val msg = withContext(Dispatchers.IO) { Sync.run(ctx) }
                            busy = false
                            Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
                        }
                    },
                ) {
                    if (busy) CircularProgressIndicator(Modifier.width(18.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Filled.Sync, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Sincronizar V2C")
                }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = { addOut = true }) {
                    Icon(Icons.Filled.Add, null)
                    Spacer(Modifier.width(4.dp))
                    Text("Fora")
                }
            }
        }
        // Carregamentos à espera que se escolha o carro
        val elecCars = d.cars.filter { it.active && it.type == CarType.ELETRICO }
        val toAsk = d.sessions.filter { !it.assigned && it.source != "FORA" && System.currentTimeMillis() - it.start < 14 * 86_400_000L }
            .sortedByDescending { it.start }
        if (toAsk.isNotEmpty() && elecCars.isNotEmpty()) item(key = "por-escolher") {
            Card(
                Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = Palette.Amber50),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Que carro carregou?", fontWeight = FontWeight.SemiBold, color = Palette.Amber800)
                    toAsk.forEach { x ->
                        Text("${fmtDateTime(x.start)} · ${fmtKwh(x.kwh)}", color = Palette.Amber800, style = MaterialTheme.typography.bodyMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            elecCars.forEach { c ->
                                OutlinedButton(onClick = {
                                    Store.update { a -> a.copy(sessions = a.sessions.map { if (it.id == x.id) it.copy(carId = c.id, assigned = true) else it }) }
                                }) { Text(c.name) }
                            }
                        }
                    }
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("todos" to "Todos", "casa" to "Casa (V2C)", "fora" to "Fora").forEach { (k, l) ->
                    androidx.compose.material3.FilterChip(selected = src == k, onClick = { src = k }, label = { Text(l) })
                }
            }
        }
        item {
            if (d.settings.lastSync > 0) Hint("Última sincronização ${fmtDateTime(d.settings.lastSync)}: ${d.settings.lastSyncMsg}")
            else if (d.settings.apiKey.isBlank()) Hint("Põe o token da V2C em Definições para ver os carregamentos.", warn = true)
        }
        if (byCycle.values.all { it.isEmpty() }) item {
            Hint(if (src == "fora") "Ainda não há carregamentos fora. Toca em «Fora» para ler prints ou registar à mão." else "Ainda não há carregamentos.")
        }
        cycles.forEach { cy ->
            val list = byCycle[cy.key] ?: emptyList()
            if (list.isEmpty() && (cy.key != current || src == "fora")) return@forEach
            val isOpen = cy.key in open
            item(key = "cy-" + cy.key) {
                PeriodCard(cy, list, d, isOpen, cy.key == current, maxKwh) {
                    open = if (isOpen) open - cy.key else open + cy.key
                }
            }
            if (isOpen) items(list, key = { it.id }) { s ->
                SessionRow(s, d, showCar = elec.size > 1 || d.settings.askCarAlways) {
                    if (s.source == "FORA") editOut = s else detail = s
                }
            }
        }
    }

    if (addOut || editOut != null || Incoming.openOutside.value) {
        OutsideDialog(d, editOut, onClose = {
            addOut = false; editOut = null; Incoming.openOutside.value = false
        })
    }
    if (Importer.running.value) AlertDialog(
        onDismissRequest = {},
        title = { Text("A ler os prints") },
        text = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.width(22.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(12.dp))
                Text(Importer.progress.value)
            }
        },
        confirmButton = {},
    )
    Importer.result.value?.let { r -> ImportResultDialog(r, d) { Importer.result.value = null } }
    detail?.let { s -> SessionDetail(s, d) { detail = null } }
}

/** Cartão de um período (do dia de início ao dia anterior do mês seguinte): totais; ao tocar abre/fecha a lista de carregamentos. */
@Composable
private fun PeriodCard(cy: Cycle, list: List<Session>, d: AppData, isOpen: Boolean, isCurrent: Boolean, maxKwh: Double, onClick: () -> Unit) {
    val home = list.filter { it.source != "FORA" }
    val out = list.filter { it.source == "FORA" }
    val kwh = list.sumOf { it.kwh }
    val sun = home.sumOf { it.kwhSolar ?: 0.0 }
    val cost = list.sumOf { Calc.cost(it, d.settings).cost ?: 0.0 }
    Card(
        Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = MaterialTheme.shapes.large,
        colors = if (isCurrent) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
        else CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(cy.title + if (isCurrent) " (em curso)" else "", style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text(fmtEur(cost), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            val outKwh = out.sumOf { it.kwh }
            val grid = (kwh - sun - outKwh).coerceAtLeast(0.0)
            Text(fmtKwh(kwh), style = MaterialTheme.typography.bodyLarge)
            // Barra: energia do período face ao período com mais energia, dividida em rede / sol / fora.
            val total = (kwh / maxKwh).toFloat().coerceIn(0.02f, 1f)
            val segs = listOf(grid to MaterialTheme.colorScheme.primary, sun to Palette.Sun, outKwh to Palette.Out).filter { it.first > 0.05 }
            Row(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
                Row(Modifier.fillMaxWidth(total).height(10.dp)) {
                    segs.forEach { (v, c) -> Box(Modifier.weight((v / kwh).toFloat().coerceAtLeast(0.001f)).fillMaxHeight().background(c)) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Legend(MaterialTheme.colorScheme.primary, "rede ${fmtKwh(grid)}")
                if (sun > 0.05) Legend(Palette.Sun, "sol ${fmtKwh(sun)}")
                if (outKwh > 0.05) Legend(Palette.Out, "fora ${fmtKwh(outKwh)}")
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Hint("${list.size} ${if (list.size == 1) "carregamento" else "carregamentos"} · ${cy.label}")
                Spacer(Modifier.weight(1f))
                Icon(if (isOpen) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = if (isOpen) "Fechar" else "Ver",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun Legend(color: androidx.compose.ui.graphics.Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(androidx.compose.foundation.shape.CircleShape).background(color))
        Spacer(Modifier.width(4.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SessionRow(s: Session, d: AppData, showCar: Boolean, onClick: () -> Unit) {
    val c = Calc.cost(s, d.settings)
    Card(
        Modifier.fillMaxWidth().padding(start = 12.dp).clickable(onClick = onClick),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (s.source == "FORA" && s.end == s.start) fmtDate(s.start) else fmtDateTime(s.start),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                Text(fmtEur(c.cost), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            val dur = (s.end - s.start) / 60000
            val parts = mutableListOf(fmtKwh(s.kwh))
            s.kwhSolar?.takeIf { it > 0.05 }?.let { parts.add("sol ${fmtKwh(it)}") }
            if (s.source == "FORA") parts.add("fora" + (if (s.note.isNotBlank()) " · ${s.note}" else "") + (if (s.photo.isNotBlank()) " · 📷" else ""))
            else if (dur > 0) parts.add("${dur / 60}h${(dur % 60).toString().padStart(2, '0')}")
            if (showCar) {
                if (!s.assigned && s.source != "FORA") parts.add("carro por escolher")
                else d.cars.firstOrNull { it.id == s.carId }?.let { parts.add(it.name) }
            }
            Text(parts.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
            Hint(c.how)
        }
    }
}

@Composable
private fun SessionDetail(s: Session, d: AppData, onClose: () -> Unit) {
    val elec = d.cars.filter { it.type == CarType.ELETRICO }
    var carId by rememberSaveable { mutableStateOf(s.carId) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Carregamento de ${fmtDateTime(s.start)}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                StatRow("Energia", fmtKwh(s.kwh))
                StatRow("Do sol", fmtKwh(s.kwhSolar))
                StatRow("Da rede", s.kwhSolar?.let { fmtKwh(s.kwh - it) } ?: "—")
                StatRow("Custo (V2C)", fmtEur(s.v2cCost))
                StatRow("Custo (app)", fmtEur(Calc.cost(s, d.settings).cost), bold = true)
                StatRow("Fim", fmtDateTime(s.end))
                if (elec.size > 1 || d.settings.askCarAlways) {
                    Text("Carro", fontWeight = FontWeight.SemiBold)
                    ChipChoice(elec.map { it.id }, carId, { id -> elec.first { it.id == id }.name }) { carId = it }
                }
                if (s.raw.isNotBlank()) {
                    Text("Dados da V2C", fontWeight = FontWeight.SemiBold)
                    Text(s.raw, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState()))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (carId != s.carId || !s.assigned) Store.update { a ->
                    a.copy(sessions = a.sessions.map { if (it.id == s.id) it.copy(carId = carId, assigned = true) else it })
                }
                onClose()
            }) { Text("OK") }
        },
    )
}

@Composable
private fun ImportResultDialog(r: Importer.Result, d: AppData, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val many = d.cars.count { it.active && it.type == CarType.ELETRICO } > 1
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (r.added.isEmpty()) "Nada de novo" else "${r.added.size} carregamento${if (r.added.size == 1) "" else "s"} registado${if (r.added.size == 1) "" else "s"}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                r.added.forEach { s ->
                    Column {
                        Text("${fmtDateTime(s.start)} · ${fmtNum(s.kwh, 2)} kWh · ${fmtEur(s.manualCost)}", fontWeight = FontWeight.SemiBold)
                        if (s.note.isNotBlank()) Text(s.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (r.dupes > 0) Hint("${r.dupes} já estava${if (r.dupes == 1) "" else "m"} registado${if (r.dupes == 1) "" else "s"} (não repeti).")
                if (r.failed > 0) Hint("Em ${r.failed} ficheiro${if (r.failed == 1) "" else "s"} não encontrei carregamentos. Esses regista-os à mão em «Fora».", warn = true)
                if (r.added.isNotEmpty()) Hint(if (many) "Ficaram no primeiro carro; para mudar, toca no carregamento." else "Para corrigir algum, toca nele na lista.")
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("OK") } },
        dismissButton = {
            if (r.added.isNotEmpty()) TextButton(onClick = { Importer.undo(ctx, r); onClose() }) { Text("Anular") }
        },
    )
}

@Composable
private fun OutsideDialog(d: AppData, edit: Session?, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val elec = d.cars.filter { it.active && it.type == CarType.ELETRICO }.ifEmpty { d.cars }
    var date by rememberSaveable { mutableStateOf(fmtDate(edit?.start ?: System.currentTimeMillis())) }
    var kwh by rememberSaveable { mutableStateOf((edit?.kwh).str(1)) }
    var eur by rememberSaveable { mutableStateOf((edit?.manualCost).str(2)) }
    var note by rememberSaveable { mutableStateOf(edit?.note ?: "") }
    var carId by rememberSaveable { mutableStateOf(edit?.carId ?: elec.firstOrNull()?.id ?: "") }
    var photo by rememberSaveable { mutableStateOf(edit?.photo ?: "") }
    var reading by remember { mutableStateOf(false) }
    var readMsg by rememberSaveable { mutableStateOf("") }
    var showPhoto by rememberSaveable { mutableStateOf(false) }
    val original = edit?.photo ?: ""

    fun useImage(uri: Uri) {
        val name = Receipt.save(ctx, uri)
        if (name == null) { readMsg = "Não consegui abrir a imagem."; return }
        if (photo.isNotBlank() && photo != original) Receipt.release(ctx, photo)
        photo = name
        reading = true
        readMsg = "A ler…"
        Receipt.read(ctx, name) { r, _ ->
            reading = false
            r.kwh?.let { kwh = fmtNum(it, 2) }
            r.eur?.let { eur = fmtNum(it, 2) }
            r.date?.let { date = fmtDate(it.toMillis()) }
            if (r.operator != null && note.isBlank()) note = r.operator
            val found = listOfNotNull(r.kwh?.let { "kWh" }, r.eur?.let { "€" }, r.date?.let { "data" }, r.operator?.let { "operador" })
            readMsg = if (found.isEmpty()) "Não reconheci os valores. Preenche à mão; a imagem fica guardada."
            else "Li: ${found.joinToString(", ")}. Confirma antes de guardar."
        }
    }

    // Abre imagens (prints) e PDFs (faturas) — da galeria, dos Transferências ou do Drive.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) useImage(uri) }
    // Novo registo: escolhe vários prints/PDFs e a app regista sozinha todos os carregamentos que lá encontrar.
    val many = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) { onClose(); Importer.start(ctx, uris) }
    }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (edit == null) "Carregamento fora" else "Editar carregamento") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (edit == null) Button(onClick = { many.launch(arrayOf("image/*", "application/pdf")) }) { Text("Ler prints ou PDF") }
                    else OutlinedButton(enabled = !reading, onClick = {
                        picker.launch(arrayOf("image/*", "application/pdf"))
                    }) { Text(if (photo.isBlank()) "Ler print ou PDF" else "Trocar") }
                    if (photo.isNotBlank()) TextButton(onClick = { showPhoto = true }) { Text("Ver") }
                    if (reading) CircularProgressIndicator(Modifier.width(18.dp), strokeWidth = 2.dp)
                }
                if (readMsg.isNotBlank()) Hint(readMsg)
                else if (edit == null) Hint("Escolhe um ou vários prints (My Atlante, Electroverse…) ou faturas em PDF: a app lê e regista sozinha todos os carregamentos. Também podes partilhá-los de outra app para a Garagem Livre. Ou preenche à mão aqui em baixo.")
                else Hint("Podes trocar o print ou corrigir os dados à mão.")
                Text("Dados do carregamento", fontWeight = FontWeight.SemiBold)
                DateField("Data", date, { date = it })
                NumField("kWh carregados", kwh, { kwh = it })
                NumField("Total pago (€)", eur, { eur = it })
                TextField1("Onde (ex.: Atlante Penafiel)", note, { note = it })
                if (elec.size > 1) ChipChoice(elec.map { it.id }, carId, { id -> elec.first { it.id == id }.name }) { carId = it }
            }
        },
        confirmButton = {
            TextButton(onClick = save@{
                val day: LocalDate? = parseDate(date)
                val k = parseNum(kwh)
                val e = parseNum(eur)
                if (day == null || k == null || k <= 0 || e == null) {
                    Toast.makeText(ctx, "Confirma a data, os kWh e o valor.", Toast.LENGTH_LONG).show()
                    return@save
                }
                val ms = day.toMillis() + 12 * 3600_000L
                val s = Session(
                    id = edit?.id ?: ("fora-" + newId()), carId = carId, start = ms, end = ms, kwh = k,
                    manualCost = e, source = "FORA", note = note.trim(), photo = photo,
                )
                Store.update { a -> a.copy(sessions = (a.sessions.filter { it.id != s.id } + s).sortedByDescending { it.start }) }
                if (original.isNotBlank() && original != photo) Receipt.release(ctx, original)
                onClose()
            }) { Text("Guardar") }
        },
        dismissButton = {
            Row {
                if (edit != null) TextButton(onClick = {
                    Store.update { a -> a.copy(sessions = a.sessions.filter { it.id != edit.id }) }
                    Receipt.release(ctx, photo)
                    if (original != photo) Receipt.release(ctx, original)
                    onClose()
                }) { Text("Apagar", color = MaterialTheme.colorScheme.error) }
                TextButton(onClick = {
                    if (photo != original) Receipt.release(ctx, photo)
                    onClose()
                }) { Text("Cancelar") }
            }
        },
    )

    if (showPhoto && photo.isNotBlank()) PhotoDialog(photo) { showPhoto = false }
}

@Composable
fun PhotoDialog(name: String, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val bmp = remember(name) {
        runCatching { BitmapFactory.decodeFile(Receipt.file(ctx, name).absolutePath)?.asImageBitmap() }.getOrNull()
    }
    AlertDialog(
        onDismissRequest = onClose,
        text = {
            if (bmp != null) Image(bmp, contentDescription = "Print", modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp)
                .verticalScroll(rememberScrollState()))
            else Text("Imagem não encontrada.")
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Fechar") } },
    )
}
