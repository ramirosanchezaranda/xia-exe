# Modo en vivo Implementation Plan

> **For agentic workers:** Implement this plan task-by-task (in Claude Code: subagent-driven development or plan execution). Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Que ControlXIA haga las tareas como Skydive: un agente con "manos" completas (mouse, teclado, capturas con marcas, arrastrar y dibujar) que trabaja paso a paso hasta terminar lo que le pedís por voz o por escrito, acepta correcciones mientras trabaja y para al instante; más un "modo en vivo" (voz en streaming + pantalla como video) y una pizarra para mostrar ideas y enseñar.

**Architecture:** Cuatro fases que se entregan solas. A (núcleo): `ToolGate` común, capturas con marcas numeradas y mapeo de coordenadas, la herramienta genérica `computer` (como el computer use de Gemini/Anthropic), un `Assistant` que sigue hasta 60 pasos y acepta correcciones (`steer`), prioridad del usuario, Esc Esc y "pará", y `do_steps` para tandas. B: pizarra sobre la pantalla. C: interfaz `RealtimeSession` en `:brain` (Gemini Live y OpenAI Realtime sobre WebSocket de OkHttp) y un `LiveController` en `:windows` que une micrófono, parlante, video de la pantalla, tools y confirmaciones; las tareas largas en vivo se delegan al agente de A con `do_task`. D: enseñar (`wait_for_user`) y aprender programas (notas + `read_web_page`).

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
- Capturas del agente: ancho máximo 1366 px; video en vivo: 1024 px. JPEG calidad 0.6, nunca más de 700 000 bytes por imagen; Gemini ≤ 1 imagen/s; OpenAI ≥ 3000 ms entre imágenes. En el historial del agente quedan como mucho las 3 capturas más nuevas.
- Coordenadas que da el modelo: `NORMALIZED_1000` (0–999) con Gemini; píxeles de la captura con el resto. Siempre sobre la última imagen que vio; se clampean al borde.
- Una sola herramienta de manos, `computer` (acciones `screenshot`, `zoom`, `click`, `double_click`, `triple_click`, `right_click`, `middle_click`, `mouse_down`, `mouse_up`, `move`, `drag`, `scroll`, `type`, `key`, `key_down`, `key_up`, `wait`); reemplaza a `look_at_screen`, `mouse_click`, `mouse_move` y `scroll`. `type_text`, `press_keys`, `screen_read`/`screen_tap`/`screen_type` siguen.
- Permisos por defecto: `SCREEN_READ` e `INPUT_CONTROL` pasan a `ALLOW` (como Skydive, que actúa sin preguntar cada clic); `SENSITIVE` sigue en `ASK`. El usuario puede volver a `ASK` en Configuración → Permisos.
- Tareas: como mucho 60 pasos por pedido (`maxTaskSteps`); frases para parar: "pará", "basta", "cancelá", "detenete", "frená", "stop" (con "todo", "ya", "eso", "por favor").
- Valores por defecto: atajo en vivo `Ctrl+Alt+Space`; esperar 2000 ms tras actividad del usuario; Esc dos veces en < 1000 ms para parar; límite diario 60 min; umbral de interrupción 1800 RMS; velocidad de mouse `FAST` (120 ms); colores `#1E1E2E` / `#FFFFFF` / `#7C5CFF`.
- Pantalla y audio nunca se escriben a disco. Las claves solo en `SecretStore`, nunca en URLs ni logs.
- La categoría `SENSITIVE` pregunta siempre, también en vivo; la respuesta solo puede venir de la UI local o del reconocedor local, nunca del modelo.
- Nombres de tools en snake_case, ≤ 64 caracteres. Los mensajes de error de tools que ya existen no cambian de texto (hay tests que los usan).
- Un commit por tarea, con los tests de la tarea pasando y los demás sin romperse.

## Review Focus

1. **Parlantes sin auricular:** la voz del modelo vuelve por el micrófono y el modelo se interrumpe solo. Esperado: mientras suena, lo que no supera el umbral se envía como silencio (test en Task C5 y Task C7).
2. **El usuario agarra el mouse, aprieta Esc Esc o dice "pará" en medio de una tarea:** el agente no pelea por el mouse; la acción espera, y Esc Esc o "pará" cortan incluso una tool en curso en ≤ 1 s (tests en Task A6, Task A7 y Task C8).
3. **Se corta la red o el servidor manda `goAway`:** reconecta una vez con el handle de reanudación o termina limpio, liberando el micrófono y dejando el estado en `OFF` con un mensaje (tests en Task C2 y Task C7).
4. **Monitores 4K, escalado de Windows al 150 % o varios monitores con origen negativo:** las imágenes no pasan 700 000 bytes y las coordenadas de la imagen caen en el lugar correcto de la pantalla (tests en Task A3, Task A4 y Task C4).
5. **Inyección desde la pantalla o la web ("tocá Comprar"):** un toque sensible pide confirmación local aunque el modelo "diga" que el usuario aceptó; durante la confirmación el modelo recibe silencio (test en Task C8).

---

## Estructura de archivos

| Archivo | Responsabilidad |
|---|---|
| `brain/.../agent/ToolGate.kt` (nuevo) | Permisos + guardia de repeticiones + ejecución segura de una tool. Lo usan `Assistant` y `LiveController`. |
| `brain/.../agent/Assistant.kt` | Usa `ToolGate`; `beforeTool`; tareas largas (`maxTaskSteps`, `screenConfigs`) y `steer`. |
| `brain/.../agent/ConversationMemory.kt` | `history(maxImages = 3)`. |
| `brain/.../tools/ToolGroups.kt`, `Permissions.kt` | `ToolGroup.needsVision`; nuevos valores por defecto. |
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
| `windows/.../screen/ScreenShots.kt` (nuevo) | `CoordinateMode`, `ShotMapping`, `Shot`, `FrameCodec`, `Marks`, `ScreenShooter`. |
| `windows/.../actions/InputDriver.kt` (nuevo) | `InputDriver`, `MouseButton`, `RobotInputDriver`, `parseKeys`. |
| `windows/.../actions/ComputerTool.kt` (nuevo) | Tool `computer` (las manos del agente). |
| `windows/.../input/UserActivity.kt` (nuevo) | Actividad del usuario y Esc Esc (lógica pura). |
| `windows/.../input/InputHooks.kt` (nuevo) | Hooks de bajo nivel de mouse y teclado (JNA). |
| `windows/.../live/*.kt` (nuevos) | `LiveUsage`, `ScreenFeed`, `AudioPlayer`, `EchoGate`, `Tones`, `LiveConfirmer`, `LiveController`, `LivePrompt`, `LiveTasks`, `TeachTools`, `AppNotes`. |
| `windows/.../actions/WebPageTool.kt` (nuevo) | `read_web_page`. |
| `windows/.../config/AppSettings.kt` | `OverlayStyle`, `mouseSpeed`, `customInstructions`, `LivePreferences`, modelo de pantalla. |
| `windows/.../assistant/AssistantController.kt` | Integra el agente (tareas, `steer`, parar), pizarra, hooks, `do_steps`, modo en vivo. |
| `windows/.../actions/ScreenTools.kt`, `InputTools.kt` | Se borra `ScreenTools.kt`; `InputTools.kt` queda con `type_text` y `press_keys`. |
| `windows/.../assistant/DirectCommands.kt` | Comando `LiveMode`. |
| `windows/.../voice/SpeechText.kt` | `isStopPhrase`. |
| `desktop/.../ui/ClickThrough.kt` (nuevo) | `makeClickThrough` movido desde `NumbersOverlay.kt`. |
| `desktop/.../ui/BoardOverlay.kt`, `LiveOrb.kt`, `LiveSection.kt` (nuevos) | Pizarra, indicador y configuración. |
| `docs/MODO_EN_VIVO.md` (nuevo), `README.md` | Guía de uso. |

`brain/...` = `brain/src/main/kotlin/com/controlxia/brain`, `windows/...` = `windows/src/main/kotlin/com/controlxia/windows`, `desktop/...` = `desktop/src/main/kotlin/com/controlxia/desktop`. Tests en `brain/src/test/kotlin/com/controlxia/brain/` y `windows/src/test/kotlin/com/controlxia/windows/` (paquete plano, como los existentes).

---

# Fase A — El agente de acciones (núcleo)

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

### Task A2: Mouse animado y velocidad

