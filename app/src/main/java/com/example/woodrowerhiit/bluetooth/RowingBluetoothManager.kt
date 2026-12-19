package com.example.woodrowerhiit.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.mutableStateOf
import java.util.UUID
import kotlinx.serialization.Serializable
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue

/** Live rowing metrics, all SI units the UI needs. */
@Serializable
data class RowingData(
    val speed: Float = 0f,          // m/s
    val averageSpeed: Float = 0f,   // m/s (device-reported)
    val distance: Float = 0f,       // meters
    val calories: Int = 0,          // kcal
    val elapsedSeconds: Int = 0,    // machine-reported elapsed time
    val resistanceLevel: Int = 0,   // 1..15
    val cadence: Float = 0f,        // strokes per minute
    val power: Int = 0,             // watts
    val totalStrokes: Int = 0
)

/**
 * FTMS connection to the Domyos Woodrower.
 *
 * - Rowing Data (0x2AD1) notifications drive [data].
 * - Fitness Machine Status (0x2ADA) notifications drive [currentResistance].
 * - Control Point (0x2AD9) responses are surfaced via [lastControlResult].
 * - Resistance commands are serialized on a single background thread and sent
 *   as: Request Control (once per connection), Start or Resume (once per
 *   connection), then Set Target Resistance Level with the minimal 2-byte
 *   frame required by the Woodrower firmware.
 */
@SuppressLint("MissingPermission")
class RowingBluetoothManager(private val context: Context) {

    companion object {
        private const val TAG = "WoodrowerBT"
        private const val COMMAND_SETTLE_MS = 250L
        private const val SPEED_WINDOW_MS = 10_000L
    }

    val isScanning = mutableStateOf(false)
    val isConnected = mutableStateOf(false)
    val connectionStatus = mutableStateOf("Disconnected")
    val devices = mutableStateOf<List<BluetoothDevice>>(emptyList())
    val data = mutableStateOf(RowingData())
    val currentResistance = mutableStateOf(0)
    val resistanceRange = mutableStateOf(FtmsCommands.MIN_LEVEL..FtmsCommands.MAX_LEVEL)
    val lastControlResult = mutableStateOf<String?>(null)

    private val handler = Handler(Looper.getMainLooper())
    private var gatt: BluetoothGatt? = null
    private var scanCallback: ScanCallback? = null
    private val commandExecutor = Executors.newSingleThreadExecutor()
    private val writeAckQueue = LinkedBlockingQueue<Boolean>()

    private var deviceStarted = false

    // Last (distance, timestamp) pair used to derive speed from distance deltas
    private var lastDistanceSample: Pair<Float, Long>? = null

    // (timestamp, speed m/s) pairs for the rolling 10 s average
    private val speedReadings = mutableListOf<Pair<Long, Float>>()

    private val adapter: BluetoothAdapter?
        get() = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    /** Rolling average speed over the last 10 seconds, in m/s. */
    fun averageSpeed10s(now: Long = System.currentTimeMillis()): Float {
        speedReadings.removeAll { now - it.first > SPEED_WINDOW_MS }
        if (speedReadings.isEmpty()) return 0f
        return speedReadings.map { it.second }.average().toFloat()
    }

    fun startScan() {
        val scanner = adapter?.bluetoothLeScanner
        if (scanner == null) {
            connectionStatus.value = "Bluetooth not available"
            return
        }
        if (isScanning.value) return
        devices.value = emptyList()
        connectionStatus.value = "Scanning..."
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val device = result.device
                val name = device.name ?: return
                if (!isRowerName(name)) return
                val known = devices.value
                if (known.none { it.address == device.address }) {
                    devices.value = known + device
                }
            }

