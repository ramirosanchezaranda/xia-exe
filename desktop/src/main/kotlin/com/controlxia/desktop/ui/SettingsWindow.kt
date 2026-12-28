package com.controlxia.desktop.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import androidx.compose.ui.Alignment

internal enum class Section(val title: String) {
    ASSISTANT(Texts.SECTION_ASSISTANT),
    LLM(Texts.SECTION_LLM),
    VOICE(Texts.SECTION_VOICE),
    LIVE(Texts.SECTION_LIVE),
    PROGRAMS(Texts.SECTION_PROGRAMS),
    PERMISSIONS(Texts.SECTION_PERMISSIONS),
    PHONE(Texts.SECTION_PHONE),
    HISTORY(Texts.SECTION_HISTORY),
    PRIVACY(Texts.SECTION_PRIVACY),
    DIAGNOSTICS("Diagnóstico"),
}

/** Ventana de configuración (RF-20), con la misma estructura que Android. */
@Composable
fun SettingsWindow(app: AppContext, onClose: () -> Unit) {
    val state = rememberWindowState(size = DpSize(900.dp, 680.dp), position = WindowPosition.Aligned(Alignment.Center))
    var section by remember { mutableStateOf(Section.ASSISTANT) }
    EterWindow(Texts.SETTINGS_TITLE, state, onClose, minSize = DpSize(760.dp, 520.dp)) {
        SettingsContent(app, section) { section = it }
    }
}

/** El contenido de Configuración, separado de la ventana para poder dibujarlo en pruebas. */
@Composable
internal fun SettingsContent(app: AppContext, section: Section, onSection: (Section) -> Unit) {
            Surface(Modifier.fillMaxSize(), color = Paper) {
                Row(Modifier.fillMaxSize()) {
                    // Panel lateral de eterDesk: un tono más oscuro, el nombre arriba y la sección elegida en azul claro.
                    Column(
                        Modifier.width(212.dp).fillMaxHeight()
                            .background(SidePanel)
                            .padding(start = 10.dp, end = 10.dp, top = 12.dp, bottom = 14.dp),
                    ) {
                        Text(
                            Texts.APP,
                            style = MaterialTheme.typography.titleLarge, maxLines = 1, softWrap = false,
                            color = Ink,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                        Spacer(Modifier.height(14.dp))
                        SectionList(section, onSection)
                    }
                    // Cada sección tiene su propio scroll: al volver a una, arranca arriba y entra con su animación.
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                    // El título queda fijo arriba, junto a los botones de la ventana, como en eterDesk.
                    AnimatedContent(
                        targetState = section,
                        transitionSpec = Motion.textChange(),
                        modifier = Modifier.fillMaxWidth().padding(start = 26.dp, end = 110.dp, top = 10.dp, bottom = 6.dp),
                    ) { shown -> Text(shown.title, style = MaterialTheme.typography.headlineMedium, maxLines = 1) }
                    AnimatedContent(
                        targetState = section,
                        transitionSpec = Motion.pageChange(),
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    ) { shown ->
                        Column(
                            Modifier.fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(start = 26.dp, end = 26.dp, top = 0.dp, bottom = 24.dp),
                        ) {
                            when (shown) {
                                Section.ASSISTANT -> AssistantSection(app)
                                Section.LLM -> LlmSection(app)
                                Section.VOICE -> VoiceSection(app)
                                Section.LIVE -> LiveSection(app)
                                Section.PROGRAMS -> ProgramsSection(app)
                                Section.PERMISSIONS -> PermissionsSection(app)
                                Section.PHONE -> PhoneSection(app)
                                Section.HISTORY -> HistorySection(app)
                                Section.PRIVACY -> PrivacySection(app)
                                Section.DIAGNOSTICS -> DiagnosticsSection(app)
                            }
                            Spacer(Modifier.height(40.dp))
                        }
                    }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Hairline))
                    SaveBar(app)
                    }
                }
            }
}

private val ITEM_HEIGHT = 32.dp
private val ITEM_GAP = 2.dp

/** La lista de secciones: una sola pastilla que se desliza hasta la elegida, como el selector de iOS. */
@Composable
private fun SectionList(selected: Section, onSelect: (Section) -> Unit) {
    val index = Section.values().indexOf(selected)
    val offset by animateDpAsState((ITEM_HEIGHT + ITEM_GAP) * index, Motion.settle())
    Box(Modifier.fillMaxWidth()) {
        Box(
            Modifier.offset(y = offset).fillMaxWidth().height(ITEM_HEIGHT)
                .background(Selection, RoundedCornerShape(8.dp)),
        )
        Column(verticalArrangement = Arrangement.spacedBy(ITEM_GAP)) {
            Section.values().forEachIndexed { i, s ->
                val chosen = s == selected
                val color = Ink
                Box(
                    Modifier.fillMaxWidth().height(ITEM_HEIGHT)
                        .appear(i, distance = 8)
                        .tappable(pressed = 0.97f) { onSelect(s) }
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SectionIcon(s, color)
                        Spacer(Modifier.width(10.dp))
                        Text(s.title, style = MaterialTheme.typography.bodyMedium, color = color)
                    }
                }
            }
        }
    }
}
