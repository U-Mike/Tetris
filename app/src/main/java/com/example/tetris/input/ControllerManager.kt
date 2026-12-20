package com.example.tetris.input

import android.content.Context
import android.hardware.input.InputManager
import android.os.Handler
import android.os.Looper
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.abs

/** Rohes Tastenereignis eines Controllers (vom UI-Thread an den Spiel-Thread übergeben). */
class RawInput(
    val deviceId: Int,
    val descriptor: String,
    val keyCode: Int,
    val down: Boolean,
    /** true = TV-Fernbedienung: nur Menünavigation, niemals Spieleingabe. */
    val remote: Boolean = false,
    /** Zeitstempel des Original-Events (SystemClock.uptimeMillis) für die Entprellung. */
    val time: Long = 0L,
)

data class ControllerInfo(val id: Int, val descriptor: String, val name: String)

/**
 * Verwaltet Bluetooth-Gamepads:
 *  - erkennt Verbinden/Trennen (InputDeviceListener)
 *  - wandelt KeyEvents und MotionEvents (D-Pad-Hat, linker Stick, Trigger) in [RawInput] um
 *  - ordnet Controller den Spielerplätzen 1/2 zu (über den stabilen InputDevice-Deskriptor)
 *
 * Tastatur- und Touch-Eingaben werden bewusst ignoriert.
 */
class ControllerManager(context: Context) : InputManager.InputDeviceListener {

