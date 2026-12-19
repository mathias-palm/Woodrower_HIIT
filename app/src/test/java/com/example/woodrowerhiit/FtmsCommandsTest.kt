package com.example.woodrowerhiit

import com.example.woodrowerhiit.bluetooth.FtmsCommands
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class FtmsCommandsTest {

    @Test
    fun requestControlFrame() {
        assertArrayEquals(byteArrayOf(0x00.toByte()), FtmsCommands.requestControl())
    }

    @Test
    fun startOrResumeFrame() {
        assertArrayEquals(byteArrayOf(0x07.toByte()), FtmsCommands.startOrResume())
    }

    @Test
    fun resistanceFrameIsMinimalTwoBytes() {
        // Woodrower firmware only accepts op code + single byte level*10.
        assertArrayEquals(byteArrayOf(0x04.toByte(), 0x0A.toByte()), FtmsCommands.setTargetResistance(1))
        assertArrayEquals(byteArrayOf(0x04.toByte(), 0x50.toByte()), FtmsCommands.setTargetResistance(8))
        assertArrayEquals(byteArrayOf(0x04.toByte(), 0x96.toByte()), FtmsCommands.setTargetResistance(15))
    }

    @Test
    fun resistanceClampedToValidRange() {
        assertEquals(0x0A, FtmsCommands.setTargetResistance(0)[1].toInt() and 0xFF)
        assertEquals(0x96, FtmsCommands.setTargetResistance(99)[1].toInt() and 0xFF)
    }
}
