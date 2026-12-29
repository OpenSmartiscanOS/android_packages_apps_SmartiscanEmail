package org.smartiscan.email

import java.io.*
import java.nio.charset.Charset
import java.util.UUID

const val MAX_RAW = 24 * 1024 * 1024
const val MAX_FILES = 12 * 1024 * 1024
const val MAX_TEXT = 150000

class Attachment(val name: String, val type: String, val bytes: ByteArray)

class Letter(
    val from: String = "",
    val to: String = "",
    val cc: String = "",
    val subject: String = "",
    val date: String = "",
    val mid: String = "",
    val reply: String = "",
    val parent: String = "",
    val plain: String = "",
    val html: String = "",
    val files: List<Attachment> = emptyList(),
    val bcc: String = "",
)

fun InputStream.limited(max: Int): ByteArray = use {
    readNBytes(max + 1).also { require(it.size <= max) }
}

fun single(s: String) = s.filter { it >= ' ' && it != '\u007f' }.take(4096)

fun addresses(s: String) =
    s.split(',', ';', '，', '；')
        .filter { it.isNotBlank() }
        .map {
            require(it.none { ch -> ch < ' ' })
            it.substringAfterLast('<').substringBefore('>').trim().also { address ->
                require(
                    address.length in 3..254 &&
                        address.matches(Regex("[A-Za-z0-9.!#$%&'*+/=?^_{|}~-]+@[A-Za-z0-9.-]+"))
                )
            }
        }
        .also { require(it.size <= 100) }

object Wire {
    init {
        System.loadLibrary("smartiscan_mail")
    }

    external fun literal(data: ByteArray): Int

    private external fun transform(data: ByteArray, encode: Boolean): ByteArray?

    fun base64(b: ByteArray) = requireNotNull(transform(b, true)).toString(Charsets.US_ASCII)

    fun parse(raw: ByteArray): Letter {
        require(raw.size <= MAX_RAW)
        val input = DataInputStream(requireNotNull(transform(raw, false)).inputStream())
        fun bytes() = input.readNBytes(input.readInt().also { require(it in 0..input.available()) })
        fun str() = String(bytes(), Charsets.UTF_8).take(4096)
        val h = List(8) { str() }
        var plain = ""
        var html = ""
        val files = mutableListOf<Attachment>()
        while (input.available() > 0) {
            val type = str()
            val name = str()
            val charset = str()
            val data = bytes()
            if (name.isNotEmpty())
                files +=
                    Attachment(
                        single(name)
                            .substringAfterLast('/')
                            .substringAfterLast('\\')
                            .take(180)
                            .ifBlank { "附件" },
                        type,
                        data,
                    )
            else {
                val cs = runCatching { Charset.forName(charset) }.getOrDefault(Charsets.UTF_8)
                val text = String(data, cs).take(MAX_TEXT)
                if (type == "text/html") html = text else plain = text
            }
        }
        return Letter(h[0], h[1], h[2], h[3], h[4], h[5], h[6], h[7], plain, html, files)
    }

    private fun word(value: String) = "=?UTF-8?B?" + base64(single(value).toByteArray()) + "?="

    fun compose(m: Letter): ByteArray {
        require(
            m.files.size <= 32 &&
                m.files.sumOf { it.bytes.size.toLong() } <= MAX_FILES &&
                m.plain.length <= MAX_TEXT
        )
        val tag = "p412-" + UUID.randomUUID()
        val out = ByteArrayOutputStream()
        fun line(s: String) {
            require(s.length <= 996 && '\r' !in s && '\n' !in s)
            out.write(s.toByteArray())
            out.write(13)
            out.write(10)
        }
        fun data(b: ByteArray) {
            // Bulk JNI calls, with only the final chunk allowed to include Base64 padding.
            val stride = 57 * 512
            for (i in b.indices step stride) {
                val encoded = base64(b.copyOfRange(i, minOf(i + stride, b.size)))
                for (j in encoded.indices step 76) line(
                    encoded.substring(j, minOf(j + 76, encoded.length))
                )
            }
        }
        line("From: " + single(m.from))
        line("To: " + single(m.to))
        if (m.cc.isNotBlank()) line("Cc: " + single(m.cc))
        var subject = single(m.subject)
        var prefix = "Subject: "
        while (subject.isNotEmpty()) {
            var end = minOf(subject.length, 15)
            if (end > 1 && subject[end - 1].isHighSurrogate()) end--
            line(prefix + word(subject.take(end)))
            prefix = " "
            subject = subject.drop(end)
        }
        line(
            "Date: " +
                java.time.ZonedDateTime.now()
                    .format(java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME)
        )
        line(
            "Message-ID: " +
                m.mid
                    .takeIf { it.matches(Regex("<[^<>\\s]+>")) }
                    .orEmpty()
                    .ifBlank { "<" + UUID.randomUUID() + "@smartiscan.local>" }
        )
        if (m.parent.isNotEmpty()) line("In-Reply-To: " + single(m.parent))
        line("MIME-Version: 1.0")
        line("Content-Type: multipart/mixed; boundary=\"" + tag + "\"")
        line("")
        line("--" + tag)
        line("Content-Type: text/plain; charset=UTF-8")
        line("Content-Transfer-Encoding: base64")
        line("")
        data(m.plain.toByteArray())
        m.files.forEach { f ->
            val type =
                f.type.takeIf { it.matches(Regex("[a-zA-Z0-9.+-]+/[a-zA-Z0-9.+-]+")) }
                    ?: "application/octet-stream"
            line("--" + tag)
            line("Content-Type: " + type)
            line("Content-Disposition: attachment; filename=\"" + word(f.name.take(150)) + "\"")
            line("Content-Transfer-Encoding: base64")
            line("")
            data(f.bytes)
        }
        line("--" + tag + "--")
        return out.toByteArray().also { require(it.size <= MAX_RAW) }
    }
}

internal fun senderHeader(name: String, address: String): String {
    val clean = single(name).trim()
    if (clean.isEmpty()) return address
    // Split between Unicode code points. Each encoded word fits in 75 ASCII characters.
    val bytes = clean.codePoints().limit(90).toArray()
    val encoded =
        bytes.toList().chunked(10).joinToString(" ") { part ->
            val text = String(part.toIntArray(), 0, part.size)
            "=?UTF-8?B?" + java.util.Base64.getEncoder().encodeToString(text.toByteArray()) + "?="
        }
    return encoded + " <" + address + ">"
}
