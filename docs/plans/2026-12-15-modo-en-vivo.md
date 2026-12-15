# Modo en vivo Implementation Plan

> **For agentic workers:** Implement this plan task-by-task (in Claude Code: subagent-driven development or plan execution). Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Que ControlXIA tenga un "modo en vivo" al estilo Skydive (voz en streaming + pantalla como video + acciones mientras hablás) y una pizarra sobre la pantalla para mostrar ideas, señalar y enseñar.

**Architecture:** Tres fases que se entregan solas. A: pizarra, `do_steps`, mouse animado y prioridad del usuario sobre el asistente actual, con un `ToolGate` común para permisos. B: interfaz `RealtimeSession` en `:brain` (Gemini Live y OpenAI Realtime sobre WebSocket de OkHttp) y un `LiveController` en `:windows` que une micrófono, parlante, capturas, tools y confirmaciones; UI en `:desktop`. C: enseñar (`wait_for_user`) y aprender programas (notas + `read_web_page`).

**Tech Stack:** Kotlin 2.1.21, Compose Desktop 1.8.2, kotlinx-coroutines 1.10.2, kotlinx-serialization 1.8.1, OkHttp 4.12.0 (WebSocket) + MockWebServer, JNA platform 5.14.0, javax.sound, kotlin.test/JUnit 5.

**Spec:** `docs/specs/2026-12-15-modo-en-vivo.md` (leer antes de empezar; las tablas de proveedores, tools y configuración son la fuente de los valores).

## Global Constraints

- No agregar dependencias nuevas: todo sale de las ya declaradas en `brain/build.gradle.kts`, `windows/build.gradle.kts` y `desktop/build.gradle.kts`.
- `:brain` no conoce Windows ni Compose; `:windows` no conoce Compose; la UI va en `:desktop`.
- JVM target 17. Identificadores en inglés; comentarios, textos de UI y frases habladas en español rioplatense con voseo ("Tocá", "Decí").
- Comandos: `./gradlew :brain:test`, `./gradlew :windows:test`, `./gradlew :desktop:compileKotlin` (si el wrapper no puede descargar, el `gradle` instalado sirve igual).
- Gemini Live: `wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent`, clave en el header `x-goog-api-key`, modelo por defecto `gemini-3.1-flash-live-preview`, entrada `audio/pcm;rate=16000`, salida PCM16 24 kHz.
- OpenAI Realtime: `wss://api.openai.com/v1/realtime?model=<modelo>`, header `Authorization: Bearer <clave>`, modelos `gpt-realtime-2.1` y `gpt-realtime-2.1-mini`, audio PCM16 24 kHz entrada y salida.
- Si un mensaje de protocolo de este plan no coincide con https://ai.google.dev/api/live o https://platform.openai.com/docs/api-reference/realtime, mandan las docs: se corrige el código y el test, y se anota en el commit.
- Capturas: ancho máximo 1024 px, JPEG calidad 0.6, nunca más de 700 000 bytes por imagen; Gemini ≤ 1 imagen/s; OpenAI ≥ 3000 ms entre imágenes.
- Valores por defecto: atajo en vivo `Ctrl+Alt+Space`; esperar 2000 ms tras actividad del usuario; Esc dos veces en < 1000 ms para parar; límite diario 60 min; umbral de interrupción 1800 RMS; velocidad de mouse `FAST` (120 ms); colores `#1E1E2E` / `#FFFFFF` / `#7C5CFF`.
- Pantalla y audio nunca se escriben a disco. Las claves solo en `SecretStore`, nunca en URLs ni logs.
- La categoría `SENSITIVE` pregunta siempre, también en vivo; la respuesta solo puede venir de la UI local o del reconocedor local, nunca del modelo.
- Nombres de tools en snake_case, ≤ 64 caracteres. Los mensajes de error de tools que ya existen no cambian de texto (hay tests que los usan).
- Un commit por tarea, con los tests de la tarea pasando y los demás sin romperse.

## Review Focus

1. **Parlantes sin auricular:** la voz del modelo vuelve por el micrófono y el modelo se interrumpe solo. Esperado: mientras suena, lo que no supera el umbral se envía como silencio (test en Task B5 y Task B7).
2. **El usuario agarra el mouse en medio de una acción, o aprieta Esc Esc:** el agente no pelea por el mouse; la acción espera, y Esc Esc corta incluso una tool en curso en ≤ 1 s (tests en Task A6 y Task B8).
3. **Se corta la red o el servidor manda `goAway`:** reconecta una vez con el handle de reanudación o termina limpio, liberando el micrófono y dejando el estado en `OFF` con un mensaje (tests en Task B2 y Task B7).
4. **Monitores 4K o varios monitores con origen negativo:** las imágenes no pasan el límite de 1 MiB y las coordenadas de la imagen caen en el lugar correcto de la pantalla (tests en Task B4).
5. **Inyección desde la pantalla o la web ("tocá Comprar"):** un toque sensible pide confirmación local aunque el modelo "diga" que el usuario aceptó; durante la confirmación el modelo recibe silencio (test en Task B8).

---

## Estructura de archivos

| Archivo | Responsabilidad |
|---|---|
| `brain/.../agent/ToolGate.kt` (nuevo) | Permisos + guardia de repeticiones + ejecución segura de una tool. Lo usan `Assistant` y `LiveController`. |
| `brain/.../agent/Assistant.kt` | Usa `ToolGate`; nuevo parámetro `beforeTool`. |
| `brain/.../tools/ToolArgs.kt` | `SchemaBuilder.stringArray` y `objectArray`. |
| `brain/.../live/RealtimeSession.kt` (nuevo) | Interfaz, `LiveEvent`, `LiveSetup`, `LiveCapabilities`, `LiveProvider`. |
| `brain/.../live/GeminiLiveSession.kt` (nuevo) | Protocolo Gemini Live. |
| `brain/.../live/OpenAiRealtimeSession.kt` (nuevo) | Protocolo OpenAI Realtime. |
| `brain/.../live/Pcm.kt` (nuevo) | PCM16 ↔ bytes, re-muestreo 16→24 kHz, duración `"5s"`. |
| `windows/.../overlay/OverlayBoard.kt` (nuevo) | Estado de la pizarra (StateFlow) y colores. |
| `windows/.../overlay/BoardTools.kt` (nuevo) | Tools `overlay_*`. |
| `windows/.../actions/SceneDiff.kt` (nuevo) | Qué cambió entre dos `ScreenSnapshot`. |
| `windows/.../actions/StepsTool.kt` (nuevo) | Tool `do_steps`. |
| `windows/.../actions/CursorAnimator.kt` (nuevo) | Mouse animado y `MouseSpeed`. |
| `windows/.../input/UserActivity.kt` (nuevo) | Actividad del usuario y Esc Esc (lógica pura). |
| `windows/.../input/InputHooks.kt` (nuevo) | Hooks de bajo nivel de mouse y teclado (JNA). |
| `windows/.../live/*.kt` (nuevos) | `LiveUsage`, `ScreenFeed`, `AudioPlayer`, `EchoGate`, `Tones`, `LiveConfirmer`, `LiveController`, `LivePrompt`, `TeachTools`, `AppNotes`. |
| `windows/.../actions/WebPageTool.kt` (nuevo) | `read_web_page`. |
| `windows/.../config/AppSettings.kt` | `OverlayStyle`, `mouseSpeed`, `customInstructions`, `LivePreferences`. |
| `windows/.../assistant/AssistantController.kt` | Integra pizarra, hooks, `do_steps`, modo en vivo. |
| `windows/.../assistant/DirectCommands.kt` | Comando `LiveMode`. |
| `desktop/.../ui/ClickThrough.kt` (nuevo) | `makeClickThrough` movido desde `NumbersOverlay.kt`. |
| `desktop/.../ui/BoardOverlay.kt`, `LiveOrb.kt`, `LiveSection.kt` (nuevos) | Pizarra, indicador y configuración. |
| `docs/MODO_EN_VIVO.md` (nuevo), `README.md` | Guía de uso. |

`brain/...` = `brain/src/main/kotlin/com/controlxia/brain`, `windows/...` = `windows/src/main/kotlin/com/controlxia/windows`, `desktop/...` = `desktop/src/main/kotlin/com/controlxia/desktop`. Tests en `brain/src/test/kotlin/com/controlxia/brain/` y `windows/src/test/kotlin/com/controlxia/windows/` (paquete plano, como los existentes).

---

# Fase A — Pizarra y control rápido

### Task A1: ToolGate común

**Files:**
- Create: `brain/src/main/kotlin/com/controlxia/brain/agent/ToolGate.kt`
- Modify: `brain/src/main/kotlin/com/controlxia/brain/agent/Assistant.kt` (bucle de tools ~líneas 146-185, `authorize` y `runTool` ~226-263)
- Test: `brain/src/test/kotlin/com/controlxia/brain/ToolGateTest.kt`

**Interfaces:**
- Produces:
  - `data class GateOutcome(val result: ToolResult, val action: ExecutedAction?, val denied: Boolean = false)`
  - `class ToolGate(permissions: PermissionStore, confirmer: Confirmer, maxIdenticalCalls: Int = 2, beforeRun: suspend (Tool, ToolCall) -> String? = { _, _ -> null })` con `fun reset()` (aprobaciones + repeticiones), `fun resetRepeats()`, `suspend fun run(tool: Tool?, call: ToolCall, onProgress: (String) -> Unit = {}): GateOutcome`. `beforeRun` devuelve `null` para seguir, o el motivo para no ejecutar (el resultado es ese texto como error y la acción queda `FAILED`).
  - `Assistant(..., beforeTool: suspend (Tool, ToolCall) -> String? = { _, _ -> null })` y `val gate: ToolGate` público.

- [ ] **Step 1: Write the failing test**

```kotlin
class ToolGateTest {
    private fun call(name: String, args: String = "{}") = ToolCall("id", name, Json.parseToJsonElement(args).jsonObject)
    private fun fake(name: String, cat: ActionCategory, onRun: () -> Unit = {}) =
        tool(name, "x", cat) { onRun(); ToolResult("ok") }
    private class CountingConfirmer(var answer: Boolean = true) : Confirmer {
        var asked = 0
        override suspend fun confirm(question: String): Boolean { asked++; return answer }
    }

    @Test fun `allowed tool runs and reports DONE`() = runTest {
        val gate = ToolGate({ PermissionPolicy.ALLOW }, CountingConfirmer())
        val out = gate.run(fake("a", ActionCategory.INFO), call("a"))
        assertEquals("ok", out.result.text)
        assertEquals(ActionStatus.DONE, out.action!!.status)
    }

    @Test fun `blocked category never runs`() = runTest {
        var ran = false
        val gate = ToolGate({ PermissionPolicy.BLOCK }, CountingConfirmer())
        val out = gate.run(fake("a", ActionCategory.POWER) { ran = true }, call("a"))
        assertFalse(ran); assertTrue(out.result.isError)
        assertEquals(ActionStatus.BLOCKED, out.action!!.status)
        assertEquals("Acción bloqueada por el usuario en la configuración.", out.result.text)
    }

    @Test fun `ask approves a category once until reset`() = runTest {
        val c = CountingConfirmer()
        val gate = ToolGate({ PermissionPolicy.ASK }, c)
        gate.run(fake("a", ActionCategory.CLOSE_APPS), call("a", """{"n":1}"""))
        gate.run(fake("a", ActionCategory.CLOSE_APPS), call("a", """{"n":2}"""))
        assertEquals(1, c.asked)
        gate.reset()
        gate.run(fake("a", ActionCategory.CLOSE_APPS), call("a", """{"n":3}"""))
        assertEquals(2, c.asked)
    }

    @Test fun `sensitive asks every time`() = runTest {
        val c = CountingConfirmer()
        val gate = ToolGate({ PermissionPolicy.ASK }, c)
        repeat(2) { gate.run(fake("s", ActionCategory.SENSITIVE), call("s", """{"n":$it}""")) }
        assertEquals(2, c.asked)
    }

    @Test fun `denial is reported`() = runTest {
        val gate = ToolGate({ PermissionPolicy.ASK }, CountingConfirmer(answer = false))
        val out = gate.run(fake("a", ActionCategory.POWER), call("a"))
        assertTrue(out.denied); assertEquals(ActionStatus.DENIED, out.action!!.status)
    }

    @Test fun `third identical call is refused until resetRepeats`() = runTest {
        val gate = ToolGate({ PermissionPolicy.ALLOW }, CountingConfirmer(), maxIdenticalCalls = 2)
        val t = fake("a", ActionCategory.INFO)
        gate.run(t, call("a")); gate.run(t, call("a"))
        assertTrue(gate.run(t, call("a")).result.text.startsWith("No repitas esta acción"))
        gate.resetRepeats()
        assertEquals("ok", gate.run(t, call("a")).result.text)
    }

    @Test fun `beforeRun runs before the tool and exceptions become FAILED`() = runTest {
        val order = mutableListOf<String>()
        val gate = ToolGate({ PermissionPolicy.ALLOW }, CountingConfirmer(), beforeRun = { _, _ -> order += "before"; null })
        val boom = tool("b", "x", ActionCategory.INFO) { order += "run"; error("se rompió") }
        val out = gate.run(boom, call("b"))
        assertEquals(listOf("before", "run"), order)
        assertEquals(ActionStatus.FAILED, out.action!!.status)
        assertEquals("Error al ejecutar b: se rompió", out.result.text)
    }

    @Test fun `beforeRun can skip a tool with a reason`() = runTest {
        var ran = false
        val gate = ToolGate({ PermissionPolicy.ALLOW }, CountingConfirmer(), beforeRun = { _, _ -> "No lo hice: el usuario siguió usando la PC más de un minuto." })
        val out = gate.run(fake("a", ActionCategory.SCREEN_CONTROL) { ran = true }, call("a"))
        assertFalse(ran); assertTrue(out.result.isError)
        assertEquals(ActionStatus.FAILED, out.action!!.status)
        assertEquals("No lo hice: el usuario siguió usando la PC más de un minuto.", out.result.text)
    }

    @Test fun `unknown tool returns error without action`() = runTest {
        val out = ToolGate({ PermissionPolicy.ALLOW }, CountingConfirmer()).run(null, call("zzz"))
        assertEquals("La herramienta zzz no existe o está bloqueada.", out.result.text)
        assertNull(out.action)
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :brain:test --tests "com.controlxia.brain.ToolGateTest"`
Expected: FAIL, `Unresolved reference: ToolGate`.

