package com.controlxia.windows.assistant

import com.controlxia.brain.tools.ActionCategory

/**
 * Lo que un pedido del teléfono no puede hacer aunque la política diga "permitir": ver la pantalla
 * y manejar el mouse y el teclado. Las categorías que piden confirmación ya se frenan solas (desde
 * el teléfono nadie puede confirmar), pero estas dos no preguntan.
 */
private val REMOTE_BLOCKED = setOf(ActionCategory.SCREEN_READ, ActionCategory.INPUT_CONTROL)

/** El motivo para no hacerlo si el pedido viene del teléfono; null si puede seguir. */
fun remoteRefusal(category: ActionCategory): String? =
    if (category in REMOTE_BLOCKED) "No lo hice: los pedidos del teléfono no pueden ver la pantalla ni manejar el mouse y el teclado." else null
