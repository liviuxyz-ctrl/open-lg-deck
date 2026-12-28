package dev.openlg.deck.protocol

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * 📡 Snapshot of the Bluetooth HID fallback radio state.
 */
data class HidConnectionState(
    val supported: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P,
    val registered: Boolean = false,
    val connected: Boolean = false,
    val hostName: String = "",
    val hostAddress: String = "",
    val status: String = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        "Bluetooth HID standby (optional Wi-Fi fallback)"
    } else {
        "Requires Android 9+ (API 28) for Bluetooth HID"
    }
)

/**
 * 🔵 Clean-Room Bluetooth HID Remote (Mouse + Keyboard + Media Consumer Control).
 *
 * When Wi-Fi is down or you want to drive *any* TV, PC, Fire Stick, Apple TV, or
 * Steam Deck without a bridge server, Android 9+ (API 28+) lets your phone cosplay
 * as a real hardware Bluetooth keyboard + mouse via [BluetoothHidDevice]! ⌨️🖱️
 *
 * All privileged Bluetooth calls are gated behind:
 * 1. `Build.VERSION.SDK_INT >= Build.VERSION_CODES.P`
 * 2. Runtime `BLUETOOTH_CONNECT` permission check on Android 12+ (API 31+)
 */
class BluetoothHidRemote(private val context: Context) {

    private val appContext: Context = context.applicationContext
    private val _state = MutableStateFlow(HidConnectionState())
    val state: StateFlow<HidConnectionState> = _state.asStateFlow()

    // Stored as BluetoothProfile (API 11+) so API 26–27 devices never fail class verification
    // on the API 28+ BluetoothHidDevice symbol. 🛡️
    private var hidDeviceProxy: BluetoothProfile? = null
    private var connectedHost: BluetoothDevice? = null
    private var serviceListener: BluetoothProfile.ServiceListener? = null

    fun isSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P

    /**
     * Checks whether we hold the minimum permission to talk to Android's Bluetooth stack.
     * - Android 12+ (API 31+): requires runtime `BLUETOOTH_CONNECT`
     * - Android 9–11 (API 28–30): install-time `BLUETOOTH` permission
     */
    fun hasPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.BLUETOOTH
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun bluetoothAdapter(): BluetoothAdapter? {
        val manager = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        return manager?.adapter
    }

    /**
     * 🚀 Registers OpenLG Deck as a Bluetooth HID Combo Keyboard + Mouse device.
     * Returns `true` if profile proxy binding started cleanly.
     */
    fun start(): Boolean {
        if (!isSupported()) {
            _state.update { it.copy(status = "Bluetooth HID requires Android 9+ (API 28)") }
            return false
        }
        if (!hasPermission()) {
            _state.update { it.copy(status = "Grant Bluetooth permission to enable HID fallback") }
            return false
        }
        return startApi28()
    }

    @RequiresApi(Build.VERSION_CODES.P)
    @SuppressLint("MissingPermission")
    private fun startApi28(): Boolean {
        val adapter = bluetoothAdapter()
        if (adapter == null || !adapter.isEnabled) {
            _state.update { it.copy(status = "Turn on Bluetooth first to use HID fallback") }
            return false
        }

        // Already bound? Keep the active session.
        if (hidDeviceProxy != null && _state.value.registered) return true

        val listener = object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                if (profile != BluetoothProfile.HID_DEVICE) return
                val hid = proxy as? BluetoothHidDevice ?: return
                hidDeviceProxy = hid
                registerHidApp(hid)
            }

