# Spec: Modo en vivo (inspirado en Skydive de OpenAI)

Fecha: 2026-12-15 · Estado: para implementar · Plan: `docs/plans/2026-12-15-modo-en-vivo.md`

## 1. Por qué

OpenAI presentó **Skydive** (14/12/2026, app de ChatGPT para macOS): un modo en el
que el asistente **ve la pantalla como video, escucha en streaming y actúa
mientras el usuario todavía habla**, con una "pizarra" encima de la pantalla
para mostrar ideas, señalar dónde tocar y tachar pasos. Los dos videos de
referencia muestran:

- **Video 1 (Illustrator):** "¿Podés abrir Illustrator?" → documento nuevo → dibuja
  un reloj → "agregá los números más rápido" → "mostrame en pantalla ideas para
  que parezca un reloj ferroviario suizo" → aparece una tarjeta con viñetas
  ("Barras gruesas, no números / Agujas negras anchas / Paleta roja de segundos")
  → "aplicalas" → "marcalas a medida que avanzás" (las viñetas se tildan). Remata:
  "puede usar programas que no conoce leyendo manuales o mirando la interfaz".
  Un indicador chico flota arriba al centro.
- **Video 2:** control por voz a una velocidad inédita (17× y hasta 26× más rápido
  que el computer use anterior), juega 2048 con flechas, edita en Photoshop y
  **enseña** señalando ("1. La Selección rápida (W) está resaltada en la barra
  izquierda…").

Datos públicos de Skydive que tomamos como requisitos de diseño: interrumpir y
corregir en cualquier momento; **prioridad del usuario** (si movés el mouse, el
agente se frena y sigue cuando parás); parar con botón, **Esc dos veces en
menos de 1 s** o el mismo atajo; escribirle sin perder el foco; velocidad del
modelo y del mouse configurables; instrucciones personalizadas y borrar memoria;
acciones delicadas (enviar, borrar para siempre) **se pausan y piden revisión**;
no guarda pantalla ni audio; el uso se mide en horas por semana.

ControlXIA ya tiene control por accesibilidad (UI Automation numerada),
comandos directos, MCP, mouse/teclado, Whisper y TTS. Lo que falta es el
**bucle en tiempo real** y la **pizarra**.

## 2. Qué construimos (mapeo Skydive → ControlXIA)

| Skydive | ControlXIA |
|---|---|
| Video continuo de la pantalla + audio en streaming | **Sesión en vivo** con Gemini Live (por defecto: acepta video, audio y tools) u OpenAI Realtime (imágenes puntuales). |
| Empieza a actuar mientras hablás | El modelo en tiempo real llama tools en medio del turno; las acciones corren en orden, de a una. |
| Overlay con textos, dibujos, círculos y checklists | **Pizarra**: tarjetas con viñetas tildables, marcos/círculos sobre elementos, flechas con etiqueta y un "pulso" donde va a tocar. También en el modo normal. |
| Enseñar paso a paso | **Modo enseñar**: el agente marca el próximo control, explica y espera a que el usuario lo haga (`wait_for_user`). |
| Usar programas desconocidos | **Notas por programa** + leer la ayuda web (`read_web_page`) + explorar la UI con `screen_read`. |
| 17×–26× más rápido | `do_steps` (varias acciones en una sola llamada) y velocidad de mouse configurable. |
| Prioridad del usuario / Esc Esc / mismo atajo | Hooks de mouse y teclado de bajo nivel: el agente espera mientras el usuario usa la PC; Esc Esc o Ctrl+Alt+Espacio paran todo. |
| Pausa y revisión en acciones delicadas | Lo SENSITIVE se confirma **localmente** (botones o "sí/no" reconocido en la PC); el modelo no puede aprobarse solo. |
| Escribir sin perder foco | Cajita de texto en el indicador flotante, que no roba el foco hasta que la tocás. |
| Velocidad, mouse, instrucciones, borrar memoria | Sección **En vivo** en Configuración. |
| Límite de horas | Límite de minutos por día (por defecto 60) con medidor en el indicador. |

Fuera de alcance de v1: imágenes generadas dentro de las tarjetas, dibujo a mano
alzada, grabar la sesión, usar el modo en vivo desde el teléfono, proveedores
locales en tiempo real (Ollama no tiene API en vivo).

## 3. Experiencia

### 3.1 Entrar y salir
- Entrar: **Ctrl+Alt+Espacio** (configurable), decir "Xia, modo en vivo" / "tomá
  el control", o el menú de la bandeja "Modo en vivo".
- Salir: el mismo atajo, **Esc dos veces en menos de 1 s**, el botón ■ del
  indicador, o decir "pará" / "terminamos" (lo interpreta el modelo y llama
  `end_live`).
- Al entrar se escucha un tono corto y aparece el indicador; al salir, otro tono.

### 3.2 Indicador flotante ("orbe")
Píldora de 380×56 arriba al centro, siempre visible, que no toma el foco:
- Punto de estado con color: escuchando (verde), pensando (violeta), hablando
  (azul), actuando (naranja), **"Tu turno: estás usando la PC"** (gris),
  confirmando (amarillo), error (rojo).
- Medidor de nivel del micrófono, texto corto de lo que hace ("Tocando
  «Guardar»…"), punto rojo **"Compartiendo pantalla"** mientras se envían
  imágenes, tiempo de sesión y minutos que quedan hoy.
- Botones: ✎ (abre la cajita de texto), 🎤 (silenciar micrófono), ■ (terminar).
- Si hay una confirmación pendiente: la pregunta y botones **Sí / No**.

### 3.3 Pizarra
Capa transparente sobre todas las pantallas que deja pasar los clics. Muestra:
- **Tarjeta**: título, texto y hasta 8 viñetas; cada viñeta se puede tildar. Se
  ubica en una esquina (por defecto arriba a la derecha). Queda hasta que se
  borra o termina la sesión.
- **Marca**: marco o círculo sobre un elemento (por número de UI Automation o por
  coordenadas de la imagen), con etiqueta y número de paso opcional. Dura 20 s
  salvo que se indique otra cosa.
- **Flecha** con etiqueta apuntando a un punto.
- **Pulso**: círculo que se expande 0,7 s donde el agente está por tocar.
- Colores configurables: fondo, texto y acento (hex `#RRGGBB`); opacidad 0,92.

### 3.4 Prioridad del usuario
- Mientras el agente actúa (modo normal o en vivo), si el usuario mueve el mouse
  o toca una tecla (eventos **no** inyectados), las acciones de mouse/teclado/UI
  pendientes esperan. Siguen cuando pasan **2 s** sin actividad (configurable).
  Si pasan 60 s sin poder actuar, la acción se cancela y se le avisa al modelo.
- **Esc dos veces en menos de 1 s** cancela el pedido en curso (modo normal) o
  termina la sesión en vivo.

### 3.5 Acciones delicadas
Igual que hoy: la categoría SENSITIVE (Enviar, Comprar, Pagar, Publicar, Borrar)
pregunta **siempre**. En vivo: se corta el audio del modelo, se muestra la
pregunta en el indicador y en la pizarra, y se responde con los botones o
diciendo "sí"/"no" (reconocido localmente con Vosk). Mientras tanto el modelo
recibe silencio. Sin respuesta en 20 s = no.

### 3.6 Enseñar
Cuando el usuario pide "enseñame / mostrame cómo / dónde está", el agente **no
hace la acción**: marca el control con `overlay_mark` (con número de paso),
explica en una frase y llama `wait_for_user`, que vuelve cuando el usuario actuó
y se quedó quieto 1,5 s (con lo que cambió en pantalla) o al vencer el tiempo.

### 3.7 Programas desconocidos
Antes de usar un programa por primera vez el agente lee sus notas
(`app_notes_read`); si no hay, explora menús con `screen_read` y, si hace falta,
lee la ayuda oficial con `read_web_page` (o Google Search si el proveedor es
Gemini). Lo que aprende (dónde está una función, un atajo) lo guarda con
`app_notes_save` en `%APPDATA%\ControlXIA\apps\<proceso>.md`. Cuando cambia el
programa activo, las notas se agregan al resultado de la siguiente acción.

## 4. Proveedores en tiempo real

| | Gemini Live (por defecto) | OpenAI Realtime |
|---|---|---|
| Endpoint | `wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent` (header `x-goog-api-key`) | `wss://api.openai.com/v1/realtime?model=<modelo>` (header `Authorization: Bearer`) |
| Modelos | `gemini-3.1-flash-live-preview` | `gpt-realtime-2.1`, `gpt-realtime-2.1-mini` |
| Clave | la misma de Gemini en LLM | la misma de OpenAI en LLM |
| Entrada de audio | PCM16 16 kHz mono (`audio/pcm;rate=16000`) | PCM16 24 kHz (se re-muestrea de 16 kHz) |
| Pantalla | `realtimeInput.video` JPEG, ≤1 por segundo y solo si cambió | `input_image` solo después de una acción y al empezar a hablar, ≥3 s entre imágenes |
| Salida de audio | PCM16 24 kHz | PCM16 24 kHz |
| Extras | VAD automático, `interrupted`, transcripciones, ventana deslizante de contexto, reanudar sesión, `goAway`, Google Search | `semantic_vad`, `speech_started`, transcripciones |

Docs de referencia (la implementación las sigue si algo difiere de este texto):
- https://ai.google.dev/api/live y https://ai.google.dev/gemini-api/docs/live
- https://platform.openai.com/docs/guides/realtime-conversations y https://platform.openai.com/docs/api-reference/realtime

Sin clave del proveedor elegido: el modo en vivo no arranca y dice "Para el modo
en vivo necesito una clave de Gemini (o OpenAI). Cargala en Configuración → En
vivo.". El modo normal sigue igual.

Eco: si el usuario usa parlantes, mientras suena el modelo solo se envía la voz
que supera un umbral (por defecto RMS 1800); el resto va como silencio. Se
recomienda auricular.

## 5. Herramientas nuevas

| Tool | Categoría | Modo | Qué hace |
|---|---|---|---|
| `overlay_card` | INFO | ambos | Tarjeta con título, texto y viñetas |
| `overlay_check` | INFO | ambos | Tilda/destilda la viñeta N (desde 1) |
| `overlay_mark` | INFO | ambos | Marco o círculo sobre un elemento o zona |
| `overlay_point` | INFO | ambos | Flecha con etiqueta |
| `overlay_clear` | INFO | ambos | Borra un ítem o toda la pizarra |
| `do_steps` | SCREEN_CONTROL | ambos | Hasta 12 acciones de UI seguidas; cada una pasa por los permisos |
| `wait_for_user` | INFO | ambos | Espera a que el usuario actúe (enseñar) |
| `app_notes_read` / `app_notes_save` | INFO | ambos | Notas por programa |
| `read_web_page` | WEB | ambos | Texto de una página (máx. 6000 caracteres) |
| `end_live` | INFO | en vivo | Termina la sesión |

En vivo no se ofrece `look_at_screen` (ya hay video).

## 6. Configuración (sección "En vivo")

| Campo | Defecto |
|---|---|
| Proveedor | Gemini Live |
| Modelo | el primero sugerido del proveedor |
| Voz | Gemini `Kore` · OpenAI `marin` |
| Atajo | `Ctrl+Alt+Space` |
| Enviar la pantalla | sí |
| Velocidad del mouse | Rápido (120 ms); también Instantáneo (0) y Natural (350 ms) |
| Esperar después de que uso la PC | 2000 ms |
| Límite diario | 60 min (0 = sin límite) |
| Umbral para interrumpir con parlantes | 1800 |
| Colores de la pizarra | fondo `#1E1E2E`, texto `#FFFFFF`, acento `#7C5CFF` |
| Instrucciones personalizadas | vacío (se usan también en el modo normal) |
| Botón "Borrar lo aprendido de los programas" | — |

## 7. Privacidad y seguridad
- Pantalla y audio nunca se escriben a disco; solo viajan al proveedor durante
  la sesión. El indicador muestra cuándo se comparte la pantalla.
- El historial guarda solo las transcripciones finales (si el historial está
  activado).
- Las claves quedan en el Administrador de credenciales; nunca en URLs ni logs.
- Los hooks de teclado/mouse solo están activos mientras el agente trabaja o
  hay sesión en vivo, y solo miran "hubo actividad" y la tecla Esc.
- `read_web_page` solo http/https y rechaza direcciones locales/privadas.
- El teléfono no puede iniciar el modo en vivo.

## 8. Fases (cada una se entrega sola)
- **A. Pizarra y control rápido** (sirve con el asistente actual): ToolGate,
  pizarra, `do_steps`, mouse animado, prioridad del usuario + Esc Esc.
- **B. Sesión en vivo**: proveedores, pantalla, audio, confirmaciones,
  controlador, atajo, indicador y configuración.
- **C. Enseñar y aprender**: `wait_for_user`, prompt de enseñar, notas por
  programa y `read_web_page`.
