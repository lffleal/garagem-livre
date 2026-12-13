@file:OptIn(ExperimentalMaterial3Api::class)

package pt.lffleal.garagemlivre

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(d: AppData) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val s = d.settings

    var token by remember { mutableStateOf(s.apiKey) }
    var showToken by remember { mutableStateOf(false) }
    var price by remember { mutableStateOf(if (s.priceKwh > 0) fmtNum(s.priceKwh, 4) else "") }
    var solar by remember { mutableStateOf(fmtNum(s.solarCostKwh, 4)) }
    var cycleDay by remember { mutableStateOf(s.cycleStartDay.toString()) }
    var manual by remember { mutableStateOf((s.dieselManual).str(3)) }
    var showRaw by remember { mutableStateOf(false) }
    var editCar by remember { mutableStateOf<Car?>(null) }
    var newCar by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var histFrom by remember { mutableStateOf(fmtDate(if (s.historyFrom > 0) s.historyFrom else Sync.historyStart().toMillis())) }

    fun toast(m: String) = Toast.makeText(ctx, m, Toast.LENGTH_LONG).show()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            InfoCard("V2C Trydan") {
                Hint("Token: em v2c.cloud → Utilizador → API → Obter token.")
                OutlinedTextField(
                    value = token, onValueChange = { token = it.trim() }, label = { Text("Token da API") }, singleLine = true,
                    visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Mostrar", Modifier.weight(1f))
                    Switch(checked = showToken, onCheckedChange = { showToken = it })
                }
                if (s.deviceId.isNotBlank()) Hint("Carregador: ${s.deviceId}")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = !busy, onClick = {
                        val changed = token != s.apiKey
                        Store.update { it.copy(settings = it.settings.copy(apiKey = token, deviceId = if (changed) "" else it.settings.deviceId)) }
                        busy = true
                        scope.launch {
                            val m = withContext(Dispatchers.IO) { Sync.run(ctx) }
                            busy = false
                            toast(m)
                        }
                    }) { Text("Guardar e testar") }
                    OutlinedButton(onClick = { showRaw = true }) { Text("Dados em bruto") }
                }
                if (s.lastSyncMsg.isNotBlank()) Hint(s.lastSyncMsg)
            }
        }
        item {
            InfoCard("Histórico da V2C") {
                Hint("Vai buscar os carregamentos antigos, mês a mês, desde a data indicada (dia em que recebeste o carro).")
                DateField("Desde", histFrom, { histFrom = it })
                OutlinedButton(enabled = !busy && s.apiKey.isNotBlank(), onClick = imp@{
                    val day = parseDate(histFrom) ?: run { toast("Data inválida."); return@imp }
                    busy = true
                    scope.launch {
                        val m = withContext(Dispatchers.IO) { Sync.importHistory(day) }
                        busy = false
                        toast(m)
                    }
                }) { Text("Importar histórico") }
                if (s.historyMsg.isNotBlank()) Hint(s.historyMsg)
            }
        }
        item {
            InfoCard("Eletricidade") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Usar o custo da V2C")
                        Hint("Cada carregamento com o custo que a V2C calcula: o teu preço exato da EDP e o desconto do sol.")
                    }
                    Switch(checked = s.useV2cCost, onCheckedChange = { v -> Store.update { it.copy(settings = it.settings.copy(useV2cCost = v)) } })
                }
                NumField(if (s.useV2cCost) "Preço do kWh com IVA (€) — só se a V2C não der o custo" else "Preço do kWh com IVA (€)", price, { price = it })
                Hint("Com a tua fatura EDP (desconto de 15% e IVA a 23%): 0,1759 €. Sem o desconto: cerca de 0,2068 €.")
                NumField("Valor do kWh solar (€)", solar, { solar = it })
                Hint("0 se não vendes o excedente; se vendes, o valor que recebes por kWh.")
                NumField("Dia de início do ciclo da fatura", cycleDay, { cycleDay = it.filter { c -> c.isDigit() } }, decimal = false)
                Button(onClick = savePrice@{
                    val p = parseNum(price)
                    val so = parseNum(solar) ?: 0.0
                    val cd = cycleDay.toIntOrNull()?.coerceIn(2, 28) ?: 21
                    if (p == null || p <= 0 || p > 2) { toast("Preço do kWh inválido (ex.: 0,1950)."); return@savePrice }
                    Store.update { it.copy(settings = it.settings.copy(priceKwh = p, solarCostKwh = so, cycleStartDay = cd)) }
                    toast("Guardado.")
                }) { Text("Guardar") }
            }
        }
        item {
            var cap by remember { mutableStateOf(fmtNum(s.batteryKwh, 1)) }
            InfoCard("Bateria (ligar e desligar)") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Perguntar km e % de bateria")
                        Hint("A cada 15 min a app vê se ligaste ou desligaste o carro ao Trydan. Ao ligar pergunta os km e a %; " +
                            "ao desligar, a % final (com uma estimativa para confirmar). Dá o consumo real por semana.")
                    }
                    Switch(checked = s.askSoc, onCheckedChange = { v -> Store.update { it.copy(settings = it.settings.copy(askSoc = v)) } })
                }
                NumField("Capacidade útil da bateria (kWh)", cap, { cap = it })
                Hint("ID.4 Pro: 77 kWh.")
                OutlinedButton(onClick = capSave@{
                    val c = parseNum(cap)
                    if (c == null || c < 10 || c > 200) { toast("Capacidade inválida."); return@capSave }
                    Store.update { it.copy(settings = it.settings.copy(batteryKwh = c)) }
                    toast("Guardado.")
                }) { Text("Guardar") }
                val st = if (s.lastState.isNotBlank()) Plugs.parseState(s.lastState).state else null
                Hint("Estado do carregador: " + when (s.lastChargeState) {
                    0 -> "sem carro"; 1 -> "carro ligado"; 2 -> "a carregar"; else -> "ainda não lido"
                } + if (s.lastState.isNotBlank() && st == null) " (não reconheci a resposta da V2C — manda print de «Dados em bruto»)" else "")
            }
        }
        item {
            InfoCard("Gasóleo de referência") {
                Text("Preço usado na poupança", fontWeight = FontWeight.SemiBold)
                ChipChoice(Calc.MODES, s.dieselMode, { Calc.modeLabel(it, s.bpEspecialShare) }) { m ->
                    Store.update { it.copy(settings = it.settings.copy(dieselMode = m)) }
                }
                fun p(v: Double?) = v?.let { fmtNum(it, 3) + " €" } ?: "—"
                StatRow("Simples (média Porto)", p(s.dieselSimples))
                StatRow("Especial (média Porto)", p(s.dieselEspecial))
                StatRow("Média simples/especial", p(listOfNotNull(s.dieselSimples, s.dieselEspecial).takeIf { it.isNotEmpty() }?.average()))
                StatRow("Simples BP", p(s.dieselSimplesBp))
                StatRow("Especial BP", p(s.dieselEspecialBp))
                StatRow("Em uso: " + Calc.modeLabel(s.dieselMode, s.bpEspecialShare), Calc.dieselNow(s)?.let { fmtNum(it, 3) + " €/L" } ?: "—", bold = true)
                if (s.dieselMode == "BP_MISTO") {
                    Text("Vezes em que metias especial: ${Math.round(s.bpEspecialShare * 100)}%", style = MaterialTheme.typography.bodyMedium)
                    ChipChoice(listOf(0.5, 0.6, 0.7, 0.8, 0.9, 1.0), (Math.round(s.bpEspecialShare * 10) / 10.0), { "${Math.round(it * 100)}%" }) { v ->
                        Store.update { it.copy(settings = it.settings.copy(bpEspecialShare = v)) }
                    }
                }
                if (s.dieselDate > 0) Hint("Atualizado ${fmtDateTime(s.dieselDate)}")
                if (s.dieselMsg.isNotBlank()) Hint(s.dieselMsg)
                NumField("Valor manual (€/L) — usado se a DGEG falhar", manual, { manual = it })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        Store.update { it.copy(settings = it.settings.copy(dieselManual = parseNum(manual))) }
                        toast("Guardado.")
                    }) { Text("Guardar") }
                    OutlinedButton(enabled = !busy, onClick = {
                        busy = true
                        scope.launch {
                            val m = withContext(Dispatchers.IO) { Dgeg.refresh() }
                            busy = false
                            toast(m)
                        }
                    }) { Text("Atualizar da DGEG") }
                }
                Hint("Cada mês usa o preço médio desse mês. Meses antes da app (desde julho de 2026): média do gasóleo especial (média DGEG do simples + 5 cêntimos). Daí em diante: os preços BP que a app regista todos os dias.")
            }
        }
        item {
            InfoCard("Carros") {
                d.cars.forEach { c ->
                    Column(Modifier.fillMaxWidth().clickable { editCar = c }) {
                        Text(c.name + if (!c.active) " (inativo)" else "", fontWeight = FontWeight.SemiBold)
                        Hint("${c.type.label} · referência: ${c.refName} a ${fmtNum(c.refConsumption)} L/100 km")
                    }
                }
                OutlinedButton(onClick = { newCar = true }) { Text("Adicionar carro") }
            }
        }
        item {
            InfoCard("Cópia de segurança e versão") {
                Hint("Guarda todos os dados num texto que podes enviar para ti (email, Drive…).")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(Intent.EXTRA_SUBJECT, "Garagem Livre - cópia ${fmtDate(System.currentTimeMillis())}")
                            .putExtra(Intent.EXTRA_TEXT, Store.exportJson())
                        ctx.startActivity(Intent.createChooser(send, "Exportar dados"))
                    }) { Text("Exportar") }
                    OutlinedButton(onClick = { importing = true }) { Text("Importar") }
                }
                Hint("Versão ${BuildConfig.VERSION_NAME}")
                OutlinedButton(enabled = !busy, onClick = {
                    busy = true
                    scope.launch {
                        val r = withContext(Dispatchers.IO) { runCatching { Updater.check() }.getOrNull() }
                        if (r == null) {
                            toast("Já tens a versão mais recente.")
                        } else {
                            UpdateState.release.value = r
                            UpdateState.dismissed.value = false
                        }
                        busy = false
                    }
                }) { Text("Procurar atualizações") }
            }
        }
    }

    if (showRaw) RawDialog(s.lastRaw + "\n\n--- Estado do carregador (/device/reported) ---\n" + s.lastState.ifBlank { "(ainda não lido)" }) { showRaw = false }
    if (editCar != null || newCar) CarDialog(editCar) { editCar = null; newCar = false }
    if (importing) ImportDialog { importing = false }
}

@Composable
private fun RawDialog(raw: String, onClose: () -> Unit) {
    val clip = LocalClipboardManager.current
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Última resposta da V2C") },
        text = {
            Text(
                raw.ifBlank { "Ainda não há resposta. Carrega em «Guardar e testar»." },
                fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
            )
        },
        confirmButton = { TextButton(onClick = { clip.setText(AnnotatedString(raw)); onClose() }) { Text("Copiar") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Fechar") } },
    )
}

@Composable
private fun CarDialog(car: Car?, onClose: () -> Unit) {
    CarForm(car, onClose)
}

@Composable
private fun ImportDialog(onClose: () -> Unit) {
    val ctx = LocalContext.current
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Importar cópia") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Hint("Cola aqui o texto exportado. Substitui todos os dados atuais.", warn = true)
                OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 300.dp))
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val ok = runCatching { Store.importJson(text.trim()) }.isSuccess
                Toast.makeText(ctx, if (ok) "Dados importados." else "Texto inválido.", Toast.LENGTH_LONG).show()
                if (ok) onClose()
            }) { Text("Importar") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancelar") } },
    )
}
