package com.controlxia.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.controlxia.windows.mcp.CatalogEntry
import com.controlxia.windows.mcp.McpCatalog
import com.controlxia.windows.mcp.McpImport
import com.controlxia.windows.mcp.McpRuntime
import com.controlxia.windows.mcp.McpRuntimes
import com.controlxia.windows.mcp.McpServerConfig
import com.controlxia.windows.mcp.McpSource
import com.controlxia.windows.mcp.McpStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Integraciones con programas por MCP: catálogo con los programas que se
 * detectan en la PC, instalación en un toque, servidores importados de
 * Claude Desktop o Cursor y servidores propios.
 */
@Composable
fun ProgramsSection(app: AppContext) {
    val s by app.settings.state.collectAsState()
    val statuses by app.controller.mcp.statuses.collectAsState()
    val scope = rememberCoroutineScope()
    var detected by remember { mutableStateOf<Set<String>?>(null) }
    var runtimes by remember { mutableStateOf<Map<McpRuntime, Boolean>>(emptyMap()) }
    var busy by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var message by remember { mutableStateOf<String?>(null) }
    var tick by remember { mutableStateOf(0) }

    LaunchedEffect(tick) {
        runtimes = withContext(Dispatchers.IO) { McpRuntime.values().filter { it != McpRuntime.NONE }.associateWith { McpRuntimes.isAvailable(it) } }
        detected = app.controller.mcp.detected()
    }

    Hint(
        "Las integraciones (servidores MCP) le dan a ${s.agentName} herramientas propias de cada programa: escribir en una planilla, " +
            "armar un documento, manejar el navegador… Solo se mandan al modelo cuando tu pedido nombra ese programa.",
    )

    SectionLabel("Lo que hace falta")
    runtimes.forEach { (runtime, ok) ->
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
            Text(runtime.displayName, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            if (ok) {
                Text("Instalado", style = MaterialTheme.typography.labelMedium, color = Green)
            } else {
                val label = busy[runtime.name]
                OutlinedButton(enabled = label == null, onClick = {
                    scope.launch {
                        busy = busy + (runtime.name to "Instalando…")
                        message = McpRuntimes.install(runtime) { busy = busy + (runtime.name to it) } ?: "${runtime.displayName} quedó instalado."
                        busy = busy - runtime.name
                        tick++
                    }
                }) { Text(label ?: "Instalar") }
            }
        }
    }
    Hint("Se instalan con winget. Node.js puede pedir permiso de administrador una vez.")

    val sources = remember { McpImport.sources() }
    if (sources.isNotEmpty()) {
        SectionLabel("Importar")
        Row(horizontalArrangement = RowSpacing) {
            sources.forEach { source ->
                OutlinedButton(onClick = {
                    val imported = McpImport.parse(source.file.readText(), source.label)
                    val existing = app.settings.current.mcpServers.map { it.id }.toSet()
                    val fresh = imported.filter { it.config.id !in existing }
                    fresh.forEach { item -> item.secrets.forEach { (k, v) -> app.secrets.set(McpServerConfig.secretKey(item.config.id, k), v) } }
                    app.settings.update { it.copy(mcpServers = it.mcpServers + fresh.map { f -> f.config }) }
                    message = if (fresh.isEmpty()) "No había servidores nuevos en ${source.label}."
                    else "Importé ${fresh.size} de ${source.label}: ${fresh.joinToString { it.config.name }}."
                }) { Text("Desde ${source.label}") }
            }
        }
    }
    message?.let { Hint(it, Accent) }

    SectionLabel("Programas")
    val det = detected
    if (det == null) Hint("Buscando qué programas tenés…")
    val recommended = det?.let { McpCatalog.recommended(it, s.mcpServers.map { c -> c.id }.toSet()) }.orEmpty()
    if (recommended.isNotEmpty()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Column(Modifier.weight(1f)) { Hint("Recomendadas para esta PC: ${recommended.joinToString { it.name }}.") }
            val label = busy[ALL_KEY]
            Button(enabled = label == null, onClick = {
                scope.launch {
                    val results = mutableListOf<String>()
                    recommended.forEachIndexed { i, entry ->
                        busy = busy + (ALL_KEY to "${i + 1}/${recommended.size}…") + (entry.id to "Instalando…")
                        results += app.controller.mcp.install(entry) { status -> busy = busy + (entry.id to status) }
                        busy = busy - entry.id
                    }
                    busy = busy - ALL_KEY
                    message = results.joinToString("\n")
                    tick++
                }
            }) { Text(label ?: "Instalar todas") }
        }
    }
    val ordered = McpCatalog.entries.sortedWith(compareBy({ if (det?.contains(it.id) == true) 0 else 1 }, { if (it.advanced) 1 else 0 }))
    ordered.forEach { entry ->
        CatalogRow(app, entry, s.mcpServers.firstOrNull { it.id == entry.id }, statuses[entry.id], det?.contains(entry.id) == true, busy[entry.id]) { action ->
            scope.launch {
                busy = busy + (entry.id to "Instalando…")
                message = when (action) {
                    "install" -> app.controller.mcp.install(entry) { status -> busy = busy + (entry.id to status) }
                    else -> runCatching { app.settings.current.mcpServers.firstOrNull { it.id == entry.id }?.let { app.controller.mcp.connect(it) } }
                        .fold({ "${entry.name} conectado." }, { "No arrancó: ${it.message}" })
                }
                busy = busy - entry.id
                tick++
            }
        }
    }

    val others = s.mcpServers.filter { it.source != McpSource.CATALOG }
    if (others.isNotEmpty()) {
        SectionLabel("Otros servidores")
        others.forEach { config -> OtherServerRow(app, config, statuses[config.id]) }
    }

    CustomServerForm(app)
}