            override fun onServiceDisconnected(profile: Int) {
                if (profile != BluetoothProfile.HID_DEVICE) return
                hidDeviceProxy = null
                connectedHost = null
                _state.update {
                    it.copy(
                        registered = false,
                        connected = false,
                        hostName = "",
                        hostAddress = "",
                        status = "Bluetooth HID service disconnected"
                    )
                }
            }
        }
        serviceListener = listener
        _state.update { it.copy(status = "Starting Bluetooth HID profile...") }
        return adapter.getProfileProxy(appContext, listener, BluetoothProfile.HID_DEVICE)
    }

    @RequiresApi(Build.VERSION_CODES.P)
    @SuppressLint("MissingPermission")
    private fun registerHidApp(hid: BluetoothHidDevice) {
        if (!hasPermission()) return

        val sdpSettings = BluetoothHidDeviceAppSdpSettings(
            "OpenLG Deck",
            "Tactile Wireless Mouse & Keyboard Remote",
            "OpenLG",
            BluetoothHidDevice.SUBCLASS1_COMBO,
            HID_REPORT_DESCRIPTOR
        )

        val callback = object : BluetoothHidDevice.Callback() {
            override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
                _state.update {
                    it.copy(
                        registered = registered,
                        status = if (registered) {
                            "HID ready — select a paired host"
                        } else {
                            "Bluetooth HID unregistered"
                        }
                    )
                }
            }

            override fun onConnectionStateChanged(device: BluetoothDevice?, state: Int) {
                if (!hasPermission()) return
                when (state) {
                    BluetoothProfile.STATE_CONNECTED -> {
                        connectedHost = device
                        val name = runCatching { device?.name }.getOrNull().orEmpty().ifBlank { "Bluetooth Host" }
                        val addr = device?.address.orEmpty()
                        _state.update {
                            it.copy(
                                connected = true,
                                hostName = name,
                                hostAddress = addr,
                                status = "HID linked to $name"
                            )
                        }
                    }
                    BluetoothProfile.STATE_CONNECTING -> {
                        _state.update { it.copy(status = "Connecting Bluetooth HID host...") }
                    }
                    BluetoothProfile.STATE_DISCONNECTED -> {
                        if (connectedHost?.address == device?.address) {
                            connectedHost = null
                        }
                        _state.update {
                            it.copy(
                                connected = false,
                                hostName = "",
                                hostAddress = "",
                                status = "HID ready (host disconnected)"
                            )
                        }
                    }
                }
            }
        }

        hid.registerApp(
            sdpSettings,
            null,
            null,
            ContextCompat.getMainExecutor(appContext),
            callback
        )
    }

    /**
     * 📋 Lists already-bonded Bluetooth hosts (TVs, PCs, Fire Sticks) you can connect to.
     */
    @SuppressLint("MissingPermission")
    fun bondedDevices(): List<BluetoothDevice> {
        if (!isSupported() || !hasPermission()) return emptyList()
        return bluetoothAdapter()?.bondedDevices?.toList().orEmpty()
    }

    /**
     * 🤝 Actively initiates a Bluetooth HID link to a previously paired TV/PC/Fire Stick.
     */
    fun connectHost(device: BluetoothDevice): Boolean {
        if (!isSupported() || !hasPermission()) return false
        return connectHostApi28(device)
    }

    @RequiresApi(Build.VERSION_CODES.P)
    @SuppressLint("MissingPermission")
    private fun connectHostApi28(device: BluetoothDevice): Boolean {
        val hid = hidDeviceProxy as? BluetoothHidDevice ?: return false
        return hid.connect(device)
    }

    /**
     * 🔌 Drops the active Bluetooth HID host connection while keeping the profile registered.
     */
    fun disconnectHost(): Boolean {
        if (!isSupported() || !hasPermission()) return false
        return disconnectHostApi28()
    }

    @RequiresApi(Build.VERSION_CODES.P)
    @SuppressLint("MissingPermission")
    private fun disconnectHostApi28(): Boolean {
        val hid = hidDeviceProxy as? BluetoothHidDevice ?: return false
        val host = connectedHost ?: return false
        return hid.disconnect(host)
    }

    /**
     * 🛑 Unregisters the HID SDP record and releases the Bluetooth profile proxy cleanly.
     */
    fun stop() {
        if (!isSupported()) return
        stopApi28()
    }

    @RequiresApi(Build.VERSION_CODES.P)
    @SuppressLint("MissingPermission")
    private fun stopApi28() {
        val hid = hidDeviceProxy as? BluetoothHidDevice
        if (hid != null) {
            if (hasPermission()) {
                runCatching { connectedHost?.let { hid.disconnect(it) } }
                runCatching { hid.unregisterApp() }
            }
            bluetoothAdapter()?.closeProfileProxy(BluetoothProfile.HID_DEVICE, hid)
        }
        hidDeviceProxy = null
        connectedHost = null
        serviceListener = null
        _state.update {
            it.copy(
                registered = false,
                connected = false,
                hostName = "",
                hostAddress = "",
                status = "Bluetooth HID standby (optional Wi-Fi fallback)"
            )
        }
    }

    // --- 🖱️ Mouse HID Reports (Report ID 1: [buttons, dx, dy, wheel]) ---

    fun moveMouse(dx: Int, dy: Int, wheel: Int = 0, buttons: Int = 0): Boolean {
        val report = byteArrayOf(
            (buttons and 0x07).toByte(),
            dx.coerceIn(-127, 127).toByte(),
            dy.coerceIn(-127, 127).toByte(),
            wheel.coerceIn(-127, 127).toByte()
        )
        return sendRawReport(REPORT_ID_MOUSE, report)
    }

    fun clickMouse(buttonMask: Int = MOUSE_LEFT): Boolean {
        val pressed = moveMouse(dx = 0, dy = 0, wheel = 0, buttons = buttonMask)
        val released = moveMouse(dx = 0, dy = 0, wheel = 0, buttons = 0)
        return pressed && released
    }

    // --- ⌨️ Keyboard HID Reports (Report ID 2: [modifier, 0x00, k1..k6]) ---

    fun sendKeyTap(hidUsage: Byte, modifier: Byte = 0): Boolean {
        val down = sendRawReport(
            REPORT_ID_KEYBOARD,
            byteArrayOf(modifier, 0x00, hidUsage, 0x00, 0x00, 0x00, 0x00, 0x00)
        )
        val up = sendRawReport(REPORT_ID_KEYBOARD, EMPTY_KEYBOARD_REPORT)
        return down && up
    }

    /**
     * Types printable ASCII text over Bluetooth HID — handy for search bars on Fire Stick / PC!
     */
    fun sendText(text: String) {
        for (ch in text) {
            val mapped = asciiToHid(ch) ?: continue
            sendKeyTap(hidUsage = mapped.first, modifier = mapped.second)
        }
    }

    // --- 🎛️ Consumer Control Media Keys (Report ID 3: [bitmask]) ---

    fun sendConsumerKey(bitMask: Int): Boolean {
        val down = sendRawReport(REPORT_ID_CONSUMER, byteArrayOf((bitMask and 0xFF).toByte()))
        val up = sendRawReport(REPORT_ID_CONSUMER, byteArrayOf(0x00))
        return down && up
    }

    private fun sendRawReport(reportId: Int, data: ByteArray): Boolean {
        if (!isSupported() || !hasPermission()) return false
        return sendRawReportApi28(reportId, data)
    }

    @RequiresApi(Build.VERSION_CODES.P)
    @SuppressLint("MissingPermission")
    private fun sendRawReportApi28(reportId: Int, data: ByteArray): Boolean {
        val hid = hidDeviceProxy as? BluetoothHidDevice ?: return false
        val host = connectedHost ?: return false
        return hid.sendReport(host, reportId, data)
    }

    private fun asciiToHid(ch: Char): Pair<Byte, Byte>? {
        val shift = MOD_LEFT_SHIFT
        return when (ch) {
            in 'a'..'z' -> ((0x04 + (ch - 'a')).toByte()) to 0.toByte()
            in 'A'..'Z' -> ((0x04 + (ch - 'A')).toByte()) to shift
            in '1'..'9' -> ((0x1E + (ch - '1')).toByte()) to 0.toByte()
            '0' -> 0x27.toByte() to 0.toByte()
            ' ' -> HidKeys.SPACE to 0.toByte()
            '\n' -> HidKeys.ENTER to 0.toByte()
            '-' -> 0x2D.toByte() to 0.toByte()
            '_' -> 0x2D.toByte() to shift
            '.' -> 0x37.toByte() to 0.toByte()
            '/' -> 0x38.toByte() to 0.toByte()
            ':' -> 0x33.toByte() to shift
            '@' -> 0x1F.toByte() to shift
            else -> null
        }
    }

    object HidKeys {
        const val ENTER: Byte = 0x28
        const val ESCAPE: Byte = 0x29
        const val BACKSPACE: Byte = 0x2A
        const val TAB: Byte = 0x2B
        const val SPACE: Byte = 0x2C
        const val RIGHT: Byte = 0x4F
        const val LEFT: Byte = 0x50
        const val DOWN: Byte = 0x51
        const val UP: Byte = 0x52
    }

    object ConsumerKeys {
        const val VOLUME_UP: Int = 1 shl 0
        const val VOLUME_DOWN: Int = 1 shl 1
        const val MUTE: Int = 1 shl 2
        const val PLAY_PAUSE: Int = 1 shl 3
        const val HOME: Int = 1 shl 4
        const val BACK: Int = 1 shl 5
        const val NEXT_TRACK: Int = 1 shl 6
        const val PREV_TRACK: Int = 1 shl 7
    }

    companion object {
        const val REPORT_ID_MOUSE = 1
        const val REPORT_ID_KEYBOARD = 2
        const val REPORT_ID_CONSUMER = 3

        const val MOUSE_LEFT = 1 shl 0
        const val MOUSE_RIGHT = 1 shl 1
        const val MOUSE_MIDDLE = 1 shl 2

        const val MOD_LEFT_SHIFT: Byte = 0x02

        private val EMPTY_KEYBOARD_REPORT = ByteArray(8)

        /**
         * 🧬 USB HID 1.11 Combo Report Descriptor:
         * - Report ID 1: 3-button Relative Mouse + Vertical Scroll Wheel (4 bytes)
         * - Report ID 2: Standard 6-Key Rollover Keyboard (8 bytes)
         * - Report ID 3: Consumer Control (Vol+/-, Mute, Play/Pause, Home, Back, Next/Prev) (1 byte)
         */
        val HID_REPORT_DESCRIPTOR: ByteArray = byteArrayOf(
            // === Report ID 1: Mouse + Wheel ===
            0x05, 0x01,             // Usage Page (Generic Desktop)
            0x09, 0x02,             // Usage (Mouse)
            0xA1.toByte(), 0x01,    // Collection (Application)
            0x85.toByte(), 0x01,    //   Report ID (1)
            0x09, 0x01,             //   Usage (Pointer)
            0xA1.toByte(), 0x00,    //   Collection (Physical)
            0x05, 0x09,             //     Usage Page (Buttons)
            0x19, 0x01,             //     Usage Minimum (Button 1)
            0x29, 0x03,             //     Usage Maximum (Button 3)
            0x15, 0x00,             //     Logical Minimum (0)
            0x25, 0x01,             //     Logical Maximum (1)
            0x95.toByte(), 0x03,    //     Report Count (3)
            0x75, 0x01,             //     Report Size (1)
            0x81.toByte(), 0x02,    //     Input (Data, Variable, Absolute)
            0x95.toByte(), 0x01,    //     Report Count (1)
            0x75, 0x05,             //     Report Size (5)
            0x81.toByte(), 0x03,    //     Input (Constant) -> 5-bit pad
            0x05, 0x01,             //     Usage Page (Generic Desktop)
            0x09, 0x30,             //     Usage (X)
            0x09, 0x31,             //     Usage (Y)
            0x09, 0x38,             //     Usage (Wheel)
            0x15, 0x81.toByte(),    //     Logical Minimum (-127)
            0x25, 0x7F,             //     Logical Maximum (127)
            0x75, 0x08,             //     Report Size (8)
            0x95.toByte(), 0x03,    //     Report Count (3)
            0x81.toByte(), 0x06,    //     Input (Data, Variable, Relative)
            0xC0.toByte(),          //   End Collection (Physical)
            0xC0.toByte(),          // End Collection (Application)

            // === Report ID 2: Standard 6KRO Keyboard ===
            0x05, 0x01,             // Usage Page (Generic Desktop)
            0x09, 0x06,             // Usage (Keyboard)
            0xA1.toByte(), 0x01,    // Collection (Application)
            0x85.toByte(), 0x02,    //   Report ID (2)
            0x05, 0x07,             //   Usage Page (Keyboard/Keypad)
            0x19, 0xE0.toByte(),    //   Usage Minimum (Left Control)
            0x29, 0xE7.toByte(),    //   Usage Maximum (Right GUI)
            0x15, 0x00,             //   Logical Minimum (0)
            0x25, 0x01,             //   Logical Maximum (1)
            0x75, 0x01,             //   Report Size (1)
            0x95.toByte(), 0x08,    //   Report Count (8)
            0x81.toByte(), 0x02,    //   Input (Data, Variable, Absolute) -> Modifiers
            0x95.toByte(), 0x01,    //   Report Count (1)
            0x75, 0x08,             //   Report Size (8)
            0x81.toByte(), 0x03,    //   Input (Constant) -> Reserved byte
            0x95.toByte(), 0x06,    //   Report Count (6)
            0x75, 0x08,             //   Report Size (8)
            0x15, 0x00,             //   Logical Minimum (0)
            0x25, 0x65,             //   Logical Maximum (101)
            0x05, 0x07,             //   Usage Page (Keyboard/Keypad)
            0x19, 0x00,             //   Usage Minimum (0)
            0x29, 0x65,             //   Usage Maximum (101)
            0x81.toByte(), 0x00,    //   Input (Data, Array) -> 6 simultaneous keys
            0xC0.toByte(),          // End Collection (Application)

            // === Report ID 3: Consumer Control (Media & TV Keys) ===
            0x05, 0x0C,             // Usage Page (Consumer)
            0x09, 0x01,             // Usage (Consumer Control)
            0xA1.toByte(), 0x01,    // Collection (Application)
            0x85.toByte(), 0x03,    //   Report ID (3)
            0x15, 0x00,             //   Logical Minimum (0)
            0x25, 0x01,             //   Logical Maximum (1)
            0x75, 0x01,             //   Report Size (1)
            0x95.toByte(), 0x08,    //   Report Count (8)
            0x09, 0xE9.toByte(),    //   Usage (Volume Increment)
            0x09, 0xEA.toByte(),    //   Usage (Volume Decrement)
            0x09, 0xE2.toByte(),    //   Usage (Mute)
            0x09, 0xCD.toByte(),    //   Usage (Play/Pause)
            0x0A, 0x23, 0x02,       //   Usage (AC Home)
            0x0A, 0x24, 0x02,       //   Usage (AC Back)
            0x09, 0xB5.toByte(),    //   Usage (Scan Next Track)
            0x09, 0xB6.toByte(),    //   Usage (Scan Previous Track)
            0x81.toByte(), 0x02,    //   Input (Data, Variable, Absolute)
            0xC0.toByte()           // End Collection (Application)
        )
    }
}
