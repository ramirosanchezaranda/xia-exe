package com.controlxia.desktop.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.controlxia.windows.assistant.Diagnostics
import com.controlxia.windows.config.AppPaths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.text.SimpleDateFormat
import java.util.Date

/** Copia texto al portapapeles de Windows. */
fun copyToClipboard(text: String) {
    Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
}

/**
 * Diagnóstico: el informe para mandar cuando algo no anda (configuración sin claves, estado y registro) y el
 * registro en vivo, para ver qué está haciendo el agente paso a paso.
 */
@Composable
fun DiagnosticsSection(app: AppContext) {
    val scope = rememberCoroutineScope()
    var feedback by remember { mutableStateOf("") }
    var lines by remember { mutableStateOf(emptyList<String>()) }

    // El registro se refresca solo mientras la sección está abierta.
    LaunchedEffect(Unit) {
        while (true) {
            lines = withContext(Dispatchers.IO) { Diagnostics.tail(lines = 80).map(Diagnostics::redact) }
            delay(1_500)
        }
    }

    Hint(
        "Si el agente no responde o no hace lo que pedís, copiá el informe y pegalo en el chat con Claude. " +
            "Lleva tu configuración (sin claves ni correos: se tapan solas) y lo que pasó paso a paso: qué escuchó, " +
            "a qué modelo le preguntó, cuánto tardó y qué falló.",
    )
    Card(order = 1) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = {
                scope.launch {
                    val text = withContext(Dispatchers.IO) { app.controller.diagnosticReport() }
                    copyToClipboard(text)
                    feedback = "Copiado. Pegalo en el chat con Ctrl+V."
                }
            }) { Text("Copiar informe") }
            OutlinedButton(onClick = {
                scope.launch {
                    feedback = runCatching { withContext(Dispatchers.IO) { app.controller.saveDiagnosticReport() } }
                        .fold({ "Guardado en ${it.absolutePath}" }, { "No pude guardarlo: ${it.message}" })
                }
            }) { Text("Guardar en el Escritorio") }
            TextButton(onClick = {
                runCatching { java.awt.Desktop.getDesktop().open(AppPaths.dataDir) }
                    .onFailure { feedback = "No pude abrir la carpeta: ${it.message}" }
            }) { Text("Abrir carpeta") }
        }
        AnimatedContent(targetState = feedback, transitionSpec = Motion.textChange()) { text ->
            if (text.isNotBlank()) Text(text, style = MaterialTheme.typography.bodySmall, color = Accent, modifier = Modifier.padding(top = 8.dp))
        }
    }

    SectionLabel("Registro en vivo")
    Column(
        Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 360.dp)
            .background(Raised, CardShape)
            .border(1.dp, Hairline, CardShape)
            .verticalScroll(rememberScrollState(), reverseScrolling = true)
            .padding(12.dp),
    ) {
        if (lines.isEmpty()) {
            Text("Todavía no hay nada anotado.", style = MaterialTheme.typography.bodySmall, color = Muted)
        } else {
            SelectionContainer {
                Column {
                    lines.forEach { line ->
                        val error = "ERROR" in line || "FALLÓ" in line
                        // "2026-12-20T20:45:01.123 INFO …" → "20:45:01 INFO …"
                        val rest = line.substringAfter('T', "")
                        Text(
                            if (rest.length > 8) rest.take(8) + " " + rest.substringAfter(' ') else line,
                            fontFamily = Mono,
                            fontSize = 11.sp,
                            color = if (error) Warn else Ink.copy(alpha = 0.85f),
                        )
                    }
                }
            }
        }
    }
    Hint("Se guarda en ${AppPaths.logFile.absolutePath}. Se borra solo al pasar 1 MB.")
}

/**
 * La barra de abajo de Configuración: los cambios se guardan solos al momento, y acá se ve que quedaron
 * guardados (o por qué no). El botón vuelve a escribir todo al disco por las dudas.
 */
@Composable
fun SaveBar(app: AppContext) {
    val saved by app.settings.saved.collectAsState()
    var flash by remember { mutableStateOf(false) }
    LaunchedEffect(flash) { if (flash) { delay(1_800); flash = false } }
    Row(
        Modifier.fillMaxWidth().background(Paper).padding(horizontal = 32.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val label = when {
            saved.error != null -> "No se pudo guardar: ${saved.error}"
            flash -> "Guardado ✓"
            saved.at > 0 -> "Cambios guardados · ${SimpleDateFormat("HH:mm:ss").format(Date(saved.at))}"
            else -> "Los cambios se guardan solos al momento"
        }
        AnimatedContent(targetState = label, transitionSpec = Motion.textChange(), modifier = Modifier.weight(1f)) { text ->
            Text(
                text,
                style = MaterialTheme.typography.bodySmall,
                color = when {
                    saved.error != null -> Warn
                    flash || saved.at > 0 -> Green
                    else -> Muted
                },
            )
        }
        Spacer(Modifier.width(12.dp))
        Button(onClick = { flash = app.settings.saveNow() }) { Text(Texts.SAVE) }
    }
}