- [ ] **Step 3: Implement `ToolGate` and make `Assistant` use it**

Mover a `ToolGate` la lógica de `authorize`, `runTool` y el contador `repeats` de `Assistant.process`, con los mismos textos. `run` llama `beforeRun` solo cuando la tool va a ejecutarse (después de autorizar) y llama `onProgress(tool.progressText(args))` antes de ejecutar. `Assistant` crea `val gate = ToolGate(permissions, confirmer, MAX_IDENTICAL_CALLS, beforeTool)`, llama `gate.reset()` al empezar cada `process`, y conserva su corte "denied" (las llamadas siguientes del mismo paso devuelven "No ejecutado: el usuario canceló el pedido.").

- [ ] **Step 4: Run all brain tests**

Run: `./gradlew :brain:test`
Expected: PASS (los 39 existentes + 9 nuevos).

- [ ] **Step 5: Commit**

```bash
git add brain/src
git commit -m "Extract ToolGate from Assistant for shared permissions and repeat guard"
```

---

### Task A2: Pizarra (estado, colores y tools)

**Files:**
- Create: `windows/src/main/kotlin/com/controlxia/windows/overlay/OverlayBoard.kt`
- Create: `windows/src/main/kotlin/com/controlxia/windows/overlay/BoardTools.kt`
- Modify: `windows/src/main/kotlin/com/controlxia/windows/config/AppSettings.kt` (agregar `OverlayStyle` y `val overlay: OverlayStyle = OverlayStyle()`)
- Modify: `brain/src/main/kotlin/com/controlxia/brain/tools/ToolArgs.kt` (agregar `stringArray`)
- Test: `windows/src/test/kotlin/com/controlxia/windows/OverlayBoardTest.kt`

**Interfaces:**
- Consumes: `ScreenElement` (coordenadas físicas), `tool(...)`, `schema { }`.
- Produces:
  - `SchemaBuilder.stringArray(name: String, description: String, required: Boolean = false)` → `{"type":"array","items":{"type":"string"},"description":...}`.
  - `@Serializable data class OverlayStyle(val background: String = "#1E1E2E", val text: String = "#FFFFFF", val accent: String = "#7C5CFF", val opacity: Float = 0.92f)`.
  - `fun parseHexColor(hex: String): Long?` → `0xFFRRGGBB` para `"#RRGGBB"` o `"RRGGBB"`, si no `null`. `fun OverlayStyle.argb(): Triple<Long, Long, Long>` usando el defecto de cada campo cuando es inválido.
  - `enum class BoardCorner { TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT, CENTER }`, `enum class MarkShape { BOX, CIRCLE }`.
  - `sealed interface BoardItem { val id: String; val expiresAt: Long? }` con `BoardCard(id, title, body, bullets: List<String>, checked: Set<Int>, corner)`, `BoardMark(id, x, y, width, height, shape, label, step: Int?, expiresAt)`, `BoardPointer(id, x, y, label, expiresAt)`, `BoardPulse(id, x, y, expiresAt)`. Coordenadas en píxeles físicos (como `ScreenElement`). `checked` usa índices desde 1.
  - `data class BoardState(val items: List<BoardItem> = emptyList())`
  - `class OverlayBoard(clock: () -> Long = System::currentTimeMillis)` con `val state: StateFlow<BoardState>`, `card(id, title, body, bullets, corner = TOP_RIGHT)`, `check(id, index: Int, done: Boolean = true): Boolean`, `mark(id, x, y, width, height, shape, label, step, seconds = 20)`, `point(id, x, y, label, seconds = 20)`, `pulse(x, y)` (700 ms), `remove(id)`, `clear()`, `prune()`; `MAX_ITEMS = 12`, `MAX_BULLETS = 8`.
  - `fun boardTools(board: OverlayBoard, element: suspend (Int) -> ScreenElement?, toPhysical: (Int, Int) -> Point?): List<Tool>` → `overlay_card {id?, title, text?, bullets?, corner?}`, `overlay_check {card_id, item, done?}`, `overlay_mark {element? | x,y,width?,height?, shape?, label?, step?, seconds?}`, `overlay_point {element? | x,y, label}`, `overlay_clear {id?}`. Todas `ActionCategory.INFO`. `x`/`y` vienen en coordenadas de la última captura y `toPhysical` las pasa a píxeles físicos; con `element`, se usa el centro/rectángulo del elemento.

- [ ] **Step 1: Write the failing test**

```kotlin
class OverlayBoardTest {
    private var now = 0L
    private val board = OverlayBoard { now }
    private val el = ScreenElement(4, "Guardar", "botón", 100, 200, 80, 30)

    @Test fun `card with same id replaces previous`() {
        board.card("c", "A", "", listOf("1")); board.card("c", "B", "", listOf("1", "2"))
        val cards = board.state.value.items.filterIsInstance<BoardCard>()
        assertEquals(1, cards.size); assertEquals("B", cards[0].title)
    }
    @Test fun `check uses 1-based index and rejects out of range`() {
        board.card("c", "Ideas", "", listOf("Barras", "Agujas"))
        assertTrue(board.check("c", 2)); assertFalse(board.check("c", 3))
        assertEquals(setOf(2), (board.state.value.items[0] as BoardCard).checked)
    }
    @Test fun `marks expire and cards stay`() {
        board.card("c", "T", "", emptyList()); board.mark("m", 1, 1, 5, 5, MarkShape.BOX, "x", null, seconds = 5)
        now = 6_000; board.prune()
        assertEquals(listOf("c"), board.state.value.items.map { it.id })
    }
    @Test fun `bullets are capped and items limited`() {
        board.card("c", "T", "", (1..20).map { "$it" })
        assertEquals(8, (board.state.value.items[0] as BoardCard).bullets.size)
        repeat(20) { board.point("p$it", it, it, "") }
        assertEquals(12, board.state.value.items.size)
        assertTrue(board.state.value.items.any { it.id == "c" })   // las tarjetas no se descartan
    }
    @Test fun `overlay_mark by element uses its rectangle`() = runTest {
        val mark = boardTools(board, { if (it == 4) el else null }, { _, _ -> null }).first { it.spec.name == "overlay_mark" }
        mark.run(buildJsonObject { put("element", 4); put("shape", "circle"); put("step", 1) })
        val m = board.state.value.items.single() as BoardMark
        assertEquals(listOf(100, 200, 80, 30), listOf(m.x, m.y, m.width, m.height))
        assertEquals(MarkShape.CIRCLE, m.shape); assertEquals(1, m.step)
    }
    @Test fun `overlay_mark without element or coordinates is an error`() = runTest {
        val mark = boardTools(board, { null }, { _, _ -> null }).first { it.spec.name == "overlay_mark" }
        assertTrue(mark.run(buildJsonObject { }).isError)
    }
    @Test fun `hex colors`() {
        assertEquals(0xFF7C5CFF, parseHexColor("#7C5CFF")); assertEquals(0xFFFFFFFF, parseHexColor("ffffff"))
        assertNull(parseHexColor("#12")); assertNull(parseHexColor("rojo"))
        assertEquals(0xFF1E1E2E, OverlayStyle(background = "nada").argb().first)
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :windows:test --tests "com.controlxia.windows.OverlayBoardTest"`
Expected: FAIL, `Unresolved reference: OverlayBoard`.

- [ ] **Step 3: Implement `OverlayBoard`, `boardTools`, `OverlayStyle`, `parseHexColor`, `stringArray`**

Al pasar `MAX_ITEMS`, se descarta el ítem no-tarjeta más viejo. Cada tool devuelve una frase corta para el modelo ("Tarjeta «Ideas» en pantalla.", "Marqué «Guardar».").

- [ ] **Step 4: Run tests**

Run: `./gradlew :windows:test`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add brain/src windows/src
git commit -m "Add overlay board state, colors and overlay tools"
```

---

### Task A3: Pizarra en pantalla y en el asistente normal

**Files:**
- Create: `desktop/src/main/kotlin/com/controlxia/desktop/ui/ClickThrough.kt` (mover `makeClickThrough` y las constantes `WS_EX_*` desde `NumbersOverlay.kt`)
- Create: `desktop/src/main/kotlin/com/controlxia/desktop/ui/BoardOverlay.kt`
- Modify: `desktop/src/main/kotlin/com/controlxia/desktop/ui/NumbersOverlay.kt`, `desktop/src/main/kotlin/com/controlxia/desktop/Main.kt`
- Modify: `windows/src/main/kotlin/com/controlxia/windows/actions/WindowsToolset.kt`, `ScreenControl.kt`, `InputTools.kt`, `ScreenTools.kt`
- Modify: `windows/src/main/kotlin/com/controlxia/windows/assistant/AssistantController.kt` (`toolGroups()` ~línea 279, `systemPrompt` ~676)

**Interfaces:**
- Consumes: `OverlayBoard`, `BoardState`, `boardTools`, `OverlayStyle.argb()` (Task A2).
- Produces:
  - `internal fun makeClickThrough(window: java.awt.Window)` en `ClickThrough.kt`.
  - `@Composable fun BoardOverlay(state: BoardState, style: OverlayStyle)`.
  - `WindowsToolset(shell, scope, timers, onAct: (x: Int, y: Int) -> Unit = { _, _ -> })`: `ScreenControl` llama `onAct` con el centro físico del elemento justo antes de tocar/escribir; `InputTools` lo llama antes de `mouse_click` (convirtiendo a físico con la escala).
  - `ScreenCapture.toPhysical(x: Int, y: Int): Point` = `toScreen(x, y)` multiplicado por la escala DPI del monitor principal.
  - `AssistantController.board: OverlayBoard` (público) y grupo de tools `"pizarra"`.

- [ ] **Step 1: Mover `makeClickThrough` a `ClickThrough.kt`** y verificar que `NumbersOverlay` sigue compilando.

Run: `./gradlew :desktop:compileKotlin` → Expected: BUILD SUCCESSFUL.

- [ ] **Step 2: Implement `BoardOverlay`** — misma ventana que `NumbersOverlay` (transparente, sin bordes, siempre arriba, `focusable = false`, click-through, cubre la unión de pantallas). Convierte físico→lógico dividiendo por la escala como `NumbersOverlay.Badge`. Dibuja: tarjeta (fondo `background` con `opacity`, título en negrita, viñetas con ☐/☑ en color `accent`, ancho 340 dp, margen 24 dp de la esquina); marca (borde 3 dp `accent`, `CircleShape` si `CIRCLE`, insignia con `step`); flecha (línea de 60 dp hacia el punto + etiqueta); pulso (círculo `accent` que crece de 12 a 48 dp y se desvanece en 700 ms).

- [ ] **Step 3: Wire it**
  - `Main.kt`: `val board by controller.board.state.collectAsState()` y `if (board.items.isNotEmpty()) BoardOverlay(board, s.overlay)`.
  - `AssistantController`: `val board = OverlayBoard()`; un job que llama `board.prune()` cada 500 ms mientras haya ítems; `WindowsToolset(..., onAct = { x, y -> board.pulse(x, y) })`; en `toolGroups()` agregar `ToolGroup("pizarra", "mostrar tarjetas, listas y marcas sobre la pantalla para explicar o enseñar", listOf("mostrame", "mostra", "marca", "marcalas", "senala", "resalta", "ideas", "pasos", "lista", "tarjeta", "pizarra", "ensename", "explicame", "donde esta", "donde queda"), boardTools(board, { n -> toolset.control.elementByNumber(n) }, toolset.screen::toPhysical))`. (Hacer públicas `screen` y `control` en `WindowsToolset` si no lo son; agregar `ScreenControl.elementByNumber(number: Int): ScreenElement?`, que busca en el último snapshot leído.)
  - `systemPrompt`: agregar "Si te piden mostrar ideas o pasos en pantalla, usá overlay_card y tildá cada viñeta con overlay_check a medida que la hacés."

- [ ] **Step 4: Verify**

Run: `./gradlew :windows:test :desktop:compileKotlin`
Expected: PASS y BUILD SUCCESSFUL. Opcional con Xvfb: un `main` temporal que muestre una tarjeta con 3 viñetas (una tildada), una marca circular y una flecha, captura con `import -window root /tmp/board.png`, y borrar el `main` antes del commit.

- [ ] **Step 5: Commit**

```bash
git add desktop/src windows/src
git commit -m "Show the overlay board on screen and offer it to the assistant"
```

---

### Task A4: `do_steps` y qué cambió en pantalla

**Files:**
- Create: `windows/src/main/kotlin/com/controlxia/windows/actions/SceneDiff.kt`
- Create: `windows/src/main/kotlin/com/controlxia/windows/actions/StepsTool.kt`
- Modify: `brain/src/main/kotlin/com/controlxia/brain/tools/ToolArgs.kt` (agregar `objectArray`)
- Modify: `windows/src/main/kotlin/com/controlxia/windows/actions/WindowsToolset.kt` (grupo `programa`), `AssistantController.kt` (`systemPrompt`)
- Test: `windows/src/test/kotlin/com/controlxia/windows/StepsTest.kt`

**Interfaces:**
- Consumes: `ToolGate.run` (Task A1), `ScreenSnapshot`.
- Produces:
  - `SchemaBuilder.objectArray(name: String, description: String, required: Boolean = false, items: SchemaBuilder.() -> Unit)`.
  - `object SceneDiff { fun between(before: ScreenSnapshot?, after: ScreenSnapshot?): String }`.
  - `class StepsTool(byName: (String) -> Tool?, gate: () -> ToolGate, snapshot: suspend () -> ScreenSnapshot?) : Tool` con nombre `do_steps`, categoría `SCREEN_CONTROL`, parámetro `steps` (array de objetos con campos planos `tool` (enum de `STEP_TOOLS` + `"wait"`), `number`, `label`, `text`, `submit`, `keys`, `x`, `y`, `button`, `amount`, `action`, `name`, `app_name`, `ms`). Cada paso arma sus argumentos con los campos presentes menos `tool`.
  - `StepsTool.STEP_TOOLS = setOf("screen_tap", "screen_type", "app_command", "press_keys", "type_text", "mouse_click", "mouse_move", "scroll", "switch_to_window", "open_app", "window_action")`, `MAX_STEPS = 12`, `MAX_WAIT_MS = 3000`.

Reglas de `SceneDiff.between`: si cambió el proceso o el título → `"Ahora la ventana activa es «<title>» (<process>)."`; si no, `"Apareció: «A» (botón 12), …"` (hasta 8, comparando por nombre+tipo) y `"Ya no está: «B», …"` (hasta 5); sin cambios → `"La pantalla no cambió."`; `after == null` → `""`.

- [ ] **Step 1: Write the failing test**

```kotlin
class StepsTest {
    private fun snap(title: String, vararg names: String) =
        ScreenSnapshot("word", title, names.mapIndexed { i, n -> ScreenElement(i + 1, n, "botón", 0, 0, 1, 1) })
    private val log = mutableListOf<String>()
    private fun fake(name: String, cat: ActionCategory = ActionCategory.SCREEN_CONTROL, fail: Boolean = false) =
        tool(name, "x", cat) { args -> log += "$name $args"; ToolResult(if (fail) "falló" else "ok", isError = fail) }
    private val tools = listOf(fake("screen_tap"), fake("type_text"), fake("press_keys", fail = true)).associateBy { it.spec.name }
    private fun steps(json: String) = buildJsonObject { put("steps", Json.parseToJsonElement(json)) }
    private fun stepsTool(policy: PermissionPolicy = PermissionPolicy.ALLOW) =
        StepsTool({ tools[it] }, { ToolGate({ policy }, { true }) }, { snap("Doc1", "Guardar") })

