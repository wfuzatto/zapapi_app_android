package br.com.prodatastelecom.zapapi

import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

private val messageDisplayTime = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
private val databaseTimeFormats = listOf(
    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ROOT),
    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS", Locale.ROOT),
    DateTimeFormatter.ISO_LOCAL_DATE_TIME
)

/** API message timestamps are stored as UTC DATETIME values and the web UI converts them to local time. */
fun formatMessageTime(value: String): String {
    val raw = value.trim()
    if (raw.isEmpty()) return ""
    if (Regex("^\\d{1,2}:\\d{2}$").matches(raw)) return raw

    val instant = raw.toLongOrNull()?.let { epoch ->
        runCatching {
            if (epoch > 100_000_000_000L) Instant.ofEpochMilli(epoch)
            else Instant.ofEpochSecond(epoch)
        }.getOrNull()
    } ?: runCatching { Instant.parse(raw) }.getOrNull()
        ?: runCatching { OffsetDateTime.parse(raw).toInstant() }.getOrNull()
        ?: parseUtcDateTime(raw)
        ?: return raw

    return messageDisplayTime.withZone(java.time.ZoneId.systemDefault()).format(instant)
}

private fun parseUtcDateTime(raw: String): Instant? {
    for (formatter in databaseTimeFormats) {
        try {
            return LocalDateTime.parse(raw, formatter).toInstant(ZoneOffset.UTC)
        } catch (_: DateTimeParseException) { }
    }
    return null
}
