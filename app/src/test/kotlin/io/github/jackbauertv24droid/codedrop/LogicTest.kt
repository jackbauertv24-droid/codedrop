package io.github.jackbauertv24droid.codedrop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The parts that do not need Android. All messages here are invented. */
class LogicTest {
    @Test fun findsCodes() {
        val cases = mapOf(
            "Your code is 482913. Valid 5 min" to "482913",
            "Your code is 482913 5 minutes left" to "482913",
            "482913 is your verification code" to "482913",
            "G-482913 is your Google code" to "482913",
            "On 2026-12-31 your login code is 7731" to "7731",
            "Order 88112 paid. OTP: 123-456" to "123456",
            "Call 85291234567 then enter PIN 7731" to "7731",
            "\u60A8\u7684\u9A57\u8B49\u78BC\uFF1A551177\uFF0C5\u5206\u9418\u5167\u6709\u6548" to "551177",
            "\u9A8C\u8BC1\u7801551177" to "551177",
            "Login code for bank\n\n@bank.example #A1B2C3" to "A1B2C3",
        )
        for ((text, code) in cases) assertEquals(text, code, Codes.find(text))
        for (text in listOf("Your balance is 5000", "Shopping day: 20261231", "Your code will follow", "Password changed at 14:02")) assertNull(text, Codes.find(text))
    }

    @Test fun smsBecomesANotification() {
        val n = Note.sms("HSBC", "Your code is 482913.\nDo not \"share\" it", "Home 1 \u00B7 SIM 2 \u00B7 14:02").single()
        assertEquals(
            "{\"title\":\"HSBC: code 482913\",\"body\":\"Your code is 482913.\\nDo not \\\"share\\\" it\\nHome 1 \u00B7 SIM 2 \u00B7 14:02\"," +
                "\"group\":\"CodeDrop\",\"level\":\"timeSensitive\",\"copy\":\"482913\",\"autoCopy\":\"1\"}",
            n.json(),
        )
        val plain = Note.sms("", "hello", "x").single()
        assertEquals("Unknown sender", plain.title)
        assertFalse("copy" in plain.json())
        assertEquals("\"a\\u0001\\u001f\\\\\"", Note.quote("a\u0001\u001f\\"))
    }

    @Test fun longSmsIsSplitWithoutLoss() {
        val text = "\u4F60\u597D\uD83D\uDE00 abc ".repeat(300)
        val pieces = Note.split(text, 1500)
        assertEquals(text, pieces.joinToString(""))
        assertTrue(pieces.all { it.toByteArray().size <= 1500 })
        val notes = Note.sms("A", text, "x")
        assertEquals("A (1/${pieces.size})", notes[0].title)
        // Apple accepts at most 4096 bytes for a notification.
        for (n in notes) assertTrue(Crypto.encrypt(n.json(), "k".repeat(32), Crypto.iv()).length < 3600)
        assertEquals(listOf(""), Note.split("", 10))
    }

    @Test fun encryptionMatchesBark() {
        // The example in Bark's own documentation.
        assertEquals("d3QhjQjP5majvNt5CjsvFWwqqj2gKl96RFj5OO+u6ynTt7lkyigDYNA3abnnCLpr",
            Crypto.encrypt("{\"body\": \"test\", \"sound\": \"birdsong\"}", "1234567890123456", "1111111111111111"))
        assertEquals(16, Crypto.iv().length)
        assertFalse(Crypto.iv() == Crypto.iv())
    }

    @Test fun settingsAreChecked() {
        val key = "k".repeat(32)
        assertNull(Config.check("https://api.day.app", "abcDEF123", key))
        assertNull(Config.check("https://bark.example.org:8443/x/", "abcDEF123", key))
        assertNotNull(Config.check("http://api.day.app", "abcDEF123", key))
        assertNotNull(Config.check("https://api.day.app", "", key))
        assertNotNull(Config.check("https://api.day.app", "a/b?c", key))
        assertNotNull(Config.check("https://api.day.app", "abcDEF123", ""))
        assertNotNull(Config.check("https://api.day.app", "abcDEF123", "short"))
    }

    @Test fun pausesGrowAndNeverEnd() {
        assertEquals(listOf(10_000L, 30_000L, 60_000L, 120_000L, 300_000L, 600_000L), (0..5).map(Sender::pause))
        assertEquals(3_600_000L, Sender.pause(1000))
    }

    @Test fun releaseFile() {
        val sha = "0123456789abcdef".repeat(4)
        assertEquals(12, Release.parse("12 $sha\n")?.version)
        assertEquals(sha, Release.parse("12 $sha")?.sha256)
        assertNull(Release.parse("<html>12 $sha</html>"))
        assertNull(Release.parse("12"))
    }

    @Test fun errorsDoNotQuoteTheirText() {
        val s = Reports.describe(IllegalStateException("Your code is 482913"))
        assertTrue(s, s.startsWith("IllegalStateException at LogicTest.kt:"))
        assertFalse("482913" in s)
    }
}