            override fun onScanFailed(error: Int) {
                isScanning.value = false
                connectionStatus.value = "Scan failed: $error"
                Log.w(TAG, "Scan failed: $error")
            }
        }
        scanCallback = callback
        isScanning.value = true
        scanner.startScan(null, ScanSettings.Builder().build(), callback)
    }

    fun stopScan() {
        val callback = scanCallback ?: return
        scanCallback = null
        isScanning.value = false
        try {
            adapter?.bluetoothLeScanner?.stopScan(callback)
        } catch (e: Exception) {
            Log.w(TAG, "stopScan failed: ${e.message}")
        }
        if (!isConnected.value) connectionStatus.value = "Disconnected"
    }

    private fun isRowerName(name: String): Boolean {
        val n = name.lowercase()
        return n.contains("domyos") || n.contains("woodrower") || n.contains("row")
    }

    fun connectTo(device: BluetoothDevice) {
        stopScan()
        connectionStatus.value = "Connecting to ${device.name ?: device.address}"
        resetSession()
        gatt = device.connectGatt(context, false, gattCallback)
    }

    fun disconnect() {
        try {
            gatt?.disconnect()
        } catch (e: Exception) {
            Log.w(TAG, "disconnect failed: ${e.message}")
        }
    }

    fun close() {
        disconnect()
        commandExecutor.shutdown()
    }

    fun resetSession() {
        synchronized(speedReadings) { speedReadings.clear() }
        data.value = RowingData()
        currentResistance.value = 0
        deviceStarted = false
        lastDistanceSample = null
        lastControlResult.value = null
    }

    /**
     * Set the target resistance level (1..15). Commands are queued so they
     * never overlap; the control/start sequence is sent once per connection.
     */
    fun setResistance(level: Int) {
        if (!isConnected.value) return
        commandExecutor.execute {
            try {
                sendResistanceInternal(level)
            } catch (e: Exception) {
                Log.e(TAG, "setResistance($level) failed: ${e.message}")
            }
        }
    }

    private fun sendResistanceInternal(level: Int) {
        val g = gatt ?: return
        val service = g.getService(FtmsUuids.SERVICE_FTMS) ?: return
        val cp = service.getCharacteristic(FtmsUuids.CHAR_CONTROL_POINT) ?: return

        cp.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT

        if (!deviceStarted) {
            writeAndWait(g, cp, FtmsCommands.requestControl(), "REQUEST_CONTROL")
            writeAndWait(g, cp, FtmsCommands.startOrResume(), "START_OR_RESUME")
            deviceStarted = true
        }
        writeAndWait(g, cp, FtmsCommands.setTargetResistance(level), "SET_RESISTANCE($level)")
        handler.post { currentResistance.value = level }
    }

    /** Write one frame and wait for the onCharacteristicWrite callback. */
    private fun writeAndWait(
        g: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        frame: ByteArray,
        what: String
    ) {
        writeAckQueue.clear()
        val initiated = try {
            g.writeCharacteristic(characteristic, frame, characteristic.writeType) == android.bluetooth.BluetoothStatusCodes.SUCCESS
        } catch (e: Exception) {
            Log.e(TAG, "$what write initiation failed: ${e.message}")
            false
        }
        if (!initiated) {
            Log.w(TAG, "$what write not initiated")
            return
        }
        // Wait up to 2 s for the ack, then settle briefly between commands.
        val acked = writeAckQueue.poll(2, java.util.concurrent.TimeUnit.SECONDS) ?: false
        Log.d(TAG, "$what ack=$acked")
        Thread.sleep(COMMAND_SETTLE_MS)
    }

    private val gattCallback = object : BluetoothGattCallback() {

        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                connectionStatus.value = "Discovering services..."
                g.discoverServices()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                isConnected.value = false
                connectionStatus.value = "Disconnected"
                deviceStarted = false
                g.close()
                if (gatt == g) gatt = null
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                connectionStatus.value = "Service discovery failed"
                return
            }
            val service = g.getService(FtmsUuids.SERVICE_FTMS)
            if (service == null) {
                connectionStatus.value = "FTMS service not found"
                Log.w(TAG, "FTMS service not found on ${g.device.name}")
                return
            }
            connectionStatus.value = "Connected: ${g.device.name ?: g.device.address}"
            isConnected.value = true

            enableNotifications(g, service.getCharacteristic(FtmsUuids.CHAR_ROWER_DATA))
            enableNotifications(g, service.getCharacteristic(FtmsUuids.CHAR_MACHINE_STATUS))
            enableIndications(g, service.getCharacteristic(FtmsUuids.CHAR_CONTROL_POINT))

            service.getCharacteristic(FtmsUuids.CHAR_SUPPORTED_RESISTANCE_RANGE)?.let {
                g.readCharacteristic(it)
            }
        }

        private fun enableNotifications(g: BluetoothGatt, c: BluetoothGattCharacteristic?) {
            if (c == null) return
            g.setCharacteristicNotification(c, true)
            val desc = c.getDescriptor(FtmsUuids.DESC_CLIENT_CHARACTERISTIC_CONFIG)
            if (desc != null) {
                g.writeDescriptor(desc, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                Log.d(TAG, "Notifications enabled for ${c.uuid}")
            }
        }

        private fun enableIndications(g: BluetoothGatt, c: BluetoothGattCharacteristic?) {
            if (c == null) return
            g.setCharacteristicNotification(c, true)
            val desc = c.getDescriptor(FtmsUuids.DESC_CLIENT_CHARACTERISTIC_CONFIG)
            if (desc != null) {
                g.writeDescriptor(desc, BluetoothGattDescriptor.ENABLE_INDICATION_VALUE)
                Log.d(TAG, "Indications enabled for ${c.uuid}")
            }
        }

        override fun onCharacteristicRead(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            if (status != BluetoothGatt.GATT_SUCCESS) return
            if (characteristic.uuid == FtmsUuids.CHAR_SUPPORTED_RESISTANCE_RANGE) {
                parseResistanceRange(characteristic.value ?: return)
            }
        }

        override fun onCharacteristicWrite(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            writeAckQueue.offer(status == BluetoothGatt.GATT_SUCCESS)
        }

        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            when (characteristic.uuid) {
                FtmsUuids.CHAR_ROWER_DATA -> parseRowerData(value)?.let { onDataParsed(it) }
                FtmsUuids.CHAR_MACHINE_STATUS -> parseMachineStatus(value)
                FtmsUuids.CHAR_CONTROL_POINT -> parseControlPointResponse(value)
                else -> Unit
            }
        }

        private fun onDataParsed(d: RowingData) {
            handler.post {
                data.value = d
                currentResistance.value = d.resistanceLevel
            }
            synchronized(speedReadings) {
                speedReadings.add(System.currentTimeMillis() to d.speed)
            }
        }
    }

    private fun parseControlPointResponse(bytes: ByteArray) {
        // Response frame: 0x80 <op code> <result code>
        if (bytes.size < 3 || (bytes[0].toInt() and 0xFF) != 0x80) return
        val opcode = bytes[1].toInt() and 0xFF
        val result = bytes[2].toInt() and 0xFF
        val text = when (result) {
            FtmsResultCodes.SUCCESS -> "Success"
            FtmsResultCodes.CONTROL_NOT_PERMITTED -> "Control not permitted"
            FtmsResultCodes.INVALID_PARAMETER -> "Invalid parameter"
            else -> "Error 0x%02x".format(result)
        }
        Log.d(TAG, "Control Point response: opcode=0x%02x result=$text".format(opcode))
        if (result != FtmsResultCodes.SUCCESS) {
            handler.post { lastControlResult.value = "Op 0x%02x: $text".format(opcode) }
        } else {
            handler.post { lastControlResult.value = null }
        }
    }

    private fun parseMachineStatus(bytes: ByteArray) {
        if (bytes.isEmpty()) return
        when (bytes[0].toInt() and 0xFF) {
            MachineStatusCodes.TARGET_RESISTANCE_LEVEL_CHANGED -> {
                if (bytes.size >= 3) {
                    // SINT16 little endian, 0.1 resolution (FTMS scale); the
                    // Woodrower reports level*10 here.
                    val raw = (bytes[1].toInt() and 0xFF) or ((bytes[2].toInt() and 0xFF) shl 8)
                    val level = (raw.toShort().toInt() / 10).coerceIn(
                        FtmsCommands.MIN_LEVEL,
                        FtmsCommands.MAX_LEVEL
                    )
                    Log.d(TAG, "Machine status: resistance level changed -> $level")
                    handler.post { currentResistance.value = level }
                }
            }
            MachineStatusCodes.START_OR_RESUME ->
                Log.d(TAG, "Machine status: started/resumed")
            MachineStatusCodes.STOP_OR_PAUSE ->
                Log.d(TAG, "Machine status: stopped/paused")
            MachineStatusCodes.RESET -> {
                Log.d(TAG, "Machine status: reset")
                resetSession()
            }
            else -> Log.d(TAG, "Machine status: op 0x%02x".format(bytes[0].toInt() and 0xFF))
        }
    }

    private fun parseResistanceRange(bytes: ByteArray) {
        // Supported Resistance Range: minimum (sint16, 0.1) + maximum (sint16, 0.1)
        if (bytes.size < 4) return
        val minRaw = ((bytes[0].toInt() and 0xFF) or ((bytes[1].toInt() and 0xFF) shl 8)).toShort().toInt()
        val maxRaw = ((bytes[2].toInt() and 0xFF) or ((bytes[3].toInt() and 0xFF) shl 8)).toShort().toInt()
        val min = (minRaw / 10).coerceAtLeast(FtmsCommands.MIN_LEVEL)
        val max = (maxRaw / 10).coerceAtMost(FtmsCommands.MAX_LEVEL)
        if (max >= min) {
            resistanceRange.value = min..max
            Log.d(TAG, "Supported resistance range: $min..$max")
        }
    }

    /**
     * Parse FTMS Rower Data (0x2AD1) per FTMS v1.0:
     * flags uint16, then (when "more data" bit is 0) stroke rate (uint16,
     * 0.5 spm) and stroke count (uint16), then the optional fields in flag
     * order. Also handles the Domyos legacy frame (first byte 0xAE) observed
     * on some firmware versions.
     */
    private fun parseRowerData(bytes: ByteArray): RowingData? {
        if (bytes.isEmpty()) return null
        val first = bytes[0].toInt() and 0xFF
        if (first == 0xAE && bytes.size >= 22) return parseDomyosLegacy(bytes)
        if (bytes.size < 6) return null

        val flags = (bytes[0].toInt() and 0xFF) or ((bytes[1].toInt() and 0xFF) shl 8)

        var offset = 2

        fun u8(): Int {
            val v = if (offset < bytes.size) bytes[offset].toInt() and 0xFF else 0
            offset += 1
            return v
        }

        fun u16(): Int {
            val v = if (offset + 2 <= bytes.size) {
                (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)
            } else 0
            offset += 2
            return v
        }

        fun u24(): Int {
            val v = if (offset + 3 <= bytes.size) {
                (bytes[offset].toInt() and 0xFF) or
                    ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
                    ((bytes[offset + 2].toInt() and 0xFF) shl 16)
            } else 0
            offset += 3
            return v
        }

        fun sint16(): Int = u16().toShort().toInt()

        var cadence = 0f
        var strokes = 0
        // Bit 0 "more data": 0 -> stroke rate and stroke count are present.
        if ((flags and 0x0001) == 0) {
            cadence = u16() / 2f
            strokes = u16()
        }
        // Bit 1: average stroke rate.
        if ((flags and 0x0002) != 0) u16() // average stroke rate, unused
        var distance = 0f
        // Bit 2: total distance, uint24, 1 m resolution.
        if ((flags and 0x0004) != 0) distance = u24().toFloat()
        var speed = 0f
        // Bit 3: instantaneous pace, uint16 seconds per 500 m.
        if ((flags and 0x0008) != 0) {
            val pace = u16()
            if (pace > 0) speed = 500f / pace
        }
        // Bit 4: average pace, seconds per 500 m -> average speed m/s.
        var averageSpeed = 0f
        if ((flags and 0x0010) != 0) {
            val avgPace = u16()
            if (avgPace > 0) averageSpeed = 500f / avgPace
        }
        var power = 0
        // Bit 5: instantaneous power, uint16 watts.
        if ((flags and 0x0020) != 0) power = u16()
        // Bit 6: average power.
        if ((flags and 0x0040) != 0) u16() // average power, unused
        var resistance = 0
        // Bit 7: resistance level, sint16, 0.1 resolution.
        if ((flags and 0x0080) != 0) {
            resistance = (sint16() / 10).coerceIn(0, FtmsCommands.MAX_LEVEL)
        }
        var calories = 0
        // Bit 8: expansive energy: total energy (uint16 kcal),
        // energy per hour (uint16 kcal/h), energy per minute (uint8 kcal/min).
        if ((flags and 0x0100) != 0) {
            val totalEnergy = u16()
            val energyPerHour = u16()
            val energyPerMinute = u8()
            calories = when {
                energyPerMinute > 0 -> totalEnergy
                energyPerHour > 0 -> totalEnergy
                else -> totalEnergy
            }
        }
        // Bit 9: heart rate.
        if ((flags and 0x0200) != 0) u8() // heart rate, unused
        // Bit 10: metabolic equivalent.
        if ((flags and 0x0400) != 0) u8() // metabolic equivalent, unused
        var elapsed = 0
        // Bit 11: elapsed time, uint16 seconds.
        if ((flags and 0x0800) != 0) elapsed = u16()
        // Bit 12: remaining time.
        if ((flags and 0x1000) != 0) u16() // remaining time, unused

        // If the frame carries no instantaneous pace, derive speed from the
        // distance delta between notifications.
        if (speed == 0f && distance > 0f) {
            val now = System.currentTimeMillis()
            val prev = lastDistanceSample
            if (prev != null && distance > prev.first) {
                val dt = (now - prev.second) / 1000f
                if (dt > 0.2f && dt < 30f) {
                    speed = (distance - prev.first) / dt
                }
            }
            lastDistanceSample = distance to now
        }

        return RowingData(
            speed = speed,
            averageSpeed = averageSpeed,
            distance = distance,
            calories = calories,
            elapsedSeconds = elapsed,
            resistanceLevel = resistance,
            cadence = cadence,
            power = power,
            totalStrokes = strokes
        )
    }

    /**
     * Legacy Domyos frame (flag byte 0xAE), layout verified on a
     * Domyos-ROW-0658. Mirrors the decoder from the original Woodrower app.
     */
    private fun parseDomyosLegacy(bytes: ByteArray): RowingData {
        val flagsByte = bytes[0].toInt() and 0xFF
        val cadence = (((bytes[1].toInt() and 0xFF) or ((bytes[2].toInt() and 0xFF) shl 8)) / 2f)
        val power = (((bytes[5].toInt() and 0xFF) or ((bytes[6].toInt() and 0xFF) shl 8)) / 100f).toInt()
        val elapsed = bytes[9].toInt() and 0xFF
        val resistance = if ((flagsByte and 0x80) != 0) {
            val raw = (bytes[10].toInt() and 0xFF) or ((bytes[11].toInt() and 0xFF) shl 8)
            (raw.toShort().toInt() / 10).coerceIn(0, FtmsCommands.MAX_LEVEL)
        } else 0
        val distance = (
            (bytes[12].toInt() and 0xFF) or
                ((bytes[13].toInt() and 0xFF) shl 8) or
                ((bytes[14].toInt() and 0xFF) shl 16)
            ) / 10f
        val strokes = (bytes[15].toInt() and 0xFF) or
            ((bytes[16].toInt() and 0xFF) shl 8) or
            ((bytes[17].toInt() and 0xFF) shl 16) or
            ((bytes[18].toInt() and 0xFF) shl 24)
        val speed = ((bytes[20].toInt() and 0xFF) or ((bytes[21].toInt() and 0xFF) shl 8)) / 100f
        val calories = (distance * 0.12f).toInt()

        return RowingData(
            speed = speed,
            averageSpeed = 0f,
            distance = distance,
            calories = calories,
            elapsedSeconds = elapsed,
            resistanceLevel = resistance,
            cadence = cadence,
            power = power,
            totalStrokes = strokes
        )
    }
}
