# Agentes de computadora open source: qué aprender para ControlXIA

Investigación del 20/12/2026. Fuentes: el repositorio y la documentación de Microsoft UFO², la comparativa de
Simular (Agent S) del 22/10/2026 y la de OpenAdapt del 08/12/2026. Las cifras son las que publica cada proyecto
y solo se pueden comparar dentro del mismo benchmark (OSWorld, OSWorld 2.0, WindowsAgentArena).

## Los proyectos más conocidos

| Proyecto | Qué es | Por qué nos importa |
| --- | --- | --- |
| **Microsoft UFO² / UFO³** (MIT) | Agente para **Windows** que usa UI Automation, Win32 y COM además de capturas | Es el más parecido a ControlXIA: misma plataforma, mismas APIs |
| **Agent S (S3, S4)** de Simular (Apache-2.0) | Framework de agente de computadora; S3 superó el nivel humano en OSWorld (72,6 % con best-of-N) | Memoria de experiencias, reflexión y un modelo aparte para ubicar los clics |
| **UI-TARS Desktop** de ByteDance (Apache-2.0, repo archivado) | App de escritorio con modelo propio de 7B abierto | Mostró que la app de escritorio lista para usar es lo que la gente usa |
| **OpenCUA** (MIT) | Familia de modelos abiertos (7B–72B) con datos y herramientas | Modelos locales para el futuro |
| **OmniParser V2** de Microsoft | Detecta botones y campos en una captura (para apps sin accesibilidad) | Complementa UI Automation donde no llega |
| **OpenAdapt** (MIT) | Convierte una demostración o una corrida exitosa en un programa que se repite **sin llamar al modelo** y que frena si algo no coincide | Las tareas que se repiten salen gratis y rápidas |
| **Cua** (MIT/FSL) | Máquinas virtuales y sandboxes para agentes | Probar el agente sin tocar la PC real |
| **Browser Use**, **Skyvern** | Agentes solo de navegador | Fuera de alcance: ControlXIA maneja todo el escritorio |
| **Self-Operating Computer** (MIT) | El primero y más simple | Referencia histórica |
| **freefall** (walidboulanouar/freefall) | «La alternativa open source a Skydive»: agente de voz y pantalla para Mac, con Windows y Linux en preview. Cualquier modelo, modo en vivo con Gemini Live u OpenAI Realtime | Es el más parecido a lo que el usuario pidió: mismo producto, otras plataformas |

## Lo que ControlXIA ya hace igual que ellos

- **Control híbrido** como UFO²: UI Automation (`screen_tap`, números) + capturas con marcas (`computer`) + MCP para APIs de programas.
- **Varias acciones por llamada** como la «ejecución especulativa» de UFO² (`do_steps`, hasta 12 pasos).
- **Conocimiento de ayudas y de la web** como el «knowledge substrate» de UFO² (`read_web_page`, notas por programa).
- **Prioridad del usuario**: UFO² resuelve el «el agente te saca el mouse» con un escritorio aparte (Picture-in-Picture); nosotros esperamos a que el usuario suelte el mouse y Esc Esc corta todo.

## Lo que nos falta (y se suma en la Fase E)

1. **Validar antes de cada paso de una tanda** (UFO²: «lightweight control-state checks ensure predicted actions remain
   valid before execution»). Hoy `do_steps` sigue aunque haya aparecido otra ventana, y los números de elementos de
   la ventana anterior ya no valen. → **E1**.
2. **Memoria de experiencias** (UFO²: «Execution History — past successful/failed action sequences»; Agent S: memoria
   de lo que funcionó). Hoy cada tarea empieza de cero. → **E2**.
3. **Repetir sin modelo lo que ya salió bien** (OpenAdapt: «compiles a run into a program that makes no model calls,
   checks each save and stops on a mismatch»). → **E3: rutinas** («guardá eso como rutina X», «hacé la rutina X»).
4. **Verificar antes de decir «listo»** (la reflexión de Agent S). Hoy el agente puede dar por terminada una tarea sin
   mirar cómo quedó la pantalla. → **E4**.

## Lo que tomamos de freefall

freefall (Python para el cerebro, Swift para la app de Mac) llegó a casi lo mismo que ControlXIA por otro camino:
Esc dos veces corta todo, mouse o teclado del usuario pausan al agente, comandos al instante sin modelo, puerta de
seguridad común, modo en vivo con herramientas. Tomamos las **ideas** (no código: otro lenguaje y no revisamos su
licencia) que todavía no teníamos:

- **«Otra vez» / «un poco más»** repiten el último comando directo sin llamar al modelo.
- **Cerrar pregunta**: cerrar una ventana, una pestaña o un programa (también con Alt+F4 o Ctrl+W) pide confirmación.
- **Modo guía**: señala y explica, no toca nada. **Modo prueba**: muestra dónde actuaría y no hace clic.
- **En vivo, clics por coordenadas solo cerca de algo conocido**: si hay botones y campos en la ventana y la
  coordenada no cae cerca de ninguno, no se hace el clic (una coordenada mal leída del video no toca cualquier cosa).

Lo que freefall tiene y dejamos para más adelante: modelo de decisión aparte («¿esto es para mí?, ¿terminó?, ¿es
riesgoso?»), mandar solo los cuadros que cambiaron, acciones que corren mientras el modelo todavía escribe el plan,
modo «en segundo plano» que no mueve el puntero, y servidor MCP para que otros agentes usen ControlXIA.

## Lo que queda para después (no entra en la Fase E)

- **Detección visual de controles con OmniParser** para apps sin accesibilidad (juegos, apps con Canvas): necesita un
  modelo de visión local de varios GB.
- **Escritorio aparte (Picture-in-Picture)** como UFO²: usa el escritorio remoto de Windows en loopback; es un
  proyecto en sí mismo y no se puede probar fuera de Windows.
- **APIs de Office por COM** (Excel, Word, Outlook) como UFO²: hoy se cubre con servidores MCP.
- **Mejorar las propias herramientas** como Agent S4: requiere correr muchas tareas de práctica.
