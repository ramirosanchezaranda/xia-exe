# Fase E: lo que aprendimos de los agentes open source — plan

> Para quien implemente: tarea por tarea, con prueba primero. Pasos con `- [ ]`.

**Objetivo:** sumar a ControlXIA ideas probadas en UFO², Agent S, OpenAdapt y freefall: validar las tandas, recordar
experiencias, repetir rutinas sin modelo, verificar antes de decir «listo», y lo de freefall (E5–E8).

**Investigación:** `docs/research/2026-12-20-agentes-open-source.md`.

**Restricciones:** Kotlin 2.1, módulos `:brain` / `:windows` / `:desktop`; todo se guarda solo en la PC
(`AppPaths`), nada de pantalla ni audio a disco; cada acción repetida pasa por la misma `ToolGate` (permisos y
preguntas de lo delicado); textos para el usuario en español rioplatense.

## Foco de revisión

- Una rutina guardada con un botón «Pagar» o «Enviar» **tiene que volver a preguntar** al repetirse.
- Una rutina no guarda capturas, texto de pantallas ni resultados: solo las acciones y sus argumentos.
- Si la ventana cambia en medio de una tanda, los pasos que usan **números** de elementos no se hacen.
- Un nombre de rutina con barras o puntos no puede escribir fuera de su carpeta.
- En modo guía o prueba, mirar la pantalla (screen_read, capturas) y la pizarra siguen andando.
- Un juego o un lienzo sin botones no puede quedar sin clics en vivo por la regla de «cerca de un elemento».

---

### E1: validar cada paso de `do_steps`

**Archivos:** `windows/.../actions/StepsTool.kt`, `windows/.../assistant/AssistantController.kt`, test `StepsTest.kt`.

- [x] Test: con la ventana activa cambiando después del paso 1, un paso 2 `screen_tap` con `number` no corre y el
      error dice «La ventana cambió a «X»» y qué pasos se hicieron; con `label` sí corre (se busca por nombre).
- [x] `StepsTool(..., foreground: suspend () -> String? = { null })`: antes de cada paso que usa `number` o
      `element`, si el primer plano no es el del inicio y el paso anterior no fue de los que cambian de ventana
      (`open_app`, `switch_to_window`, `window_action`), se corta.
- [x] Conectado a `WindowManager.active()` (proceso + título) en los tres `StepsTool`.

### E2: memoria de experiencias

**Archivos:** nuevo `windows/.../learn/Experiences.kt`, `AssistantController.kt`, test `LearnTest.kt`.

- [x] `ExperienceStore(file, max = 200)`: `record(goal, app, steps: List<String>)`, `similar(goal, k = 2)` por
      coincidencia de palabras (sin tildes ni palabras vacías, mínimo 0,34), `clear()`.
- [x] Se anota al terminar bien una tarea (`do_task`) o un pedido normal con 2+ acciones de pantalla sin fallas.
- [x] Al empezar una tarea, si hay experiencias parecidas se le suman al objetivo como «Así lo hiciste antes: …».
- [x] «Olvidar notas aprendidas» en Configuración también borra las experiencias.

### E3: rutinas que se repiten sin modelo (al estilo OpenAdapt)

**Archivos:** nuevo `windows/.../learn/Routines.kt`, `StepsTool.kt` (`runSteps`), `DirectCommands.kt`,
`DirectRunner.kt`, `AssistantController.kt`, test `LearnTest.kt`.

- [x] `Routines.replayable(actions)`: se quedan las acciones hechas (`DONE`) de herramientas repetibles
      (`open_app`, `switch_to_window`, `window_action`, `app_command`, `press_keys`, `type_text`, `screen_tap` y
      `screen_type` **por nombre** (un toque por número se guarda con el nombre que dijo el resultado, «Toqué «Guardar»»), `computer` solo `key`/`type`/`scroll`/`wait`, y `do_steps` si todos sus pasos lo
      son). Las de coordenadas o números se descartan: no sirven en otra ventana.
- [x] `RoutineStore(dir)`: un JSON por rutina con nombre saneado; `save`, `find` (por nombre sin tildes),
      `list`, `delete`.
- [x] Se repite con `StepsTool.runSteps(steps, pauseMs = 400)`: cada paso por la `ToolGate` (lo delicado vuelve a
      preguntar), una pausa entre pasos, la misma validación de ventana y **frena en el primero que falla**.
- [x] Herramientas `save_routine` (guarda lo que se hizo en el pedido anterior), `run_routine`, `list_routines`,
      `delete_routine`.
- [x] Comando directo «hacé la rutina X» / «rutina X»: corre sin llamar al modelo.

### E4: verificar antes de decir «listo»

**Archivos:** `AssistantController.kt` (prompt del sistema).

- [x] Regla del prompt: antes de dar por terminada una tarea en pantalla, mirar cómo quedó (captura o lista de
      elementos) y, si no se cumplió, seguir o decir qué faltó.

### E5–E8: lo que tomamos de freefall

**Archivos:** `DirectCommands.kt`, `DirectRunner.kt`, nuevo `assistant/AgentModes.kt`, `AppSettings.kt`
(`AgentMode`, `LivePreferences.strictTargets`), `Tool.kt` (`tool(categoryOf = …)`), `WindowManager.kt`,
`Shortcuts.kt`, `InputTools.kt`, `ComputerTool.kt`, `ScreenShots.kt` (`nearElement`), `LiveController.kt`
(`beforeAction`), `LiveSection.kt`, tests `LearnTest.kt` y `ComputerToolTest.kt`.

- [x] E5: «otra vez», «de nuevo», «un poco más» repiten el último comando directo (`DirectCommands.Again`).
- [x] E6: cerrar pregunta: `window_action close`, `app_command close_tab`, `press_keys`/`computer key` con Alt+F4,
      Ctrl+W, Ctrl+F4, Ctrl+Shift+W o Ctrl+Q pasan a `CLOSE_APPS` (pregunta por defecto); «cerrá la pestaña» directo también.
- [x] E7: `AgentMode` ACT / GUIDE / DRY_RUN en Configuración y por voz («modo guía», «modo prueba», «modo normal»).
      Guía y prueba no hacen lo que cambia algo en la PC; prueba marca en pantalla dónde habría tocado. Se aplica en
      el modo normal, en las tareas del modo en vivo, en el modo en vivo y en las rutinas.
- [x] E8: en vivo, un clic por coordenadas a más de 24 px de todo botón, campo o enlace conocido no se hace (si la
      ventana no tiene ninguno, como un juego, sí). Se apaga en Configuración → «Clics solo cerca de botones».