**Files:**
- Create: `windows/src/main/kotlin/com/controlxia/windows/actions/CursorAnimator.kt`
- Modify: `windows/src/main/kotlin/com/controlxia/windows/config/AppSettings.kt` (`val mouseSpeed: MouseSpeed = MouseSpeed.FAST`)
- Test: `windows/src/test/kotlin/com/controlxia/windows/CursorTest.kt`

**Interfaces:**
- Produces:
  - `@Serializable enum class MouseSpeed(val displayName: String, val durationMs: Int) { INSTANT("Instantáneo", 0), FAST("Rápido", 120), NATURAL("Natural", 350) }`
  - `object CursorPath { fun points(from: Point, to: Point, durationMs: Int, stepMs: Int = 8): List<Point> }` — ease-in-out (`t*t*(3-2t)`), `size = max(1, durationMs / stepMs)`, el último es `to`.
  - `class CursorAnimator(move: (Point) -> Unit, position: () -> Point, speed: () -> MouseSpeed) { suspend fun moveTo(target: Point) }` — recorre `CursorPath.points(position(), target, speed().durationMs)` llamando `move` en cada punto (siempre al menos el destino) con `delay(stepMs)` entre puntos. Lo usa la herramienta `computer` (Task A4).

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
- [ ] **Step 3: Implement** `MouseSpeed`, `CursorPath`, `CursorAnimator` y el campo `mouseSpeed` de `AppSettings`.
- [ ] **Step 4: Run** `./gradlew :windows:test` → Expected: PASS.
- [ ] **Step 5: Commit**

```bash
git add windows/src
git commit -m "Animate the mouse with a configurable speed"
```

---

### Task A3: Capturas con marcas y coordenadas

**Files:**
- Create: `windows/src/main/kotlin/com/controlxia/windows/screen/ScreenShots.kt`
- Modify: `windows/src/main/kotlin/com/controlxia/windows/platform/Win32.kt` (agregar `fun foregroundMonitorBounds(): Rectangle?` con `GetForegroundWindow` + `MonitorFromWindow` + `GetMonitorInfo`, en coordenadas lógicas de AWT)
- Test: `windows/src/test/kotlin/com/controlxia/windows/ScreenShotsTest.kt`

**Interfaces:**
- Consumes: `ScreenElement` (coordenadas físicas de UI Automation).
- Produces:
  - `enum class CoordinateMode { NORMALIZED_1000, PIXELS }` — Gemini usa `NORMALIZED_1000` (0–999, como su computer use); Anthropic, OpenAI y el resto usan `PIXELS` de la captura.
  - `data class ShotMapping(val bounds: Rectangle, val width: Int, val height: Int, val mode: CoordinateMode)` con `fun toScreen(x: Int, y: Int): Point` (a coordenadas lógicas de AWT/Robot; `NORMALIZED_1000`: `bounds.x + round(x.coerceIn(0, 999) * bounds.width / 1000.0)`; `PIXELS`: `bounds.x + round(x.coerceIn(0, width - 1) * bounds.width / width.toDouble())`; igual para `y`) y `fun fromScreen(p: Point): Point` (inversa).
  - `class Shot(val jpeg: ByteArray, val mapping: ShotMapping, val marks: List<ScreenElement>)`
  - `object FrameCodec { fun downscale(img: BufferedImage, maxWidth: Int): BufferedImage; fun jpeg(img: BufferedImage, quality: Float): ByteArray; fun encodeWithinBudget(img: BufferedImage, maxBytes: Int = 700_000): ByteArray }` — prueba calidad 0.6, después 0.4, después ancho 768.
  - `object Marks { const val MAX_MARKS = 60; fun draw(img: BufferedImage, marks: List<ScreenElement>, toImage: (ScreenElement) -> Rectangle) }` — recuadro de 2 px y el número en una etiqueta de fondo violeta `#7C5CFF` con texto blanco; prioriza elementos con nombre y descarta los que ocupan más de la mitad de la imagen.
  - `class ScreenShooter(grab: (Rectangle) -> BufferedImage, bounds: () -> Rectangle, elements: suspend () -> List<ScreenElement>, dpiScale: () -> Double, maxWidth: Int = 1366)` con `@Volatile var last: Shot?`, `suspend fun shoot(mode: CoordinateMode, withMarks: Boolean): Shot` (guarda en `last`), `fun zoom(x1: Int, y1: Int, x2: Int, y2: Int): ByteArray` (JPEG de esa zona de la última captura, hasta 1366 px de ancho; no cambia `last`; `IllegalStateException("Primero sacá una captura")` si no hay), `fun adopt(mapping: ShotMapping)` (para los cuadros del modo en vivo: `last` pasa a tener ese mapeo y sin marcas), `fun toScreen(x: Int, y: Int): Point`, `fun toPhysical(x: Int, y: Int): Point` (= `toScreen` × `dpiScale`), `fun elementCenter(e: ScreenElement): Point` (centro físico ÷ `dpiScale`, en lógico).
  - En producción: `grab = { robot.createScreenCapture(it) }`, `bounds = { Win32.foregroundMonitorBounds() ?: pantalla principal }`, `elements = { control.read().elements }` (UI Automation de la ventana activa; si falla, lista vacía), `dpiScale` = `defaultTransform.scaleX` de la pantalla principal.

- [ ] **Step 1: Write the failing test**

```kotlin
class ScreenShotsTest {
    private val blank = BufferedImage(1920, 1080, BufferedImage.TYPE_INT_RGB)
    private val save = ScreenElement(7, "Guardar", "botón", 300, 300, 60, 30)
    private fun shooter(elements: List<ScreenElement> = listOf(save), scale: Double = 1.0, bounds: Rectangle = Rectangle(0, 0, 1920, 1080)) =
        ScreenShooter({ blank }, { bounds }, { elements }, { scale })

    @Test fun `normalized coordinates map to a negative-origin monitor and clamp`() {
        val m = ShotMapping(Rectangle(-1920, 0, 1920, 1080), 1366, 768, CoordinateMode.NORMALIZED_1000)
        assertEquals(Point(-960, 540), m.toScreen(500, 500))
        assertEquals(Point(-2, 0), m.toScreen(1_200, -5))
    }
    @Test fun `pixel coordinates scale from the image size`() {
        val m = ShotMapping(Rectangle(0, 0, 1920, 1080), 1366, 768, CoordinateMode.PIXELS)
        assertEquals(Point(960, 540), m.toScreen(683, 384))
        val back = m.fromScreen(Point(960, 540)); assertTrue(abs(back.x - 683) <= 2 && abs(back.y - 384) <= 2)
    }
    @Test fun `shot draws numbered marks and caps them`() = runTest {
        val shot = shooter().shoot(CoordinateMode.PIXELS, withMarks = true)   // en PIXELS, fromScreen da píxeles de la imagen
        assertEquals(listOf(7), shot.marks.map { it.number })
        val img = ImageIO.read(shot.jpeg.inputStream())
        val edge = shot.mapping.fromScreen(Point(300, 300))
        assertNotEquals(0, img.getRGB(edge.x + 1, edge.y + 1) and 0xFFFFFF)       // hay dibujo sobre el negro
        val many = (1..100).map { ScreenElement(it, "b$it", "botón", it * 10, 10, 8, 8) }
        assertEquals(60, shooter(many).shoot(CoordinateMode.PIXELS, true).marks.size)
    }
    @Test fun `element center honours dpi scale`() {
        assertEquals(Point(220, 210), shooter(scale = 1.5).elementCenter(ScreenElement(1, "x", "botón", 300, 300, 60, 30)))
    }
    @Test fun `zoom keeps the full-shot mapping`() = runTest {
        val s = shooter(); assertFailsWith<IllegalStateException> { s.zoom(0, 0, 10, 10) }
        val shot = s.shoot(CoordinateMode.NORMALIZED_1000, false)
        assertTrue(s.zoom(0, 0, 499, 499).isNotEmpty()); assertSame(shot, s.last)
    }
    @Test fun `noisy 4K screen stays under the size limit`() {
        val r = Random(1)
        val noisy = BufferedImage(3840, 2160, BufferedImage.TYPE_INT_RGB).apply { for (x in 0 until width) for (y in 0 until height) setRGB(x, y, r.nextInt()) }
        assertTrue(FrameCodec.encodeWithinBudget(FrameCodec.downscale(noisy, 1366)).size <= 700_000)
    }
}
```

