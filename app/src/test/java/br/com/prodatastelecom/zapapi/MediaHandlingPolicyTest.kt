package br.com.prodatastelecom.zapapi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaHandlingPolicyTest {
    @Test
    fun classifiesAllSupportedWhatsAppMediaTypesAndAliases() {
        assertEquals("image", MediaHandlingPolicy.knownType("photo"))
        assertEquals("audio", MediaHandlingPolicy.knownType("ptt"))
        assertEquals("video", MediaHandlingPolicy.knownType("animated_gif"))
        assertEquals("video", MediaHandlingPolicy.knownType("GIF"))
        assertEquals("sticker", MediaHandlingPolicy.knownType("figurinha_animada"))
        assertEquals("document", MediaHandlingPolicy.knownType("attachment"))
    }

    @Test
    fun recoversMediaTypeFromLegacyPlaceholders() {
        assertEquals("image", MediaHandlingPolicy.placeholderType(" [Image]"))
        assertEquals("video", MediaHandlingPolicy.placeholderType("[GIF]"))
        assertEquals("audio", MediaHandlingPolicy.placeholderType("[Audio]"))
        assertEquals("sticker", MediaHandlingPolicy.placeholderType("[Sticker]"))
        assertEquals("document", MediaHandlingPolicy.placeholderType("[File] arquivo.pdf"))
        assertNull(MediaHandlingPolicy.placeholderType("mensagem de texto"))
    }

    @Test
    fun fallsBackToMimeForImageAudioVideoAndDocuments() {
        assertEquals("image", MediaHandlingPolicy.resolve("unknown", "image/webp", true))
        assertEquals("audio", MediaHandlingPolicy.resolve("unknown", "audio/ogg", true))
        assertEquals("video", MediaHandlingPolicy.resolve("unknown", "video/mp4", true))
        assertEquals("document", MediaHandlingPolicy.resolve("unknown", "application/pdf", true))
        assertEquals("document", MediaHandlingPolicy.resolve("unknown", "", true))
        assertNull(MediaHandlingPolicy.resolve("text", "", false))
    }

    @Test
    fun allowsDocumentSizeUpToTheMobileDownloadLimit() {
        val limit = 100L * 1024L * 1024L
        assertEquals(limit, MediaHandlingPolicy.MAX_DOWNLOAD_BYTES)
        assertTrue(!MediaHandlingPolicy.exceedsDownloadLimit(limit))
        assertTrue(MediaHandlingPolicy.exceedsDownloadLimit(limit + 1))
    }

    @Test
    fun createsBackendUploadTypeForEveryMediaFamily() {
        assertEquals("image", MediaHandlingPolicy.uploadType("image/jpeg", "foto.jpg"))
        assertEquals("audio", MediaHandlingPolicy.uploadType("audio/ogg", "voz.ogg"))
        assertEquals("video", MediaHandlingPolicy.uploadType("video/mp4", "clipe.mp4"))
        assertEquals("video", MediaHandlingPolicy.uploadType("image/gif", "animacao.gif"))
        assertEquals("sticker", MediaHandlingPolicy.uploadType("image/webp", "figurinha.webp"))
        assertEquals("document", MediaHandlingPolicy.uploadType("application/pdf", "arquivo.pdf"))
        assertTrue(MediaHandlingPolicy.gifPlayback("video", "image/gif", "animacao.gif"))
        assertTrue(!MediaHandlingPolicy.gifPlayback("video", "video/mp4", "clipe.mp4"))
    }
}
