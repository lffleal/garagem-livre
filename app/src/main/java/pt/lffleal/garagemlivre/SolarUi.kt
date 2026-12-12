@file:OptIn(ExperimentalMaterial3Api::class)

package pt.lffleal.garagemlivre

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

private fun kwTxt(v: Double?) = if (v == null) "—" else fmtNum(v, 2) + " kW"

@Composable
fun SolarScreen(d: AppData) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var showRaw by remember { mutableStateOf(false) }
    var importMsg by remember { mutableStateOf("") }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            busy = true
            scope.launch {
                val days = withContext(Dispatchers.IO) { runCatching { Solar.readEredes(ctx, uri) }.getOrNull() ?: emptyMap() }
                if (days.isNotEmpty()) Solar.applyEredes(days)
                importMsg = if (days.isEmpty()) "Não reconheci o ficheiro. Envia-mo para eu ajustar a leitura."
                else "Importados ${days.size} dias da E-Redes (${days.keys.min()} a ${days.keys.max()})."
                busy = false
            }
        }
    }

    val sd = d.settings.cycleStartDay
    val today = LocalDate.now(ZONE).toString()
    val now = Solar.now(d.settings)
    val byCycle = d.energy.values.groupBy { Cycles.of(LocalDate.parse(it.date), sd).key }.toSortedMap(compareByDescending { it })

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            InfoCard("Agora", highlight = true) {
                if (now == null) Hint("Ainda sem leituras. A app lê as pinças do Trydan de 15 em 15 minutos.")
                else {
                    StatRow("☀ Painéis", kwTxt(now.sun))
                    val g = now.grid
                    StatRow(
                        if (g != null && g < 0) "Rede (a injetar)" else "Rede (a comprar)",
                        kwTxt(g?.let { kotlin.math.abs(it) }),
                    )
                    StatRow("Carro", kwTxt(now.car))
                    Hint("Leitura de ${fmtDateTime(now.at)}")
                }
                if (d.settings.solarMsg.isNotBlank()) Hint(d.settings.solarMsg, warn = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = !busy, onClick = {
                        busy = true
                        scope.launch {
                            val m = withContext(Dispatchers.IO) { runCatching { Solar.sample() }.getOrElse { "Erro: ${it.message}" } }
                            busy = false
                            if (m != "OK") Toast.makeText(ctx, m, Toast.LENGTH_LONG).show()
                        }
                    }) { Text("Ler agora") }
                    OutlinedButton(onClick = { showRaw = true }) { Text("Dados em bruto") }
                }
            }
        }
        d.energy[today]?.let { e -> item { DayCard("Hoje", listOf(e)) } }
        items(byCycle.entries.toList(), key = { it.key }) { (key, days) ->
            DayCard(Cycles.ofKey(key, sd).title, days)
        }
        item {
            InfoCard("Ficheiro da E-Redes (opcional)") {
                Hint("No Balcão Digital da E-Redes: Consumos → Diagrama de carga → descarregar Excel. Os dias importados " +
                    "ficam com a importação e o excedente exatos, em vez da estimativa das pinças.")
                OutlinedButton(enabled = !busy, onClick = { picker.launch(arrayOf("*/*")) }) { Text("Importar ficheiro") }
                if (importMsg.isNotBlank()) Hint(importMsg)
            }
        }
        item {
            Hint("As pinças são lidas de 15 em 15 minutos, por isso os totais são estimativas: dias de nuvens a passar " +
                "apanham-se pior. O carregamento do carro está incluído no consumo da casa.")
        }
    }

    if (showRaw) AlertDialog(
        onDismissRequest = { showRaw = false },
        title = { Text("Última resposta das pinças") },
        text = {
            Text(d.settings.solarRaw.ifBlank { "Ainda sem resposta." }, fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()))
        },
        confirmButton = { TextButton(onClick = { showRaw = false }) { Text("Fechar") } },
    )
}

@Composable
private fun DayCard(title: String, days: List<EnergyDay>) {
    val prod = days.sumOf { it.prod }
    val out = days.sumOf { it.gridOut }
    val inn = days.sumOf { it.gridIn }
    val self = days.sumOf { it.selfUse }
    val house = days.sumOf { it.house }
    val exactDays = days.count { it.exact }
    InfoCard(title) {
        StatRow("☀ Produção", fmtKwh(prod))
        StatRow("Autoconsumo", fmtKwh(self) + if (prod > 0.05) "  (${Math.round(self / prod * 100)}%)" else "")
        StatRow("Excedente para a rede", fmtKwh(out))
        StatRow("Comprado à rede", fmtKwh(inn))
        StatRow("Consumo da casa (com carro)", fmtKwh(house), bold = true)
        Hint(
            when {
                exactDays == days.size -> "Rede: valores exatos da E-Redes."
                exactDays > 0 -> "Rede: $exactDays de ${days.size} dias com valores da E-Redes; o resto estimado."
                else -> "Estimado pelas pinças (${days.size} dia(s) com registo)."
            }
        )
    }
}
