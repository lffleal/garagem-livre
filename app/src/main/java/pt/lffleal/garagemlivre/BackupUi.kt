package pt.lffleal.garagemlivre

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Cartão das cópias de segurança, nas Definições. */
@Composable
fun BackupCard(d: AppData) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<Pair<Backup.Incoming, String>?>(null) } // (dados lidos, origem)
    var pasting by rememberSaveable { mutableStateOf(false) }
    var copies by remember { mutableStateOf<List<Backup.Copy>?>(null) }
    fun toast(m: String) = Toast.makeText(ctx, m, Toast.LENGTH_LONG).show()

    fun offer(r: Backup.Read, from: String) {
        if (r.incoming == null) toast(r.error ?: "Não consegui ler a cópia.") else pending = r.incoming to from
    }

    val exportTo = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    Store.flush()
                    ctx.contentResolver.openOutputStream(uri)?.use { Backup.exportZip(ctx, it, Store.current) }
                        ?: error("sem acesso ao ficheiro")
                }
            }
            busy = false
            toast(ok.fold({ "Cópia exportada." }, { "Não consegui exportar (${it.message})." }))
        }
    }
    val importFrom = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val r = withContext(Dispatchers.IO) { Backup.readFile(ctx, uri) }
            busy = false
            offer(r, "importar")
        }
    }

    InfoCard("Cópias de segurança") {
        Hint("A app guarda sozinha uma cópia por dia (últimos 7 dias com alterações) e outra antes de cada importação. " +
            "Essas ficam dentro do telemóvel: exporta de vez em quando para o Drive ou email, para não perderes nada se trocares de telemóvel.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(enabled = !busy, onClick = { exportTo.launch(Backup.exportName()) }) { Text("Exportar") }
            OutlinedButton(enabled = !busy, onClick = { importFrom.launch(arrayOf("application/zip", "application/json", "text/plain", "application/octet-stream")) }) {
                Text("Importar")
            }
            if (busy) CircularProgressIndicator(Modifier.padding(start = 4.dp).heightIn(max = 24.dp), strokeWidth = 2.dp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(enabled = !busy, onClick = { copies = Backup.list() }) { Text("Cópias automáticas") }
            TextButton(enabled = !busy, onClick = { pasting = true }) { Text("Colar texto") }
        }
        Hint("Exportar cria um ficheiro .zip com os dados e os prints. «Colar texto» serve para as cópias antigas, enviadas como texto.")
    }

    copies?.let { list ->
        AlertDialog(
            onDismissRequest = { copies = null },
            title = { Text("Cópias automáticas") },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (list.isEmpty()) Hint("Ainda não há cópias. A primeira é feita na próxima alteração de outro dia.")
                    list.forEach { c ->
                        Column(Modifier.fillMaxWidth().clickable {
                            copies = null
                            offer(Backup.readCopy(c), "restaurar")
                        }) {
                            Text(c.label.replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.bodyMedium)
                            Hint("Toca para ver e restaurar")
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { copies = null }) { Text("Fechar") } },
        )
    }

    if (pasting) {
        var text by rememberSaveable { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { pasting = false },
            title = { Text("Colar cópia em texto") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Hint("Cola aqui o texto de uma cópia antiga. Antes de substituir, a app mostra o que tem e pede confirmação.")
                    OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 300.dp))
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val r = Backup.readText(text)
                    if (r.incoming != null) pasting = false
                    offer(r, "importar")
                }) { Text("Continuar") }
            },
            dismissButton = { TextButton(onClick = { pasting = false }) { Text("Cancelar") } },
        )
    }

    pending?.let { (inc, from) ->
        AlertDialog(
            onDismissRequest = { inc.discard(); pending = null },
            title = { Text(if (from == "restaurar") "Restaurar esta cópia?" else "Importar esta cópia?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("A cópia tem: " + Backup.summary(inc.data), style = MaterialTheme.typography.bodyMedium)
                    if (inc.photos.isNotEmpty()) Hint("Inclui ${inc.photos.size} print(s).")
                    Hint("Agora tens: " + Backup.summary(d))
                    Hint("Todos os dados atuais são substituídos. Antes disso a app guarda uma cópia deles (fica em «Cópias automáticas»).", warn = true)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    pending = null
                    busy = true
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) { runCatching { Backup.apply(ctx, inc, from) } }
                        busy = false
                        toast(ok.fold({ if (from == "restaurar") "Cópia restaurada." else "Dados importados." }, { "Falhou (${it.message}). Os dados não mudaram." }))
                    }
                }) { Text("Substituir") }
            },
            dismissButton = { TextButton(onClick = { inc.discard(); pending = null }) { Text("Cancelar") } },
        )
    }
}

/** Aviso do arranque (ficheiro estragado e recuperado, por exemplo). Fica até o utilizador confirmar. */
@Composable
fun StoreNotice() {
    val msg by Store.notice.collectAsState()
    msg?.let { m ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Atenção aos dados") },
            text = { Text(m) },
            confirmButton = { TextButton(onClick = { Store.notice.value = null }) { Text("Percebi") } },
        )
    }
}