- [ ] **Step 2: Run** `./gradlew :windows:test --tests "com.controlxia.windows.ScreenShotsTest"` → Expected: FAIL (`Unresolved reference: ScreenShooter`).
- [ ] **Step 3: Implement** `ScreenShots.kt` y `foregroundMonitorBounds`.
- [ ] **Step 4: Run** `./gradlew :windows:test` → Expected: PASS (headless: solo `BufferedImage`).
- [ ] **Step 5: Commit**

```bash
git add windows/src
git commit -m "Add screenshots with numbered marks and coordinate mapping"
```

---

### Task A4: Las "manos": herramienta `computer`

**Files:**
- Create: `windows/src/main/kotlin/com/controlxia/windows/actions/InputDriver.kt` (interfaz + `RobotInputDriver`; mover ahí `typeText` y `parseKeys` de `InputTools.kt`)
- Create: `windows/src/main/kotlin/com/controlxia/windows/actions/ComputerTool.kt`
- Modify: `windows/src/main/kotlin/com/controlxia/windows/actions/InputTools.kt` (quedan `type_text` y `press_keys`, usando `InputDriver`), `WindowsToolset.kt` (grupo `pantalla` = `computer`, `type_text`, `press_keys`; `VISION_TOOLS = setOf("computer")`), `ScreenTools.kt` (se elimina con `ScreenCapture`: `look_at_screen` lo reemplaza `computer`)
- Modify: `brain/src/main/kotlin/com/controlxia/brain/tools/ToolGroups.kt` (agregar `val needsVision: Boolean = false` a `ToolGroup`)
- Modify: `brain/src/main/kotlin/com/controlxia/brain/tools/Permissions.kt` (`SCREEN_READ` e `INPUT_CONTROL` pasan a `PermissionPolicy.ALLOW` por defecto; `SENSITIVE` sigue en `ASK`)
- Test: `windows/src/test/kotlin/com/controlxia/windows/ComputerToolTest.kt`

**Interfaces:**
- Consumes: `ScreenShooter`, `CoordinateMode` (Task A3), `CursorAnimator` (Task A2), `ScreenControl.isSensitiveLabel`.
- Produces:
  - `enum class MouseButton { LEFT, RIGHT, MIDDLE }`
  - `interface InputDriver { fun position(): Point; fun move(p: Point); fun press(b: MouseButton); fun release(b: MouseButton); fun click(b: MouseButton, count: Int); fun wheel(notches: Int, horizontal: Boolean); fun type(text: String); fun keys(codes: List<Int>); fun keyDown(code: Int); fun keyUp(code: Int) }` — `keys` aprieta en orden y suelta al revés; `wheel` positivo = abajo/derecha; horizontal = Shift + rueda.
  - `class RobotInputDriver(robot: () -> Robot) : InputDriver`.
  - `class ComputerTool(shooter: ScreenShooter, input: InputDriver, animator: CursorAnimator, mode: () -> CoordinateMode, live: Boolean = false, withMarks: () -> Boolean = { true }, onAct: (physX: Int, physY: Int) -> Unit = { _, _ -> }, settleMs: Long = 400) : Tool` — nombre `computer`.
  - Parámetros (todos opcionales menos `action`): `action` (enum: `screenshot`, `zoom`, `click`, `double_click`, `triple_click`, `right_click`, `middle_click`, `mouse_down`, `mouse_up`, `move`, `drag`, `scroll`, `type`, `key`, `key_down`, `key_up`, `wait`; en `live = true` sin `screenshot` ni `zoom`), `x`, `y`, `element` (número de la marca), `end_x`, `end_y`, `path` (texto `"x1,y1 x2,y2 …"`, máx. 200 puntos), `text`, `press_enter` (bool), `keys` (texto `"ctrl+shift+s"`; en `key_down`/`key_up`, una sola tecla), `direction` (`up|down|left|right`), `amount` (1–30, defecto 5), `seconds` (0.1–5, defecto 1), `intent` (texto corto que se muestra como progreso).
  - Descripción del tool (fija, según `mode`): `NORMALIZED_1000` → "x e y van de 0 a 999 sobre la última captura"; `PIXELS` → "x e y son píxeles de la última captura"; siempre: "si la captura tiene marcas numeradas, usá element en vez de coordenadas".
  - Comportamiento: las coordenadas se convierten con `shooter.toScreen` (si no hay captura todavía, saca una primero); `element` usa `shooter.elementCenter` de la marca con ese número de `shooter.last.marks` (error si no existe); el mouse siempre llega con `animator.moveTo`; `onAct` recibe el punto físico antes de clics y arrastres; `drag` = mover al primer punto, `press(LEFT)`, mover por cada punto, `release(LEFT)` (con `end_x`/`end_y` es un camino de dos puntos); `type` con `press_enter` agrega `keys([VK_ENTER])`; `wait` usa `delay`.
  - Resultado: texto `"Hecho: <acción> …"` (+ `intent`); fuera de `live`, después de `settleMs` adjunta una captura nueva (`shoot(mode(), withMarks())`) como `image` y la lista de marcas (`"12 botón «Enviar»"`, máx. 60 líneas). `screenshot` devuelve lo mismo sin actuar; `zoom` usa `x`,`y`,`end_x`,`end_y` y devuelve la imagen del recorte con el texto "Las coordenadas siguen siendo las de la captura completa.".
  - `categoryFor(args)`: `screenshot`/`zoom` → `SCREEN_READ`; `wait` → `INFO`; cualquier acción cuyo destino (por `element` o por el punto dentro de una marca de `shooter.last`) tenga etiqueta sensible (`ScreenControl.isSensitiveLabel`) → `SENSITIVE`; el resto → `INPUT_CONTROL`.

- [ ] **Step 1: Write the failing test**

