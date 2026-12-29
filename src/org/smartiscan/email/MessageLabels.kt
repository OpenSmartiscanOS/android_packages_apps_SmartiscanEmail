package org.smartiscan.email

import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val clock = DateTimeFormatter.ofPattern("HH:mm")
private val monthDay = DateTimeFormatter.ofPattern("M月d日", Locale.CHINA)
private val longDate = DateTimeFormatter.ofPattern("yyyy年M月d日E，ah:mm", Locale.CHINA)

internal fun mailDate(
    raw: String,
    full: Boolean = false,
    zone: ZoneId = ZoneId.systemDefault(),
    today: LocalDate = LocalDate.now(zone),
    use24Hour: Boolean = true,
): String {
    val date =
        try {
            ZonedDateTime.parse(
                    raw.substringBefore(" (").trim(),
                    DateTimeFormatter.RFC_1123_DATE_TIME,
                )
                .withZoneSameInstant(zone)
        } catch (_: java.time.DateTimeException) {
            return single(raw).take(if (full) 80 else 16)
        }
    return when {
        date.toLocalDate() == today && !use24Hour ->
            (if (full) "今天" else "") +
                DateTimeFormatter.ofPattern("ah:mm", Locale.CHINA).format(date)
        full -> longDate.format(date)
        date.toLocalDate() == today -> clock.format(date)
        else -> monthDay.format(date)
    }
}

internal fun mailName(address: String): String {
    val display = address.substringBefore('<', "").trim().trim('"')
    return display.ifBlank {
        address.substringAfter('<').substringBefore('@').trim().ifBlank { address }
    }
}

internal fun messageSnippet(mail: Letter): String {
    val preview =
        mail.html
            .take(4096)
            .replace(Regex("(?is)<(script|style|head)\\b[^>]*>.*?</\\1\\s*>"), " ")
            .replace(Regex("<[^>]*>"), " ")
            .replace("&nbsp;", " ")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&amp;", "&")
    return preview.ifBlank { mail.plain.take(4096) }.replace(Regex("\\s+"), " ").trim().take(240)
}

internal fun externalDomain(value: String, own: String): Boolean {
    val addr = value.substringAfterLast('<').substringBefore('>').trim()
    return '@' in addr && !addr.substringAfterLast('@').equals(own.substringAfterLast('@'), true)
}