    companion object {
        /** Nur zum Testen im Emulator: erlaubt auch Tastatur-Events. Für Release immer false. */
        const val ALLOW_NON_GAMEPAD_INPUT_FOR_DEBUG = false

        /** Pseudo-Spielerplatz für Menüeingaben der TV-Fernbedienung. */
        const val SLOT_REMOTE = -2

        // Analogstick: erst bei deutlichem Ausschlag auslösen, erst nahe der Mitte wieder lösen
        private const val STICK_PRESS = 0.65f
        private const val STICK_RELEASE = 0.30f
        private const val TRIGGER_PRESS = 0.6f
        private const val TRIGGER_RELEASE = 0.4f

        fun isGameController(device: InputDevice?): Boolean {
            if (device == null || device.isVirtual) return false
            val s = device.sources
            return (s and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
                (s and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
        }

        /** TV-Fernbedienung (z. B. Fire-TV-Remote): D-Pad-Quelle, aber kein Gamepad und keine Volltastatur. */
        fun isTvRemote(device: InputDevice?): Boolean {
            if (device == null || device.isVirtual || isGameController(device)) return false
            return (device.sources and InputDevice.SOURCE_DPAD) == InputDevice.SOURCE_DPAD &&
                device.keyboardType != InputDevice.KEYBOARD_TYPE_ALPHABETIC
        }
    }

    private val inputManager = context.getSystemService(Context.INPUT_SERVICE) as InputManager

    /** Aktuell verbundene Controller (vom UI-Thread geschrieben, vom Spiel-Thread gelesen). */
    @Volatile var connected: List<ControllerInfo> = emptyList()
        private set

    /** Zähler, der sich bei jeder Geräteänderung erhöht. */
    @Volatile var deviceGeneration = 0
        private set

    /** Spielerplatz → Geräte-Deskriptor. Nur vom Spiel-Thread verwendet. */
    val slots = arrayOfNulls<String>(2)

    val queue = ConcurrentLinkedQueue<RawInput>()

    /** Fernbedienung für Menüs zulassen (Einstellung, vom Spiel-Thread gesetzt). */
    @Volatile var allowRemoteMenu = true

    /** Linker Analogstick als Steuerkreuz (Einstellung). */
    @Volatile var stickEnabled = true

    /**
     * Geräte, die das Steuerkreuz als echte DPAD-Tasten melden. Für diese wird die
     * zusätzliche Hat-Achse ignoriert – sonst kann ein Druck doppelt ankommen (UI-Thread).
     */
    private val dpadKeyDevices = HashSet<Int>()

    private class AxisState {
        var hatL = false; var hatR = false; var hatU = false; var hatD = false
        var stL = false; var stR = false; var stU = false; var stD = false
        var keyL = false; var keyR = false; var keyU = false; var keyD = false
        var left = false; var right = false; var up = false; var down = false
        var l2 = false; var r2 = false
    }

    private val axisStates = HashMap<Int, AxisState>() // nur UI-Thread

    /** Letzte Rohwerte der Achsen je Controller (für den Controller-Test). */
    class LiveAxes {
        @Volatile var x = 0f; @Volatile var y = 0f
        @Volatile var rx = 0f; @Volatile var ry = 0f
        @Volatile var hatX = 0f; @Volatile var hatY = 0f
        @Volatile var lt = 0f; @Volatile var rt = 0f
    }

    val liveAxes = ConcurrentHashMap<String, LiveAxes>()

    /** Versehentliche Diagonalen am Steuerkreuz/Stick ignorieren (Einstellung). */
    @Volatile var diagonalFilter = true

    init {
        inputManager.registerInputDeviceListener(this, Handler(Looper.getMainLooper()))
        refreshDevices()
    }

    fun release() = inputManager.unregisterInputDeviceListener(this)

    /**
     * Fenster hat den Fokus verloren (Overlay, Home …): Loslassen-Ereignisse kommen dann
     * nicht mehr bei uns an. Alle Richtungszustände vergessen, damit nichts "hängen" bleibt.
     */
    fun resetStates() {
        axisStates.clear()
    }

    // ------------------------------------------------------------------ Geräte

    private fun refreshDevices() {
        val list = ArrayList<ControllerInfo>()
        val seen = HashSet<String>()
        for (id in InputDevice.getDeviceIds()) {
            val d = InputDevice.getDevice(id) ?: continue
            if (!isGameController(d)) continue
            // Ein physischer Controller kann mehrere InputDevices mit gleichem Deskriptor haben
            if (seen.add(d.descriptor)) list.add(ControllerInfo(id, d.descriptor, d.name ?: "Controller"))
        }
        connected = list
        deviceGeneration++
    }

    override fun onInputDeviceAdded(deviceId: Int) = refreshDevices()
    override fun onInputDeviceRemoved(deviceId: Int) {
        axisStates.remove(deviceId)
        dpadKeyDevices.remove(deviceId)
        refreshDevices()
    }
    override fun onInputDeviceChanged(deviceId: Int) = refreshDevices()

    fun isConnected(descriptor: String?): Boolean =
        descriptor != null && connected.any { it.descriptor == descriptor }

    fun isSlotConnected(slot: Int): Boolean = isConnected(slots[slot])

    fun slotOf(descriptor: String): Int = slots.indexOf(descriptor)

    fun nameOf(descriptor: String?): String? = connected.firstOrNull { it.descriptor == descriptor }?.name

    /**
     * Gibt dem Spieler [slot] den Controller [descriptor]. Gehörte der Controller bisher
     * dem anderen Spieler, bekommt dieser im Tausch den bisherigen Controller von [slot].
     */
    fun assign(slot: Int, descriptor: String) {
        val previous = slots[slot]
        val other = slots.indexOf(descriptor)
        slots[slot] = descriptor
        if (other >= 0 && other != slot) slots[other] = previous
    }

    /** Controller zwischen den beiden Spielern tauschen. */
    fun swapControllers() {
        val a = slots[0]; slots[0] = slots[1]; slots[1] = a
    }

    // ------------------------------------------------------------------ Events (UI-Thread)

    private fun accept(device: InputDevice?): Boolean =
        isGameController(device) || (ALLOW_NON_GAMEPAD_INPUT_FOR_DEBUG && device != null)

    /** @return true, wenn das Event verarbeitet (und damit konsumiert) wurde. */
    fun onKeyEvent(event: KeyEvent): Boolean {
        val device = event.device
        if (!accept(device)) {
            // Fernbedienung: nur Menütasten abfangen; Home, Lautstärke usw. bleiben beim System
            if (!allowRemoteMenu || !isTvRemote(device) || KeyNames.menuInputFor(event.keyCode) == null) return false
            when (event.action) {
                KeyEvent.ACTION_DOWN -> if (event.repeatCount == 0) {
                    queue.add(RawInput(event.deviceId, device!!.descriptor, event.keyCode, true, remote = true, time = event.eventTime))
                }
                KeyEvent.ACTION_UP -> queue.add(RawInput(event.deviceId, device!!.descriptor, event.keyCode, false, remote = true, time = event.eventTime))
            }
            return true
        }
        if (isDpadKey(event.keyCode)) {
            // Steuerkreuz-Tasten laufen durch dieselbe Richtungslogik wie Hat-Achse und Stick
            dpadKeyDevices.add(event.deviceId)
            val down = when (event.action) {
                KeyEvent.ACTION_DOWN -> true
                KeyEvent.ACTION_UP -> false
                else -> return true
            }
            if (down && event.repeatCount > 0) return true
            val st = axisStates.getOrPut(event.deviceId) { AxisState() }
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> st.keyL = down
                KeyEvent.KEYCODE_DPAD_RIGHT -> st.keyR = down
                KeyEvent.KEYCODE_DPAD_UP -> st.keyU = down
                else -> st.keyD = down
            }
            updateDirections(st, event.deviceId, device!!.descriptor, event.eventTime)
            return true
        }
        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                // Automatische Wiederholungen des Systems ignorieren (DAS/ARR macht das Spiel selbst)
                if (event.repeatCount == 0) emit(event.deviceId, device!!.descriptor, event.keyCode, true, event.eventTime)
            }
            KeyEvent.ACTION_UP -> emit(event.deviceId, device!!.descriptor, event.keyCode, false, event.eventTime)
        }
        return true
    }

    private fun isDpadKey(k: Int) = k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT ||
        k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN

    fun onMotionEvent(event: MotionEvent): Boolean {
        val device = event.device
        if (!accept(device)) return false
        if ((event.source and InputDevice.SOURCE_JOYSTICK) != InputDevice.SOURCE_JOYSTICK) return false
        if (event.action != MotionEvent.ACTION_MOVE) return true
        val dev = device!!
        val st = axisStates.getOrPut(event.deviceId) { AxisState() }
        val desc = dev.descriptor
        val t = event.eventTime
        val lt = maxOf(event.getAxisValue(MotionEvent.AXIS_LTRIGGER), event.getAxisValue(MotionEvent.AXIS_BRAKE))
        val rt = maxOf(event.getAxisValue(MotionEvent.AXIS_RTRIGGER), event.getAxisValue(MotionEvent.AXIS_GAS))
        liveAxes.getOrPut(desc) { LiveAxes() }.apply {
            x = event.getAxisValue(MotionEvent.AXIS_X); y = event.getAxisValue(MotionEvent.AXIS_Y)
            rx = event.getAxisValue(MotionEvent.AXIS_Z); ry = event.getAxisValue(MotionEvent.AXIS_RZ)
            hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X); hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
            this.lt = lt; this.rt = rt
        }

        // D-Pad als Hat-Achse – nur, wenn der Controller das Steuerkreuz NICHT schon als Tasten meldet
        if (event.deviceId in dpadKeyDevices) {
            st.hatL = false; st.hatR = false; st.hatU = false; st.hatD = false
        } else {
            val hx = event.getAxisValue(MotionEvent.AXIS_HAT_X)
            val hy = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
            st.hatL = hx < -0.5f; st.hatR = hx > 0.5f; st.hatU = hy < -0.5f; st.hatD = hy > 0.5f
        }

        // Linker Analogstick mit Hysterese (verhindert Flattern um die Schwelle)
        val stick = stickEnabled
        val sx = if (stick) centered(event, dev, MotionEvent.AXIS_X) else 0f
        val sy = if (stick) centered(event, dev, MotionEvent.AXIS_Y) else 0f
        st.stL = hyst(st.stL, -sx, STICK_PRESS, STICK_RELEASE)
        st.stR = hyst(st.stR, sx, STICK_PRESS, STICK_RELEASE)
        st.stU = hyst(st.stU, -sy, STICK_PRESS, STICK_RELEASE)
        st.stD = hyst(st.stD, sy, STICK_PRESS, STICK_RELEASE)

        updateDirections(st, event.deviceId, desc, t)

        // Analoge Trigger als digitale L2/R2-Tasten
        st.l2 = update(st.l2, hyst(st.l2, lt, TRIGGER_PRESS, TRIGGER_RELEASE), event.deviceId, desc, KeyEvent.KEYCODE_BUTTON_L2, t)
        st.r2 = update(st.r2, hyst(st.r2, rt, TRIGGER_PRESS, TRIGGER_RELEASE), event.deviceId, desc, KeyEvent.KEYCODE_BUTTON_R2, t)
        return true
    }

    /**
     * Fasst Steuerkreuz-Tasten, Hat-Achse und Stick zu vier Richtungen zusammen.
     * Diagonalfilter: Das Xbox-Steuerkreuz meldet beim Drücken von ▼ oft zusätzlich ◀ oder ▶ –
     * dann würde der Stein "von selbst" seitlich wandern. Bei einer Diagonale gilt deshalb nur
     * die Achse, die schon vorher gedrückt war (aus der Ruhe heraus: die senkrechte).
     */
    private fun updateDirections(st: AxisState, id: Int, desc: String, t: Long) {
        var l = st.keyL || st.hatL || st.stL
        var r = st.keyR || st.hatR || st.stR
        var u = st.keyU || st.hatU || st.stU
        var d = st.keyD || st.hatD || st.stD
        if (l && r) { l = false; r = false }
        if (u && d) { u = false; d = false }
        if (diagonalFilter && (l || r) && (u || d)) {
            val hadH = st.left || st.right
            val hadV = st.up || st.down
            if (hadH && !hadV) { u = false; d = false } else { l = false; r = false }
        }
        // Erst loslassen, dann drücken – so sieht das Spiel einen sauberen Richtungswechsel
        if (!l && st.left) { st.left = false; emit(id, desc, KeyEvent.KEYCODE_DPAD_LEFT, false, t) }
        if (!r && st.right) { st.right = false; emit(id, desc, KeyEvent.KEYCODE_DPAD_RIGHT, false, t) }
        if (!u && st.up) { st.up = false; emit(id, desc, KeyEvent.KEYCODE_DPAD_UP, false, t) }
        if (!d && st.down) { st.down = false; emit(id, desc, KeyEvent.KEYCODE_DPAD_DOWN, false, t) }
        if (l && !st.left) { st.left = true; emit(id, desc, KeyEvent.KEYCODE_DPAD_LEFT, true, t) }
        if (r && !st.right) { st.right = true; emit(id, desc, KeyEvent.KEYCODE_DPAD_RIGHT, true, t) }
        if (u && !st.up) { st.up = true; emit(id, desc, KeyEvent.KEYCODE_DPAD_UP, true, t) }
        if (d && !st.down) { st.down = true; emit(id, desc, KeyEvent.KEYCODE_DPAD_DOWN, true, t) }
    }

    private fun centered(e: MotionEvent, d: InputDevice, axis: Int): Float {
        val range = d.getMotionRange(axis, e.source) ?: return 0f
        val v = e.getAxisValue(axis)
        return if (abs(v) > range.flat) v else 0f
    }

    private fun hyst(state: Boolean, v: Float, press: Float, release: Float): Boolean =
        if (state) v > release else v > press

    private fun update(old: Boolean, new: Boolean, id: Int, desc: String, key: Int, time: Long): Boolean {
        if (old != new) emit(id, desc, key, new, time)
        return new
    }

    private fun emit(id: Int, desc: String, key: Int, down: Boolean, time: Long) {
        queue.add(RawInput(id, desc, key, down, time = time))
    }
}