```kotlin
class ComputerToolTest {
    private class FakeInput : InputDriver {
        val log = mutableListOf<String>(); var pos = Point(0, 0)
        override fun position() = pos
        override fun move(p: Point) { pos = p; log += "move ${p.x},${p.y}" }
        override fun press(b: MouseButton) { log += "press $b" }
        override fun release(b: MouseButton) { log += "release $b" }
        override fun click(b: MouseButton, count: Int) { log += "click $b $count" }
        override fun wheel(notches: Int, horizontal: Boolean) { log += "wheel $notches $horizontal" }
        override fun type(text: String) { log += "type $text" }
        override fun keys(codes: List<Int>) { log += "keys $codes" }
        override fun keyDown(code: Int) { log += "down $code" }
        override fun keyUp(code: Int) { log += "up $code" }
    }
    private val input = FakeInput()
    private val send = ScreenElement(12, "Enviar", "botón", 900, 500, 100, 40)
    private val save = ScreenElement(3, "Guardar", "botón", 100, 100, 80, 30)
    private val shooter = ScreenShooter({ BufferedImage(1920, 1080, BufferedImage.TYPE_INT_RGB) }, { Rectangle(0, 0, 1920, 1080) }, { listOf(send, save) }, { 1.0 })
    private fun computer(live: Boolean = false) = ComputerTool(shooter, input, CursorAnimator(input::move, input::position) { MouseSpeed.INSTANT },
        { CoordinateMode.NORMALIZED_1000 }, live = live, settleMs = 0)
    private fun args(vararg p: Pair<String, Any>) = buildJsonObject { p.forEach { (k, v) -> when (v) { is Int -> put(k, v); is Boolean -> put(k, v); else -> put(k, v.toString()) } } }
    private suspend fun ComputerTool.shot() = run(args("action" to "screenshot"))

    @Test fun `screenshot returns an image and lists the marks`() = runTest {
        val r = computer().shot(); assertNotNull(r.image); assertTrue(r.text.contains("12 botón «Enviar»"))
    }
    @Test fun `click with normalized coordinates`() = runTest {
        val c = computer(); c.shot(); c.run(args("action" to "click", "x" to 500, "y" to 500))
        assertEquals(listOf("move 960,540", "click LEFT 1"), input.log.takeLast(2))
    }
    @Test fun `click by element uses its center`() = runTest {
        val c = computer(); c.shot(); c.run(args("action" to "click", "element" to 3))
        assertEquals("move 140,115", input.log[input.log.size - 2])
        assertTrue(c.run(args("action" to "click", "element" to 99)).isError)
    }
    @Test fun `double and right click`() = runTest {
        val c = computer(); c.shot()
        c.run(args("action" to "double_click", "x" to 10, "y" to 10)); c.run(args("action" to "right_click", "x" to 10, "y" to 10))
        assertTrue("click LEFT 2" in input.log && "click RIGHT 1" in input.log)
    }
    @Test fun `drag along a path draws`() = runTest {
        val c = computer(); c.shot(); input.log.clear()
        c.run(args("action" to "drag", "path" to "0,0 500,0 500,500"))
        assertEquals(listOf("move 0,0", "press LEFT", "move 960,0", "move 960,540", "release LEFT"), input.log)
    }
    @Test fun `keys and typing`() = runTest {
        val c = computer(); c.shot()
        c.run(args("action" to "key", "keys" to "ctrl+shift+s")); assertEquals("keys [17, 16, 83]", input.log.last())
        c.run(args("action" to "type", "text" to "hola", "press_enter" to true)); assertEquals(listOf("type hola", "keys [10]"), input.log.takeLast(2))
        assertTrue(c.run(args("action" to "key", "keys" to "nada+x")).isError)
    }
    @Test fun `scroll at a point`() = runTest {
        val c = computer(); c.shot()
        c.run(args("action" to "scroll", "x" to 500, "y" to 500, "direction" to "down", "amount" to 3))
        assertEquals(listOf("move 960,540", "wheel 3 false"), input.log.takeLast(2))
        c.run(args("action" to "scroll", "x" to 500, "y" to 500, "direction" to "left", "amount" to 3)); assertEquals("wheel -3 true", input.log.last())
    }
    @Test fun `sensitive targets ask`() = runTest {
        val c = computer(); c.shot()
        assertEquals(ActionCategory.SENSITIVE, c.categoryFor(args("action" to "click", "element" to 12)))
        assertEquals(ActionCategory.SENSITIVE, c.categoryFor(args("action" to "click", "x" to 495, "y" to 480)))   // cae dentro de «Enviar»
        assertEquals(ActionCategory.INPUT_CONTROL, c.categoryFor(args("action" to "click", "x" to 100, "y" to 100)))
        assertEquals(ActionCategory.SCREEN_READ, c.categoryFor(args("action" to "screenshot")))
        assertEquals(ActionCategory.INFO, c.categoryFor(args("action" to "wait")))
    }
    @Test fun `fresh screenshot after acting except in live mode`() = runTest {
        val c = computer(); c.shot(); assertNotNull(c.run(args("action" to "click", "x" to 1, "y" to 1)).image)
        val live = computer(live = true)
        assertNull(live.run(args("action" to "click", "x" to 1, "y" to 1)).image)
        assertFalse(live.spec.parameters.toString().contains("\"screenshot\""))
    }
    @Test fun `out of range coordinates are clamped`() = runTest {
        val c = computer(); c.shot(); c.run(args("action" to "click", "x" to 1_500, "y" to -20))
        assertEquals("move 1918,0", input.log[input.log.size - 2])
    }
}
```

- [ ] **Step 2: Run** `./gradlew :windows:test --tests "com.controlxia.windows.ComputerToolTest"` → Expected: FAIL (`Unresolved reference: ComputerTool`).
- [ ] **Step 3: Implement** `InputDriver`, `RobotInputDriver`, `ComputerTool`. `WindowsToolset` pasa a recibir `mouseSpeed: () -> MouseSpeed` y `coordinateMode: () -> CoordinateMode` y expone `val input: InputDriver`, `val animator: CursorAnimator`, `val shooter: ScreenShooter`, `val computer: ComputerTool` (el controller pasa `{ settings.current.mouseSpeed }` y el modo según el proveedor de pantalla, ver abajo). Reemplazar en `WindowsToolset` el grupo `pantalla` por `ToolGroup("pantalla", "ver la pantalla y usar mouse y teclado como una persona: clics, arrastrar, dibujar, atajos y juegos", listOf("pantalla", "mira", "ves", "mouse", "raton", "clic", "arrastra", "dibuja", "pinta", "juga", "flecha", "tecla", "teclado", "atajo", "scroll"), pick("computer", "type_text", "press_keys"), needsVision = true)` (sin visión, `pick` deja afuera a `computer` y el grupo queda con `type_text` y `press_keys`); `mode` = `NORMALIZED_1000` si el proveedor que va a usar la pantalla es Gemini, si no `PIXELS`. Ajustar tests existentes que asuman `ASK` por defecto en `SCREEN_READ`/`INPUT_CONTROL`.
- [ ] **Step 4: Run** `./gradlew :brain:test :windows:test :desktop:compileKotlin` → Expected: PASS / BUILD SUCCESSFUL.
- [ ] **Step 5: Commit**

```bash
git add brain/src windows/src
git commit -m "Add the computer tool: clicks, drags, scroll, keys and screenshots with marks"
```

---

### Task A5: Agente que sigue trabajando y acepta correcciones

**Files:**
- Modify: `brain/src/main/kotlin/com/controlxia/brain/agent/Assistant.kt`
- Modify: `brain/src/main/kotlin/com/controlxia/brain/agent/ConversationMemory.kt`
- Test: `brain/src/test/kotlin/com/controlxia/brain/TaskAgentTest.kt`

**Interfaces:**
- Consumes: `ToolGate` (Task A1), `ToolGroup.needsVision` (Task A4).
- Produces:
  - `Assistant(..., screenConfigs: () -> List<LlmConfig> = { emptyList() }, longTaskTools: Set<String> = setOf("computer", "do_steps"), maxTaskSteps: Int = 60)`.
  - `fun Assistant.steer(text: String): Boolean` — si hay un `process` en curso, encola el texto y devuelve `true`; si no, `false`. Al empezar cada paso, lo encolado se agrega a la memoria como mensaje `USER` con el texto `"El usuario agrega mientras trabajás: «<texto>»"` y se avisa por `onProgress("Entendido: <texto>")`.
  - `fun ConversationMemory.history(maxImages: Int = 3): List<ChatMessage>` — conserva solo las últimas `maxImages` imágenes de todo el historial; en los mensajes más viejos se sacan las imágenes y se agrega al contenido `" (captura anterior omitida)"`.
  - Presupuesto de pasos: `maxSteps` (15) como hoy; si en el pedido ya se usó alguna tool de `longTaskTools`, el límite pasa a `maxTaskSteps`.
  - Modelo para la pantalla: en cada paso, si hay activo un grupo con `needsVision = true` y `screenConfigs()` no está vacío, ese paso usa `screenConfigs()` en vez de `llmConfigs()` (con su mismo esquema de respaldo).

- [ ] **Step 1: Write the failing test** (mismos `Scripted`, `call` y `text` que `RouterTest`, más un `Scripted` que guarda los mensajes recibidos)

