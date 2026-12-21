package com.controlxia.windows

import com.controlxia.brain.agent.ActionStatus
import com.controlxia.brain.agent.ExecutedAction
import com.controlxia.brain.agent.ToolGate
import com.controlxia.brain.tools.ActionCategory
import com.controlxia.brain.tools.PermissionPolicy
import com.controlxia.brain.tools.ToolResult
import com.controlxia.brain.tools.str
import com.controlxia.brain.tools.tool
import com.controlxia.windows.actions.Shortcuts
import com.controlxia.windows.actions.StepsTool
import com.controlxia.windows.actions.WindowManager
import com.controlxia.windows.assistant.DirectCommands
import com.controlxia.windows.assistant.modeRefusal
import com.controlxia.windows.config.AgentMode
import com.controlxia.windows.learn.ExperienceStore
import com.controlxia.windows.learn.RoutineStore
import com.controlxia.windows.learn.Routines
import com.controlxia.windows.learn.routineTools
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LearnTest {
    private fun obj(json: String) = Json.parseToJsonElement(json).jsonObject
    private fun done(tool: String, args: String, result: String = "ok", status: ActionStatus = ActionStatus.DONE) =
        ExecutedAction(tool, obj(args), result, status)
    private fun tmp() = Files.createTempDirectory("xia-learn").toFile()

    // ---------------------------------------------------------------- Rutinas

    @Test fun `replayable keeps repeatable actions and turns numbers into labels`() {
        val r = Routines.replayable(listOf(
            done("open_app", """{"app_name":"Word"}"""),
            done("screen_read", "{}"),
            done("screen_tap", """{"number":5}""", "Toqué «Guardar»\n1 botón «Guardar»"),
            done("screen_tap", """{"number":7}""", "Toqué el 7"),
            done("computer", """{"action":"click","x":10,"y":20}"""),
            done("computer", """{"action":"key","keys":"ctrl+s"}"""),
            done("press_keys", """{"keys":"enter"}""", status = ActionStatus.FAILED),
        ))
        assertEquals(
            listOf(
                obj("""{"tool":"open_app","app_name":"Word"}"""),
                obj("""{"tool":"screen_tap","label":"Guardar"}"""),
                obj("""{"tool":"computer","action":"key","keys":"ctrl+s"}"""),
            ),
            r.steps,
        )
        // El toque sin nombre y el clic por coordenadas no se pueden repetir; screen_read no cuenta (solo mira).
        assertEquals(2, r.skipped)
    }

    @Test fun `replayable flattens do_steps`() {
        val r = Routines.replayable(listOf(done("do_steps", """{"steps":[{"tool":"press_keys","keys":"ctrl+n"},{"tool":"screen_tap","number":2},{"tool":"wait","ms":300}]}""")))
        assertEquals(listOf("press_keys", "wait"), r.steps.map { it.str("tool") })
        assertEquals(1, r.skipped)
    }

    @Test fun `store sanitizes names and finds them without accents`() {
        val dir = tmp()
        val store = RoutineStore(dir) { 1L }
        store.save("../../Informe Semanal", listOf(obj("""{"tool":"press_keys","keys":"ctrl+s"}""")))
        assertEquals(listOf("informe-semanal.json"), dir.list()!!.toList())
        assertNotNull(store.find("informe semanal"))
        assertNotNull(store.find("el informe"), "busca por parte del nombre")
        assertNull(store.find("otra cosa"))
        assertTrue(store.delete("INFORME SEMANAL"))
        assertTrue(store.list().isEmpty())
    }

    @Test fun `running a routine goes through the gate and asks again for sensitive buttons`() = runTest {
        val log = mutableListOf<String>()
        val tap = object : com.controlxia.brain.tools.Tool {
            override val spec = com.controlxia.brain.llm.ToolSpec("screen_tap", "x", obj("{}"))
            override val category = ActionCategory.SCREEN_CONTROL
            override fun categoryFor(args: JsonObject) = if (args.str("label") == "Enviar") ActionCategory.SENSITIVE else category
            override suspend fun run(args: JsonObject): ToolResult { log += args.str("label"); return ToolResult("ok") }
        }
        val questions = mutableListOf<String>()
        val gate = ToolGate({ if (it == ActionCategory.SENSITIVE) PermissionPolicy.ASK else PermissionPolicy.ALLOW }, { q -> questions += q; false })
        val steps = StepsTool({ if (it == "screen_tap") tap else null }, { gate }, { null })
        val store = RoutineStore(tmp())
        val previous = listOf(
            done("screen_tap", """{"label":"Nuevo"}"""),
            done("screen_tap", """{"label":"Enviar"}"""),
            done("screen_tap", """{"label":"Cerrar"}"""),
        )
        val tools = routineTools(store, { previous }) { r -> steps.runSteps(r.steps) }.associateBy { it.spec.name }
        assertFalse(tools.getValue("save_routine").run(buildJsonObject { put("name", "mail") }).isError)
        val result = tools.getValue("run_routine").run(buildJsonObject { put("name", "mail") })
        assertTrue(result.isError, "el usuario dijo que no a «Enviar»: la rutina se corta")
        assertEquals(1, questions.size)
        assertEquals(listOf("Nuevo"), log, "no tocó Enviar ni siguió con Cerrar")
    }

    @Test fun `saving with nothing repeatable says so`() = runTest {
        val tools = routineTools(RoutineStore(tmp()), { listOf(done("get_time", "{}")) }) { ToolResult("x") }.associateBy { it.spec.name }
        assertTrue(tools.getValue("save_routine").run(buildJsonObject { put("name", "x") }).isError)
    }

    @Test fun `routine files only hold steps, not results`() = runTest {
        val dir = tmp()
        val tools = routineTools(RoutineStore(dir), { listOf(done("screen_tap", """{"number":1}""", "Toqué «Buscar»\nsecreto 1234"), done("press_keys", """{"keys":"enter"}""")) }) { ToolResult("x") }
            .associateBy { it.spec.name }
        tools.getValue("save_routine").run(buildJsonObject { put("name", "buscar") })
        val text = dir.listFiles()!!.single().readText()
        assertFalse(text.contains("secreto"))
        assertTrue(text.contains("Buscar"))
    }

    // ---------------------------------------------------------------- Experiencias

    @Test fun `experiences are found by similar words and cleared`() {
        val file = java.io.File(tmp(), "exp.json")
        var now = 0L
        val store = ExperienceStore(file, max = 3) { now++ }
        store.record("Abrí Excel y armá una planilla de gastos", listOf("open_app Excel", "screen_tap Nuevo"))
        store.record("Mandá un mail a Juan", listOf("open_app Outlook", "screen_tap Nuevo"))
        val found = store.similar("armá una planilla de gastos en Excel")
        assertEquals(1, found.size)
        assertEquals("Abrí Excel y armá una planilla de gastos", found[0].goal)
        assertTrue(store.similar("qué hora es").isEmpty())
        assertTrue(ExperienceStore.hint(found).contains("open_app Excel → screen_tap Nuevo"))
        repeat(5) { store.record("tarea $it distinta", listOf("x")) }
        assertEquals(3, store.all().size, "se queda con las últimas")
        store.clear()
        assertTrue(store.all().isEmpty())
    }

    @Test fun `only successful requests with screen work are worth keeping, without typed text`() {
        val ok = listOf(
            done("load_tools", """{"group":"programa"}"""),
            done("open_app", """{"app_name":"Word"}"""),
            done("screen_type", """{"label":"Asunto","text":"mi clave 1234"}"""),
        )
        val steps = ExperienceStore.stepsWorthKeeping(ok)
        assertEquals(listOf("open_app Word", "screen_type Asunto"), steps)
        assertNull(ExperienceStore.stepsWorthKeeping(ok + done("screen_tap", """{"label":"X"}""", status = ActionStatus.FAILED)))
        assertNull(ExperienceStore.stepsWorthKeeping(listOf(done("get_time", "{}"), done("open_app", """{"app_name":"Word"}"""))))
    }

    // ---------------------------------------------------------------- Ideas de freefall

    @Test fun `direct commands for routines, again and modes`() {
        fun p(t: String) = DirectCommands.parse(t, "Xia")
        assertEquals(DirectCommands.RunRoutine("informe semanal"), p("Xia, hacé la rutina informe semanal"))
        assertEquals(DirectCommands.RunRoutine("informe"), p("ejecutá la rutina del informe"))
        assertEquals(DirectCommands.RunRoutine("mails"), p("rutina mails"))
        assertEquals(DirectCommands.Again, p("otra vez"))
        assertEquals(DirectCommands.Again, p("un poco más"))
        assertEquals(DirectCommands.SetMode(AgentMode.GUIDE), p("modo guía"))
        assertEquals(DirectCommands.SetMode(AgentMode.DRY_RUN), p("activá el modo prueba"))
        assertEquals(DirectCommands.SetMode(AgentMode.ACT), p("salí del modo guía"))
        // Lo que ya existía sigue igual.
        assertEquals(DirectCommands.AppCommand("scroll_down"), p("más abajo"))
    }

    @Test fun `guide and dry run modes refuse actions but allow looking`() {
        assertNull(modeRefusal(AgentMode.ACT, "screen_tap", ActionCategory.SCREEN_CONTROL, "Tocando"))
        assertTrue(modeRefusal(AgentMode.GUIDE, "screen_tap", ActionCategory.SCREEN_CONTROL, "Tocando")!!.contains("overlay_mark"))
        assertNull(modeRefusal(AgentMode.GUIDE, "screen_read", ActionCategory.SCREEN_CONTROL, "Mirando"))
        assertNull(modeRefusal(AgentMode.GUIDE, "computer", ActionCategory.SCREEN_READ, "Mirando"))
        assertNull(modeRefusal(AgentMode.GUIDE, "overlay_mark", ActionCategory.INFO, ""))
        assertTrue(modeRefusal(AgentMode.DRY_RUN, "open_app", ActionCategory.OPEN_APPS, "Abriendo Word")!!.contains("Abriendo Word"))
    }

    @Test fun `closing windows tabs and apps asks first`() {
        assertTrue(Shortcuts.isClosing("alt+f4")); assertTrue(Shortcuts.isClosing("Ctrl + W")); assertFalse(Shortcuts.isClosing("ctrl+s"))
        val window = WindowManager.tools().first { it.spec.name == "window_action" }
        assertEquals(ActionCategory.CLOSE_APPS, window.categoryFor(obj("""{"action":"close"}""")))
        assertEquals(ActionCategory.OPEN_APPS, window.categoryFor(obj("""{"action":"minimize"}""")))
        val command = Shortcuts.tools().first { it.spec.name == "app_command" }
        assertEquals(ActionCategory.CLOSE_APPS, command.categoryFor(obj("""{"action":"close_tab"}""")))
        assertEquals(ActionCategory.SCREEN_CONTROL, command.categoryFor(obj("""{"action":"save"}""")))
    }

    @Test fun `routine steps pause between steps`() = runTest {
        val log = mutableListOf<String>()
        val t = tool("press_keys", "x", ActionCategory.INPUT_CONTROL) { a -> log += a.str("keys"); ToolResult("ok") }
        val steps = StepsTool({ t }, { ToolGate({ PermissionPolicy.ALLOW }, { true }) }, { null })
        val r = steps.runSteps(listOf(obj("""{"tool":"press_keys","keys":"a"}"""), obj("""{"tool":"press_keys","keys":"b"}""")), pauseMs = 100)
        assertFalse(r.isError)
        assertEquals(listOf("a", "b"), log)
    }
}
