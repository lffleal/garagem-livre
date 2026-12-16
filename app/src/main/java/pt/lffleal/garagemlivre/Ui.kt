@file:OptIn(ExperimentalMaterial3Api::class)

package pt.lffleal.garagemlivre

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.foundation.clickable
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.rememberDatePickerState
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import androidx.compose.material.icons.filled.ElectricCar
import androidx.compose.material.icons.filled.Savings
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.TextButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

/** Print ou fatura PDF partilhado de outra app (Atlante, Electroverse, Gmail…), à espera de ser registado como carregamento fora. */
object Incoming {
    val images = mutableStateOf<List<android.net.Uri>>(emptyList())
    /** Pedido do Resumo para abrir já o "carregamento fora" no separador Energia. */
    val openOutside = mutableStateOf(false)
}

class MainActivity : ComponentActivity() {
    private val tab = mutableStateOf("resumo")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        enableEdgeToEdge()
        handle(intent)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        setContent { GaragemTheme { MainScreen(tab) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(i: Intent?) {
        if (i == null) return
        i.getStringExtra("tab")?.let { tab.value = it }
        val t = i.type ?: ""
        val ok = t.startsWith("image/") || t == "application/pdf" || t == "*/*"
        @Suppress("DEPRECATION")
        val uris: List<android.net.Uri> = when {
            i.action == Intent.ACTION_SEND && ok -> listOfNotNull(
                if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, android.net.Uri::class.java)
                else i.getParcelableExtra<android.net.Uri>(Intent.EXTRA_STREAM)
            )
            i.action == Intent.ACTION_SEND_MULTIPLE && ok -> (
                if (Build.VERSION.SDK_INT >= 33) i.getParcelableArrayListExtra(Intent.EXTRA_STREAM, android.net.Uri::class.java)
                else i.getParcelableArrayListExtra<android.net.Uri>(Intent.EXTRA_STREAM)
            )?.toList() ?: emptyList()
            else -> emptyList()
        }
        if (uris.isNotEmpty()) {
            tab.value = "energia"
            Importer.start(this, uris)
        }
    }
}

val Green = Color(0xFF1D9E75)

/** Cores fixas da Garagem Livre (verde-azulado), em claro e escuro, sem depender do papel de parede. */
object Palette {
    val Teal50 = Color(0xFFE1F5EE)
    val Teal100 = Color(0xFF9FE1CB)
    val Teal200 = Color(0xFF5DCAA5)
    val Teal400 = Color(0xFF1D9E75)
    val Teal600 = Color(0xFF0F6E56)
    val Teal800 = Color(0xFF085041)
    val Teal900 = Color(0xFF04342C)
    val Amber50 = Color(0xFFFAEEDA)
    /** Energia do sol e carregamentos fora (barras de Energia). */
    val Sun = Color(0xFFF2B33D)
    val Out = Color(0xFF6C8EBF)
    val Amber600 = Color(0xFF854F0B)
    val Amber800 = Color(0xFF633806)
    val Red50 = Color(0xFFFCEBEB)
    val Red600 = Color(0xFFA32D2D)
}

@Composable
fun GaragemTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val scheme = if (dark) darkColorScheme(
        primary = Palette.Teal200, onPrimary = Palette.Teal900,
        primaryContainer = Palette.Teal800, onPrimaryContainer = Palette.Teal50,
        secondaryContainer = Color(0xFF2A2F2D), onSecondaryContainer = Color(0xFFE6ECE9),
        tertiaryContainer = Color(0xFF4A3510), onTertiaryContainer = Palette.Amber50,
        background = Color(0xFF111413), surface = Color(0xFF111413),
        surfaceContainer = Color(0xFF1B1F1E), surfaceContainerHigh = Color(0xFF222826),
        surfaceContainerHighest = Color(0xFF29302E), surfaceContainerLow = Color(0xFF171B1A),
        surfaceVariant = Color(0xFF222826),
    ) else lightColorScheme(
        primary = Palette.Teal600, onPrimary = Color.White,
        primaryContainer = Palette.Teal50, onPrimaryContainer = Palette.Teal900,
        secondaryContainer = Color(0xFFEEF2F0), onSecondaryContainer = Color(0xFF1E2422),
        tertiaryContainer = Palette.Amber50, onTertiaryContainer = Palette.Amber800,
        background = Color(0xFFF7F8F7), surface = Color(0xFFF7F8F7),
        surfaceContainer = Color.White, surfaceContainerHigh = Color.White,
        surfaceContainerHighest = Color(0xFFF0F3F1), surfaceContainerLow = Color.White,
        surfaceVariant = Color(0xFFEEF2F0),
    )
    val shapes = androidx.compose.material3.Shapes(
        small = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
        medium = androidx.compose.foundation.shape.RoundedCornerShape(18.dp),
        large = androidx.compose.foundation.shape.RoundedCornerShape(22.dp),
    )
    MaterialTheme(colorScheme = scheme, shapes = shapes, content = content)
}