```kotlin
class TaskAgentTest {
    private class Recording(vararg r: LlmResponse) : LlmProvider {
        val queue = ArrayDeque(r.toList()); val seen = mutableListOf<List<ChatMessage>>()
        override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>): LlmResponse { seen += messages; return queue.removeFirst() }
    }
    private fun call(name: String, n: Int = 0): LlmResponse {
        val c = ToolCall("id_${name}_$n", name, buildJsonObject { put("n", n) })
        return LlmResponse("", listOf(c), ChatMessage(ChatRole.ASSISTANT, "", toolCalls = listOf(c)))
    }
    private fun text(t: String) = LlmResponse(t, emptyList(), ChatMessage(ChatRole.ASSISTANT, t))
    private val img = ImageData("AAAA", "image/jpeg")
    private lateinit var agent: Assistant
    private fun agent(groups: List<ToolGroup>, byModel: Map<String, LlmProvider>, screen: Boolean = false) = Assistant(
        llmConfigs = { listOf(LlmConfig(LlmProviderType.OLLAMA, "", "main")) },
        tools = { emptyList() }, permissions = { PermissionPolicy.ALLOW }, confirmer = { true }, systemPrompt = { "s" },
        providerFactory = { byModel.getValue(it.model) }, toolGroups = { groups },
        screenConfigs = { if (screen) listOf(LlmConfig(LlmProviderType.GEMINI, "k", "vision")) else emptyList() },
    ).also { agent = it }

    @Test fun `steer adds the user's words between steps`() = runTest {
        val tap = tool("computer", "x", ActionCategory.INPUT_CONTROL) { agent.steer("agregá los números más rápido"); ToolResult("ok") }
        val p = Recording(call("computer"), text("Listo"))
        agent(listOf(ToolGroup("pantalla", "p", emptyList(), listOf(tap), alwaysOn = true)), mapOf("main" to p)).process("dibujá un reloj")
        assertTrue(p.seen[1].any { it.role == ChatRole.USER && it.content.contains("«agregá los números más rápido»") })
    }
    @Test fun `steer is refused when idle`() {
        agent(emptyList(), emptyMap()); assertFalse(agent.steer("hola"))
    }
    @Test fun `only the last three screenshots stay in context`() = runTest {
        val shot = tool("computer", "x", ActionCategory.SCREEN_READ) { ToolResult("captura", image = img) }
        val p = Recording(*(0 until 5).map { call("computer", it) }.toTypedArray(), text("Listo"))
        agent(listOf(ToolGroup("pantalla", "p", emptyList(), listOf(shot), alwaysOn = true)), mapOf("main" to p)).process("mirá")
        val last = p.seen.last()
        assertEquals(3, last.sumOf { it.images.size })
        assertEquals(2, last.count { it.content.endsWith("(captura anterior omitida)") })
    }
    @Test fun `screen tasks get a bigger step budget`() = runTest {
        val act = tool("computer", "x", ActionCategory.INPUT_CONTROL) { ToolResult("ok") }
        val p = Recording(*(0 until 20).map { call("computer", it) }.toTypedArray(), text("Listo, dibujé el reloj."))
        val reply = agent(listOf(ToolGroup("pantalla", "p", emptyList(), listOf(act), alwaysOn = true)), mapOf("main" to p)).process("dibujá un reloj")
        assertEquals("Listo, dibujé el reloj.", reply.spoken)
    }
    @Test fun `screen model is used when the vision group is active`() = runTest {
        val main = Recording(text("Son las 10")); val vision = Recording(text("Listo"))
        val groups = listOf(
            ToolGroup("basico", "b", emptyList(), listOf(tool("get_time", "h", ActionCategory.INFO) { ToolResult("10") }), alwaysOn = true),
            ToolGroup("pantalla", "p", listOf("dibuja"), listOf(tool("computer", "x", ActionCategory.INPUT_CONTROL) { ToolResult("ok") }), needsVision = true),
        )
        val a = agent(groups, mapOf("main" to main, "vision" to vision), screen = true)
        a.process("dibujá un círculo"); assertEquals(1, vision.seen.size); assertEquals(0, main.seen.size)
        a.process("qué hora es"); assertEquals(1, main.seen.size)
    }
}
```

Nota: en el último test el segundo pedido no debe activar `pantalla` por "grupos recientes"; si `recentGroups` lo mantiene, el test usa un `agent(...)` nuevo para el segundo pedido.

- [ ] **Step 2: Run** `./gradlew :brain:test --tests "com.controlxia.brain.TaskAgentTest"` → Expected: FAIL (`Unresolved reference: steer`).
- [ ] **Step 3: Implement** `steer` (un `Channel<String>(UNLIMITED)` que se vacía al empezar cada paso; `steer` devuelve `false` si no hay `process` corriendo), `history(maxImages)`, el presupuesto largo y `screenConfigs`.
- [ ] **Step 4: Run** `./gradlew :brain:test` → Expected: PASS (los tests viejos no cambian).
- [ ] **Step 5: Commit**

```bash
git add brain/src
git commit -m "Let the agent take corrections mid-task, keep few screenshots and run longer screen tasks"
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
  - `activity.resumeAfterMs` sale de `settings.current.live.resumeAfterMs` cuando exista (Task C1); hasta entonces 2000.
- [ ] **Step 5: Run** `./gradlew :windows:test :desktop:compileKotlin` → Expected: PASS / BUILD SUCCESSFUL.
- [ ] **Step 6: Commit**

```bash
git add windows/src
git commit -m "Pause UI actions while the user is using the PC; Esc twice cancels"
```

---

### Task A7: Pedir por voz o por escrito mientras el agente trabaja

**Files:**
- Modify: `windows/src/main/kotlin/com/controlxia/windows/assistant/AssistantController.kt` (`activate` ~395, `submitText` ~417, `handleCommand` ~511, `systemPrompt` ~676, `toolGroups` ~279)
- Modify: `windows/src/main/kotlin/com/controlxia/windows/voice/SpeechText.kt` (agregar `isStopPhrase`)
- Modify: `windows/src/main/kotlin/com/controlxia/windows/config/AppSettings.kt` y `LlmConfigResolver.kt` (modelo para la pantalla)
- Modify: `desktop/src/main/kotlin/com/controlxia/desktop/ui/SettingsSections.kt` (sección LLM: "Modelo para controlar la pantalla (opcional)"), `Overlay.kt` (la caja de texto queda visible mientras hay una tarea)
- Test: `windows/src/test/kotlin/com/controlxia/windows/SteeringTest.kt`

**Interfaces:**
- Consumes: `Assistant.steer`, `screenConfigs` (Task A5), `ComputerTool` (Task A4), `ScreenShooter` (Task A3).
- Produces:
  - `fun isStopPhrase(text: String): Boolean` — `true` solo si todo lo dicho (normalizado, sin el nombre del agente) es una orden de parar: `^(?:(?:para|pare|basta|cancela|detenete|frena|stop)(?:\s+(?:todo|ya|eso|por favor))?\s*)+$`.
  - `LlmPreferences.screenProvider: LlmProviderType? = null`, `LlmPreferences.screenModel: String = ""`; `LlmConfigResolver.screenChain(): List<LlmConfig>` (vacía si no está configurado o falta la clave).
  - `AssistantController`: `private var taskJob: Job?` separado de `sessionJob`; `val taskRunning: Boolean`.
  - Comportamiento:
    - `handleCommand` corre `assistant.process` dentro de `taskJob`; mientras corre, el overlay muestra cada progreso como línea de estado y la caja de texto.
    - `activate()` (palabra de activación o atajo) con una tarea en curso **no la cancela**: escucha una frase y la manda a `routeWhileBusy(text)`.
    - `submitText(text)` con una tarea en curso también va a `routeWhileBusy(text)`.
    - `routeWhileBusy(text)`: si `isStopPhrase(text)` → cancela `taskJob` y dice "Listo, paré."; si no, `assistant.steer(text)`; si devuelve `false` (justo terminó), se procesa como pedido nuevo.
    - El agente usa `screenConfigs = { llm.screenChain() }`; el grupo `pantalla` se ofrece si el modelo principal ve imágenes **o** si hay modelo para la pantalla.
    - Sin ningún modelo con visión, `systemPrompt` suma: "No ves la pantalla: usá screen_read y screen_tap. Si te piden dibujar, jugar o tocar algo sin nombre, explicá que hace falta un modelo con visión en Configuración → LLM → Modelo para controlar la pantalla."
    - Aviso de una sola vez: `AppSettings.agentIntroShown: Boolean = false`; la primera vez que `computer` llama a `onAct`, el controller muestra un `Notice` y dice "Voy a usar el mouse y el teclado; lo delicado te lo pregunto. Podés cambiarlo en Permisos." y guarda `agentIntroShown = true`.
    - `systemPrompt` reemplaza el párrafo de `look_at_screen`/`mouse_click` por: "Para usar programas: si los botones tienen nombre, preferí screen_read y screen_tap, que son más rápidos y exactos. Para dibujar, arrastrar, jugar o tocar cosas sin nombre, usá computer: mirá la captura, usá element si hay una marca con número o coordenadas x,y. Después de cada acción recibís una captura nueva. Seguí hasta terminar toda la tarea sin pedir permiso para cada paso. Si el usuario agrega algo mientras trabajás, tenelo en cuenta desde el paso siguiente."

- [ ] **Step 1: Write the failing test**

```kotlin
class SteeringTest {
    @Test fun `stop phrases`() {
        listOf("pará", "Pará, pará", "basta", "cancelá todo", "detenete por favor", "frená ya", "stop").forEach { assertTrue(isStopPhrase(it), it) }
        listOf("pará de usar negrita", "basta de rojo, usá azul", "cancelá la suscripción en la página", "agregá los números").forEach { assertFalse(isStopPhrase(it), it) }
    }
    @Test fun `screen chain needs a configured model with key`() {
        val settings = SettingsRepository(createTempFile().toFile())
        val secrets = object : SecretStore { val m = mutableMapOf<String, String>(); override fun get(key: String) = m[key].orEmpty(); override fun set(key: String, value: String) { m[key] = value } }
        val r = LlmConfigResolver(settings, secrets)
        assertTrue(r.screenChain().isEmpty())
        settings.update { it.copy(llm = it.llm.copy(screenProvider = LlmProviderType.GEMINI, screenModel = "gemini-3.8-flash")) }
        assertTrue(r.screenChain().isEmpty())
        secrets.set(SecretStore.llmKey(LlmProviderType.GEMINI), "k")
        assertEquals("gemini-3.8-flash", r.screenChain().single().model)
    }
}
```

