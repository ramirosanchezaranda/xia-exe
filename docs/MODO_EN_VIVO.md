# Modo en vivo

Hablás de corrido con Xia, sin palabra de activación entre frase y frase, mientras ella
mira tu pantalla y usa el mouse y el teclado por vos. Es lo más parecido a tener a alguien
sentado al lado: le decís «abrí el Excel y sumá esa columna» y lo hace; le decís «pará» y
para; te quedás mirando y te marca con una flecha dónde tenés que tocar.

> **Qué es y qué no es.** El modo en vivo copia la *forma* de trabajar de las herramientas
> tipo «Skydive» de OpenAI (conversación continua + ver la pantalla + manejar la PC), pero
> usa modelos que sí están disponibles por API: **Gemini Live** (por defecto) u **OpenAI
> Realtime**. Los modelos propios de esas herramientas no se pueden usar desde afuera, así
> que la velocidad y la puntería dependen del modelo que elijas y pueden ser menores.

## Cómo se prende

- Atajo: **Ctrl+Alt+Espacio** (se cambia en Configuración → En vivo).
- Por voz, con la palabra de activación: «Xia, modo en vivo» o «tomá el control».
- Desde la bandeja: *Modo en vivo*.

Al prender suena un tono corto y aparece el **indicador** arriba al centro. El teléfono
**no** puede prender el modo en vivo (abre el micrófono de la PC).

## Cómo se para

- El mismo atajo, o el botón **■** del indicador.
- **Esc dos veces seguidas** (en menos de un segundo): corta todo, incluso lo que esté haciendo.
- Decir «terminamos» o «ya está»: el modelo cierra la sesión.

## El indicador

| Color | Qué pasa |
|---|---|
| Verde | Te está escuchando |
| Violeta | Pensando |
| Azul | Hablando |
| Naranja | Actuando (te dice qué: «Tocando «Guardar»…») |
| Gris | **Tu turno:** estás usando la PC y ella espera |
| Amarillo | Te hizo una pregunta: respondé **Sí** o **No** (o decilo) |
| Rojo | Error (se limpia solo a los pocos segundos) |

Muestra también un punto rojo **Pantalla** mientras se envía lo que ves, el tiempo de la
sesión, cuántos minutos te quedan hoy y el volumen del micrófono. Los botones: **✎** para
escribirle en vez de hablarle, **Mic/Mudo** para silenciar el micrófono, **■** para terminar.

## Qué puede hacer

Todo lo que hace el asistente normal (abrir programas, volumen, ventanas, temporizadores,
programas conectados por MCP…) más:

- **Mouse y teclado como una persona:** clic, doble clic, arrastrar, scroll, atajos, escribir.
  Cada movimiento se ve, con un «pulso» donde va a tocar.
- **Pizarra:** tarjetas con listas que se van tildando, marcas y flechas sobre la pantalla
  («marcame dónde está Guardar»).
- **Tareas largas:** las delega a un agente que trabaja paso a paso mientras seguís charlando;
  podés corregirlo («no, en la otra carpeta») o pararlo («pará»).

## Prioridad tuya

Si movés el mouse o tocás una tecla mientras ella actúa, **espera**. Sigue cuando pasan
2 segundos sin que toques nada (configurable). Si no la dejás actuar por más de un minuto, se
rinde y le avisa al modelo.

## Lo delicado siempre pregunta

Enviar, comprar, pagar, publicar, borrar: **siempre** pregunta, también si el botón que va a
tocar se llama así. En vivo, cuando pregunta se corta el audio del modelo, aparece la pregunta
en el indicador y respondés con los botones o diciendo «sí» / «no» (lo entiende la app en tu
PC, sin mandarlo al servicio). Sin respuesta en 20 segundos cuenta como «no».

Por defecto, **ver la pantalla** y **usar mouse y teclado** están en *Permitir*; podés volver
a *Preguntar* en Configuración → Permisos. La primera vez que actúa te avisa.

## Enseñar

Si le pedís «enseñame» / «mostrame cómo» / «dónde está…», **no lo hace por vos**: te marca el
control, te lo explica en una frase y espera a que lo hagas. Sigue cuando actuaste y te quedaste
quieto un momento, o cuando pasa el tiempo.

## Privacidad

- La pantalla y el audio **no se guardan** en el disco; solo viajan al servicio que elegiste
  mientras dura la sesión. El indicador avisa cuándo se comparte la pantalla (podés apagarlo
  en Configuración → En vivo → *Mandar la pantalla*).
- Las claves quedan en el Administrador de credenciales de Windows.
- El historial guarda solo las transcripciones finales (si lo tenés activado).
- Los hooks de teclado y mouse solo están activos mientras hay sesión o tarea, y solo miran
  «hubo actividad» y la tecla Esc: no guardan qué escribís.

## Costos y límite diario

El audio en vivo se cobra **por uso** en el servicio que elijas (mirá la tarifa vigente de
Google u OpenAI). Para que no se te escape, hay un **límite diario** (60 minutos por defecto,
0 = sin límite) y la configuración muestra cuántos usaste hoy. Al llegar al límite, la sesión
se cierra con un aviso.

## Auriculares

Con **auriculares** funciona mejor: el micrófono no escucha la voz de Xia y podés interrumpirla
hablando encima. Con parlantes, la app filtra el eco y solo la corta si hablás más fuerte que
el **umbral** (Configuración → En vivo → *Umbral para interrumpir con parlantes*).

## Proveedores y claves

| | Gemini Live (por defecto) | OpenAI Realtime |
|---|---|---|
| Modelos | `gemini-3.1-flash-live-preview` | `gpt-realtime-2.1`, `gpt-realtime-2.1-mini` |
| Voces | Kore, Puck, Aoede, Charon | marin, cedar |
| Pantalla | Video continuo (un cuadro por segundo, solo si cambia) | Una imagen después de cada acción |
| Clave | La misma de Cerebro (LLM) → Gemini | La misma de Cerebro (LLM) → OpenAI |

Si falta la clave, Configuración → En vivo te deja cargarla ahí mismo.

## Configuración

Todo está en Configuración → **En vivo**: proveedor, modelo, voz, atajo, enviar pantalla,
velocidad del mouse, espera tras usar la PC, límite diario, umbral de parlantes, colores de la
pizarra e **instrucciones personalizadas** (se suman también al modo normal).
