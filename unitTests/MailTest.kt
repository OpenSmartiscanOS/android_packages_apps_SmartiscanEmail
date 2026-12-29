package org.smartiscan.email

import org.junit.Assert.*
import org.junit.Test

class MailTest {
    @Test
    fun remoteFolderIsolation() {
        assertTrue(remoteMailbox("INBOX"))
        assertTrue(remoteMailbox("Work"))
        for (name in
            listOf(
                "draft",
                "queue",
                "scheduled",
                "sent",
                "blocked",
                "trash",
                "starred",
                "",
                "a\nb",
            )) assertFalse(remoteMailbox(name))
    }

    @Test
    fun headerLabels() {
        val zone = java.time.ZoneId.of("Asia/Shanghai")
        val today = java.time.LocalDate.of(2026, 12, 28)
        val raw = "Mon, 28 Dec 2026 00:41:00 +0000 (UTC)"
        assertEquals("08:41", mailDate(raw, false, zone, today))
        assertEquals("12月28日", mailDate(raw, false, zone, today.minusDays(1)))
        assertEquals("2026年12月28日周一，上午8:41", mailDate(raw, true, zone, today))
        assertEquals("bad date", mailDate("bad date"))
        assertEquals("sender0", mailName("sender0@example.invalid"))
        assertEquals("张三", mailName("张三 <sender0@example.invalid>"))
    }

    @Test
    fun previews() {
        assertEquals(
            "中文 HTML body",
            messageSnippet(
                Letter(
                    plain = "plain",
                    html = "<b>中文 HTML body</b><script>document.write(123)</script><img src='x'>",
                )
            ),
        )
        assertEquals(
            "one two",
            messageSnippet(Letter(plain = "one\ntwo", html = "<style>test</style>")),
        )
        assertEquals(240, messageSnippet(Letter(plain = "x".repeat(500))).length)
    }

    @Test
    fun presets() {
        listOf(
                "qq.com",
                "163.com",
                "126.com",
                "gmail.com",
                "icloud.com",
                "outlook.com",
                "yahoo.com",
            )
            .forEach { assertEquals(993, preset("a@" + it)?.first?.port) }
        assertNull(preset("test@qq.com.invalid"))
        assertTrue(preset("test@outlook.com")!!.second.upgrade)
    }

    @Test
    fun recipients() {
        assertEquals(
            listOf("a@example.org", "b@example.org"),
            addresses("姓名 <a@example.org>；b@example.org"),
        )
        assertThrows(IllegalArgumentException::class.java) {
            addresses("a@example.org\r\nBcc:x@example.org")
        }
        assertThrows(IllegalArgumentException::class.java) {
            addresses(List(101) { "a@example.org" }.joinToString(","))
        }
    }

    @Test
    fun bounded() {
        assertArrayEquals(byteArrayOf(1, 2), byteArrayOf(1, 2).inputStream().limited(2))
        assertThrows(IllegalArgumentException::class.java) {
            byteArrayOf(1, 2, 3).inputStream().limited(2)
        }
    }

    @Test
    fun swipeSides() {
        assertEquals(-200, swipeTarget(-490f, 200, 665))
        assertEquals(665, swipeTarget(755f, 200, 665))
        assertEquals(0, swipeTarget(-48f, 200, 665))
        assertEquals(0, swipeTarget(48f, 200, 665))
    }

    @Test
    fun delayedSendBoundaries() {
        val zone = java.time.ZoneId.of("America/Los_Angeles")
        val day = java.time.LocalDate.of(2026, 3, 8)
        val now = day.atTime(1, 59).atZone(zone).toInstant().toEpochMilli()
        assertNull(deliveryTime(day, 1, 59, zone, now))
        assertNull(deliveryTime(day, 2, 15, zone, now))
        assertEquals(now + 60000, deliveryTime(day, 3, 0, zone, now))
        assertNull(deliveryTime(java.time.LocalDate.of(2038, 1, 1), 0, 0, zone, now))
    }

    @Test
    fun accountLabels() {
        assertFalse(externalDomain("A <a@EXAMPLE.invalid>", "b@example.invalid"))
        assertTrue(externalDomain("a@x.example.invalid", "b@example.invalid"))
        assertEquals(
            listOf("a@example.invalid"),
            addresses(senderHeader("测试\r\n", "a@example.invalid")),
        )
        val zone = java.time.ZoneId.of("Asia/Shanghai")
        val day = java.time.LocalDate.of(2026, 12, 28)
        assertEquals(
            "今天下午9:49",
            mailDate("Mon, 28 Dec 2026 13:49:00 +0000", true, zone, day, false),
        )
    }
}