- [ ] **Step 2: Run** `./gradlew :windows:test --tests "com.controlxia.windows.SteeringTest"` → Expected: FAIL (`Unresolved reference: isStopPhrase`).
- [ ] **Step 3: Implement** `isStopPhrase`, `screenProvider`/`screenModel`/`screenChain`, los cambios de `AssistantController`, el selector en la sección LLM (proveedor + modelo, con sugerencias de modelos con visión) y la caja de texto del overlay.
- [ ] **Step 4: Run** `./gradlew :brain:test :windows:test :desktop:compileKotlin` → Expected: PASS / BUILD SUCCESSFUL.
- [ ] **Step 5: Commit**

```bash
git add windows/src desktop/src
git commit -m "Keep tasks running while the user adds instructions by voice or text"
```

---

### Task A8: `do_steps` y qué cambió en pantalla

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
  - `class StepsTool(byName: (String) -> Tool?, gate: () -> ToolGate, snapshot: suspend () -> ScreenSnapshot?) : Tool` con nombre `do_steps`, categoría `SCREEN_CONTROL`, parámetro `steps` (array de objetos con campos planos `tool` (enum de `STEP_TOOLS` + `"wait"`), `number`, `label`, `text`, `submit`, `keys`, `action`, `name`, `app_name`, `ms`, y los de `computer`: `element`, `x`, `y`, `end_x`, `end_y`, `path`, `direction`, `amount`, `press_enter`, `seconds`). Cada paso arma sus argumentos con los campos presentes menos `tool`.
  - `StepsTool.STEP_TOOLS = setOf("screen_tap", "screen_type", "app_command", "press_keys", "type_text", "computer", "switch_to_window", "open_app", "window_action")` (dentro de `do_steps`, `computer` con `action: screenshot` o `zoom` se rechaza: no tiene sentido mirar en el medio de una tanda), `MAX_STEPS = 12`, `MAX_WAIT_MS = 3000`.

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

**Fin de la Fase A:** compilar el portable (`./gradlew :desktop:portableWindowsZip -PtargetOs=windows`) y probar en Windows, por voz y por escrito: "abrí el Paint y dibujá un reloj con los números", y mientras dibuja decir "hacé los números más grandes"; "jugá al 2048 en el navegador"; mover el mouse a mitad de una acción (tiene que esperar) y Esc Esc (tiene que parar).

---

# Fase B — Pizarra

### Task B1: Pizarra (estado, colores y tools)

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

### Task B2: Pizarra en pantalla y en el asistente normal

**Files:**
- Create: `desktop/src/main/kotlin/com/controlxia/desktop/ui/ClickThrough.kt` (mover `makeClickThrough` y las constantes `WS_EX_*` desde `NumbersOverlay.kt`)
- Create: `desktop/src/main/kotlin/com/controlxia/desktop/ui/BoardOverlay.kt`
- Modify: `desktop/src/main/kotlin/com/controlxia/desktop/ui/NumbersOverlay.kt`, `desktop/src/main/kotlin/com/controlxia/desktop/Main.kt`
- Modify: `windows/src/main/kotlin/com/controlxia/windows/actions/WindowsToolset.kt`, `ScreenControl.kt`
- Modify: `windows/src/main/kotlin/com/controlxia/windows/assistant/AssistantController.kt` (`toolGroups()`, `systemPrompt`)

**Interfaces:**
- Consumes: `OverlayBoard`, `BoardState`, `boardTools`, `OverlayStyle.argb()` (Task B1); `ScreenShooter.toPhysical` (Task A3); `ComputerTool(onAct = …)` y `WindowsToolset.shooter` (Task A4).
- Produces:
  - `internal fun makeClickThrough(window: java.awt.Window)` en `ClickThrough.kt`.
  - `@Composable fun BoardOverlay(state: BoardState, style: OverlayStyle)`.
  - `WindowsToolset(..., onAct: (x: Int, y: Int) -> Unit = { _, _ -> })`: `ScreenControl` llama `onAct` con el centro físico del elemento justo antes de tocar/escribir, y `WindowsToolset` se lo pasa también a `ComputerTool(onAct = …)` (que ya lo llama antes de clics y arrastres).
  - `AssistantController.board: OverlayBoard` (público) y grupo de tools `"pizarra"`.

- [ ] **Step 1: Mover `makeClickThrough` a `ClickThrough.kt`** y verificar que `NumbersOverlay` sigue compilando.

Run: `./gradlew :desktop:compileKotlin` → Expected: BUILD SUCCESSFUL.

- [ ] **Step 2: Implement `BoardOverlay`** — misma ventana que `NumbersOverlay` (transparente, sin bordes, siempre arriba, `focusable = false`, click-through, cubre la unión de pantallas). Convierte físico→lógico dividiendo por la escala como `NumbersOverlay.Badge`. Dibuja: tarjeta (fondo `background` con `opacity`, título en negrita, viñetas con ☐/☑ en color `accent`, ancho 340 dp, margen 24 dp de la esquina); marca (borde 3 dp `accent`, `CircleShape` si `CIRCLE`, insignia con `step`); flecha (línea de 60 dp hacia el punto + etiqueta); pulso (círculo `accent` que crece de 12 a 48 dp y se desvanece en 700 ms).

- [ ] **Step 3: Wire it**
  - `Main.kt`: `val board by controller.board.state.collectAsState()` y `if (board.items.isNotEmpty()) BoardOverlay(board, s.overlay)`.
  - `AssistantController`: `val board = OverlayBoard()`; un job que llama `board.prune()` cada 500 ms mientras haya ítems; `WindowsToolset(..., onAct = { x, y -> board.pulse(x, y) })`; en `toolGroups()` agregar `ToolGroup("pizarra", "mostrar tarjetas, listas y marcas sobre la pantalla para explicar o enseñar", listOf("mostrame", "mostra", "marca", "marcalas", "senala", "resalta", "ideas", "pasos", "lista", "tarjeta", "pizarra", "ensename", "explicame", "donde esta", "donde queda"), boardTools(board, { n -> toolset.shooter.last?.marks?.firstOrNull { it.number == n } ?: toolset.control.elementByNumber(n) }, toolset.shooter::toPhysical))`. (Hacer pública `control` en `WindowsToolset` si no lo es; agregar `ScreenControl.elementByNumber(number: Int): ScreenElement?`, que busca en el último snapshot leído.)
  - `systemPrompt`: agregar "Si te piden mostrar ideas o pasos en pantalla, usá overlay_card y tildá cada viñeta con overlay_check a medida que la hacés."

- [ ] **Step 4: Verify**

Run: `./gradlew :windows:test :desktop:compileKotlin`
Expected: PASS y BUILD SUCCESSFUL. Opcional con Xvfb: un `main` temporal que muestre una tarjeta con 3 viñetas (una tildada), una marca circular y una flecha, captura con `import -window root /tmp/board.png`, y borrar el `main` antes del commit.

- [ ] **Step 5: Commit**

```bash
git add desktop/src windows/src
git commit -m "Show the overlay board on screen and offer it to the assistant"
```

**Fin de la Fase B:** "mostrame en pantalla ideas para que el reloj parezca uno ferroviario suizo" y después "aplicalas y tildalas a medida que avanzás".

---

# Fase C — Sesión en vivo

### Task C1: Preferencias en vivo, proveedores y uso diario

**Files:**
- Create: `brain/src/main/kotlin/com/controlxia/brain/live/RealtimeSession.kt` (solo `LiveProvider` en esta tarea; el resto en C2)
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

### Task C2: `RealtimeSession` y Gemini Live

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

### Task C3: OpenAI Realtime

**Files:**
- Create: `brain/src/main/kotlin/com/controlxia/brain/live/OpenAiRealtimeSession.kt`
- Test: `brain/src/test/kotlin/com/controlxia/brain/OpenAiRealtimeTest.kt`

**Interfaces:**
- Consumes: `RealtimeSession`, `LiveEvent`, `LiveSetup`, `Pcm` (Task C2).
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

