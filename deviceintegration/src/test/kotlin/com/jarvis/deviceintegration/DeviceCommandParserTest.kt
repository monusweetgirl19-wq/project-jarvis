package com.jarvis.deviceintegration

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceCommandParserTest {

    @Test
    fun `parses open app and open url commands`() {
        assertEquals(DeviceCommand.OpenApp("YouTube"), DeviceCommandParser.parse("Open YouTube"))
        assertEquals(DeviceCommand.OpenApp("Chrome"), DeviceCommandParser.parse("Jarvis, launch Chrome."))
        assertEquals(DeviceCommand.OpenUrl("https://openrouter.ai"), DeviceCommandParser.parse("open openrouter.ai"))
    }

    @Test
    fun `parses alarm times accurately`() {
        assertEquals(DeviceCommand.SetAlarm(7, 30, null), DeviceCommandParser.parse("set an alarm for 7:30 am"))
        assertEquals(DeviceCommand.SetAlarm(19, 15, "gym"), DeviceCommandParser.parse("set alarm for 7:15 pm called gym"))
        assertEquals(DeviceCommand.SetAlarm(0, 0, null), DeviceCommandParser.parse("wake me up at 12:00 am"))
    }

    @Test
    fun `parses web search settings time date and clipboard`() {
        assertEquals(DeviceCommand.WebSearch("quantum computing"), DeviceCommandParser.parse("search the web for quantum computing"))
        assertEquals(DeviceCommand.OpenSettings(SettingsSection.WIFI), DeviceCommandParser.parse("open wifi settings"))
        assertEquals(DeviceCommand.TellTime, DeviceCommandParser.parse("what time is it?"))
        assertEquals(DeviceCommand.TellDate, DeviceCommandParser.parse("What's the date?"))
        assertEquals(DeviceCommand.ReadClipboard, DeviceCommandParser.parse("read my clipboard"))
    }

    @Test
    fun `parses flashlight timer and diagnostics commands`() {
        assertEquals(DeviceCommand.SetFlashlight(true), DeviceCommandParser.parse("Turn on flashlight"))
        assertEquals(DeviceCommand.SetFlashlight(false), DeviceCommandParser.parse("torch off"))
        assertEquals(DeviceCommand.SetTimer(300, null), DeviceCommandParser.parse("Set a timer for 5 minutes"))
        assertEquals(DeviceCommand.SetTimer(90, "tea"), DeviceCommandParser.parse("timer 90 seconds called tea"))
        assertEquals(DeviceCommand.SetTimer(3600, null), DeviceCommandParser.parse("set a timer for 1 hour"))
        assertEquals(DeviceCommand.SystemDiagnostics, DeviceCommandParser.parse("system diagnostics"))
        assertEquals(DeviceCommand.SystemDiagnostics, DeviceCommandParser.parse("how is my battery?"))
    }

    @Test
    fun `returns null for regular conversational messages`() {
        assertNull(DeviceCommandParser.parse("Explain how black holes form."))
        assertTrue(DeviceCommandParser.parse("go home") is DeviceCommand.AccessibilityAction)
    }
}
