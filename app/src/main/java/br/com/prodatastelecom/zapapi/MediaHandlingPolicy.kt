package br.com.prodatastelecom.zapapi

/** Shared media classification and bounded download policy for the mobile client. */
internal object MediaHandlingPolicy {
    const val MAX_DOWNLOAD_BYTES = 100L * 1024L * 1024L

    fun exceedsDownloadLimit(bytes: Long): Boolean = bytes > MAX_DOWNLOAD_BYTES

    fun knownType(value: String): String? = when (value.trim().lowercase()) {
        "image", "photo", "picture", "imagem", "foto" -> "image"
        "audio", "voice", "ptt", "voice_note", "áudio", "voz" -> "audio"
        "video", "vídeo", "clip", "gif", "animated_gif" -> "video"
        "sticker", "sticker_image", "figurinha", "figurinha_animada" -> "sticker"
        "document", "file", "attachment", "documento", "arquivo" -> "document"
        else -> null
    }

    fun placeholderType(text: String): String? {
        val match = Regex("^\\s*\\[(image|photo|video|gif|audio|sticker|document|file)\\]", RegexOption.IGNORE_CASE)
            .find(text) ?: return null
        return knownType(match.groupValues[1])
    }

    fun resolve(kind: String, mime: String, hasMedia: Boolean): String? {
        knownType(kind)?.let { return it }
        val normalizedMime = mime.trim().lowercase()
        return when {
            normalizedMime.startsWith("image/") -> "image"
            normalizedMime.startsWith("audio/") -> "audio"
            normalizedMime.startsWith("video/") -> "video"
            normalizedMime.isNotBlank() || hasMedia -> "document"
            else -> null
        }
    }

    fun uploadType(mime: String, filename: String): String {
        val normalizedMime = mime.trim().lowercase()
        val normalizedName = filename.trim().lowercase()
        return when {
            normalizedMime == "image/gif" || normalizedName.endsWith(".gif") -> "video"
            normalizedMime == "image/webp" -> "sticker"
            normalizedMime.startsWith("image/") -> "image"
            normalizedMime.startsWith("audio/") -> "audio"
            normalizedMime.startsWith("video/") -> "video"
            else -> "document"
        }
    }

    fun gifPlayback(type: String, mime: String, filename: String): Boolean =
        type == "video" && (mime.trim().equals("image/gif", ignoreCase = true) ||
            filename.trim().endsWith(".gif", ignoreCase = true))
}