private data class Tab(val key: String, val title: String, val icon: androidx.compose.ui.graphics.vector.ImageVector)

private val TABS = listOf(
    Tab("resumo", "Resumo", Icons.Filled.Dashboard),
    Tab("energia", "Energia", Icons.Filled.ElectricCar),
    Tab("poupanca", "Poupança", Icons.Filled.Savings),
    Tab("manutencao", "Manutenção", Icons.Filled.Build),
    Tab("definicoes", "Definições", Icons.Filled.Settings),
)

@Composable
fun MainScreen(tab: MutableState<String>) {
    val data by Store.data.collectAsState()
    StoreNotice()
    if (!data.settings.setupDone) {
        SetupScreen()
        return
    }
    val current = TABS.firstOrNull { it.key == tab.value } ?: TABS[0]
    LaunchedEffect(Unit) {
        if (UpdateState.release.value == null) {
            UpdateState.release.value = withContext(Dispatchers.IO) { runCatching { Updater.check() }.getOrNull() }
        }
    }
    UpdateState.release.value?.let { r -> if (!UpdateState.dismissed.value) UpdateDialog(r) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (current.key == "resumo") "Garagem Livre" else current.title, fontWeight = FontWeight.SemiBold) },
                expandedHeight = 56.dp,
            )
        },
        bottomBar = {
            NavigationBar {
                TABS.forEach { t ->
                    NavigationBarItem(
                        selected = t.key == current.key,
                        onClick = { tab.value = t.key },
                        icon = { Icon(t.icon, contentDescription = null) },
                        label = { Text(t.title, maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelSmall) },
                    )
                }
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad)) {
            if (current.key != "definicoes") CarTabs(data)
            Box(Modifier.weight(1f)) {
                when (current.key) {
                    "resumo" -> SummaryScreen(data) { tab.value = it }
                    "energia" -> EnergyScreen(data)
                    "poupanca" -> SavingsScreen(data)
                    "manutencao" -> MaintScreen(data)
                    else -> SettingsScreen(data)
                }
            }
        }
    }
}

/** Versão nova encontrada no GitHub (partilhada entre o arranque e as Definições). */
object UpdateState {
    val release = mutableStateOf<Updater.Release?>(null)
    val dismissed = mutableStateOf(false)
}

@Composable
fun UpdateDialog(r: Updater.Release) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var frac by remember { mutableStateOf(-1f) }
    var err by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { if (!busy) UpdateState.dismissed.value = true },
        title = { Text("Nova versão ${r.version}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Tens a ${BuildConfig.VERSION_NAME}. Carrega em Atualizar: a app descarrega e abre o ecrã de instalação. Os dados mantêm-se.")
                if (busy) {
                    if (frac >= 0f) androidx.compose.material3.LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth())
                    else androidx.compose.material3.LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                if (err.isNotBlank()) Hint(err, warn = true)
                if (r.notes.isNotBlank() && !busy) Hint(r.notes.take(600))
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                busy = true; err = ""; frac = -1f
                scope.launch {
                    val apk = withContext(Dispatchers.IO) {
                        runCatching { Updater.download(ctx, r) { f -> frac = f } }
                    }
                    busy = false
                    apk.onSuccess { f ->
                        runCatching { Updater.install(ctx, f) }.onFailure { e -> err = "Não abriu o instalador (${e.message}). Tenta «Pelo browser»." }
                            .onSuccess { UpdateState.dismissed.value = true }
                    }.onFailure { e -> err = "Falhou o download (${e.message}). Tenta outra vez ou «Pelo browser»." }
                }
            }) { Text("Atualizar") }
        },
        dismissButton = {
            Row {
                if (err.isNotBlank()) TextButton(onClick = { Updater.openDownload(ctx, r); UpdateState.dismissed.value = true }) { Text("Pelo browser") }
                TextButton(enabled = !busy, onClick = { UpdateState.dismissed.value = true }) { Text("Depois") }
            }
        },
    )
}

