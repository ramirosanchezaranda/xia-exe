package com.controlxia.windows.input

import com.controlxia.windows.config.AppPaths
import com.controlxia.windows.platform.Win32
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinUser
import java.util.concurrent.CountDownLatch

/** Callback del hook de mouse de bajo nivel (JNA no trae la interfaz). */
interface LowLevelMouseProc : WinUser.HOOKPROC {
    fun callback(nCode: Int, wParam: WinDef.WPARAM, info: WinUser.MSLLHOOKSTRUCT): WinDef.LRESULT
}

/**
 * Hooks de bajo nivel de mouse y teclado, en un hilo propio con su bucle de
 * mensajes. Solo informa "el usuario hizo algo" y "apretó Esc": no guarda ni
 * mira qué teclas son. Ignora los eventos inyectados (los del propio agente).
 * Fuera de Windows no hace nada.
 */
class InputHooks(
    private val onUserInput: () -> Unit,
    private val onEsc: () -> Unit,
) {
    private var thread: Thread? = null
    private val escKey = FreshPress()
    @Volatile private var threadId = 0

    /** Los callbacks tienen que seguir referenciados mientras el hook esté activo. */
    @Volatile private var callbacks: List<Any> = emptyList()

    val isRunning: Boolean get() = thread?.isAlive == true

    @Synchronized
    fun start() {
        if (isRunning || !AppPaths.isWindows) return
        val ready = CountDownLatch(1)
        thread = Thread({
            val user32 = User32.INSTANCE
            var mouseHook: WinUser.HHOOK? = null
            var keyboardHook: WinUser.HHOOK? = null
            try {
                threadId = Win32.currentThreadId()
                val mouse = object : LowLevelMouseProc {
                    override fun callback(nCode: Int, wParam: WinDef.WPARAM, info: WinUser.MSLLHOOKSTRUCT): WinDef.LRESULT {
                        if (nCode >= 0 && info.flags and LLMHF_INJECTED == 0) runCatching { onUserInput() }
                        return user32.CallNextHookEx(mouseHook, nCode, wParam, WinDef.LPARAM(Pointer.nativeValue(info.pointer)))
                    }
                }
                val keyboard = object : WinUser.LowLevelKeyboardProc {
                    override fun callback(nCode: Int, wParam: WinDef.WPARAM, info: WinUser.KBDLLHOOKSTRUCT): WinDef.LRESULT {
                        if (nCode >= 0 && info.flags and LLKHF_INJECTED == 0) {
                            runCatching {
                                onUserInput()
                                val down = wParam.toInt() == WM_KEYDOWN || wParam.toInt() == WM_SYSKEYDOWN
                                if (info.vkCode == VK_ESCAPE) {
                                    if (!down) escKey.up() else if (escKey.down()) onEsc()
                                }
                            }
                        }
                        return user32.CallNextHookEx(keyboardHook, nCode, wParam, WinDef.LPARAM(Pointer.nativeValue(info.pointer)))
                    }
                }
                callbacks = listOf(mouse, keyboard)
                val module = Kernel32.INSTANCE.GetModuleHandle(null)
                mouseHook = user32.SetWindowsHookEx(WinUser.WH_MOUSE_LL, mouse, module, 0)
                keyboardHook = user32.SetWindowsHookEx(WinUser.WH_KEYBOARD_LL, keyboard, module, 0)
            } catch (e: Throwable) {
                // Sin hooks el agente sigue andando, solo que no detecta al usuario.
            } finally {
                ready.countDown()
            }
            if (mouseHook == null && keyboardHook == null) return@Thread
            val msg = WinUser.MSG()
            while (user32.GetMessage(msg, null, 0, 0) > 0) {
                user32.TranslateMessage(msg)
                user32.DispatchMessage(msg)
            }
            mouseHook?.let { user32.UnhookWindowsHookEx(it) }
            keyboardHook?.let { user32.UnhookWindowsHookEx(it) }
            callbacks = emptyList()
        }, "controlxia-input-hooks").apply {
            isDaemon = true
            start()
        }
        ready.await()
    }

    @Synchronized
    fun stop() {
        val id = threadId
        if (thread != null && id != 0) {
            User32.INSTANCE.PostThreadMessage(id, WinUser.WM_QUIT, WinDef.WPARAM(0), WinDef.LPARAM(0))
            thread?.join(1000)
        }
        thread = null
        threadId = 0
    }

    private companion object {
        const val LLMHF_INJECTED = 0x01
        const val LLKHF_INJECTED = 0x10
        const val WM_KEYDOWN = 0x0100
        const val WM_SYSKEYDOWN = 0x0104
        const val VK_ESCAPE = 0x1B
    }
}