    @Test fun `scene diff`() {
        assertEquals("Ahora la ventana activa es «Guardar como» (word).", SceneDiff.between(snap("Doc1"), snap("Guardar como")))
        assertTrue(SceneDiff.between(snap("D", "A"), snap("D", "A", "B")).contains("Apareció: «B»"))
        assertTrue(SceneDiff.between(snap("D", "A"), snap("D")).contains("Ya no está: «A»"))
        assertEquals("La pantalla no cambió.", SceneDiff.between(snap("D", "A"), snap("D", "A")))
    }
    @Test fun `runs steps in order with flat arguments`() = runTest {
        val r = stepsTool().run(steps("""[{"tool":"screen_tap","number":3},{"tool":"wait","ms":10},{"tool":"type_text","text":"hola"}]"""))
        assertFalse(r.isError)
        assertEquals(listOf("""screen_tap {"number":3}""", """type_text {"text":"hola"}"""), log)
    }
    @Test fun `stops at first failure and says which step`() = runTest {
        val r = stepsTool().run(steps("""[{"tool":"screen_tap","number":1},{"tool":"press_keys","keys":"ctrl+s"},{"tool":"type_text","text":"x"}]"""))
        assertTrue(r.isError); assertTrue(r.text.contains("Paso 2")); assertEquals(2, log.size)
    }
    @Test fun `rejects tools outside the list and too many steps`() = runTest {
        assertTrue(stepsTool().run(steps("""[{"tool":"power_off"}]""")).isError)
        val many = (1..13).joinToString(",", "[", "]") { """{"tool":"screen_tap","number":1}""" }
        assertTrue(stepsTool().run(steps(many)).isError); assertTrue(log.isEmpty())
    }
    @Test fun `each step goes through the gate`() = runTest {
        val r = stepsTool(PermissionPolicy.BLOCK).run(steps("""[{"tool":"screen_tap","number":1}]"""))
        assertTrue(r.isError); assertTrue(log.isEmpty())
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :windows:test --tests "com.controlxia.windows.StepsTest"`
Expected: FAIL, `Unresolved reference: StepsTool`.

- [ ] **Step 3: Implement `SceneDiff`, `StepsTool`, `objectArray`**

`StepsTool.run`: valida todo antes de ejecutar nada; toma `snapshot()` antes y después; `wait` usa `delay(ms.coerceIn(0, MAX_WAIT_MS))`; el texto final es `"Hecho: 1) screen_tap … 2) …"` + `SceneDiff.between(antes, después)`. En `AssistantController`: agregar `StepsTool({ name -> toolGroups().flatMap { it.tools }.firstOrNull { it.spec.name == name } }, { assistant.gate }, { runCatching { toolset.control.read() }.getOrNull() })` al grupo `programa`, y en `systemPrompt`: "Para varias acciones seguidas en el mismo programa usá do_steps en una sola llamada."

- [ ] **Step 4: Run tests**

Run: `./gradlew :brain:test :windows:test`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add brain/src windows/src
git commit -m "Add do_steps batch tool and scene diff"
```

---

### Task A5: Mouse animado y velocidad

**Files:**
- Create: `windows/src/main/kotlin/com/controlxia/windows/actions/CursorAnimator.kt`
- Modify: `windows/src/main/kotlin/com/controlxia/windows/actions/InputTools.kt`, `WindowsToolset.kt`
- Modify: `windows/src/main/kotlin/com/controlxia/windows/config/AppSettings.kt` (`val mouseSpeed: MouseSpeed = MouseSpeed.FAST`)
- Test: `windows/src/test/kotlin/com/controlxia/windows/CursorTest.kt`

**Interfaces:**
- Produces:
  - `@Serializable enum class MouseSpeed(val displayName: String, val durationMs: Int) { INSTANT("Instantáneo", 0), FAST("Rápido", 120), NATURAL("Natural", 350) }`
  - `object CursorPath { fun points(from: Point, to: Point, durationMs: Int, stepMs: Int = 8): List<Point> }` — ease-in-out (`t*t*(3-2t)`), `size = max(1, durationMs / stepMs)`, el último es `to`.
  - `class CursorAnimator(robot: () -> Robot, speed: () -> MouseSpeed) { suspend fun moveTo(target: Point) }` — `delay(stepMs)` entre puntos.
  - `InputTools(robot, screen, animator: CursorAnimator)`; `mouse_click` y `mouse_move` mueven con `animator.moveTo` antes de hacer clic.

- [ ] **Step 1: Write the failing test**

```kotlin
class CursorTest {
    @Test fun `instant is a single point at the target`() {
        assertEquals(listOf(Point(50, 60)), CursorPath.points(Point(0, 0), Point(50, 60), 0))
    }
    @Test fun `natural path eases and ends exactly at target`() {
        val p = CursorPath.points(Point(0, 0), Point(100, 0), 350)
        assertEquals(43, p.size); assertEquals(Point(100, 0), p.last())
        assertTrue(p.first().x < 10); assertTrue(p.zipWithNext().all { (a, b) -> b.x >= a.x })
    }
}
```

- [ ] **Step 2: Run** `./gradlew :windows:test --tests "com.controlxia.windows.CursorTest"` → Expected: FAIL (`Unresolved reference: CursorPath`).
- [ ] **Step 3: Implement** `MouseSpeed`, `CursorPath`, `CursorAnimator` y el cambio en `InputTools`/`WindowsToolset` (`WindowsToolset` recibe `mouseSpeed: () -> MouseSpeed`, el controller pasa `{ settings.current.mouseSpeed }`).
- [ ] **Step 4: Run** `./gradlew :windows:test` → Expected: PASS.
- [ ] **Step 5: Commit**

```bash
git add windows/src
git commit -m "Animate the mouse with a configurable speed"
```

---

### Task A6: Prioridad del usuario y Esc Esc

**Files:**
- Create: `windows/src/main/kotlin/com/controlxia/windows/input/UserActivity.kt`
- Create: `windows/src/main/kotlin/com/controlxia/windows/input/InputHooks.kt`
- Modify: `windows/src/main/kotlin/com/controlxia/windows/assistant/AssistantController.kt` (creación de `assistant` ~línea 165 y `handleCommand` ~511)
- Test: `windows/src/test/kotlin/com/controlxia/windows/UserActivityTest.kt`

**Interfaces:**
- Consumes: `Assistant(beforeTool = ...)` (Task A1).
- Produces:
  - `class UserActivity(clock: () -> Long, var resumeAfterMs: Long = 2_000)` con `fun onUserInput()`, `val lastInputAt: Long` (0 si nunca), `fun isActive(): Boolean`, `suspend fun awaitIdle(maxWaitMs: Long = 60_000): Boolean` (sondea cada 100 ms con `delay`; `true` cuando está quieto, `false` al vencer).
  - `class DoubleEscDetector(clock: () -> Long, windowMs: Long = 1_000) { fun onEsc(): Boolean }` — `true` en el segundo Esc dentro de la ventana; después se reinicia.
  - `class InputHooks(onUserInput: () -> Unit, onEsc: () -> Unit) { fun start(); fun stop(); val isRunning: Boolean }` — `WH_MOUSE_LL` (14) y `WH_KEYBOARD_LL` (13) en un hilo propio con bucle `GetMessage`; ignora eventos con `LLMHF_INJECTED` (0x01) y `LLKHF_INJECTED` (0x10); solo informa "hubo actividad" y Esc (`VK_ESCAPE` = 0x1B, en key-down); `stop` manda `WM_QUIT` con `PostThreadMessage` y quita los hooks. Si `jna-platform` no trae `LowLevelMouseProc`/`MSLLHOOKSTRUCT`, definirlos en el mismo archivo. En no-Windows `start()` no hace nada.
  - `val UI_CATEGORIES = setOf(ActionCategory.SCREEN_CONTROL, ActionCategory.INPUT_CONTROL)`.

- [ ] **Step 1: Write the failing test**

```kotlin
class UserActivityTest {
    @Test fun `active right after input and idle after resume delay`() {
        var now = 1_000L
        val a = UserActivity({ now }, resumeAfterMs = 2_000)
        assertFalse(a.isActive()); a.onUserInput(); assertTrue(a.isActive())
        now += 2_001; assertFalse(a.isActive())
    }
    @Test fun `awaitIdle waits until the user stops`() = runTest {
        val a = UserActivity({ testScheduler.currentTime }, resumeAfterMs = 2_000)
        a.onUserInput()
        assertTrue(a.awaitIdle()); assertTrue(testScheduler.currentTime >= 2_000)
    }
    @Test fun `awaitIdle gives up after maxWait`() = runTest {
        val a = UserActivity({ testScheduler.currentTime }, resumeAfterMs = 2_000)
        val keepBusy = launch { while (true) { a.onUserInput(); delay(500) } }
        assertFalse(a.awaitIdle(maxWaitMs = 5_000)); keepBusy.cancel()
    }
    @Test fun `double esc within one second`() {
        var now = 0L
        val d = DoubleEscDetector({ now })
        assertFalse(d.onEsc()); now = 900; assertTrue(d.onEsc())
        now = 1_000; assertFalse(d.onEsc()); now = 2_500; assertFalse(d.onEsc())
    }
}
```

- [ ] **Step 2: Run** `./gradlew :windows:test --tests "com.controlxia.windows.UserActivityTest"` → Expected: FAIL (`Unresolved reference: UserActivity`).
- [ ] **Step 3: Implement** `UserActivity`, `DoubleEscDetector`, `InputHooks`.
- [ ] **Step 4: Wire into `AssistantController`**
  - `val activity = UserActivity(System::currentTimeMillis)`, `private val escs = DoubleEscDetector(System::currentTimeMillis)`, `private val hooks = InputHooks(onUserInput = activity::onUserInput, onEsc = { if (escs.onEsc()) dismiss() })`.
  - `Assistant(..., beforeTool = { tool, call -> if (tool.categoryFor(call.arguments) in UI_CATEGORIES && !activity.awaitIdle()) "No lo hice: el usuario siguió usando la PC más de un minuto." else null })`. Mientras espera, `_ui.status = "Espero a que termines…"`.
  - En `handleCommand`: `hooks.start()` antes de `assistant.process` y `hooks.stop()` en `finally`.
  - `activity.resumeAfterMs` sale de `settings.current.live.resumeAfterMs` cuando exista (Task B1); hasta entonces 2000.
- [ ] **Step 5: Run** `./gradlew :windows:test :desktop:compileKotlin` → Expected: PASS / BUILD SUCCESSFUL.
- [ ] **Step 6: Commit**

```bash
git add windows/src
git commit -m "Pause UI actions while the user is using the PC; Esc twice cancels"
```

**Fin de la Fase A:** se puede compilar el portable (`./gradlew :desktop:portableWindowsZip -PtargetOs=windows`) y probar en Windows "mostrame en pantalla ideas para ordenar mi escritorio" y "marcá el botón Guardar".

---

# Fase B — Sesión en vivo

### Task B1: Preferencias en vivo, proveedores y uso diario

**Files:**
- Create: `brain/src/main/kotlin/com/controlxia/brain/live/RealtimeSession.kt` (solo `LiveProvider` en esta tarea; el resto en B2)
- Create: `windows/src/main/kotlin/com/controlxia/windows/live/LiveUsage.kt`
- Modify: `windows/src/main/kotlin/com/controlxia/windows/config/AppSettings.kt`
- Test: `windows/src/test/kotlin/com/controlxia/windows/LiveSettingsTest.kt`

**Interfaces:**
- Produces:
  - `enum class LiveProvider(val displayName: String, val keyFrom: LlmProviderType, val models: List<String>, val voices: List<String>)`: `GEMINI("Gemini Live (Google)", LlmProviderType.GEMINI, listOf("gemini-3.1-flash-live-preview"), listOf("Kore", "Puck", "Aoede", "Charon"))`, `OPENAI("OpenAI Realtime", LlmProviderType.OPENAI, listOf("gpt-realtime-2.1", "gpt-realtime-2.1-mini"), listOf("marin", "cedar"))`.
  - `@Serializable data class LivePreferences(val provider: LiveProvider = LiveProvider.GEMINI, val model: String = "", val voice: String = "", val hotkey: String = "Ctrl+Alt+Space", val sendScreen: Boolean = true, val resumeAfterMs: Long = 2_000, val dailyMinutes: Int = 60, val bargeInLevel: Int = 1_800)` con `fun modelOrDefault() = model.ifBlank { provider.models.first() }` y `fun voiceOrDefault() = voice.ifBlank { provider.voices.first() }`.
  - `AppSettings`: `val live: LivePreferences = LivePreferences()`, `val customInstructions: String = ""`.
  - `class LiveUsage(file: File, today: () -> LocalDate = LocalDate::now)` con `fun add(seconds: Long)`, `fun usedTodaySeconds(): Long`, `fun remainingSeconds(limitMinutes: Int): Long` (`limitMinutes <= 0` → `Long.MAX_VALUE`). Archivo JSON `{"date":"2026-12-15","seconds":123}` en `AppPaths.dataDir/live-usage.json`.

- [ ] **Step 1: Write the failing test**

```kotlin
class LiveSettingsTest {
    @Test fun `old settings file loads with live defaults`(@TempDir dir: Path) {
        val f = dir.resolve("settings.json").toFile().apply { writeText("""{"agentName":"Lola"}""") }
        val s = SettingsRepository(f).current
        assertEquals("Lola", s.agentName); assertEquals(LiveProvider.GEMINI, s.live.provider)
        assertEquals("gemini-3.1-flash-live-preview", s.live.modelOrDefault()); assertEquals("Ctrl+Alt+Space", s.live.hotkey)
    }
    @Test fun `usage accumulates per day and resets the next day`(@TempDir dir: Path) {
        var day = LocalDate.of(2026, 12, 15)
        val u = LiveUsage(dir.resolve("u.json").toFile()) { day }
        u.add(90); u.add(30)
        assertEquals(120, u.usedTodaySeconds()); assertEquals(60 * 60 - 120, u.remainingSeconds(60))
        day = day.plusDays(1); assertEquals(0, u.usedTodaySeconds())
    }
    @Test fun `corrupt usage file counts as zero and zero limit is unlimited`(@TempDir dir: Path) {
        val f = dir.resolve("u.json").toFile().apply { writeText("{roto") }
        val u = LiveUsage(f) { LocalDate.of(2026, 12, 15) }
        assertEquals(0, u.usedTodaySeconds()); assertEquals(Long.MAX_VALUE, u.remainingSeconds(0))
    }
}
```

- [ ] **Step 2: Run** `./gradlew :windows:test --tests "com.controlxia.windows.LiveSettingsTest"` → Expected: FAIL (`Unresolved reference: LiveProvider`).
- [ ] **Step 3: Implement** `LiveProvider`, `LivePreferences`, campos nuevos de `AppSettings`, `LiveUsage`; en `AssistantController` usar `settings.current.live.resumeAfterMs` para `activity` (Task A6) y sumar `"Instrucciones del usuario: <customInstructions>"` al final de `systemPrompt` cuando no esté vacío.
- [ ] **Step 4: Run** `./gradlew :brain:test :windows:test` → Expected: PASS.
- [ ] **Step 5: Commit**

```bash
git add brain/src windows/src
git commit -m "Add live mode preferences, providers and daily usage"
```

---

### Task B2: `RealtimeSession` y Gemini Live

**Files:**
- Modify: `brain/src/main/kotlin/com/controlxia/brain/live/RealtimeSession.kt`
- Create: `brain/src/main/kotlin/com/controlxia/brain/live/Pcm.kt`
- Create: `brain/src/main/kotlin/com/controlxia/brain/live/GeminiLiveSession.kt`
- Modify: `brain/src/main/kotlin/com/controlxia/brain/llm/GeminiProvider.kt` (extraer `internal fun geminiFunctionDeclarations(tools: List<ToolSpec>): JsonArray` y usarla en `GeminiProvider`)
- Test: `brain/src/test/kotlin/com/controlxia/brain/GeminiLiveTest.kt`

**Interfaces:**
- Produces:

```kotlin
sealed interface LiveEvent {
    data class AudioOut(val pcm24k: ByteArray) : LiveEvent
    data class UserTranscript(val text: String, val final: Boolean) : LiveEvent
    data class ModelTranscript(val text: String, val final: Boolean) : LiveEvent
    data class ToolCall(val id: String, val name: String, val arguments: JsonObject) : LiveEvent
    data class ToolCancel(val ids: List<String>) : LiveEvent
    data object Interrupted : LiveEvent
    data object TurnComplete : LiveEvent
    data class Usage(val inputTokens: Int, val outputTokens: Int) : LiveEvent
    data class GoingAway(val timeLeftMs: Long) : LiveEvent
    data class Failed(val message: String, val retryable: Boolean) : LiveEvent
    data object Closed : LiveEvent
}
data class LiveSetup(val model: String, val apiKey: String, val instructions: String, val tools: List<ToolSpec>,
                     val voice: String, val languageCode: String = "es-US", val googleSearch: Boolean = true)
data class LiveCapabilities(val continuousVideo: Boolean, val minFrameIntervalMs: Long, val inputSampleRate: Int)
class LiveException(message: String) : Exception(message)
interface RealtimeSession {
    val capabilities: LiveCapabilities
    val events: Flow<LiveEvent>
    suspend fun connect(setup: LiveSetup)      // vuelve cuando el servidor confirma; LiveException si falla (15 s máx.)
    suspend fun reconnect()                    // misma configuración, reanudando si hay handle
    fun sendAudio(pcm16k: ShortArray)
    fun sendFrame(jpeg: ByteArray): Boolean    // false si se descartó (tamaño o ritmo)
    fun sendText(text: String)
    fun sendToolResult(id: String, name: String, result: ToolResult)
    fun close()
}
object Pcm {
    fun toBytes(samples: ShortArray): ByteArray              // little endian
    fun upsample16kTo24k(samples: ShortArray): ShortArray    // interpolación lineal, el último índice se repite
    fun durationMs(text: String): Long                       // "5s" → 5000, "1.5s" → 1500, inválido → 0
}
const val GEMINI_LIVE_URL = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
class GeminiLiveSession(client: OkHttpClient, url: String = GEMINI_LIVE_URL) : RealtimeSession
```

  `GeminiLiveSession.capabilities = LiveCapabilities(continuousVideo = true, minFrameIntervalMs = 1_000, inputSampleRate = 16_000)`. `MAX_FRAME_BYTES = 700_000`. Eventos por `Channel(UNLIMITED).receiveAsFlow()`.

  Mensajes:
  - Setup (primer y único mensaje antes de `setupComplete`): `{"setup":{"model":"models/<model>","generationConfig":{"responseModalities":["AUDIO"],"speechConfig":{"voiceConfig":{"prebuiltVoiceConfig":{"voiceName":"<voice>"}},"languageCode":"<lang>"}},"systemInstruction":{"parts":[{"text":"<instructions>"}]},"tools":[{"functionDeclarations":[...]},{"googleSearch":{}}],"inputAudioTranscription":{},"outputAudioTranscription":{},"contextWindowCompression":{"slidingWindow":{}},"sessionResumption":{}}}` (con `"handle":"<h>"` dentro de `sessionResumption` al reanudar; sin `googleSearch` si `googleSearch = false`).
  - Audio: `{"realtimeInput":{"audio":{"data":"<b64>","mimeType":"audio/pcm;rate=16000"}}}`; imagen: `{"realtimeInput":{"video":{"data":"<b64>","mimeType":"image/jpeg"}}}`; texto: `{"realtimeInput":{"text":"..."}}`.
  - Resultado: `{"toolResponse":{"functionResponses":[{"id":"<id>","name":"<name>","response":{"result":"<texto>"}}]}}` (`"error"` en vez de `"result"` si `isError`).
  - Servidor (texto **o binario** UTF-8): `setupComplete`; `serverContent.modelTurn.parts[].inlineData.data` → `AudioOut`; `serverContent.outputTranscription.text` → `ModelTranscript(final=false)`; `serverContent.inputTranscription.text` → `UserTranscript(final=false)`; `serverContent.interrupted` → `Interrupted`; `serverContent.turnComplete` → `TurnComplete`; `toolCall.functionCalls[]` → `ToolCall`; `toolCallCancellation.ids` → `ToolCancel`; `goAway.timeLeft` → `GoingAway`; `sessionResumptionUpdate.newHandle` (si `resumable`) se guarda; `usageMetadata.promptTokenCount/responseTokenCount` → `Usage`; cierre → `Closed`, falla de red → `Failed(retryable = true)`.

- [ ] **Step 1: Write the failing test** (servidor WebSocket de MockWebServer; helper `server(handler)` que devuelve la URL `ws://…` y una lista de mensajes recibidos)

```kotlin
class GeminiLiveTest {
    private val server = MockWebServer()
    private val received = LinkedBlockingQueue<JsonObject>()
    private var serverSocket: WebSocket? = null
    private fun start(onSetup: (WebSocket) -> Unit = { it.send("""{"setupComplete":{}}""") }): String {
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { serverSocket = webSocket }
            override fun onMessage(webSocket: WebSocket, text: String) {
                val msg = Json.parseToJsonElement(text).jsonObject
                received += msg
                if ("setup" in msg) onSetup(webSocket)
            }
        }))
        return server.url("/live").toString().replace("http", "ws")
    }
    private val setup = LiveSetup("gemini-x", "k", "Sos Xia", listOf(ToolSpec("screen_tap", "Toca", schema { integer("number", "n") })), "Kore")

    @AfterTest fun stop() = server.shutdown()

    @Test fun `connect sends setup first and waits for setupComplete`() = runBlocking {
        val s = GeminiLiveSession(OkHttpClient(), start())
        s.connect(setup)
        val first = received.take()["setup"]!!.jsonObject
        assertEquals("models/gemini-x", first["model"]!!.jsonPrimitive.content)
        assertEquals("AUDIO", first["generationConfig"]!!.jsonObject["responseModalities"]!!.jsonArray[0].jsonPrimitive.content)
        assertEquals("screen_tap", first["tools"]!!.jsonArray[0].jsonObject["functionDeclarations"]!!.jsonArray[0].jsonObject["name"]!!.jsonPrimitive.content)
        assertTrue("inputAudioTranscription" in first && "contextWindowCompression" in first)
        assertEquals("k", server.takeRequest().getHeader("x-goog-api-key"))
        s.close()
    }
    @Test fun `audio is pcm16 little endian at 16 kHz`() = runBlocking {
        val s = GeminiLiveSession(OkHttpClient(), start()); s.connect(setup); received.take()
        s.sendAudio(shortArrayOf(1, -2))
        val audio = received.poll(2, SECONDS)!!["realtimeInput"]!!.jsonObject["audio"]!!.jsonObject
        assertEquals("audio/pcm;rate=16000", audio["mimeType"]!!.jsonPrimitive.content)
        assertContentEquals(byteArrayOf(1, 0, 0xFE.toByte(), 0xFF.toByte()), Base64.getDecoder().decode(audio["data"]!!.jsonPrimitive.content))
        s.close()
    }
    @Test fun `server messages become events, also binary frames`() = runBlocking {
        val s = GeminiLiveSession(OkHttpClient(), start { ws ->
            ws.send("""{"setupComplete":{}}""")
            ws.send("""{"serverContent":{"modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"AQIDBA=="}}]}}}""")
            ws.send("""{"serverContent":{"outputTranscription":{"text":"Hola"}}}""".encodeUtf8())
            ws.send("""{"serverContent":{"inputTranscription":{"text":"abrí"}}}""")
            ws.send("""{"toolCall":{"functionCalls":[{"id":"c1","name":"screen_tap","args":{"number":3}}]}}""")
            ws.send("""{"serverContent":{"interrupted":true}}""")
            ws.send("""{"serverContent":{"turnComplete":true}}""")
            ws.send("""{"goAway":{"timeLeft":"5s"}}""")
            ws.send("""{"toolCallCancellation":{"ids":["c1"]}}""")
        })
        s.connect(setup)
        val ev = s.events.take(8).toList()
        assertEquals(4, (ev[0] as LiveEvent.AudioOut).pcm24k.size)
        assertEquals(LiveEvent.ModelTranscript("Hola", false), ev[1])
        assertEquals(LiveEvent.UserTranscript("abrí", false), ev[2])
        assertEquals(LiveEvent.ToolCall("c1", "screen_tap", buildJsonObject { put("number", 3) }), ev[3])
        assertEquals(listOf(LiveEvent.Interrupted, LiveEvent.TurnComplete, LiveEvent.GoingAway(5_000), LiveEvent.ToolCancel(listOf("c1"))), ev.drop(4))
        s.close()
    }
    @Test fun `tool results and oversized frames`() = runBlocking {
        val s = GeminiLiveSession(OkHttpClient(), start()); s.connect(setup); received.take()
        s.sendToolResult("c1", "screen_tap", ToolResult("Tocado"))
        val r = received.poll(2, SECONDS)!!["toolResponse"]!!.jsonObject["functionResponses"]!!.jsonArray[0].jsonObject
        assertEquals("c1", r["id"]!!.jsonPrimitive.content)
        assertEquals("Tocado", r["response"]!!.jsonObject["result"]!!.jsonPrimitive.content)
        assertFalse(s.sendFrame(ByteArray(800_000))); assertNull(received.poll(300, MILLISECONDS))
        s.close()
    }
    @Test fun `reconnect resumes with the last handle`() = runBlocking {
        val url = start { ws -> ws.send("""{"setupComplete":{}}"""); ws.send("""{"sessionResumptionUpdate":{"newHandle":"h1","resumable":true}}""") }
        start()   // segunda conexión
        val s = GeminiLiveSession(OkHttpClient(), url); s.connect(setup); received.take()
        delay(200); s.reconnect()
        val second = received.take()["setup"]!!.jsonObject
        assertEquals("h1", second["sessionResumption"]!!.jsonObject["handle"]!!.jsonPrimitive.content)
        s.close()
    }
    @Test fun `pcm helpers`() {
        assertContentEquals(shortArrayOf(0, 200, 300), Pcm.upsample16kTo24k(shortArrayOf(0, 300)))
        assertEquals(768, Pcm.upsample16kTo24k(ShortArray(512)).size)
        assertEquals(1_500, Pcm.durationMs("1.5s")); assertEquals(0, Pcm.durationMs("x"))
    }
}
```

- [ ] **Step 2: Run** `./gradlew :brain:test --tests "com.controlxia.brain.GeminiLiveTest"` → Expected: FAIL (`Unresolved reference: GeminiLiveSession`).
- [ ] **Step 3: Implement** la interfaz, `Pcm`, `GeminiLiveSession` y `geminiFunctionDeclarations` (mismo filtro de `properties` vacío que hoy). La URL de prueba `ws://` funciona con OkHttp; el header `x-goog-api-key` va siempre.
- [ ] **Step 4: Run** `./gradlew :brain:test` → Expected: PASS (incluye `ProvidersTest` sin cambios).
- [ ] **Step 5 (manual, opcional): prueba real** — `GEMINI_API_KEY=... ./gradlew :brain:test --tests "*GeminiLiveSmoke*"` con un test que se salta solo (`Assumptions.assumeTrue(System.getenv("GEMINI_API_KEY") != null)`), conecta con `gemini-3.1-flash-live-preview`, manda `sendText("Decí hola")` y espera un `AudioOut` en 20 s. Si el servidor rechaza algo del setup, corregir según la doc y anotarlo en el commit.
- [ ] **Step 6: Commit**

```bash
git add brain/src
git commit -m "Add RealtimeSession and Gemini Live session over WebSocket"
```

---

### Task B3: OpenAI Realtime

**Files:**
- Create: `brain/src/main/kotlin/com/controlxia/brain/live/OpenAiRealtimeSession.kt`
- Test: `brain/src/test/kotlin/com/controlxia/brain/OpenAiRealtimeTest.kt`

**Interfaces:**
- Consumes: `RealtimeSession`, `LiveEvent`, `LiveSetup`, `Pcm` (Task B2).
- Produces: `class OpenAiRealtimeSession(client: OkHttpClient, baseUrl: String = "wss://api.openai.com/v1/realtime", clock: () -> Long = System::currentTimeMillis) : RealtimeSession` con `capabilities = LiveCapabilities(continuousVideo = false, minFrameIntervalMs = 3_000, inputSampleRate = 16_000)` (re-muestrea por dentro a 24 kHz).

  Mensajes:
  - Al abrir: `{"type":"session.update","session":{"type":"realtime","instructions":"...","output_modalities":["audio"],"audio":{"input":{"format":{"type":"audio/pcm","rate":24000},"turn_detection":{"type":"semantic_vad"},"transcription":{"model":"gpt-4o-mini-transcribe"}},"output":{"format":{"type":"audio/pcm","rate":24000},"voice":"<voice>"}},"tools":[{"type":"function","name":"...","description":"...","parameters":{...}}],"tool_choice":"auto"}}`; `connect` vuelve con `session.updated`.
  - Audio: `{"type":"input_audio_buffer.append","audio":"<b64 de 24 kHz>"}`. Imagen: `{"type":"conversation.item.create","item":{"type":"message","role":"user","content":[{"type":"input_image","image_url":"data:image/jpeg;base64,<b64>"}]}}` (descarta si pasaron < 3000 ms desde la última o > 700 000 bytes). Texto: `conversation.item.create` con `{"type":"input_text","text":"..."}` + `{"type":"response.create"}`.
  - Resultado: `{"type":"conversation.item.create","item":{"type":"function_call_output","call_id":"<id>","output":"<texto>"}}`; un solo `{"type":"response.create"}` cuando ya llegó `response.done` y no quedan llamadas pendientes de esa respuesta.
  - Servidor: `response.output_audio.delta.delta` → `AudioOut`; `response.output_audio_transcript.delta` / `.done` → `ModelTranscript(final=false/true)`; `conversation.item.input_audio_transcription.completed.transcript` → `UserTranscript(final=true)`; `input_audio_buffer.speech_started` → `Interrupted`; `response.function_call_arguments.done {call_id,name,arguments}` → `ToolCall` (argumentos JSON parseados; inválidos → `{}`); `response.done` → `Usage(response.usage.input_tokens, output_tokens)` (solo si viene `usage`) + `TurnComplete`; `error.error.message` → `Failed(retryable=false)`.

- [ ] **Step 1: Write the failing test**

```kotlin
class OpenAiRealtimeTest {
    private val server = MockWebServer()
    private val received = LinkedBlockingQueue<JsonObject>()
    private fun session(clock: () -> Long = { 0L }, onUpdate: (WebSocket) -> Unit = { it.send("""{"type":"session.updated"}""") }): OpenAiRealtimeSession {
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                val msg = Json.parseToJsonElement(text).jsonObject; received += msg
                if (msg.str("type") == "session.update") onUpdate(webSocket)
            }
        }))
        return OpenAiRealtimeSession(OkHttpClient(), server.url("/v1/realtime").toString().replace("http", "ws"), clock)
    }
    private val setup = LiveSetup("gpt-x", "k", "Sos Xia", listOf(ToolSpec("screen_tap", "Toca", schema { integer("number", "n") })), "marin")
    private fun JsonObject.str(k: String) = this[k]!!.jsonPrimitive.content
    private fun JsonObject.path(vararg keys: String): JsonObject = keys.fold(this) { o, k -> o[k]!!.jsonObject }
    @AfterTest fun stop() = server.shutdown()

    @Test fun `session update shape`() = runBlocking {
        val s = session(); s.connect(setup)
        val u = received.take(); assertEquals("session.update", u.str("type"))
        val sess = u["session"]!!.jsonObject
        assertEquals("realtime", sess.str("type"))
        assertEquals(24000, sess.path("audio", "input", "format")["rate"]!!.jsonPrimitive.int)
        assertEquals("semantic_vad", sess.path("audio", "input", "turn_detection").str("type"))
        assertEquals("marin", sess.path("audio", "output").str("voice"))
        assertEquals("function", sess["tools"]!!.jsonArray[0].jsonObject.str("type"))
        assertEquals("Bearer k", server.takeRequest().getHeader("Authorization"))
    }
    @Test fun `audio is resampled to 24 kHz`() = runBlocking {
        val s = session(); s.connect(setup); received.take()
        s.sendAudio(ShortArray(512))
        val m = received.poll(2, SECONDS)!!; assertEquals("input_audio_buffer.append", m.str("type"))
        assertEquals(768 * 2, Base64.getDecoder().decode(m.str("audio")).size)
    }
    @Test fun `events map from server types`() = runBlocking {
        val s = session(onUpdate = { ws ->
            ws.send("""{"type":"session.updated"}""")
            ws.send("""{"type":"response.output_audio.delta","delta":"AQIDBA=="}""")
            ws.send("""{"type":"response.output_audio_transcript.done","transcript":"Listo"}""")
            ws.send("""{"type":"conversation.item.input_audio_transcription.completed","transcript":"abrí word"}""")
            ws.send("""{"type":"input_audio_buffer.speech_started"}""")
            ws.send("""{"type":"response.function_call_arguments.done","call_id":"c1","name":"screen_tap","arguments":"{\"number\":3}"}""")
            ws.send("""{"type":"response.done","response":{"usage":{"input_tokens":10,"output_tokens":5}}}""")
            ws.send("""{"type":"error","error":{"message":"clave inválida"}}""")
        })
        s.connect(setup)
        val ev = withTimeout(5_000) { s.events.take(8).toList() }
        assertEquals(4, (ev[0] as LiveEvent.AudioOut).pcm24k.size)
        assertEquals(LiveEvent.ModelTranscript("Listo", true), ev[1])
        assertEquals(LiveEvent.UserTranscript("abrí word", true), ev[2])
        assertEquals(LiveEvent.Interrupted, ev[3])
        assertEquals(LiveEvent.ToolCall("c1", "screen_tap", buildJsonObject { put("number", 3) }), ev[4])
        assertEquals(listOf(LiveEvent.Usage(10, 5), LiveEvent.TurnComplete, LiveEvent.Failed("clave inválida", false)), ev.drop(5))
    }
    @Test fun `one response create after all tool results and response done`() = runBlocking {
        val s = session(onUpdate = { ws ->
            ws.send("""{"type":"session.updated"}""")
            ws.send("""{"type":"response.function_call_arguments.done","call_id":"c1","name":"a","arguments":"{}"}""")
            ws.send("""{"type":"response.function_call_arguments.done","call_id":"c2","name":"b","arguments":"{}"}""")
            ws.send("""{"type":"response.done","response":{}}""")
        })
        s.connect(setup); received.take()
        withTimeout(5_000) { s.events.take(3).toList() }      // ToolCall, ToolCall, TurnComplete (sin usage no hay Usage)
        s.sendToolResult("c1", "a", ToolResult("uno"))
        assertEquals("function_call_output", received.poll(2, SECONDS)!!.path("item").str("type"))
        assertNull(received.poll(300, MILLISECONDS))          // todavía falta c2
        s.sendToolResult("c2", "b", ToolResult("dos"))
        assertEquals("function_call_output", received.poll(2, SECONDS)!!.path("item").str("type"))
        assertEquals("response.create", received.poll(2, SECONDS)!!.str("type"))
        assertNull(received.poll(300, MILLISECONDS))
    }
    @Test fun `frames are throttled to one every 3 s`() = runBlocking {
        var now = 0L
        val s = session(clock = { now }); s.connect(setup); received.take()
        assertTrue(s.sendFrame(ByteArray(10))); now = 2_000; assertFalse(s.sendFrame(ByteArray(10)))
        now = 3_100; assertTrue(s.sendFrame(ByteArray(10)))
        assertTrue(received.poll(2, SECONDS)!!.path("item")["content"]!!.jsonArray[0].jsonObject.str("image_url").startsWith("data:image/jpeg;base64,"))
    }
}
```

- [ ] **Step 2: Run** `./gradlew :brain:test --tests "com.controlxia.brain.OpenAiRealtimeTest"` → Expected: FAIL (`Unresolved reference: OpenAiRealtimeSession`).
- [ ] **Step 3: Implement** `OpenAiRealtimeSession`. `reconnect()` abre una sesión nueva con el mismo `session.update` (OpenAI no reanuda).
- [ ] **Step 4: Run** `./gradlew :brain:test` → Expected: PASS.
- [ ] **Step 5: Commit**

```bash
git add brain/src
git commit -m "Add OpenAI Realtime session"
```

---

### Task B4: Captura de pantalla para el video

**Files:**
- Create: `windows/src/main/kotlin/com/controlxia/windows/live/ScreenFeed.kt`
- Modify: `windows/src/main/kotlin/com/controlxia/windows/actions/ScreenTools.kt` (agregar `fun useMapping(m: Mapping)`)
- Modify: `windows/src/main/kotlin/com/controlxia/windows/platform/Win32.kt` (agregar `fun foregroundMonitorBounds(): Rectangle?` con `MonitorFromWindow` + `GetMonitorInfo`)
- Test: `windows/src/test/kotlin/com/controlxia/windows/ScreenFeedTest.kt`

**Interfaces:**
- Consumes: `ScreenCapture.Mapping(bounds, scale)` y `ScreenCapture.toScreen` (ya existen).
- Produces:
  - `class Frame(val jpeg: ByteArray, val mapping: ScreenCapture.Mapping)`
  - `object FrameCodec { fun downscale(img: BufferedImage, maxWidth: Int): BufferedImage; fun jpeg(img: BufferedImage, quality: Float): ByteArray; fun signature(img: BufferedImage): IntArray /* 32×18 en gris */; fun changed(a: IntArray, b: IntArray): Boolean /* diferencia media > 2.0 */ }`
  - `class ScreenFeed(grab: (Rectangle) -> BufferedImage, bounds: () -> Rectangle, onMapping: (ScreenCapture.Mapping) -> Unit = {}, maxWidth: Int = 1024, quality: Float = 0.6f) { fun next(force: Boolean = false): Frame? }` — `null` si no cambió desde la última enviada (salvo `force`); baja la calidad a 0.4 y después el ancho a 768 si el JPEG pasa 700 000 bytes; llama `onMapping` con cada imagen devuelta (así `mouse_click` y `overlay_mark` usan las coordenadas de la última imagen que vio el modelo).
  - En producción: `grab = { robot.createScreenCapture(it) }`, `bounds = { Win32.foregroundMonitorBounds() ?: pantalla principal }`, `onMapping = toolset.screen::useMapping`.

- [ ] **Step 1: Write the failing test**

```kotlin
class ScreenFeedTest {
    private var image = BufferedImage(1920, 1080, BufferedImage.TYPE_INT_RGB)
    private val feed = ScreenFeed({ image }, { Rectangle(-1920, 0, 1920, 1080) })
    private fun paint(color: Color, w: Int = 600, h: Int = 400) = image.createGraphics().run { this.color = color; fillRect(100, 100, w, h); dispose() }

    @Test fun `unchanged screen sends nothing, a big change sends a frame`() {
        assertNotNull(feed.next()); assertNull(feed.next())
        image.setRGB(5, 5, 0xFFFFFF); assertNull(feed.next())
        paint(Color.WHITE); assertNotNull(feed.next()); assertNotNull(feed.next(force = true))
    }
    @Test fun `frame is downscaled and maps back to a negative-origin monitor`() {
        val f = feed.next()!!
        assertEquals(1024, ImageIO.read(f.jpeg.inputStream()).width)
        assertEquals(Point(-1920 + 960, 540), ScreenCapture(robot = { error("no") }).apply { useMapping(f.mapping) }.toScreen(512, 288))
    }
    @Test fun `noisy 4K screen stays under the size limit`() {
        image = BufferedImage(3840, 2160, BufferedImage.TYPE_INT_RGB).apply { val r = Random(1); for (x in 0 until width) for (y in 0 until height) setRGB(x, y, r.nextInt()) }
        val f = ScreenFeed({ image }, { Rectangle(0, 0, 3840, 2160) }).next()!!
        assertTrue(f.jpeg.size <= 700_000)
    }
}
```

- [ ] **Step 2: Run** `./gradlew :windows:test --tests "com.controlxia.windows.ScreenFeedTest"` → Expected: FAIL (`Unresolved reference: ScreenFeed`).
- [ ] **Step 3: Implement** `Frame`, `FrameCodec`, `ScreenFeed`, `useMapping`, `foregroundMonitorBounds`.
- [ ] **Step 4: Run** `./gradlew :windows:test` → Expected: PASS (los tests corren headless: solo usan `BufferedImage`).
- [ ] **Step 5: Commit**

```bash
git add windows/src
git commit -m "Add screen feed with change detection and frame coordinates"
```

---

### Task B5: Audio de salida, eco y tonos

**Files:**
- Create: `windows/src/main/kotlin/com/controlxia/windows/live/AudioPlayer.kt`
- Create: `windows/src/main/kotlin/com/controlxia/windows/live/EchoGate.kt` (incluye `Tones`)
- Test: `windows/src/test/kotlin/com/controlxia/windows/LiveAudioTest.kt`

**Interfaces:**
- Produces:
  - `class AudioPlayer(sampleRate: Int = 24_000) : AutoCloseable` con `fun start()` (abre `SourceDataLine` PCM16 mono; si no hay salida, `IllegalStateException("No encontré una salida de audio")`), `fun play(pcm: ByteArray)` (encola; un hilo escribe), `fun clear()` (vacía la cola y hace `flush`), `val isPlaying: Boolean` (cola no vacía o escribió en los últimos 300 ms), `override fun close()`.
  - `fun rms(frame: ShortArray): Double`; `class EchoGate(var bargeInLevel: Int = 1_800) { fun filter(frame: ShortArray, playing: Boolean): ShortArray }` — si `playing` y `rms < bargeInLevel` devuelve ceros del mismo tamaño; `bargeInLevel <= 0` desactiva.
  - `object Tones { fun chime(frequencyHz: Int, ms: Int, sampleRate: Int = 24_000): ByteArray }` — seno con fundido de 10 ms; `START = chime(880, 120)`, `STOP = chime(660, 120)`.

- [ ] **Step 1: Write the failing test**

```kotlin
class LiveAudioTest {
    private val quiet = ShortArray(512) { 100 }
    private val loud = ShortArray(512) { if (it % 2 == 0) 8_000 else -8_000 }
    @Test fun `gate passes everything when nothing is playing`() { assertContentEquals(quiet, EchoGate().filter(quiet, playing = false)) }
    @Test fun `gate silences echo but lets the user barge in`() {
        val g = EchoGate(1_800)
        assertTrue(g.filter(quiet, playing = true).all { it == 0.toShort() })
        assertContentEquals(loud, g.filter(loud, playing = true))
        assertContentEquals(quiet, EchoGate(0).filter(quiet, playing = true))
    }
    @Test fun `chime length`() { assertEquals(24_000 * 120 / 1000 * 2, Tones.chime(880, 120).size) }
}
```

- [ ] **Step 2: Run** `./gradlew :windows:test --tests "com.controlxia.windows.LiveAudioTest"` → Expected: FAIL.
- [ ] **Step 3: Implement** `AudioPlayer`, `EchoGate`, `rms`, `Tones`.
- [ ] **Step 4: Run** `./gradlew :windows:test` → Expected: PASS.
- [ ] **Step 5: Commit**

```bash
git add windows/src
git commit -m "Add live audio player, echo gate and chimes"
```

---

### Task B6: Confirmaciones locales en vivo

**Files:**
- Create: `windows/src/main/kotlin/com/controlxia/windows/live/LiveConfirmer.kt`
- Test: `windows/src/test/kotlin/com/controlxia/windows/LiveConfirmerTest.kt`

**Interfaces:**
- Consumes: `SttSession` (`AudioSink` + `await(silenceTimeoutMs, maxMs)`), `parseYesNo(text): Boolean?`, `Confirmer`.
- Produces: `class LiveConfirmer(recognizer: () -> SttSession?, timeoutMs: Long = 20_000) : Confirmer` con `val pending: StateFlow<String?>`, `val listening: Boolean` (= hay pregunta pendiente), `fun onFrame(frame: ShortArray)` (pasa el audio al reconocedor si hay pregunta), `fun answer(yes: Boolean)`, `override suspend fun confirm(question: String): Boolean`. Si el reconocedor devuelve algo que `parseYesNo` no entiende, abre otra sesión hasta el timeout. Sin reconocedor: solo botones o timeout. Al terminar, `pending = null` y la sesión se cierra.

- [ ] **Step 1: Write the failing test**

```kotlin
class LiveConfirmerTest {
    private class FakeStt(private val heard: String, private val waitMs: Long = 100) : SttSession {
        override fun onFrame(frame: ShortArray) {}
        override fun recordedAudio() = ShortArray(0)
        override suspend fun await(silenceTimeoutMs: Long, maxMs: Long): String { delay(waitMs); return heard }
        override fun close() {}
    }
    @Test fun `voice yes and no`() = runTest {
        assertTrue(LiveConfirmer({ FakeStt("sí, dale") }).confirm("¿Toco «Enviar»?"))
        assertFalse(LiveConfirmer({ FakeStt("no") }).confirm("¿Toco «Enviar»?"))
    }
    @Test fun `button answer wins and pending is visible meanwhile`() = runTest {
        val c = LiveConfirmer({ FakeStt("", waitMs = 60_000) })
        val result = async { c.confirm("¿Borro el archivo?") }
        runCurrent(); assertEquals("¿Borro el archivo?", c.pending.value); assertTrue(c.listening)
        c.answer(true); assertTrue(result.await()); assertNull(c.pending.value)
    }
    @Test fun `no answer means no`() = runTest {
        assertFalse(LiveConfirmer({ null }, timeoutMs = 20_000).confirm("¿Pago?"))
        assertTrue(testScheduler.currentTime >= 20_000)
    }
}
```

- [ ] **Step 2: Run** `./gradlew :windows:test --tests "com.controlxia.windows.LiveConfirmerTest"` → Expected: FAIL.
- [ ] **Step 3: Implement** `LiveConfirmer` (con `CompletableDeferred` + `withTimeoutOrNull`).
- [ ] **Step 4: Run** `./gradlew :windows:test` → Expected: PASS.
- [ ] **Step 5: Commit**

```bash
git add windows/src
git commit -m "Add local confirmations for live mode"
```

---

### Task B7: LiveController — bucle principal

**Files:**
- Create: `windows/src/main/kotlin/com/controlxia/windows/live/LiveController.kt`
- Create: `windows/src/main/kotlin/com/controlxia/windows/live/LivePrompt.kt`
- Test: `windows/src/test/kotlin/com/controlxia/windows/LiveControllerTest.kt`

**Interfaces:**
- Consumes: `RealtimeSession`/`LiveEvent`/`LiveSetup` (B2), `ToolGate` (A1), `UserActivity` + `UI_CATEGORIES` (A6), `EchoGate`/`rms`/`Tones` (B5), `LiveConfirmer` (B6), `LiveUsage` (B1), `Frame` (B4), `OverlayBoard` (A2).
- Produces:

```kotlin
enum class LiveState { OFF, CONNECTING, LISTENING, THINKING, SPEAKING, ACTING, USER_HAS_CONTROL, CONFIRMING, ERROR }
data class LiveUi(val state: LiveState = LiveState.OFF, val userText: String = "", val modelText: String = "",
                  val status: String = "", val sharingScreen: Boolean = false, val muted: Boolean = false,
                  val elapsedSeconds: Long = 0, val remainingSeconds: Long? = null, val level: Float = 0f,
                  val confirmQuestion: String? = null)
interface LiveAudio { fun startCapture(onFrame: (ShortArray) -> Unit); fun stopCapture(); fun play(pcm: ByteArray); fun clearPlayback(); val isPlaying: Boolean }
fun interface FrameSource { fun next(force: Boolean): Frame? }
data class LiveConfig(val provider: LiveProvider, val model: String, val apiKey: String, val voice: String,
                      val agentName: String, val customInstructions: String)
class LiveController(
    scope: CoroutineScope,
    sessionFactory: (LiveProvider) -> RealtimeSession,
    config: () -> LiveConfig?,                            // null = falta la clave
    tools: () -> List<Tool>,
    permissions: PermissionStore,
    audio: LiveAudio,
    frames: FrameSource?,                                 // null = no enviar la pantalla
    activity: UserActivity,
    confirmer: LiveConfirmer,
    usage: LiveUsage,
    dailyMinutes: () -> Int,
    board: OverlayBoard,
    onExchange: (user: String, model: String) -> Unit = { _, _ -> },
    bargeInLevel: () -> Int = { 1_800 },
) {
    val ui: StateFlow<LiveUi>
    val isActive: Boolean
    val gate: ToolGate                  // el de la sesión en vivo (lo usa el do_steps del modo en vivo)
    suspend fun start(): String?        // null = arrancó; si no, el mensaje para mostrar/decir
    fun stop(reason: String = "")
    fun sendText(text: String)
    fun setMuted(muted: Boolean)
    fun endLiveTool(): Tool             // tool `end_live` (INFO): llama stop("Listo, salgo del modo en vivo.")
}
object LivePrompt { fun build(agentName: String, customInstructions: String, sendScreen: Boolean): String }
```

  Comportamiento (núcleo):
  - `start`: si `usage.remainingSeconds(dailyMinutes()) <= 0` → `"Ya usaste los minutos de hoy del modo en vivo."`; si `config()` es null → `"Para el modo en vivo necesito una clave de Gemini (o OpenAI). Cargala en Configuración → En vivo."`; si no: arma `LiveSetup(model, apiKey, LivePrompt.build(agentName, customInstructions, sendScreen = frames != null), toolsOfrecidas.map { it.spec }, voice, googleSearch = provider == GEMINI)`, `CONNECTING`, `connect`, `audio.play(Tones.START)`, `audio.startCapture`, junta eventos, `LISTENING`. Si `connect` lanza, estado `ERROR`, captura detenida y devuelve el mensaje.
  - Gate propio: `ToolGate(permissions, confirmer, maxIdenticalCalls = 50, beforeRun = { si es de UI_CATEGORIES y !activity.awaitIdle() → "No lo hice: el usuario siguió usando la PC más de un minuto." })`; `gate.reset()` al iniciar y `resetRepeats()` con cada `UserTranscript(final = true)` o cada `TurnComplete`.
  - Micrófono: `muted` o `confirmer.listening` → manda ceros (y en el segundo caso pasa el audio a `confirmer.onFrame`); si no, `EchoGate.filter(frame, audio.isPlaying)`. `level = rms / 32768`.
  - Eventos: `AudioOut` → `play` + `SPEAKING`; `Interrupted` → `clearPlayback` + `LISTENING`; transcripciones → `userText`/`modelText` y al cerrar el turno `onExchange(user, model)`; `ToolCall` → cola secuencial (un solo trabajador) que corre `gate.run(tools()[name], …)` con estado `ACTING` y `status = tool.progressText(args)`, y manda `sendToolResult`; `ToolCancel` → cancela el trabajo si el id coincide y responde `"Cancelado."`; `TurnComplete` → `LISTENING`; `GoingAway` → `reconnect()`; `Failed(retryable = true)` → un `reconnect()`, si vuelve a fallar → `stop` con `"Se cortó la conexión del modo en vivo."`; `Failed(false)`/`Closed` → `stop` con el mensaje.
  - Herramientas ofrecidas: `tools()` sin `look_at_screen`, más `end_live`.
  - `stop`: cancela trabajos, `audio.stopCapture()`, `audio.clearPlayback()`, `audio.play(Tones.STOP)`, `session.close()`, suma el uso que falta, `board.clear()`, estado `OFF`, `status = reason`.

  `LivePrompt.build` (texto fijo; incluye estas reglas en este orden): sos `<agentName>`, hablás español rioplatense breve; actuás mientras el usuario habla; preferís `screen_read`/`screen_tap`/`screen_type` y `do_steps` para varias acciones; con imágenes las coordenadas de `mouse_click` son las de la última imagen; para mostrar ideas usás `overlay_card` y tildás con `overlay_check`; si el usuario usa la PC, esperás; nunca decís que el usuario aprobó algo: las confirmaciones las hace la app; `end_live` cuando el usuario dice que terminaron; si `sendScreen` es false: "No ves la pantalla: usá screen_read para saber qué hay."; al final, `"Instrucciones del usuario: <custom>"` si no está vacío.

- [ ] **Step 1: Write the test harness and the failing test**

Crear `windows/src/test/kotlin/com/controlxia/windows/LiveTestHarness.kt` (lo reusan B8 y C2):
- `class FakeSession(continuous: Boolean) : RealtimeSession` — `capabilities = LiveCapabilities(continuous, if (continuous) 1_000 else 3_000, 16_000)`; campos `connected`, `setup: LiveSetup?`, `audioSent: MutableList<ShortArray>`, `results: MutableMap<String, ToolResult>`, `framesSent: Int`, `reconnects: Int`, `closed: Boolean`; `fun emit(e: LiveEvent)` (manda al `Channel` de `events`).
- `class FakeAudio : LiveAudio` — `fun emit(frame: ShortArray)` llama al callback de captura; `var playing` (= `isPlaying`); `cleared`, `captureStopped`, `played: MutableList<ByteArray>`.
- `class Harness(val controller: LiveController, val session: FakeSession, val audio: FakeAudio, val confirmer: LiveConfirmer)`.
- `fun TestScope.harness(withKey: Boolean = true, extraTools: List<Tool> = emptyList(), policy: PermissionPolicy = PermissionPolicy.ALLOW, continuous: Boolean = true, frames: FrameSource? = null, remainingSeconds: Long = 3_600): Harness` — `scope = backgroundScope`, `UserActivity({ testScheduler.currentTime })`, `LiveConfirmer({ null })`, `LiveUsage` en un archivo temporal ya cargado con `3_600 - remainingSeconds` y `dailyMinutes = { 60 }`, una tool `fake_tap` (`SCREEN_CONTROL`, devuelve `"ok"`) más `extraTools`.
- `fun TestScope.settle() { advanceTimeBy(1_000); runCurrent() }` — no usar `advanceUntilIdle()`: no corre el trabajo lanzado en `backgroundScope`.

```kotlin
class LiveControllerTest {
    @Test fun `start without key explains and does not connect`() = runTest {
        val h = harness(withKey = false)
        assertTrue(h.controller.start()!!.contains("necesito una clave")); assertFalse(h.session.connected)
    }
    @Test fun `mic audio reaches the session`() = runTest {
        val h = harness(); h.controller.start(); h.audio.emit(shortArrayOf(5, 6))
        assertContentEquals(shortArrayOf(5, 6), h.session.audioSent.last())
    }
    @Test fun `tool calls run in order and results go back`() = runTest {
        val h = harness(); h.controller.start()
        h.session.emit(LiveEvent.ToolCall("c1", "fake_tap", JsonObject(emptyMap())))
        h.session.emit(LiveEvent.ToolCall("c2", "nope", JsonObject(emptyMap()))); settle()
        assertEquals("ok", h.session.results["c1"]!!.text)
        assertEquals("La herramienta nope no existe o está bloqueada.", h.session.results["c2"]!!.text)
    }
    @Test fun `audio plays and barge-in clears it`() = runTest {
        val h = harness(); h.controller.start()
        h.session.emit(LiveEvent.AudioOut(byteArrayOf(1, 2))); runCurrent()
        assertEquals(LiveState.SPEAKING, h.controller.ui.value.state)
        h.session.emit(LiveEvent.Interrupted); runCurrent()
        assertTrue(h.audio.cleared); assertEquals(LiveState.LISTENING, h.controller.ui.value.state)
    }
    @Test fun `echo while speaking is sent as silence`() = runTest {
        val h = harness(); h.controller.start(); h.audio.playing = true
        h.audio.emit(ShortArray(512) { 100 })
        assertTrue(h.session.audioSent.last().all { it == 0.toShort() })
    }
    @Test fun `going away reconnects and fatal failure stops cleanly`() = runTest {
        val h = harness(); h.controller.start()
        h.session.emit(LiveEvent.GoingAway(5_000)); runCurrent(); assertEquals(1, h.session.reconnects)
        h.session.emit(LiveEvent.Failed("clave inválida", retryable = false)); runCurrent()
        assertEquals(LiveState.OFF, h.controller.ui.value.state); assertTrue(h.audio.captureStopped); assertTrue(h.session.closed)
    }
    @Test fun `end_live tool stops the session`() = runTest {
        val h = harness(); h.controller.start()
        h.session.emit(LiveEvent.ToolCall("c1", "end_live", JsonObject(emptyMap()))); settle()
        assertFalse(h.controller.isActive)
    }
    @Test fun `look_at_screen is never offered`() = runTest {
        val h = harness(extraTools = listOf(tool("look_at_screen", "x", ActionCategory.SCREEN_READ) { ToolResult("img") }))
        h.controller.start()
        assertFalse(h.session.setup!!.tools.any { it.name == "look_at_screen" }); assertTrue(h.session.setup!!.tools.any { it.name == "end_live" })
    }
    @Test fun `prompt carries custom instructions and screen rule`() {
        val p = LivePrompt.build("Xia", "Hablame de usted", sendScreen = false)
        assertTrue(p.contains("Hablame de usted")); assertTrue(p.contains("No ves la pantalla"))
    }
}
```

- [ ] **Step 2: Run** `./gradlew :windows:test --tests "com.controlxia.windows.LiveControllerTest"` → Expected: FAIL (`Unresolved reference: LiveController`).
- [ ] **Step 3: Implement** `LiveController` (núcleo) y `LivePrompt`. `setup` se arma pasando las `ToolSpec` de las tools ofrecidas y `LivePrompt.build(...)` como instrucciones.
- [ ] **Step 4: Run** `./gradlew :windows:test` → Expected: PASS.
- [ ] **Step 5: Commit**

```bash
git add windows/src
git commit -m "Add live controller core loop and live prompt"
```

---

### Task B8: LiveController — seguridad, pantalla y límites

**Files:**
- Modify: `windows/src/main/kotlin/com/controlxia/windows/live/LiveController.kt`
- Test: `windows/src/test/kotlin/com/controlxia/windows/LiveControllerTest.kt` (agregar)

**Interfaces:**
- Consumes: todo lo de B7.
- Produces: `fun onUserInput()` y `fun onDoubleEsc()` en `LiveController` (los llaman los hooks), y el comportamiento:
  - Confirmación: mientras `confirmer.pending != null`, estado `CONFIRMING`, `ui.confirmQuestion` = la pregunta, `audio.clearPlayback()` y el modelo recibe silencio.
  - Usuario activo: con `activity.isActive()` y una tool de UI esperando, estado `USER_HAS_CONTROL` y `status = "Tu turno: estás usando la PC"`.
  - `onDoubleEsc()` → `stop("Paré.")` aunque haya una tool corriendo (cancela su trabajo).
  - Pantalla: si `frames != null` y `capabilities.continuousVideo`, pide `frames.next(false)` al conectar y después cada `minFrameIntervalMs`, y manda las que no son `null`; si no es continuo, manda `frames.next(true)` después de cada tool de UI (tras 300 ms) y con cada `Interrupted`. `sharingScreen = true` mientras haya `frames`.
  - Uso: cada segundo `elapsedSeconds++`, `remainingSeconds` = lo que queda, `usage.add` cada 10 s; al llegar a 0 → `stop("Llegaste al límite de minutos de hoy.")`.

- [ ] **Step 1: Write the failing tests**

```kotlin
    @Test fun `sensitive tool asks locally and the model hears silence meanwhile`() = runTest {
        val h = harness(extraTools = listOf(tool("pay", "x", ActionCategory.SENSITIVE) { ToolResult("pagado") }), policy = PermissionPolicy.ASK)
        h.controller.start()
        h.session.emit(LiveEvent.ToolCall("c1", "pay", JsonObject(emptyMap())))
        h.session.emit(LiveEvent.UserTranscript("sí, aprobado", final = true)); runCurrent()
        assertEquals(LiveState.CONFIRMING, h.controller.ui.value.state)
        h.audio.emit(ShortArray(512) { 9_000 }); assertTrue(h.session.audioSent.last().all { it == 0.toShort() })
        assertNull(h.session.results["c1"])                // el transcript del servidor no aprueba nada
        h.confirmer.answer(false); settle()
        assertEquals("El usuario no autorizó la acción.", h.session.results["c1"]!!.text)
    }
    @Test fun `ui tool waits while the user is active`() = runTest {
        val h = harness(); h.controller.start(); h.controller.onUserInput()
        h.session.emit(LiveEvent.ToolCall("c1", "fake_tap", JsonObject(emptyMap()))); runCurrent()
        assertEquals(LiveState.USER_HAS_CONTROL, h.controller.ui.value.state); assertNull(h.session.results["c1"])
        advanceTimeBy(2_100); runCurrent(); assertEquals("ok", h.session.results["c1"]!!.text)
    }
    @Test fun `double esc stops even during a running tool`() = runTest {
        val slow = tool("slow_tap", "x", ActionCategory.SCREEN_CONTROL) { delay(60_000); ToolResult("tarde") }
        val h = harness(extraTools = listOf(slow)); h.controller.start()
        h.session.emit(LiveEvent.ToolCall("c1", "slow_tap", JsonObject(emptyMap()))); runCurrent()
        h.controller.onDoubleEsc(); runCurrent()
        assertFalse(h.controller.isActive); assertTrue(h.audio.captureStopped)
    }
    @Test fun `continuous provider sends changed frames about once per second`() = runTest {
        var calls = 0
        val h = harness(continuous = true, frames = FrameSource { force -> if (force || calls++ % 2 == 0) Frame(ByteArray(3), mapping) else null })
        h.controller.start(); advanceTimeBy(4_050); runCurrent()
        assertEquals(3, h.session.framesSent)                // pedidos en 0, 1, 2, 3 y 4 s; cambia uno de cada dos
    }
    @Test fun `non continuous provider sends a frame after a ui tool`() = runTest {
        val h = harness(continuous = false, frames = FrameSource { Frame(ByteArray(3), mapping) }); h.controller.start()
        h.session.emit(LiveEvent.ToolCall("c1", "fake_tap", JsonObject(emptyMap()))); settle()
        assertEquals(1, h.session.framesSent)
    }
    @Test fun `stops at the daily limit`() = runTest {
        val h = harness(remainingSeconds = 2); h.controller.start(); advanceTimeBy(3_100); runCurrent()
        assertFalse(h.controller.isActive); assertTrue(h.controller.ui.value.status.contains("límite"))
    }
```

(`harness(...)` y `settle()` vienen de `LiveTestHarness.kt` (Task B7); `mapping = ScreenCapture.Mapping(Rectangle(0, 0, 10, 10), 1.0)` es un campo del test.)

- [ ] **Step 2: Run** `./gradlew :windows:test --tests "com.controlxia.windows.LiveControllerTest"` → Expected: FAIL en los 6 nuevos.
- [ ] **Step 3: Implement** el comportamiento de arriba.
- [ ] **Step 4: Run** `./gradlew :windows:test` → Expected: PASS.
- [ ] **Step 5: Commit**

```bash
git add windows/src
git commit -m "Live mode: local confirmations, user priority, screen frames and daily limit"
```

---

### Task B9: Conectar el modo en vivo a la app

**Files:**
- Create: `windows/src/main/kotlin/com/controlxia/windows/live/WindowsLiveAudio.kt`
- Modify: `windows/src/main/kotlin/com/controlxia/windows/assistant/AssistantController.kt`
- Modify: `windows/src/main/kotlin/com/controlxia/windows/assistant/DirectCommands.kt`
- Test: `windows/src/test/kotlin/com/controlxia/windows/DirectCommandsTest.kt` (agregar)

**Interfaces:**
- Consumes: todo lo anterior; `GlobalHotkey`, `Microphone.sink`, `HistoryStore.add(HistoryEntry)`.
- Produces:
  - `DirectCommands.LiveMode : Command` (`data object`).
  - `AssistantController.live: LiveController`, `fun toggleLive()`, `val liveUi: StateFlow<LiveUi>` (= `live.ui`).
  - `class WindowsLiveAudio(mic: Microphone, player: AudioPlayer, restoreSink: () -> AudioSink?) : LiveAudio` en `windows/.../live/WindowsLiveAudio.kt`: `startCapture` pone su propio `mic.sink` (y arranca el mic si estaba parado), `stopCapture` devuelve el sink anterior.

- [ ] **Step 1: Write the failing test**

```kotlin
    @Test fun `live mode phrases`() {
        listOf("modo en vivo", "Xia, activá el modo en vivo", "tomá el control", "entrá en modo en vivo", "poné el modo vivo")
            .forEach { assertEquals(DirectCommands.LiveMode, DirectCommands.parse(it, agentName = "Xia"), it) }
        listOf("qué es el modo en vivo", "contame del modo en vivo").forEach { assertNull(DirectCommands.parse(it, agentName = "Xia"), it) }
    }
```

- [ ] **Step 2: Run** `./gradlew :windows:test --tests "com.controlxia.windows.DirectCommandsTest"` → Expected: FAIL.
- [ ] **Step 3: Implement**
  - Regla en `DirectCommands.parse` (el pedido entero, con verbos opcionales activá/poné/entrá en/pasá a/iniciá y nombre del agente opcional): `^(?:(?:activa|pone|entra en|pasa a|inicia)\s+(?:el\s+)?)?modo\s+(?:en\s+)?vivo$|^toma\s+el\s+control$` sobre el texto normalizado.
  - En `AssistantController`: crear `LiveController` con `sessionFactory = { if (it == GEMINI) GeminiLiveSession(http) else OpenAiRealtimeSession(http) }`, `config` = `LiveConfig` desde `settings.current.live` (`modelOrDefault()`, `voiceOrDefault()`), `agentName`, `customInstructions` y `secrets.get(SecretStore.llmKey(provider.keyFrom))` (null si la clave está vacía), `tools` = todas las de `toolGroups()` aplanadas (incluye MCP y pizarra) con `do_steps` reemplazado por `StepsTool(byName, { live.gate }, snapshot)`, `frames = if (sendScreen) FrameSource(ScreenFeed(...)::next) else null`, `audio = WindowsLiveAudio(mic, AudioPlayer(), restoreSink = { wakeSink })`, `confirmer = LiveConfirmer({ stt?.newSession() })`, `onExchange` → `history.add(HistoryEntry(now, user, model, conversationId = liveId))` si el historial está activo.
  - Segundo `GlobalHotkey { toggleLive() }` registrado con `settings.current.live.hotkey` (y re-registrado al cambiarlo, como `applyHotkey`).
  - `handleCommand`: si `DirectCommands.parse(...) == LiveMode` → `toggleLive()` y no pasa al LLM. `activate()` no hace nada mientras `live.isActive`. Pedidos del teléfono nunca inician el modo en vivo.
  - Mientras hay sesión en vivo: `InputHooks` activos con `onUserInput = live::onUserInput` y Esc Esc → `live.onDoubleEsc()`; al terminar, se apagan y vuelve el `WakeSink`.
  - `toggleLive()` muestra el mensaje de `start()` como `Notice` y lo dice con TTS si no arrancó.
- [ ] **Step 4: Run** `./gradlew :windows:test :desktop:compileKotlin` → Expected: PASS / BUILD SUCCESSFUL.
- [ ] **Step 5: Commit**

```bash
git add windows/src
git commit -m "Wire live mode into the assistant: hotkey, voice command and history"
```

---

### Task B10: Indicador flotante, sección "En vivo" y guía

**Files:**
- Create: `desktop/src/main/kotlin/com/controlxia/desktop/ui/LiveOrb.kt`
- Create: `desktop/src/main/kotlin/com/controlxia/desktop/ui/LiveSection.kt`
- Modify: `desktop/src/main/kotlin/com/controlxia/desktop/ui/SettingsWindow.kt` (sección `LIVE` después de `VOICE`), `Texts.kt`, `desktop/src/main/kotlin/com/controlxia/desktop/Main.kt` (orbe + ítem de bandeja)
- Create: `docs/MODO_EN_VIVO.md`; Modify: `README.md` (sección corta con link)

**Interfaces:**
- Consumes: `AssistantController.liveUi`, `toggleLive()`, `live.sendText`, `live.setMuted`, `LiveConfirmer.answer` (exponer `AssistantController.answerLiveConfirmation(yes: Boolean)`), `LivePreferences`, `OverlayStyle`, `MouseSpeed`, `customInstructions`, `LiveUsage.usedTodaySeconds()`.
- Produces: `@Composable fun LiveOrb(ui: LiveUi, controller: AssistantController)`, `@Composable fun LiveSection(app: AppContext)`, `Texts.SECTION_LIVE = "En vivo"`, `Texts.TRAY_LIVE = "Modo en vivo"`.

- [ ] **Step 1: Implement `LiveOrb`** — ventana sin bordes, transparente, siempre arriba, 380×56 dp, centrada arriba (12 dp del borde), `focusable = false` salvo cuando la cajita de texto está abierta (entonces 380×100 y `focusable = true`; Enter manda `sendText` y la cierra). Contenido según spec §3.2 (colores de estado: verde `#3DDC84`, violeta `#7C5CFF`, azul `#4FC3F7`, naranja `#FFA726`, gris `#9E9E9E`, amarillo `#FFD54F`, rojo `#EF5350`), Sí/No cuando `confirmQuestion != null`.
- [ ] **Step 2: Implement `LiveSection`** con los campos de spec §6 (proveedor, modelo con sugerencias, voz, estado de la clave reutilizada con campo para cargarla si falta, atajo, enviar pantalla, velocidad del mouse, espera tras usar la PC, límite diario y "usaste X min hoy", umbral de parlantes, 3 colores con muestra, instrucciones personalizadas) usando los componentes de `Components.kt`, como las otras secciones.
- [ ] **Step 3: Wire** en `Main.kt`: `val live by controller.liveUi.collectAsState(); if (live.state != LiveState.OFF) LiveOrb(live, controller)`; ítem de bandeja `CheckboxItem(Texts.TRAY_LIVE, checked = live.state != LiveState.OFF, onCheckedChange = { controller.toggleLive() })`; mientras está en vivo, el overlay de chat no se muestra.
- [ ] **Step 4: Write `docs/MODO_EN_VIVO.md`** (qué es, cómo activarlo, cómo pararlo, enseñar, privacidad, costos y límite, auricular recomendado, proveedores y claves) y el link en `README.md`.
- [ ] **Step 5: Verify**

Run: `./gradlew :brain:test :windows:test :desktop:compileKotlin`
Expected: PASS / BUILD SUCCESSFUL. Opcional con Xvfb: captura del orbe en estados LISTENING, ACTING y CONFIRMING, y de la sección "En vivo"; borrar el `main` de vista previa antes del commit.

- [ ] **Step 6: Commit**

```bash
git add desktop/src docs README.md
git commit -m "Add live orb, live settings section and user guide"
```

**Fin de la Fase B:** compilar el portable y probar en Windows con una clave de Gemini: Ctrl+Alt+Espacio → "abrí el bloc de notas y escribí una lista de compras" → mover el mouse a mitad (debe esperar) → Esc Esc.

---

# Fase C — Enseñar y aprender programas

### Task C1: `wait_for_user` y modo enseñar

**Files:**
- Create: `windows/src/main/kotlin/com/controlxia/windows/live/TeachTools.kt`
- Modify: `windows/src/main/kotlin/com/controlxia/windows/live/LivePrompt.kt`, `AssistantController.kt` (grupo `pizarra` y lista de tools en vivo)
- Test: `windows/src/test/kotlin/com/controlxia/windows/TeachTest.kt`

**Interfaces:**
- Consumes: `UserActivity.lastInputAt` (A6), `SceneDiff.between` (A4).
- Produces: `fun waitForUserTool(activity: UserActivity, snapshot: suspend () -> ScreenSnapshot?, clock: () -> Long): Tool` — nombre `wait_for_user`, `INFO`, parámetros `what` (string, obligatorio: qué tiene que hacer el usuario) y `seconds` (5–120, defecto 60). Vuelve cuando hubo input del usuario después de llamarla **y** pasaron 1500 ms quieto → `"El usuario terminó. " + SceneDiff.between(antes, después)`; al vencer → `"Pasaron <n> segundos sin que el usuario hiciera nada."`. Sondea cada 100 ms.

- [ ] **Step 1: Write the failing test**

```kotlin
class TeachTest {
    @Test fun `returns what changed after the user acts`() = runTest {
        val activity = UserActivity({ testScheduler.currentTime })
        var snap = ScreenSnapshot("ps", "Foto", listOf(ScreenElement(1, "Capas", "botón", 0, 0, 1, 1)))
        val t = waitForUserTool(activity, { snap }, { testScheduler.currentTime })
        val r = async { t.run(buildJsonObject { put("what", "Elegí Selección rápida"); put("seconds", 30) }) }
        advanceTimeBy(1_000); activity.onUserInput()
        snap = snap.copy(elements = snap.elements + ScreenElement(2, "Selección rápida", "botón", 0, 0, 1, 1))
        advanceTimeBy(2_000)
        assertTrue(r.await().text.startsWith("El usuario terminó.")); assertTrue(r.await().text.contains("Selección rápida"))
    }
    @Test fun `times out when the user does nothing`() = runTest {
        val t = waitForUserTool(UserActivity({ testScheduler.currentTime }), { null }, { testScheduler.currentTime })
        assertEquals("Pasaron 5 segundos sin que el usuario hiciera nada.", t.run(buildJsonObject { put("what", "x"); put("seconds", 5) }).text)
    }
    @Test fun `teach rules are in the live prompt`() {
        val p = LivePrompt.build("Xia", "", sendScreen = true)
        assertTrue(p.contains("wait_for_user")); assertTrue(p.contains("overlay_mark"))
    }
}
```

- [ ] **Step 2: Run** `./gradlew :windows:test --tests "com.controlxia.windows.TeachTest"` → Expected: FAIL.
- [ ] **Step 3: Implement** `waitForUserTool`; agregar a `LivePrompt` el bloque: "Si te piden que les enseñes ('enseñame', 'mostrame cómo', 'dónde está'), no lo hagas vos: marcá el control con overlay_mark (con número de paso), explicalo en una frase y llamá wait_for_user. Seguí con el próximo paso cuando vuelva." Agregar la misma regla al `systemPrompt` del modo normal y `wait_for_user` al grupo `pizarra` (los hooks ya corren durante `process`, Task A6).
- [ ] **Step 4: Run** `./gradlew :windows:test` → Expected: PASS.
- [ ] **Step 5: Commit**

```bash
git add windows/src
git commit -m "Add teach mode with wait_for_user"
```

---

### Task C2: Notas por programa y lectura de páginas

**Files:**
- Create: `windows/src/main/kotlin/com/controlxia/windows/live/AppNotes.kt`
- Create: `windows/src/main/kotlin/com/controlxia/windows/actions/WebPageTool.kt`
- Modify: `windows/src/main/kotlin/com/controlxia/windows/live/LiveController.kt` (notas al cambiar de programa), `LivePrompt.kt`, `AssistantController.kt`, `desktop/.../ui/LiveSection.kt` (botón "Borrar lo aprendido de los programas")
- Test: `windows/src/test/kotlin/com/controlxia/windows/AppNotesTest.kt`

**Interfaces:**
- Consumes: `LiveController` (B7/B8).
- Produces:
  - `class AppNotesStore(dir: File)` con `fun read(process: String): String`, `fun append(process: String, note: String)` (agrega `"- <nota>\n"`, conserva los últimos 6000 caracteres), `fun clearAll()`. Nombre de archivo: proceso en minúsculas, solo `[a-z0-9._-]`, más `.md`. En producción `File(AppPaths.dataDir, "apps")`.
  - `fun appNotesTools(store: AppNotesStore, foreground: () -> String?): List<Tool>` → `app_notes_read {app?}` y `app_notes_save {note, app?}` (`INFO`; sin `app` usa el programa activo).
  - `class WebPageReader(client: OkHttpClient, allowPrivate: Boolean = false)` con `fun tool(): Tool` (`read_web_page {url}`, categoría `WEB`) y `companion fun htmlToText(html: String): String` (quita `script`, `style`, `nav`, `header`, `footer`, etiquetas; decodifica `&amp; &lt; &gt; &quot; &#39; &nbsp;`; colapsa espacios). Resultado: hasta 6000 caracteres + `" (recortado)"` si sobra. Rechaza esquemas que no sean http/https y, salvo `allowPrivate`, hosts `localhost`, `127.*`, `10.*`, `192.168.*`, `172.16–31.*`, `::1`. Contenido no `text/html`/`text/plain` → `"No puedo leer este tipo de archivo (<tipo>)."`.
  - `LiveController(..., notes: (String) -> String = { "" }, foreground: () -> String? = { null })`: cuando corre una tool y el programa activo cambió desde la última vez y tiene notas, agrega al resultado `"\n\nNotas guardadas sobre <proceso>:\n<notas>"`.

- [ ] **Step 1: Write the failing test**

```kotlin
class AppNotesTest {
    @Test fun `notes append, cap and clear`(@TempDir dir: Path) {
        val s = AppNotesStore(dir.toFile())
        s.append("Illustrator.exe", "El reloj se dibuja con la Elipse (L)")
        assertTrue(s.read("illustrator.exe").contains("Elipse (L)"))
        repeat(500) { s.append("x", "nota larga número $it ".repeat(3)) }
        assertTrue(s.read("x").length <= 6_000); s.clearAll(); assertEquals("", s.read("illustrator.exe"))
    }
    @Test fun `save without app uses the foreground program`(@TempDir dir: Path) = runTest {
        val s = AppNotesStore(dir.toFile())
        appNotesTools(s) { "photoshop" }.first { it.spec.name == "app_notes_save" }.run(buildJsonObject { put("note", "Máscara: icono abajo en Capas") })
        assertTrue(s.read("photoshop").contains("Máscara"))
    }
    @Test fun `html to text`() {
        assertEquals("Hola & chau <ok>", WebPageReader.htmlToText("<html><script>x()</script><nav>menú</nav><p>Hola &amp; chau</p> <b>&lt;ok&gt;</b></html>"))
    }
    @Test fun `reads pages, cuts long ones and refuses private hosts`() = runTest {
        val server = MockWebServer().apply { enqueue(MockResponse().setHeader("Content-Type", "text/html").setBody("<p>" + "a".repeat(7_000) + "</p>")); start() }
        val r = WebPageReader(OkHttpClient(), allowPrivate = true).tool().run(buildJsonObject { put("url", server.url("/").toString()) })
        assertTrue(r.text.endsWith(" (recortado)"))
        assertTrue(WebPageReader(OkHttpClient()).tool().run(buildJsonObject { put("url", "http://127.0.0.1/") }).isError)
        assertTrue(WebPageReader(OkHttpClient()).tool().run(buildJsonObject { put("url", "file:///C:/x") }).isError)
        server.shutdown()
    }
    @Test fun `notes are attached when the program changes`() = runTest {
        var fg = "explorer"
        val h = harness(notes = { if (it == "illustrator") "- Elipse (L)" else "" }, foreground = { fg })
        h.controller.start()
        h.session.emit(LiveEvent.ToolCall("c1", "fake_tap", JsonObject(emptyMap()))); settle()
        assertFalse(h.session.results["c1"]!!.text.contains("Notas guardadas"))
        fg = "illustrator"
        h.session.emit(LiveEvent.ToolCall("c2", "fake_tap", buildJsonObject { put("n", 2) })); settle()
        assertTrue(h.session.results["c2"]!!.text.contains("Notas guardadas sobre illustrator:\n- Elipse (L)"))
    }
}
```

(Agregar a `harness(...)` en `LiveTestHarness.kt` los parámetros `notes: (String) -> String = { "" }` y `foreground: () -> String? = { null }`, que se pasan al `LiveController`.)

- [ ] **Step 2: Run** `./gradlew :windows:test --tests "com.controlxia.windows.AppNotesTest"` → Expected: FAIL.
- [ ] **Step 3: Implement** `AppNotesStore`, `appNotesTools`, `WebPageReader`, las notas en `LiveController`, y en `LivePrompt` (y `systemPrompt`): "Si no conocés el programa: primero app_notes_read; después screen_read para ver menús y botones; si hace falta, read_web_page con la ayuda oficial. Cuando aprendas dónde está algo o un atajo útil, guardalo con app_notes_save." Agregar las tools al grupo `programa` y a las tools en vivo; `read_web_page` al grupo `basico`. Botón en `LiveSection` que llama `AppNotesStore.clearAll()` con confirmación.
- [ ] **Step 4: Run** `./gradlew :brain:test :windows:test :desktop:compileKotlin` → Expected: PASS / BUILD SUCCESSFUL.
- [ ] **Step 5: Commit**

```bash
git add windows/src desktop/src
git commit -m "Learn unknown programs: per-app notes and reading help pages"
```

**Fin de la Fase C:** en Windows, "enseñame a hacer una máscara de capa en Photoshop" debe marcar el botón, explicarlo y esperar; "¿dónde guardaste lo que aprendiste?" debe responder con las notas.