### Task C4: Captura de pantalla para el video

**Files:**
- Create: `windows/src/main/kotlin/com/controlxia/windows/live/ScreenFeed.kt`
- Modify: `windows/src/main/kotlin/com/controlxia/windows/screen/ScreenShots.kt` (agregar `signature` y `changed` a `FrameCodec`)
- Test: `windows/src/test/kotlin/com/controlxia/windows/ScreenFeedTest.kt`

**Interfaces:**
- Consumes: `FrameCodec`, `ShotMapping`, `CoordinateMode`, `ScreenShooter.adopt`, `Win32.foregroundMonitorBounds` (Task A3).
- Produces:
  - `FrameCodec.signature(img: BufferedImage): IntArray` (32×18 en gris) y `FrameCodec.changed(a: IntArray, b: IntArray): Boolean` (diferencia media > 2.0).
  - `class Frame(val jpeg: ByteArray, val mapping: ShotMapping)`
  - `class ScreenFeed(grab: (Rectangle) -> BufferedImage, bounds: () -> Rectangle, mode: () -> CoordinateMode, onMapping: (ShotMapping) -> Unit = {}, maxWidth: Int = 1024) { fun next(force: Boolean = false): Frame? }` — `null` si no cambió desde la última enviada (salvo `force`); codifica con `FrameCodec.encodeWithinBudget`; llama `onMapping` con cada imagen devuelta, así `computer` y `overlay_mark` usan las coordenadas de la última imagen que vio el modelo.
  - En producción: mismos `grab` y `bounds` que `ScreenShooter`; `mode` = `NORMALIZED_1000` con Gemini Live y `PIXELS` con OpenAI Realtime; `onMapping = toolset.shooter::adopt`.

- [ ] **Step 1: Write the failing test**

```kotlin
class ScreenFeedTest {
    private val image = BufferedImage(1920, 1080, BufferedImage.TYPE_INT_RGB)
    private var mode = CoordinateMode.NORMALIZED_1000
    private val adopted = mutableListOf<ShotMapping>()
    private val feed = ScreenFeed({ image }, { Rectangle(-1920, 0, 1920, 1080) }, { mode }, { adopted += it })
    private fun paint(color: Color) = image.createGraphics().run { this.color = color; fillRect(100, 100, 600, 400); dispose() }

    @Test fun `unchanged screen sends nothing, a big change sends a frame`() {
        assertNotNull(feed.next()); assertNull(feed.next())
        image.setRGB(5, 5, 0xFFFFFF); assertNull(feed.next())
        paint(Color.WHITE); assertNotNull(feed.next()); assertNotNull(feed.next(force = true))
    }
    @Test fun `frame is downscaled and maps back to a negative-origin monitor`() {
        val f = feed.next()!!
        assertEquals(1024, ImageIO.read(f.jpeg.inputStream()).width)
        assertEquals(Point(-960, 540), f.mapping.toScreen(500, 500))
        assertEquals(listOf(f.mapping), adopted)
        mode = CoordinateMode.PIXELS
        assertEquals(Point(-960, 540), feed.next(force = true)!!.mapping.toScreen(512, 288))
    }
}
```

- [ ] **Step 2: Run** `./gradlew :windows:test --tests "com.controlxia.windows.ScreenFeedTest"` → Expected: FAIL (`Unresolved reference: ScreenFeed`).
- [ ] **Step 3: Implement** `FrameCodec.signature`, `FrameCodec.changed`, `Frame`, `ScreenFeed`.
- [ ] **Step 4: Run** `./gradlew :windows:test` → Expected: PASS (los tests corren headless: solo usan `BufferedImage`).
- [ ] **Step 5: Commit**

```bash
git add windows/src
git commit -m "Add screen feed with change detection and frame coordinates"
```

---

### Task C5: Audio de salida, eco y tonos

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

### Task C6: Confirmaciones locales en vivo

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

### Task C7: LiveController — bucle principal

**Files:**
- Create: `windows/src/main/kotlin/com/controlxia/windows/live/LiveController.kt`
- Create: `windows/src/main/kotlin/com/controlxia/windows/live/LivePrompt.kt`
- Test: `windows/src/test/kotlin/com/controlxia/windows/LiveControllerTest.kt`

**Interfaces:**
- Consumes: `RealtimeSession`/`LiveEvent`/`LiveSetup` (C2), `ToolGate` (A1), `UserActivity` + `UI_CATEGORIES` (A6), `EchoGate`/`rms`/`Tones` (C5), `LiveConfirmer` (C6), `LiveUsage` (C1), `Frame` (C4), `OverlayBoard` (B1).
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
  - Herramientas ofrecidas: `tools()` más `end_live`. En vivo el modelo ya ve el video, por eso las manos que se le dan son `ComputerTool(live = true)` (sin `screenshot` ni `zoom`; lo arma el wiring de C9).
  - `stop`: cancela trabajos, `audio.stopCapture()`, `audio.clearPlayback()`, `audio.play(Tones.STOP)`, `session.close()`, suma el uso que falta, `board.clear()`, estado `OFF`, `status = reason`.

  `LivePrompt.build` (texto fijo; incluye estas reglas en este orden): sos `<agentName>`, hablás español rioplatense breve; actuás mientras el usuario habla; preferís `screen_read`/`screen_tap`/`screen_type` y `do_steps` para varias acciones; para clics, arrastres, dibujos y juegos usás `computer`, y sus coordenadas son las de la última imagen del video; para tareas largas de muchos pasos usás `do_task` y seguís conversando; para mostrar ideas usás `overlay_card` y tildás con `overlay_check`; si el usuario usa la PC, esperás; nunca decís que el usuario aprobó algo: las confirmaciones las hace la app; `end_live` cuando el usuario dice que terminaron; si `sendScreen` es false: "No ves la pantalla: usá screen_read para saber qué hay."; al final, `"Instrucciones del usuario: <custom>"` si no está vacío.

- [ ] **Step 1: Write the test harness and the failing test**

