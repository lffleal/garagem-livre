@file:OptIn(ExperimentalMaterial3Api::class)

package pt.lffleal.garagemlivre

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** Campos de um carro, partilhados entre a configuração inicial e "Adicionar/Editar carro". */
class CarFields(car: Car?, defaults: Boolean) {
    var name by mutableStateOf(car?.name ?: if (defaults) "VW ID.4 Pro" else "")
    var type by mutableStateOf(car?.type ?: CarType.ELETRICO)
    var since by mutableStateOf(
        when {
            car != null && car.since > 0 -> fmtDate(car.since)
            defaults -> "21/07/2026"
            else -> ""
        }
    )
    var registered by mutableStateOf(if (car != null && car.registered > 0) fmtDate(car.registered) else "")
    var kmSince by mutableStateOf(if (car == null && defaults) "0" else "")
    var kmNow by mutableStateOf("")
    // Primeiro carro: o ID.4 substituiu o Passat. Carro seguinte: vem substituir o Peugeot 207 da Sílvia.
    private val second = car == null && !defaults
    var refName by mutableStateOf(
        car?.refName ?: when {
            defaults -> "VW Passat 1.9 TDI 130 cv (2001)"
            second -> "Peugeot 207 1.4 HDi 68 cv (2006)"
            else -> ""
        }
    )
    var refCons by mutableStateOf(car?.refConsumption?.let { fmtNum(it) } ?: if (defaults) "7,0" else if (second) "5,5" else "")
    var active by mutableStateOf(car?.active ?: true)

    /** Valida e grava. Devolve uma mensagem de erro, ou null se correu bem. */
    fun save(existing: Car?): String? {
        if (name.isBlank()) return "Escreve o nome do carro."
        val sinceDay: LocalDate? = if (since.isBlank()) null else parseDate(since) ?: return "Data de chegada inválida (dd/mm/aaaa)."
        val regDay: LocalDate? = if (registered.isBlank()) null else parseDate(registered) ?: return "Data da matrícula inválida (dd/mm/aaaa)."
        val rc = parseNum(refCons) ?: 0.0
        if (type == CarType.ELETRICO && rc <= 0) return "Escreve o consumo do carro de referência (L/100 km)."
        val c = Car(
            id = existing?.id ?: newId(), name = name.trim(), type = type, refName = refName.trim(),
            refConsumption = rc, active = active, since = sinceDay?.toMillis() ?: 0,
            registered = regDay?.toMillis()?.takeIf { it != sinceDay?.toMillis() } ?: 0,
        )
        val readings = ArrayList<KmReading>()
        if (existing == null) {
            val k0 = kmSince.toIntOrNull()
            if (k0 != null && sinceDay != null) readings.add(KmReading(newId(), c.id, "", sinceDay.toMillis() + 20 * 3600_000L, k0))
            kmNow.toIntOrNull()?.let { readings.add(KmReading(newId(), c.id, "", System.currentTimeMillis(), it)) }
        }
        Store.update { a ->
            a.copy(
                cars = a.cars.filter { it.id != c.id } + c,
                maintItems = if (existing == null) a.maintItems + Defaults.itemsFor(c.id, c.type) else a.maintItems,
                km = a.km + readings,
            )
        }
        return null
    }
}

@Composable
fun CarFieldsUi(f: CarFields, isNew: Boolean) {
    TextField1("Nome do carro (ex.: VW ID.3 ou VW ID. Cross)", f.name, { f.name = it })
    ChipChoice(CarType.entries.toList(), f.type, { it.label }) { f.type = it }
    DateField("Dia em que o recebeste", f.since, { f.since = it })
    DateField("Data da matrícula (só se não veio novo)", f.registered, { f.registered = it })
    if (isNew) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumField("Km nesse dia", f.kmSince, { f.kmSince = it.filter { c -> c.isDigit() } }, decimal = false, modifier = Modifier.weight(1f))
            NumField("Km hoje", f.kmNow, { f.kmNow = it.filter { c -> c.isDigit() } }, decimal = false, modifier = Modifier.weight(1f))
        }
    }
    if (f.type == CarType.ELETRICO) {
        Text("Carro a combustão que substituiu (para a poupança)", fontWeight = FontWeight.SemiBold)
        TextField1("Carro de referência", f.refName, { f.refName = it })
        NumField("Consumo médio dele (L/100 km)", f.refCons, { f.refCons = it })
    } else {
        Hint("Carros a gasóleo/gasolina entram só na manutenção.")
    }
    if (!isNew) Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Ativo", Modifier.weight(1f))
        Switch(checked = f.active, onCheckedChange = { f.active = it })
    }
}

/** Diálogo "Adicionar carro" / "Editar carro" (Definições → Carros). */
@Composable
fun CarForm(car: Car?, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val f = remember { CarFields(car, defaults = false) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (car == null) "Adicionar carro" else "Editar carro") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CarFieldsUi(f, isNew = car == null)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val err = f.save(car)
                if (err != null) Toast.makeText(ctx, err, Toast.LENGTH_LONG).show() else onClose()
            }) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancelar") } },
    )
}

/** Ecrã do primeiro arranque: o carro, o carregador e o preço do kWh. */
@Composable
fun SetupScreen() {
    val ctx = LocalContext.current
    val f = remember { CarFields(null, defaults = true) }
    var token by rememberSaveable { mutableStateOf("") }
    var price by rememberSaveable { mutableStateOf("0,1759") }

    Column(
        Modifier.fillMaxSize().statusBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Bem-vindo à Garagem Livre", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Hint("Diz-me qual é o teu carro. Podes acrescentar outros depois, em Definições → Carros.")
        InfoCard("O teu carro") { CarFieldsUi(f, isNew = true) }
        InfoCard("Carregador V2C (opcional)") {
            Hint("Token em v2c.cloud → Utilizador → API → Obter token. Podes pôr depois em Definições.")
            OutlinedTextField(
                value = token, onValueChange = { token = it.trim() }, label = { Text("Token da API") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
            )
        }
        InfoCard("Eletricidade") {
            NumField("Preço do kWh com IVA (€)", price, { price = it })
            Hint("0,1759 € = a tua fatura EDP (0,1671 − 15% + IEC, IVA 23%).")
        }
        Button(modifier = Modifier.fillMaxWidth(), onClick = start@{
            val p = parseNum(price)
            if (p == null || p <= 0 || p > 2) {
                Toast.makeText(ctx, "Preço do kWh inválido (ex.: 0,1759).", Toast.LENGTH_LONG).show()
                return@start
            }
            val err = f.save(null)
            if (err != null) {
                Toast.makeText(ctx, err, Toast.LENGTH_LONG).show()
                return@start
            }
            Store.update { it.copy(settings = it.settings.copy(apiKey = token, priceKwh = p, setupDone = true)) }
            // Este ecrã fecha já a seguir: a primeira sincronização (e o histórico) corre à parte.
            val app = ctx.applicationContext
            if (token.isNotBlank()) Thread { runCatching { Sync.run(app) } }.start()
        }) { Text("Começar") }
    }
}
