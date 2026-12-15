package com.controlxia.desktop.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Vincular la app ControlXIA del teléfono para que maneje esta PC por el wifi de casa. */
@Composable
fun PhoneSection(app: AppContext) {
    val s by app.settings.state.collectAsState()
    val status by app.controller.phone.status.collectAsState()
    var code by remember { mutableStateOf(app.controller.phoneCode()) }

    Hint(
        "Con la app ControlXIA del teléfono podés apagar, bloquear o suspender esta PC, manejar el volumen y la música, " +
            "abrir páginas y mandarle pedidos a ${s.agentName}. Reemplaza al script ControlXIA-PC.ps1.",
    )
    SwitchRow("Dejar que el teléfono maneje esta PC", "Solo desde tu red de casa y con el código de abajo.", s.phoneLink) { on ->
        app.settings.update { it.copy(phoneLink = on) }
    }
    Text(status, style = MaterialTheme.typography.labelSmall, color = if (s.phoneLink) Accent else Muted)

    SectionLabel("Código para vincular")
    Text(code, style = TextStyle(fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 28.sp, letterSpacing = 3.sp))
    Hint("En el teléfono: Ajustes › Casa › Buscar compus › Vincular, y escribí este código.")
    OutlinedButton(onClick = { code = app.controller.newPhoneCode() }, modifier = Modifier.padding(top = 6.dp)) {
        Text("Cambiar el código")
    }
    Hint("Si lo cambiás, hay que volver a vincular el teléfono.")

    SectionLabel("Nombre de esta PC")
    OutlinedTextField(
        value = s.pcName,
        onValueChange = { v -> app.settings.update { it.copy(pcName = v) } },
        placeholder = { Text(app.controller.pcName()) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )

    SectionLabel("Si no la encuentra")
    Hint(
        "• La primera vez Windows pregunta si dejás que ControlXIA use la red: permitilo en redes privadas.\n" +
            "• Tu wifi tiene que estar como red privada (Configuración › Red › Propiedades).\n" +
            "• Si antes instalaste ControlXIA-PC.ps1, desinstalalo con -Uninstall: usa los mismos puertos.\n" +
            "• Para prenderla desde el teléfono (Wake-on-LAN) conviene el cable de red.",
    )
}