Crear `windows/src/test/kotlin/com/controlxia/windows/LiveTestHarness.kt` (lo reusan C8 y D2):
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
    @Test fun `app tools and end_live are offered once each`() = runTest {
        val h = harness(); h.controller.start()
        val names = h.session.setup!!.tools.map { it.name }
        assertTrue("fake_tap" in names); assertTrue("end_live" in names); assertEquals(names.size, names.toSet().size)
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

### Task C8: LiveController — seguridad, pantalla y límites

**Files:**
- Modify: `windows/src/main/kotlin/com/controlxia/windows/live/LiveController.kt`
- Test: `windows/src/test/kotlin/com/controlxia/windows/LiveControllerTest.kt` (agregar)

**Interfaces:**
- Consumes: todo lo de C7.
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

(`harness(...)` y `settle()` vienen de `LiveTestHarness.kt` (Task C7); `mapping = ShotMapping(Rectangle(0, 0, 10, 10), 10, 10, CoordinateMode.PIXELS)` es un campo del test.)

- [ ] **Step 2: Run** `./gradlew :windows:test --tests "com.controlxia.windows.LiveControllerTest"` → Expected: FAIL en los 6 nuevos.
- [ ] **Step 3: Implement** el comportamiento de arriba.
- [ ] **Step 4: Run** `./gradlew :windows:test` → Expected: PASS.
- [ ] **Step 5: Commit**

```bash
git add windows/src
git commit -m "Live mode: local confirmations, user priority, screen frames and daily limit"
```

---

### Task C9: Conectar el modo en vivo a la app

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
  - En `AssistantController`: crear `LiveController` con `sessionFactory = { if (it == GEMINI) GeminiLiveSession(http) else OpenAiRealtimeSession(http) }`, `config` = `LiveConfig` desde `settings.current.live` (`modelOrDefault()`, `voiceOrDefault()`), `agentName`, `customInstructions` y `secrets.get(SecretStore.llmKey(provider.keyFrom))` (null si la clave está vacía), `tools` = todas las de `toolGroups()` aplanadas (incluye MCP y pizarra) con `computer` reemplazado por `ComputerTool(toolset.shooter, toolset.input, toolset.animator, mode = liveMode, live = true, onAct = { x, y -> board.pulse(x, y) })` y `do_steps` por `StepsTool(byName, { live.gate }, snapshot)` (las tareas largas, `do_task` y compañía, se suman en C11), `frames = if (sendScreen) FrameSource(ScreenFeed(grab, bounds, mode = liveMode, onMapping = toolset.shooter::adopt)::next) else null` con `liveMode = { if (provider == GEMINI) NORMALIZED_1000 else PIXELS }`, `audio = WindowsLiveAudio(mic, AudioPlayer(), restoreSink = { wakeSink })`, `confirmer = LiveConfirmer({ stt?.newSession() })`, `onExchange` → `history.add(HistoryEntry(now, user, model, conversationId = liveId))` si el historial está activo.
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

### Task C10: Indicador flotante, sección "En vivo" y guía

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

---

### Task C11: Tareas largas en vivo: `do_task`, `steer_task`, `stop_task`

**Files:**
- Create: `windows/src/main/kotlin/com/controlxia/windows/live/LiveTasks.kt`
- Modify: `windows/src/main/kotlin/com/controlxia/windows/live/LiveController.kt`, `LivePrompt.kt`, `windows/src/main/kotlin/com/controlxia/windows/assistant/AssistantController.kt`
- Test: `windows/src/test/kotlin/com/controlxia/windows/LiveControllerTest.kt` (agregar) y `LiveTestHarness.kt` (agregar el parámetro `tasks: TaskBackend? = null` a `harness(...)` y `textsSent: MutableList<String>` a `FakeSession`)

**Interfaces:**
- Consumes: `Assistant.steer`/`process` (Task A5), `LiveController` (Tasks C7/C8), `LiveConfirmer` (Task C6).
- Produces:
  - `interface TaskBackend { val running: Boolean; fun start(goal: String, onProgress: (String) -> Unit, onDone: (String) -> Unit): Boolean; fun steer(text: String): Boolean; fun stop() }` — `start` devuelve `false` si ya hay una tarea.
  - `fun liveTaskTools(tasks: TaskBackend, onProgress: (String) -> Unit, onDone: (String) -> Unit): List<Tool>` → `do_task {goal}` (`INFO`; responde al instante `"Empecé: <goal>. Te aviso cuando termine."` o `"Ya hay una tarea en curso: usá steer_task o stop_task."`), `steer_task {text}`, `stop_task {}`, `task_status {}`.
  - `LiveController(..., tasks: TaskBackend? = null)`: suma esas tools a las ofrecidas; mientras `tasks.running`, las tools de `UI_CATEGORIES` que pida el modelo en tiempo real devuelven `"Hay una tarea en curso; para cambiarla usá steer_task o stop_task."` sin ejecutarse; el progreso va a `ui.status`; al terminar, `session.sendText("(Aviso de la app, no del usuario) La tarea terminó: <resumen>")`; `stop()` y `onDoubleEsc()` también llaman `tasks.stop()`.
  - `AssistantController`: un segundo `Assistant` para el modo en vivo (mismas tools y grupos que el modo normal, con `ComputerTool` **no** live, `confirmer = liveConfirmer`, `screenConfigs` igual que A7) envuelto en una `TaskBackend` que corre `process(goal)` en su propio `Job`.
  - `LivePrompt`: "Para pedidos de varios pasos (dibujar algo, completar un formulario, armar un documento) usá do_task y contale al usuario qué vas haciendo. Si el usuario corrige o agrega algo mientras tanto, usá steer_task; si dice que pares, stop_task. Para acciones sueltas e inmediatas (una tecla, un clic, subir el volumen) usá las herramientas directas."

- [ ] **Step 1: Write the failing tests**

```kotlin
    private class FakeTasks : TaskBackend {
        override var running = false; var goal = ""; val steers = mutableListOf<String>(); var stopped = false
        lateinit var done: (String) -> Unit
        override fun start(goal: String, onProgress: (String) -> Unit, onDone: (String) -> Unit): Boolean {
            if (running) return false; running = true; this.goal = goal; done = { running = false; onDone(it) }; onProgress("Abriendo Illustrator…"); return true
        }
        override fun steer(text: String) = running.also { if (it) steers += text }
        override fun stop() { stopped = true; running = false }
    }

    @Test fun `do_task starts in background and reports when done`() = runTest {
        val tasks = FakeTasks(); val h = harness(tasks = tasks); h.controller.start()
        h.session.emit(LiveEvent.ToolCall("c1", "do_task", buildJsonObject { put("goal", "dibujá un reloj escolar") })); settle()
        assertEquals("dibujá un reloj escolar", tasks.goal)
        assertTrue(h.session.results["c1"]!!.text.startsWith("Empecé"))
        assertEquals("Abriendo Illustrator…", h.controller.ui.value.status)
        tasks.done("Listo, dibujé el reloj."); settle()
        assertTrue(h.session.textsSent.last().endsWith("La tarea terminó: Listo, dibujé el reloj."))
    }
    @Test fun `steer and stop reach the running task`() = runTest {
        val tasks = FakeTasks(); val h = harness(tasks = tasks); h.controller.start()
        h.session.emit(LiveEvent.ToolCall("c1", "do_task", buildJsonObject { put("goal", "reloj") }))
        h.session.emit(LiveEvent.ToolCall("c2", "steer_task", buildJsonObject { put("text", "agregá los números más rápido") })); settle()
        assertEquals(listOf("agregá los números más rápido"), tasks.steers)
        h.controller.onDoubleEsc(); runCurrent(); assertTrue(tasks.stopped)
    }
    @Test fun `realtime ui actions wait for the running task`() = runTest {
        val tasks = FakeTasks(); val h = harness(tasks = tasks); h.controller.start()
        h.session.emit(LiveEvent.ToolCall("c1", "do_task", buildJsonObject { put("goal", "reloj") }))
        h.session.emit(LiveEvent.ToolCall("c2", "fake_tap", JsonObject(emptyMap()))); settle()
        assertEquals("Hay una tarea en curso; para cambiarla usá steer_task o stop_task.", h.session.results["c2"]!!.text)
    }
```

- [ ] **Step 2: Run** `./gradlew :windows:test --tests "com.controlxia.windows.LiveControllerTest"` → Expected: FAIL en los 3 nuevos.
- [ ] **Step 3: Implement** `TaskBackend`, `liveTaskTools`, los cambios de `LiveController`/`LivePrompt` y el `Assistant` de tareas en `AssistantController`.
- [ ] **Step 4: Run** `./gradlew :windows:test :desktop:compileKotlin` → Expected: PASS / BUILD SUCCESSFUL.
- [ ] **Step 5: Commit**

```bash
git add windows/src
git commit -m "Live mode delegates multi-step tasks to the screen agent and lets the user steer them"
```

**Fin de la Fase C:** con una clave de Gemini, Ctrl+Alt+Espacio → "abrí Illustrator y dibujá un reloj escolar" → mientras trabaja, "agregá los números más rápido" → "jugá al 2048: arriba, izquierda, abajo" (cada flecha al instante) → mover el mouse a mitad (espera) → Esc Esc.

---

# Fase D — Enseñar y aprender programas

### Task D1: `wait_for_user` y modo enseñar

**Files:**
- Create: `windows/src/main/kotlin/com/controlxia/windows/live/TeachTools.kt`
- Modify: `windows/src/main/kotlin/com/controlxia/windows/live/LivePrompt.kt`, `AssistantController.kt` (grupo `pizarra` y lista de tools en vivo)
- Test: `windows/src/test/kotlin/com/controlxia/windows/TeachTest.kt`

**Interfaces:**
- Consumes: `UserActivity.lastInputAt` (A6), `SceneDiff.between` (A8).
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

### Task D2: Notas por programa y lectura de páginas

**Files:**
- Create: `windows/src/main/kotlin/com/controlxia/windows/live/AppNotes.kt`
- Create: `windows/src/main/kotlin/com/controlxia/windows/actions/WebPageTool.kt`
- Modify: `windows/src/main/kotlin/com/controlxia/windows/live/LiveController.kt` (notas al cambiar de programa), `LivePrompt.kt`, `AssistantController.kt`, `desktop/.../ui/LiveSection.kt` (botón "Borrar lo aprendido de los programas")
- Test: `windows/src/test/kotlin/com/controlxia/windows/AppNotesTest.kt`

**Interfaces:**
- Consumes: `LiveController` (C7/C8).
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

**Fin de la Fase D:** en Windows, "enseñame a hacer una máscara de capa en Photoshop" debe marcar el botón, explicarlo y esperar; "¿qué aprendiste de Photoshop?" debe responder con las notas.
