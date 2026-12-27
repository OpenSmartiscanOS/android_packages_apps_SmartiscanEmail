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
                "sent",
                "blocked",
                "trash",
                "starred",
                "",
                "a\nb",
            )) assertFalse(remoteMailbox(name))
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
}
