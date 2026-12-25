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
    fun `parses whatsapp and instagram message check and reply commands`() {
        assertEquals(DeviceCommand.CheckMessages(MessagingApp.ANY), DeviceCommandParser.parse("Do I have any messages?"))
        assertEquals(DeviceCommand.CheckMessages(MessagingApp.WHATSAPP), DeviceCommandParser.parse("Check my WhatsApp messages"))
        assertEquals(DeviceCommand.CheckMessages(MessagingApp.INSTAGRAM), DeviceCommandParser.parse("Any insta messages?"))

        assertEquals(
            DeviceCommand.ReplyToMessage("Rahul", "I'll call you soon", MessagingApp.WHATSAPP),
            DeviceCommandParser.parse("Reply to Rahul on WhatsApp saying I'll call you soon")
        )
        assertEquals(
            DeviceCommand.ReplyToMessage(null, "sounds good", MessagingApp.INSTAGRAM),
            DeviceCommandParser.parse("Reply on Instagram: sounds good")
        )
        assertEquals(
            DeviceCommand.ReplyToMessage(null, "on my way", MessagingApp.ANY),
            DeviceCommandParser.parse("Reply saying on my way")
        )

        // Confirm / cancel only trigger when a reply is actually pending
        MessageNotificationStore.clearPendingReply()
        assertNull(DeviceCommandParser.parse("confirm"))

        MessageNotificationStore.setPendingReply(
            PendingReply(
                target = IncomingMessage(
                    key = "k1",
                    app = MessagingApp.WHATSAPP,
                    packageName = "com.whatsapp",
                    sender = "Rahul",
                    conversationTitle = null,
                    text = "Hey!",
                    timestampMs = 1000L
                ),
                replyText = "On my way"
            )
        )
        assertEquals(DeviceCommand.ConfirmPendingReply, DeviceCommandParser.parse("confirm"))
        assertEquals(DeviceCommand.CancelPendingReply, DeviceCommandParser.parse("cancel"))
        MessageNotificationStore.clearPendingReply()
    }

    @Test
    fun `returns null for regular conversational messages`() {
        assertNull(DeviceCommandParser.parse("Explain how black holes form."))
        assertTrue(DeviceCommandParser.parse("go home") is DeviceCommand.AccessibilityAction)
    }
}
