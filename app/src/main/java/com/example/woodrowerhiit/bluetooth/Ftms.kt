package com.example.woodrowerhiit.bluetooth

import java.util.UUID

/** FTMS (Fitness Machine Service) UUIDs used by the Domyos Woodrower. */
object FtmsUuids {
    val SERVICE_FTMS: UUID = UUID.fromString("00001826-0000-1000-8000-00805f9b34fb")
    val CHAR_ROWER_DATA: UUID = UUID.fromString("00002ad1-0000-1000-8000-00805f9b34fb")
    val CHAR_SUPPORTED_RESISTANCE_RANGE: UUID = UUID.fromString("00002ad6-0000-1000-8000-00805f9b34fb")
    val CHAR_CONTROL_POINT: UUID = UUID.fromString("00002ad9-0000-1000-8000-00805f9b34fb")
    val CHAR_MACHINE_STATUS: UUID = UUID.fromString("00002ada-0000-1000-8000-00805f9b34fb")
    val DESC_CLIENT_CHARACTERISTIC_CONFIG: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
}

/**
 * FTMS Control Point frame builders for the Domyos Woodrower.
 *
 * Verified protocol (see woodrower-ble-ftms.md, github.com/gunarka/myrow):
 *  1. `00`            Request Control
 *  2. `07`            Start or Resume (once per connection; rowers only accept
 *                     resistance commands while started)
 *  3. `04 <level*10>` Set Target Resistance Level
 *
 * Firmware quirk: the Woodrower ONLY accepts the minimal 2-byte frame for
 * op code 0x04 (op code + single byte level*10). The spec-conformant 3-byte
 * frame (op code + sint16) is rejected with error code 0x03.
 * Woodrower has 15 levels, so level*10 (max 150) always fits in one byte.
 */
object FtmsCommands {
    const val OPCODE_REQUEST_CONTROL = 0x00
    const val OPCODE_START_OR_RESUME = 0x07
    const val OPCODE_SET_TARGET_RESISTANCE = 0x04

    const val MIN_LEVEL = 1
    const val MAX_LEVEL = 15

    fun requestControl(): ByteArray = byteArrayOf(OPCODE_REQUEST_CONTROL.toByte())

    fun startOrResume(): ByteArray = byteArrayOf(OPCODE_START_OR_RESUME.toByte())

    fun setTargetResistance(level: Int): ByteArray {
        val clamped = level.coerceIn(MIN_LEVEL, MAX_LEVEL)
        val value = clamped * 10
        require(value <= 0xFF) { "level*10 must fit in one byte for the Woodrower" }
        return byteArrayOf(
            OPCODE_SET_TARGET_RESISTANCE.toByte(),
            value.toByte()
        )
    }
}

/**
 * Result codes sent by the machine in Control Point responses
 * (frame `80 <opcode> <resultCode>`).
 */
object FtmsResultCodes {
    const val SUCCESS = 0x01
    const val CONTROL_NOT_PERMITTED = 0x02
    const val INVALID_PARAMETER = 0x03
}

/**
 * Fitness Machine Status (0x2ADA) op codes the app understands.
 */
object MachineStatusCodes {
    const val RESET = 0x00
    const val TARGET_RESISTANCE_LEVEL_CHANGED = 0x08
    const val START_OR_RESUME = 0x04
    const val STOP_OR_PAUSE = 0x05
}
