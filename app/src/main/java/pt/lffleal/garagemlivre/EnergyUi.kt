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
    var addOut by remember { mutableStateOf(false) }
    var detail by remember { mutableStateOf<Session?>(null) }

    var open by remember { mutableStateOf(setOf<String>()) }
    var src by remember { mutableStateOf("todos") } // todos / casa / fora
    fun pick(x: Session) = when (src) { "casa" -> x.source != "FORA"; "fora" -> x.source == "FORA"; else -> true }
    val sd = d.settings.cycleStartDay
    val current = Cycles.current(sd).key
    val elec = d.cars.filter { it.active && it.type == CarType.ELETRICO }
    val cycles = Cycles.all(d)
    val maxKwh = cycles.maxOfOrNull { cy -> d.sessions.filter { cy.contains(it.start) && pick(it) }.sumOf { it.kwh } }?.coerceAtLeast(1.0) ?: 1.0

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
        // Ligação recente com dados por preencher (km / % de bateria)
        val pend = d.plugs.filter { System.currentTimeMillis() - it.plugAt < 3 * 86_400_000L }
            .filter { it.socStart == null || it.km == null || (it.unplugAt != null && it.socEnd == null) }
            .maxByOrNull { it.plugAt }
        if (pend != null && d.settings.askSoc) item(key = "plug-" + pend.id) { PlugCard(d, pend) }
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
        if (d.sessions.none { pick(it) }) item {
            Hint(if (src == "fora") "Ainda não há carregamentos fora. Toca em «Fora» para ler prints ou registar à mão." else "Ainda não há carregamentos.")
        }
        cycles.forEach { cy ->
            val list = d.sessions.filter { cy.contains(it.start) && pick(it) }.sortedByDescending { it.start }
            if (list.isEmpty() && (cy.key != current || src == "fora")) return@forEach
            val isOpen = cy.key in open
            item(key = "cy-" + cy.key) {
                PeriodCard(cy, list, d, isOpen, cy.key == current, maxKwh) {
                    open = if (isOpen) open - cy.key else open + cy.key
                }
            }
            if (isOpen) items(list, key = { it.id }) { s ->
                SessionRow(s, d, showCar = elec.size > 1) {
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

/** Cartão de um período (21 a 20): totais; ao tocar abre/fecha a lista de carregamentos. */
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
            val parts = mutableListOf(fmtKwh(kwh))
            if (sun > 0.05) parts.add("☀ ${fmtNum(sun)} kWh")
            if (out.isNotEmpty()) parts.add("fora ${fmtNum(out.sumOf { it.kwh })} kWh")
            Text(parts.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
            // Barra: energia do período face ao período com mais energia
            Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
                Box(Modifier.fillMaxWidth((kwh / maxKwh).toFloat().coerceIn(0.02f, 1f)).height(8.dp).clip(RoundedCornerShape(4.dp))
                    .background(MaterialTheme.colorScheme.primary))
            }
            Hint("${list.size} carregamento(s) · ${cy.label}  " + if (isOpen) "▲ fechar" else "▼ ver")
        }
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
            s.kwhSolar?.takeIf { it > 0.05 }?.let { parts.add("☀ ${fmtNum(it)} kWh") }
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
    var carId by remember { mutableStateOf(s.carId) }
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
                if (elec.size > 1) {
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
    var date by remember { mutableStateOf(fmtDate(edit?.start ?: System.currentTimeMillis())) }
    var kwh by remember { mutableStateOf((edit?.kwh).str(1)) }
    var eur by remember { mutableStateOf((edit?.manualCost).str(2)) }
    var note by remember { mutableStateOf(edit?.note ?: "") }
    var carId by remember { mutableStateOf(edit?.carId ?: elec.firstOrNull()?.id ?: "") }
    var photo by remember { mutableStateOf(edit?.photo ?: "") }
    var reading by remember { mutableStateOf(false) }
    var readMsg by remember { mutableStateOf("") }
    var showPhoto by remember { mutableStateOf(false) }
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

@Composable
private fun PlugCard(d: AppData, p: Plug) {
    var km by remember(p.id) { mutableStateOf(p.km?.toString() ?: "") }
    var s0 by remember(p.id) { mutableStateOf(p.socStart?.toString() ?: "") }
    var s1 by remember(p.id) { mutableStateOf(p.socEnd?.toString() ?: Plugs.estimateEnd(d, p)?.toString() ?: "") }
    val ctx = LocalContext.current
    Card(
        Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = Palette.Amber50),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                if (p.unplugAt == null) "Carro ligado desde ${fmtDateTime(p.plugAt)}" else "Ligação de ${fmtDateTime(p.plugAt)}",
                fontWeight = FontWeight.SemiBold, color = Palette.Amber800,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f)) { NumField("Km ao ligar", km, { km = it.filter { c -> c.isDigit() } }, decimal = false) }
                Box(Modifier.weight(1f)) { NumField("% ao ligar", s0, { s0 = it.filter { c -> c.isDigit() } }, decimal = false) }
            }
            if (p.unplugAt != null) NumField("% ao desligar", s1, { s1 = it.filter { c -> c.isDigit() } }, decimal = false)
            Button(onClick = {
                val k = km.toIntOrNull(); val a = s0.toIntOrNull()?.coerceIn(0, 100); val b = s1.toIntOrNull()?.coerceIn(0, 100)
                Store.update { x ->
                    var y = x.copy(plugs = x.plugs.map {
                        if (it.id == p.id) it.copy(km = k ?: it.km, socStart = a ?: it.socStart, socEnd = if (p.unplugAt != null) b ?: it.socEnd else it.socEnd) else it
                    })
                    if (k != null) y = Plugs.saveKm(y, p.carId, p.plugAt, k)
                    y
                }
                android.widget.Toast.makeText(ctx, "Guardado.", android.widget.Toast.LENGTH_SHORT).show()
            }) { Text("Guardar") }
            Hint("A % é a do painel do carro ou da app da VW. Escrita aqui, conta como sendo a do momento em que ligaste.")
        }
    }
}
