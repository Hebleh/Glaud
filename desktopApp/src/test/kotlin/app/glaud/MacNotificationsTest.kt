package app.glaud

import app.glaud.audio.CaptureHelper
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class MacNotificationsTest {
    /** macOS would end a program that asks for this and is no app. Glaud may be recording, so it has to go on. */
    @Test
    fun withoutTheInstalledAppItLeavesThemToJava() {
        val notifications = MacNotifications(File("unused"))
        assertEquals(CaptureHelper.isMac, notifications.isLoaded)
        assertFalse(notifications.show("Title", "Text with ä and 🎓", sound = true))
    }
}
