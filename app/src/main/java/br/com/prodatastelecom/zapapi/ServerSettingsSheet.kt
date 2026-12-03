package br.com.prodatastelecom.zapapi

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServerSettingsSheet(
    initial: ServerConfig,
    api: PonteApi,
    onDismiss: () -> Unit,
    onSave: (ServerConfig) -> Unit
) {
    val scope = rememberCoroutineScope()
    var draft by remember { mutableStateOf(initial) }
    var working by remember { mutableStateOf(false) }
    var validationError by remember { mutableStateOf<String?>(null) }
    var diagnostics by remember { mutableStateOf<String?>(null) }
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = state,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Settings, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(10.dp))
                Text("Configurações do servidor", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            Text("Acesso à API móvel oficial ZapApi • HTTPS obrigatório • Sem credenciais da Meta no aplicativo.",
                style = MaterialTheme.typography.bodySmall)

            Text("Servidor", style = MaterialTheme.typography.titleMedium)
            Text("https://zapapi.inf.br/mobile-api/v1", style = MaterialTheme.typography.bodyLarge)
            Text("Host, prefixo e rotas fixos para impedir o envio da sessão a outro domínio. O tenant vem do Bearer da sessão; o app não envia tenant_id nem X-Workspace-Slug.",
                style = MaterialTheme.typography.bodySmall)
            Text("Rotas usadas: auth/login, conversations, conversations/{id}/messages, conversations/{id}/read, templates, conversations/{id}/templates, conversations/{id}/media, media/{id}, contacts/{id}/photo e devices.",
                style = MaterialTheme.typography.bodySmall)

            HorizontalDivider()
            Text("Conexão e diagnóstico", style = MaterialTheme.typography.titleMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Exigir HTTPS", modifier = Modifier.weight(1f))
                Switch(checked = true, onCheckedChange = null, enabled = false)
            }
            Text("HTTPS, host permitido e bloqueio de redirecionamentos são obrigatórios para proteger a sessão.",
                style = MaterialTheme.typography.bodySmall)
            SettingField("Timeout de conexão (5 a 120 segundos)", draft.connectionTimeoutSeconds) {
                draft = draft.copy(connectionTimeoutSeconds = it.filter(Char::isDigit).take(3))
            }
            SettingField("Timeout de leitura (5 a 120 segundos)", draft.readTimeoutSeconds) {
                draft = draft.copy(readTimeoutSeconds = it.filter(Char::isDigit).take(3))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Logs técnicos (sem tokens ou mensagens)", modifier = Modifier.weight(1f))
                Switch(checked = draft.debugMode, onCheckedChange = { draft = draft.copy(debugMode = it) })
            }

            if (validationError != null) {
                Text(validationError.orEmpty(), color = MaterialTheme.colorScheme.error)
            }
            if (diagnostics != null) {
                Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(12.dp)) {
                    Text(diagnostics.orEmpty(), modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
                }
            }
            OutlinedButton(
                onClick = {
                    diagnostics = null
                    validationError = draft.validate()
                    if (validationError == null) {
                        working = true
                        scope.launch {
                            try { diagnostics = api.testConnection(draft) }
                            catch (e: Exception) { diagnostics = e.message ?: "Erro desconhecido." }
                            finally { working = false }
                        }
                    }
                },
                enabled = !working,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (working) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else Text("Testar conexão (sem enviar senha)")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = { draft = ServerConfig(); diagnostics = null; validationError = null },
                    modifier = Modifier.weight(1f)
                ) { Text("Restaurar padrão") }
                Button(
                    onClick = {
                        validationError = draft.validate()
                        if (validationError == null) onSave(draft.normalized())
                    },
                    modifier = Modifier.weight(1f)
                ) { Text("Salvar") }
            }
            Text("O teste acessa somente as rotas públicas de saúde e login, sem enviar senha. A identidade do tenant é resolvida pelo backend usando a sessão Bearer.",
                style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun SettingField(title: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(title) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true
    )
}