/** Feste Menü-Navigation (unabhängig von der Spiel-Tastenbelegung). */
enum class MenuInput { UP, DOWN, LEFT, RIGHT, CONFIRM, BACK, START }

object KeyNames {
    fun menuInputFor(keyCode: Int): MenuInput? = when (keyCode) {
        KeyEvent.KEYCODE_DPAD_UP -> MenuInput.UP
        KeyEvent.KEYCODE_DPAD_DOWN -> MenuInput.DOWN
        KeyEvent.KEYCODE_DPAD_LEFT -> MenuInput.LEFT
        KeyEvent.KEYCODE_DPAD_RIGHT -> MenuInput.RIGHT
        KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_BUTTON_1,
        KeyEvent.KEYCODE_ENTER -> MenuInput.CONFIRM
        KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_BUTTON_2,
        KeyEvent.KEYCODE_ESCAPE -> MenuInput.BACK
        KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_MENU,
        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> MenuInput.START
        else -> null
    }

    /** Lesbarer Name einer Controller-Taste. */
    fun name(keyCode: Int): String = when (keyCode) {
        KeyEvent.KEYCODE_DPAD_LEFT -> "D-Pad ◀"
        KeyEvent.KEYCODE_DPAD_RIGHT -> "D-Pad ▶"
        KeyEvent.KEYCODE_DPAD_UP -> "D-Pad ▲"
        KeyEvent.KEYCODE_DPAD_DOWN -> "D-Pad ▼"
        KeyEvent.KEYCODE_DPAD_CENTER -> "D-Pad Mitte"
        KeyEvent.KEYCODE_BUTTON_A -> "A"
        KeyEvent.KEYCODE_BUTTON_B -> "B"
        KeyEvent.KEYCODE_BUTTON_X -> "X"
        KeyEvent.KEYCODE_BUTTON_Y -> "Y"
        KeyEvent.KEYCODE_BUTTON_L1 -> "L1"
        KeyEvent.KEYCODE_BUTTON_R1 -> "R1"
        KeyEvent.KEYCODE_BUTTON_L2 -> "L2"
        KeyEvent.KEYCODE_BUTTON_R2 -> "R2"
        KeyEvent.KEYCODE_BUTTON_THUMBL -> "L3"
        KeyEvent.KEYCODE_BUTTON_THUMBR -> "R3"
        KeyEvent.KEYCODE_BUTTON_START -> "Start"
        KeyEvent.KEYCODE_BUTTON_SELECT -> "Select"
        KeyEvent.KEYCODE_BACK -> "Zurück"
        0 -> "—"
        else -> KeyEvent.keyCodeToString(keyCode).removePrefix("KEYCODE_").removePrefix("BUTTON_")
    }
}