private const val ALL_KEY = "__all__"

@Composable
private fun CatalogRow(
    app: AppContext,
    entry: CatalogEntry,
    config: McpServerConfig?,
    status: McpStatus?,
    detected: Boolean,
    busyLabel: String?,
    onAction: (String) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(entry.name, style = MaterialTheme.typography.titleSmall)
                    if (detected && entry.detectApps.isNotEmpty()) Tag("EN TU PC", Green)
                    if (entry.advanced) Tag("AVANZADA", Amber)
                    if (entry.signIn) Tag("CON CUENTA", Accent)
                }
                Hint(entry.description)
            }
            when {
                busyLabel != null -> Text(busyLabel, style = MaterialTheme.typography.labelSmall, color = Accent)
                config == null -> Button(onClick = { onAction("install") }) { Text("Instalar") }
                else -> Switch(checked = config.enabled, colors = switchColors(), onCheckedChange = { on ->
                    app.settings.update { s -> s.copy(mcpServers = s.mcpServers.map { if (it.id == config.id) it.copy(enabled = on) else it }) }
                })
            }
        }
        if (config != null) {
            StatusLine(status)
            entry.env.forEach { field ->
                SecretField(field.label, app.secrets.get(McpServerConfig.secretKey(entry.id, field.name))) {
                    app.secrets.set(McpServerConfig.secretKey(entry.id, field.name), it)
                    onAction("retry")
                }
                if (field.help.isNotBlank()) Hint(field.help)
            }
            if (status is McpStatus.Failed) TextButton(onClick = { onAction("retry") }) { Text("Reintentar") }
        }
        if (entry.setupNote.isNotBlank() && (config != null || detected || entry.signIn)) Hint(entry.setupNote)
    }
    Hairline()
}

@Composable
private fun OtherServerRow(app: AppContext, config: McpServerConfig, status: McpStatus?) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(config.name, style = MaterialTheme.typography.titleSmall)
                Hint(config.url.ifBlank { config.command.joinToString(" ") }.take(120))
            }
            Switch(checked = config.enabled, colors = switchColors(), onCheckedChange = { on ->
                app.settings.update { s -> s.copy(mcpServers = s.mcpServers.map { if (it.id == config.id) it.copy(enabled = on) else it }) }
            })
            TextButton(onClick = {
                app.settings.update { s -> s.copy(mcpServers = s.mcpServers.filterNot { it.id == config.id }) }
            }) { Text("Quitar") }
        }
        StatusLine(status)
    }
    Hairline()
}

@Composable
private fun CustomServerForm(app: AppContext) {
    var name by remember { mutableStateOf("") }
    var target by remember { mutableStateOf("") }
    var keywords by remember { mutableStateOf("") }
    SectionLabel("Agregar otro servidor")
    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Nombre (ej. Spotify)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(
        value = target, onValueChange = { target = it },
        label = { Text("Comando (npx -y paquete) o URL (http://…/mcp)") }, singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
    )
    OutlinedTextField(
        value = keywords, onValueChange = { keywords = it },
        label = { Text("Palabras que lo activan, separadas por coma") }, singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
    )
    Button(enabled = name.isNotBlank() && target.isNotBlank(), modifier = Modifier.padding(top = 8.dp), onClick = {
        val isUrl = target.trim().startsWith("http")
        val id = "own_" + name.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').take(20)
        val config = McpServerConfig(
            id = id,
            name = name.trim(),
            command = if (isUrl) emptyList() else McpServerConfig.splitCommandLine(target.trim()),
            url = if (isUrl) target.trim() else "",
            keywords = (keywords.split(',') + name).map { it.trim().lowercase() }.filter { it.isNotEmpty() },
            source = McpSource.CUSTOM,
        )
        app.settings.update { s -> s.copy(mcpServers = s.mcpServers.filterNot { it.id == id } + config) }
        name = ""; target = ""; keywords = ""
    }) { Text("Agregar") }
}

@Composable
private fun StatusLine(status: McpStatus?) {
    val (text, color) = when (status) {
        is McpStatus.Ready -> "Conectado · ${status.tools} herramientas" to Green
        is McpStatus.Starting -> status.message to Accent
        is McpStatus.Failed -> status.message to Warn
        else -> "Apagado" to Muted
    }
    Text(text, style = MaterialTheme.typography.labelSmall, color = color, modifier = Modifier.padding(top = 2.dp))
}

@Composable
private fun Tag(text: String, color: Color) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = color,
        modifier = Modifier.background(color.copy(alpha = 0.1f), RoundedCornerShape(2.dp)).padding(horizontal = 4.dp, vertical = 1.dp),
    )
}
