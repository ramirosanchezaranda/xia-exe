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

private enum class Section(val title: String) {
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
    Window(onCloseRequest = onClose, state = state, title = Texts.SETTINGS_TITLE) {
        XiaTheme {
            Surface(Modifier.fillMaxSize(), color = Paper) {
                Row(Modifier.fillMaxSize()) {
                    Column(
                        Modifier.width(230.dp).fillMaxHeight()
                            .background(Paper)
                            .padding(horizontal = 12.dp, vertical = 24.dp),
                    ) {
                        Text(
                            Texts.APP,
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Light, letterSpacing = 4.sp), maxLines = 1, softWrap = false,
                            color = Ink,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                        Spacer(Modifier.height(12.dp))
                        SectionList(section) { section = it }
                    }
                    Box(Modifier.width(1.dp).fillMaxHeight().background(Hairline))
                    // Cada sección tiene su propio scroll: al volver a una, arranca arriba y entra con su animación.
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                    AnimatedContent(
                        targetState = section,
                        transitionSpec = Motion.pageChange(),
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    ) { shown ->
                        Column(
                            Modifier.fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 32.dp, vertical = 24.dp),
                        ) {
                            Text(shown.title, style = MaterialTheme.typography.headlineMedium)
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
    }
}

private val ITEM_HEIGHT = 42.dp
private val ITEM_GAP = 4.dp

/** La lista de secciones: una sola pastilla que se desliza hasta la elegida, como el selector de iOS. */
@Composable
private fun SectionList(selected: Section, onSelect: (Section) -> Unit) {
    val index = Section.values().indexOf(selected)
    val offset by animateDpAsState((ITEM_HEIGHT + ITEM_GAP) * index, Motion.settle())
    Box(Modifier.fillMaxWidth()) {
        Box(
            Modifier.offset(y = offset).fillMaxWidth().height(ITEM_HEIGHT)
                .background(Raised2, RoundedCornerShape(12.dp)),
        )
        Column(verticalArrangement = Arrangement.spacedBy(ITEM_GAP)) {
            Section.values().forEachIndexed { i, s ->
                val chosen = s == selected
                val color by animateColorAsState(if (chosen) Ink else Muted, Motion.settle())
                Box(
                    Modifier.fillMaxWidth().height(ITEM_HEIGHT)
                        .appear(i, distance = 8)
                        .tappable(pressed = 0.97f) { onSelect(s) }
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(s.title, style = MaterialTheme.typography.titleSmall, color = color)
                }
            }
        }
    }
}
