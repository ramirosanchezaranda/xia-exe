package com.controlxia.windows

import com.controlxia.brain.live.LiveCapabilities
import com.controlxia.brain.live.LiveEvent
import com.controlxia.brain.live.LiveProvider
import com.controlxia.brain.live.LiveSetup
import com.controlxia.brain.live.RealtimeSession
import com.controlxia.brain.tools.ActionCategory
import com.controlxia.brain.tools.PermissionPolicy
import com.controlxia.brain.tools.Tool
import com.controlxia.brain.tools.ToolResult
import com.controlxia.brain.tools.tool
import com.controlxia.windows.input.UserActivity
import com.controlxia.windows.live.FrameSource
import com.controlxia.windows.live.LiveAudio
import com.controlxia.windows.live.LiveConfig
import com.controlxia.windows.live.LiveConfirmer
import com.controlxia.windows.live.LiveController
import com.controlxia.windows.live.LiveUsage
import com.controlxia.windows.live.TaskBackend
import com.controlxia.windows.overlay.OverlayBoard
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import java.nio.file.Files
import java.time.LocalDate

/** Un servicio en vivo de mentira: guarda lo que se le manda y deja emitir eventos a mano. */
class FakeSession(continuous: Boolean, private val connectDelayMs: Long = 0) : RealtimeSession {
    override val capabilities = LiveCapabilities(continuous, if (continuous) 1_000 else 3_000, 16_000)
    private val channel = Channel<LiveEvent>(Channel.UNLIMITED)
    override val events: Flow<LiveEvent> = channel.receiveAsFlow()
    var connected = false
    var setup: LiveSetup? = null
    val audioSent = mutableListOf<ShortArray>()
    val results = mutableMapOf<String, ToolResult>()
    val textsSent = mutableListOf<String>()
    var framesSent = 0
    var reconnects = 0
    var closed = false

    fun emit(e: LiveEvent) { channel.trySend(e) }
    override suspend fun connect(setup: LiveSetup) { if (connectDelayMs > 0) kotlinx.coroutines.delay(connectDelayMs); this.setup = setup; connected = true }
    override suspend fun reconnect() { reconnects++ }
    override fun sendAudio(pcm16k: ShortArray) { audioSent += pcm16k }
    override fun sendFrame(jpeg: ByteArray): Boolean { framesSent++; return true }
    override fun sendText(text: String) { textsSent += text }
    override fun sendToolResult(id: String, name: String, result: ToolResult) { results[id] = result }
    override fun close() { closed = true }
}

class FakeAudio : LiveAudio {
    private var capture: ((ShortArray) -> Unit)? = null
    var playing = false
    var cleared = false
    var captureStopped = false
    val played = mutableListOf<ByteArray>()
    var reclaims = 0

    fun emit(frame: ShortArray) { capture?.invoke(frame) }
    override fun startCapture(onFrame: (ShortArray) -> Unit) { capture = onFrame; captureStopped = false }
    override fun stopCapture() { captureStopped = true; capture = null }
    override fun play(pcm: ByteArray) { played += pcm }
    override fun clearPlayback() { cleared = true }
    override val isPlaying: Boolean get() = playing
    override fun reclaim() { reclaims++ }
}

class Harness(val controller: LiveController, val session: FakeSession, val audio: FakeAudio, val confirmer: LiveConfirmer) {
    val exchanges = mutableListOf<Pair<String, String>>()
}

fun TestScope.harness(
    withKey: Boolean = true,
    extraTools: List<Tool> = emptyList(),
    policy: PermissionPolicy = PermissionPolicy.ALLOW,
    continuous: Boolean = true,
    frames: FrameSource? = null,
    remainingSeconds: Long = 3_600,
    tasks: TaskBackend? = null,
    notes: (String) -> String = { "" },
    foreground: () -> String? = { null },
    connectDelayMs: Long = 0,
): Harness {
    val session = FakeSession(continuous, connectDelayMs)
    val audio = FakeAudio()
    val confirmer = LiveConfirmer({ null })
    val usageFile = Files.createTempFile("cxia-live-usage", ".json").toFile().apply { delete() }
    val usage = LiveUsage(usageFile) { LocalDate.of(2026, 12, 15) }.also { it.add(3_600 - remainingSeconds) }
    val fakeTap = tool("fake_tap", "x", ActionCategory.SCREEN_CONTROL) { ToolResult("ok") }
    lateinit var h: Harness
    val controller = LiveController(
        scope = backgroundScope,
        sessionFactory = { session },
        config = { if (withKey) LiveConfig(LiveProvider.GEMINI, "gemini-x", "k", "Kore", "Xia", "") else null },
        tools = { listOf(fakeTap) + extraTools },
        permissions = { policy },
        audio = audio,
        frameSource = { frames },
        activity = UserActivity({ testScheduler.currentTime }),
        confirmer = confirmer,
        usage = usage,
        dailyMinutes = { 60 },
        board = OverlayBoard { testScheduler.currentTime },
        onExchange = { u, m -> h.exchanges += u to m },
        tasks = tasks,
        notes = notes,
        foreground = foreground,
        clock = { testScheduler.currentTime },
    )
    h = Harness(controller, session, audio, confirmer)
    return h
}

/** No usar advanceUntilIdle(): no corre el trabajo lanzado en backgroundScope. */
fun TestScope.settle() {
    advanceTimeBy(1_000)
    runCurrent()
}