/** Escolha "Total / carro" partilhada entre Resumo e Poupança. "" = total. */
object CarFilter {
    /** "" = Total (todos os carros); senão o id do carro escolhido no separador. */
    val selected = mutableStateOf("")

    /** Separadores por carro: com 2+ elétricos, ou com um só enquanto «Perguntar sempre o carro» está ligado. */
    fun show(d: AppData): Boolean {
        val n = d.cars.count { it.active && it.type == CarType.ELETRICO }
        return n >= 2 || (n >= 1 && d.settings.askCarAlways)
    }

    /** Carros a somar segundo o separador escolhido. */
    fun cars(d: AppData): List<Car> {
        val elec = d.cars.filter { it.active && it.type == CarType.ELETRICO }
        val sel = selected.value
        return if (sel.isBlank() || !show(d)) elec else elec.filter { it.id == sel }.ifEmpty { elec }
    }

    /** Este carregamento conta no separador escolhido? (os sem carro escolhido aparecem sempre) */
    fun matches(d: AppData, s: Session): Boolean {
        val sel = selected.value
        return sel.isBlank() || !show(d) || s.carId == sel || (!s.assigned && s.source != "FORA")
    }
}

/** Separadores [ID.4 Pro] [2.º carro] … [Total] no topo de cada secção. */
@Composable
fun CarTabs(d: AppData) {
    if (!CarFilter.show(d)) return
    val elec = d.cars.filter { it.active && it.type == CarType.ELETRICO }
    val keys = elec.map { it.id } + ""
    val sel = CarFilter.selected.value.takeIf { it in keys } ?: ""
    val idx = keys.indexOf(sel).coerceAtLeast(0)
    androidx.compose.material3.TabRow(selectedTabIndex = idx) {
        keys.forEachIndexed { i, k ->
            androidx.compose.material3.Tab(
                selected = i == idx,
                onClick = { CarFilter.selected.value = k },
                text = { Text(elec.firstOrNull { it.id == k }?.name ?: "Total", maxLines = 1) },
            )
        }
    }
}

// ---------- peças comuns ----------

@Composable
fun InfoCard(title: String? = null, highlight: Boolean = false, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = if (highlight) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
        else CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (title != null) Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
fun StatRow(label: String, value: String, bold: Boolean = false, color: Color = Color.Unspecified) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(
            value,
            style = if (bold) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
            color = color,
        )
    }
}

@Composable
fun Hint(text: String, warn: Boolean = false) {
    if (!warn) {
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    // Aviso: discreto (âmbar), para chamar a atenção sem parecer um erro.
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.tertiaryContainer)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(Icons.Outlined.Info, null, tint = MaterialTheme.colorScheme.onTertiaryContainer, modifier = Modifier.size(16.dp).padding(top = 1.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onTertiaryContainer)
    }
}

@Composable
fun NumField(label: String, value: String, onChange: (String) -> Unit, decimal: Boolean = true, modifier: Modifier = Modifier.fillMaxWidth()) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number),
        modifier = modifier,
    )
}

@Composable
fun TextField1(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier.fillMaxWidth()) {
    OutlinedTextField(value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true, modifier = modifier)
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun <T> ChipChoice(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    // Em várias linhas quando não cabem (nada fica cortado).
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { o ->
            FilterChip(selected = o == selected, onClick = { onSelect(o) }, label = { Text(label(o)) })
        }
    }
}

fun Double?.str(dec: Int = 2): String = if (this == null) "" else fmtNum(this, dec)

/**
 * Campo de data: mostra dd/mm/aaaa e, ao tocar, abre o calendário para escolher o dia.
 * O valor continua a ser texto "dd/mm/aaaa" (vazio = sem data).
 */
@Composable
fun DateField(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier.fillMaxWidth()) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedTextField(
            value = value,
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            singleLine = true,
            trailingIcon = { Icon(Icons.Filled.CalendarMonth, contentDescription = "Escolher dia") },
            modifier = Modifier.fillMaxWidth(),
        )
        // Camada por cima do campo: qualquer toque abre o calendário.
        Box(Modifier.matchParentSize().clickable { open = true })
    }
    if (open) {
        val initial = parseDate(value) ?: LocalDate.now(ZONE)
        // O calendário do Material trabalha em milissegundos UTC à meia-noite.
        val state = rememberDatePickerState(initialSelectedDateMillis = initial.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { open = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { ms ->
                        val d = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()
                        onChange(fmtDate(d.toMillis()))
                    }
                    open = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { open = false }) { Text("Cancelar") } },
        ) {
            DatePicker(state = state)
        }
    }
}
