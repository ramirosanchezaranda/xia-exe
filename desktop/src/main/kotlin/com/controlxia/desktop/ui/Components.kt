package com.controlxia.desktop.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

/** Título de grupo, como «Llevarlo también a Windows» en eterDesk: corto, en negrita suave y apagado. */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = Muted,
        modifier = modifier.padding(top = 22.dp, bottom = 8.dp).appear(),
    )
}

@Composable
fun Hint(text: String, color: Color = Muted) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = color, modifier = Modifier.padding(top = 4.dp))
}

@Composable
fun Hairline() = HorizontalDivider(color = Hairline, thickness = 1.dp, modifier = Modifier.padding(vertical = 12.dp))

/** Selector simple: botón con el valor actual y menú desplegable. */
@Composable
fun <T> Dropdown(
    label: String,
    options: List<T>,
    selected: T,
    display: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = Muted)
        Box {
            OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
                Text(display(selected), modifier = Modifier.weight(1f))
                val turn by androidx.compose.animation.core.animateFloatAsState(if (open) 180f else 0f, Motion.settle())
                Text("▾", modifier = Modifier.graphicsLayer { rotationZ = turn })
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                options.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(display(option)) },
                        onClick = {
                            open = false
                            onSelect(option)
                        },
                    )
                }
            }
        }
    }
}

@Composable
fun SwitchRow(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            if (subtitle != null) Hint(subtitle)
        }
        Switch(checked = checked, onCheckedChange = onChange, colors = switchColors())
    }
}

@Composable
fun LabeledSlider(
    label: String,
    value: Int,
    range: IntRange,
    valueLabel: (Int) -> String = { it.toString() },
    onChange: (Int) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row {
            Text(label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Text(valueLabel(value), style = MaterialTheme.typography.labelMedium, color = Muted)
        }
        Slider(
            value = value.toFloat(),
            onValueChange = { onChange(it.toInt()) },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            steps = (range.last - range.first - 1).coerceAtLeast(0),
            colors = sliderColors(),
        )
    }
}

/**
 * Campo para claves: se edita en memoria y solo se guarda (en el
 * Administrador de credenciales) al tocar Guardar.
 */
@Composable
fun SecretField(label: String, initial: String, onSave: (String) -> Unit) {
    var value by remember(initial) { mutableStateOf(initial) }
    var saved by remember(initial) { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = value,
            onValueChange = { value = it.trim(); saved = false },
            label = { Text(label) },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        TextButton(onClick = { onSave(value); saved = true }) {
            Text(if (saved) Texts.SAVED else Texts.SAVE)
        }
    }
}

@Composable
fun FileField(label: String, path: String, extensions: List<String>, onChange: (String) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = path,
            onValueChange = onChange,
            label = { Text(label) },
            singleLine = true,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        TextButton(onClick = { pickFile(label, extensions)?.let(onChange) }) { Text(Texts.BROWSE) }
    }
}

fun pickFile(title: String, extensions: List<String>): String? {
    val dialog = FileDialog(null as Frame?, title, FileDialog.LOAD)
    dialog.setFilenameFilter { _, name -> extensions.isEmpty() || extensions.any { name.endsWith(it, ignoreCase = true) } }
    dialog.isVisible = true
    val file = dialog.file ?: return null
    return File(dialog.directory, file).absolutePath
}

@Composable
fun VSpace(h: Int = 8) = Spacer(Modifier.height(h.dp))

/** Tarjeta de eterDesk: un bloque apenas más oscuro que el fondo, sin borde. */
@Composable
fun Card(modifier: Modifier = Modifier, order: Int = 0, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().padding(top = 12.dp)
            .appear(order)
            .animateContentSize(Motion.settle())
            .background(Raised, CardShape)
            .padding(16.dp),
        content = content,
    )
}

/** Opción en píldora: la elegida con el fondo azul de selección, como «Controles» en el panel de sonido. */
@Composable
fun Chip(text: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    val fill by animateColorAsState(if (selected) Accent else Raised2, Motion.settle())
    val ink by animateColorAsState(if (selected) MaterialTheme.colorScheme.onPrimary else Ink, Motion.settle())
    Box(
        Modifier
            .tappable(pressed = 0.93f, onClick = onClick)
            .clip(shape)
            .background(fill, shape)
            .padding(horizontal = 14.dp, vertical = 7.dp),
    ) {
        Text(text, style = MaterialTheme.typography.bodySmall.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Medium), color = ink)
    }
}

/** Interruptor verde con perilla blanca, el de eterDesk. */
@Composable
fun switchColors() = androidx.compose.material3.SwitchDefaults.colors(
    checkedThumbColor = Color.White,
    checkedTrackColor = Green,
    checkedBorderColor = Green,
    uncheckedThumbColor = Color.White,
    uncheckedTrackColor = Hairline,
    uncheckedBorderColor = Hairline,
)

/** Barra en el color de acento y perilla blanca, como el volumen de eterDesk. */
@Composable
fun sliderColors() = androidx.compose.material3.SliderDefaults.colors(
    thumbColor = Color.White,
    activeTrackColor = Accent,
    inactiveTrackColor = Hairline,
    activeTickColor = Color.Transparent,
    inactiveTickColor = Color.Transparent,
)

/** Lista de modelos para elegir con un toque; marca el elegido y los que ven imágenes. */
@Composable
fun ModelList(models: List<String>, selected: String, vision: (String) -> Boolean, onPick: (String) -> Unit) {
    if (models.isEmpty()) {
        Hint("Ningún modelo coincide.")
        return
    }
    Column(
        Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(max = 260.dp)
            .border(1.dp, Hairline, RoundedCornerShape(14.dp))
            .clip(RoundedCornerShape(14.dp))
            .verticalScroll(rememberScrollState()),
    ) {
        models.forEachIndexed { i, m ->
            val chosen = m == selected
            val rowFill by animateColorAsState(if (chosen) Selection else Color.Transparent, Motion.settle())
            val dot by animateColorAsState(if (chosen) Accent else Color.Transparent, Motion.settle())
            Row(
                Modifier.fillMaxWidth().tappable(pressed = 0.985f) { onPick(m) }
                    .background(rowFill)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(10.dp).clip(RoundedCornerShape(50))
                        .background(dot)
                        .border(1.dp, if (chosen) Accent else MaterialTheme.colorScheme.outline, RoundedCornerShape(50)),
                )
                Spacer(Modifier.width(10.dp))
                Text(m, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                if (vision(m)) Text("VE IMÁGENES", style = MaterialTheme.typography.labelSmall, color = Muted)
            }
            if (i < models.lastIndex) HorizontalDivider(color = Hairline, thickness = 1.dp)
        }
    }
}

val RowSpacing = Arrangement.spacedBy(8.dp)
