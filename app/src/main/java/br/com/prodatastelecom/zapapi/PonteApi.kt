package br.com.prodatastelecom.zapapi

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class ChatSummary(
    val id: String,
    val name: String,
    val phone: String,
    val preview: String,
    val time: String,
    val unread: Int,
    val windowOpen: Boolean = true,
    val hasPhoto: Boolean = false,
    val photoVersion: String = "",
    val readThroughId: Long = 0L,
    val manualUnread: Boolean = false,
    val archived: Boolean = false,
    val pinned: Boolean = false
) {
    val hasUnread: Boolean get() = manualUnread || unread > 0
}
data class ChatMessage(
    val id: String,
    val text: String,
    val direction: String,
    val time: String,
    val status: String,
    val type: String = "text",
    val hasMedia: Boolean = false,
    val mediaMime: String = "",
    val mediaFilename: String = "",
    val isPending: Boolean = false,
    val serverMessageId: String = "",
    val reactions: List<MessageReaction> = emptyList(),
    val reactionTargetId: String = "",
    val reactionTargetVisible: Boolean = false,
    val contextOnly: Boolean = false
)
data class MessageReaction(val emoji: String, val count: Int, val mine: Boolean)
data class MessagePage(
    val messages: List<ChatMessage>,
    val hasMore: Boolean,
    val windowOpen: Boolean? = null
)
data class ConversationPage(
    val conversations: List<ChatSummary>,
    val hasMore: Boolean,
    val nextCursor: String?
)
data class MessageSync(val messages: List<ChatMessage>, val windowOpen: Boolean?)
data class MessageSendReceipt(val id: String, val status: String)
data class MessageTemplate(
    val name: String,
    val language: String,
    val category: String,
    val header: String,
    val body: String,
    val headerVariables: Int,
    val variables: Int
)
data class MediaAttachment(val file: File, val mimeType: String, val filename: String)
class ApiException(val httpStatus: Int, message: String): Exception(message)
data class LoginSession(val accessToken: String, val cacheScope: String)
data class TenantSummary(
    val name: String,
    val slug: String,
    val planName: String,
    val subscriptionStatus: String,
    val maxNumbers: Int,
    val activeNumbers: Int,
    val contacts: Int,
    val messagesLast30Days: Int
)

/** A sessão do backend NÃO é um token Meta e não sai do app para outros hosts. */
class SecureSession(context: Context) {
    internal val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("session_private", Context.MODE_PRIVATE)
    private val alias = "ponte_mobile_session_aes"
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true).build())
            generateKey()
        }
    }
    private fun encrypt(value: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val data = cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(data, Base64.NO_WRAP)
    }
    private fun decrypt(encoded: String): String {
        val bytes = Base64.decode(encoded, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        return String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8)
    }
    fun save(token: String, cacheScope: String) {
        prefs.edit()
            .putString("ciphertext", encrypt(token))
            .putString("cache_scope_ciphertext", encrypt(cacheScope))
            .apply()
    }
    fun read(): String? {
        val encoded = prefs.getString("ciphertext", null) ?: return null
        return try {
            decrypt(encoded)
        } catch (_: Exception) {
            clear()
            null
        }
    }
    fun readCacheScope(): String? {
        val encoded = prefs.getString("cache_scope_ciphertext", null) ?: return null
        return try { decrypt(encoded) } catch (_: Exception) {
            prefs.edit().remove("cache_scope_ciphertext").apply()
            null
        }
    }
    fun clearToken() { prefs.edit().remove("ciphertext").apply() }
    fun clear() { prefs.edit().remove("ciphertext").remove("cache_scope_ciphertext").apply() }
}

class PonteApi(private val session: SecureSession, private val settings: ServerConfigStore) {
    // Exibe ao operador o servidor real antes de enviar credenciais.
    fun currentServer(): String = settings.load().normalized().baseUrl
    private val jsonType = "application/json; charset=utf-8".toMediaType()
    private val maxMediaBytes = 32L * 1024L * 1024L
    private val maxMediaCacheBytes = 128L * 1024L * 1024L
    private val messageCache = LocalMessageCache(session.appContext)

    private fun client(config: ServerConfig): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(config.connectionTimeoutSeconds.toLong(), TimeUnit.SECONDS)
        .readTimeout(config.readTimeoutSeconds.toLong(), TimeUnit.SECONDS)
        // Nunca seguir redirects autenticados para outro host.
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private fun safeLocation(location: String?): String {
        if (location.isNullOrBlank()) return "(header Location ausente)"
        return location.substringBefore('?').substringBefore('#').take(240)
    }

    private suspend fun request(path: String, method: String = "GET",
                                data: JSONObject? = null, authenticated: Boolean = true): JSONObject =
        withContext(Dispatchers.IO) {
            val cfg = settings.load().normalized()
            cfg.validate()?.let { throw ApiException(400, "Configurações: " + it) }
            val builder = Request.Builder().url(cfg.endpoint(path)).header("Accept", "application/json")
            if (authenticated) {
                val token = session.read() ?: throw ApiException(401, "Faça login novamente.")
                builder.header("Authorization", "Bearer " + token)
            }
            if (cfg.workspace.isNotBlank()) builder.header("X-Workspace-Slug", cfg.workspace)
            if (method != "GET") {
                builder.method(method, (data ?: JSONObject()).toString().toRequestBody(jsonType))
            }
            client(cfg).newCall(builder.build()).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                if (cfg.debugMode) {
                    // Sem cabeçalhos secretos, corpo ou senha nos logs.
                    android.util.Log.d("ZapApiAPI", method + " " + cfg.apiPrefix + "/" + path +
                        " -> HTTP " + response.code)
                }
                if (response.code in 300..399) {
                    throw ApiException(response.code,
                        "HTTP " + response.code + ": redirecionado para " +
                        safeLocation(response.header("Location")) +
                        ". A API móvel pode não existir ou estar redirecionando para o painel web.")
                }
                val obj = try { JSONObject(raw) } catch (_: Exception) { JSONObject() }
                if (!response.isSuccessful) {
                    val error = obj.optString("error").ifBlank {
                        obj.optString("message").ifBlank { "Erro HTTP " + response.code }
                    }
                    throw ApiException(response.code, error.take(260))
                }
                if (obj.length() == 0) throw ApiException(502,
                    "HTTP " + response.code + " sem JSON válido. Verifique se esta rota é a API móvel.")
                obj
            }
        }

    /** Apenas GET público e sem credenciais, sem alterações no servidor. */
    suspend fun testConnection(configInput: ServerConfig): String = withContext(Dispatchers.IO) {
        val cfg = configInput.normalized()
        cfg.validate()?.let { return@withContext "Configuração inválida: " + it }
        val http = client(cfg)
        fun probe(title: String, url: String): String {
            return try {
                http.newCall(Request.Builder().url(url).get().header("Accept", "application/json").build())
                    .execute().use { response ->
                        val kind = response.header("Content-Type").orEmpty().take(60)
                        val destination = if (response.code in 300..399)
                            "\nDestino: " + safeLocation(response.header("Location")) else ""
                        val detail = when {
                            response.code in 300..399 -> "\nRedirecionamento: verificar a rota e a autenticação."
                            response.code == 404 -> "\nRota não encontrada."
                            response.code == 405 -> "\nGET não permitido: pode ser uma rota POST."
                            response.code == 401 || response.code == 403 -> "\nEndpoint protegido."
                            else -> ""
                        }
                        title + ": HTTP " + response.code + " (" + kind + ")" + destination + detail
                    }
            } catch (e: Exception) {
                title + ": falha (" + e.javaClass.simpleName + ": " +
                    (e.message?.take(120) ?: "sem detalhes") + ")"
            }
        }
        val health = probe("API móvel: saúde", cfg.endpoint("health"))
        val login = probe("API móvel: login (GET sem credenciais)", cfg.endpoint(cfg.loginPath))
        health + "\n\n" + login + "\n\nO teste não envia a senha. O ZapApi " +
            "precisa responder JSON em /" + cfg.apiPrefix + "/" + cfg.loginPath +
            ". HTTP 302 não é sucesso de autenticação."
    }

    suspend fun login(email: String, password: String): LoginSession {
        val result = request(settings.load().loginPath, "POST",
            JSONObject().put("email", email).put("password", password), false)
        val token = result.optString("access_token").takeIf { it.length >= 20 }
            ?: throw ApiException(502,
                "A API não retornou access_token válido. O login do painel web não é a API móvel.")
        val user = result.optJSONObject("user") ?: JSONObject()
        val tenant = user.optString("tenant_slug")
            .ifBlank { user.optString("company").ifBlank { email.trim().lowercase() } }
        val cfg = settings.load().normalized()
        val cacheScope = java.security.MessageDigest.getInstance("SHA-256")
            .digest("${cfg.baseUrl.lowercase()}|${cfg.apiPrefix}|${cfg.workspace}|$tenant".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return LoginSession(token, cacheScope)
    }

    suspend fun tenantSummary(): TenantSummary {
        val result = request("tenant-summary")
        val tenant = result.optJSONObject("tenant") ?: JSONObject()
        val stats = result.optJSONObject("statistics") ?: JSONObject()
        return TenantSummary(
            name = tenant.optString("name").ifBlank { result.optString("company").ifBlank { "Sua empresa" } },
            slug = tenant.optString("slug").ifBlank { result.optString("tenant_slug") },
            planName = tenant.optString("plan_name").ifBlank { "Não informado" },
            subscriptionStatus = tenant.optString("subscription_status").ifBlank { "unknown" },
            maxNumbers = tenant.optInt("max_numbers", 0).coerceAtLeast(0),
            activeNumbers = stats.optInt("active_numbers", 0).coerceAtLeast(0),
            contacts = stats.optInt("contacts", 0).coerceAtLeast(0),
            messagesLast30Days = stats.optInt("messages_last_30_days", 0).coerceAtLeast(0)
        )
    }

    suspend fun cachedConversations(status: String = "all", loadedLimit: Int = 20): List<ChatSummary> = withContext(Dispatchers.IO) {
        messageCache.conversations(conversationCacheKey(messageCacheKey(), status)).take(loadedLimit.coerceAtLeast(0))
    }

    suspend fun conversationPage(
        status: String = "all",
        limit: Int = 20,
        cursor: String? = null,
        query: String = ""
    ): ConversationPage {
        val safeStatus = status.takeIf { it in setOf("open", "unread", "closed", "archived", "all") }
            ?: throw ApiException(400, "Filtro de conversas inválido.")
        if (limit !in 1..120) throw ApiException(400, "Tamanho de página inválido.")
        val search = query.trim().take(120)
        val queryString = buildList {
            add("status=$safeStatus")
            add("limit=$limit")
            if (!cursor.isNullOrBlank()) add("cursor=" + URLEncoder.encode(cursor, "UTF-8"))
            if (search.isNotBlank()) add("q=" + URLEncoder.encode(search, "UTF-8"))
        }.joinToString("&")
        val result = request(settings.load().conversationsPath + "?" + queryString)
        val items = result.optJSONArray("data") ?: JSONArray()
        val conversations = (0 until items.length()).mapNotNull { i ->
            val row = items.optJSONObject(i) ?: return@mapNotNull null
            val unreadCount = row.optInt("unread_count", row.optInt("unread_count_total", 0))
            val manualUnread = row.optBoolean("manual_unread") ||
                (row.optBoolean("unread") && unreadCount == 0)
            ChatSummary(row.optString("id"), row.optString("name").ifBlank { row.optString("phone") },
                row.optString("phone"), row.optString("last_message"), row.optString("updated_at"),
                unreadCount, row.optBoolean("window_open", true),
                row.optBoolean("has_photo"), row.optString("photo_version"),
                row.optLong("read_through_id", 0L), manualUnread,
                row.optBoolean("archived") || row.optString("bucket") == "archived",
                row.optBoolean("pinned"))
        }.filter { it.id.isNotBlank() }
        val nextCursor = result.opt("next_cursor") as? String
        return ConversationPage(conversations, result.optBoolean("has_more", false), nextCursor)
    }

    suspend fun conversations(status: String = "all", loadedLimit: Int = 120): List<ChatSummary> = withContext(Dispatchers.IO) {
        val safeStatus = status.takeIf { it in setOf("open", "unread", "closed", "archived", "all") }
            ?: throw ApiException(400, "Filtro de conversas inválido.")
        val targetCount = loadedLimit.coerceIn(0, 600)
        val collected = mutableListOf<ChatSummary>()
        var cursor: String? = null
        var hasMore = targetCount > 0
        while (hasMore && collected.size < targetCount) {
            val pageSize = (targetCount - collected.size).coerceAtMost(50)
            val page = conversationPage(safeStatus, pageSize, cursor)
            if (page.conversations.isEmpty()) break
            collected += page.conversations
            hasMore = page.hasMore && !page.nextCursor.isNullOrBlank()
            cursor = page.nextCursor
        }
        val conversations = collected.distinctBy { it.id }
        messageCache.saveConversations(conversationCacheKey(stableMessageCacheKey(), safeStatus), conversations)
        conversations
    }

    suspend fun cacheLoadedConversations(status: String, conversations: List<ChatSummary>, loadedLimit: Int) =
        withContext(Dispatchers.IO) {
            val safeStatus = status.takeIf { it in setOf("open", "unread", "closed", "archived", "all") }
                ?: throw ApiException(400, "Filtro de conversas inválido.")
            messageCache.saveConversations(conversationCacheKey(stableMessageCacheKey(), safeStatus),
                conversations.take(loadedLimit.coerceAtLeast(0)))
        }

    private fun conversationCacheKey(accountKey: String, status: String): String =
        "$accountKey|conversation-list:${status.takeIf { it in setOf("open", "unread", "closed", "archived", "all") } ?: "open"}"

    suspend fun updateConversation(conversationId: String, operation: String, displayName: String? = null) {
        val allowed = setOf("archive", "unarchive", "rename", "unread", "pin", "unpin")
        if (operation !in allowed) throw ApiException(400, "Ação de conversa inválida.")
        if (operation == "rename" && displayName.isNullOrBlank())
            throw ApiException(400, "Informe um nome para o contato.")
        val id = URLEncoder.encode(conversationId, "UTF-8")
        val base = settings.load().conversationsPath.trimEnd('/')
        val body = JSONObject().put("operation", operation)
        if (operation == "rename") body.put("display_name", displayName!!.trim())
        request("$base/$id/actions", "POST", body)
    }

    private fun messageCacheKey(): String {
        val token = session.read() ?: throw ApiException(401, "Faça login novamente.")
        session.readCacheScope()?.takeIf { it.isNotBlank() }?.let { return it }
        return legacyMessageCacheKey(token)
    }

    private fun legacyMessageCacheKey(token: String): String =
        java.security.MessageDigest.getInstance("SHA-256")
            .digest(token.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    /** Migrates existing token-keyed SQLite data once, so an expired token doesn't cold-start the chat. */
    private suspend fun stableMessageCacheKey(): String {
        session.readCacheScope()?.takeIf { it.isNotBlank() }?.let { return it }
        val token = session.read() ?: throw ApiException(401, "Faça login novamente.")
        val oldKey = legacyMessageCacheKey(token)
        return try {
            val identity = request("me")
            val tenant = identity.optString("tenant_slug")
                .ifBlank { identity.optString("company").ifBlank { "default" } }
            val cfg = settings.load().normalized()
            val scope = java.security.MessageDigest.getInstance("SHA-256")
                .digest("${cfg.baseUrl.lowercase()}|${cfg.apiPrefix}|${cfg.workspace}|$tenant".toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
            messageCache.rekeyAccount(oldKey, scope)
            session.save(token, scope)
            scope
        } catch (_: Exception) {
            oldKey
        }
    }

    fun clearMessageCache() = messageCache.clearAll()

    private fun orderMessages(messages: List<ChatMessage>): List<ChatMessage> =
        messages.distinctBy { it.id }.sortedWith(
            compareBy<ChatMessage> { it.contextOnly }
                .thenBy { it.id.toLongOrNull() ?: Long.MAX_VALUE }
        )

    suspend fun cachedLatestMessages(conversationId: String): MessagePage = withContext(Dispatchers.IO) {
        val key = messageCacheKey()
        val page = messageCache.latest(key, conversationId)
        val pending = reconcilePendingCache(key, conversationId, page.messages,
            messageCache.pending(key, conversationId))
        MessagePage(orderMessages(page.messages + pending), page.hasMore)
    }

    private fun pendingMatchesRemote(pending: ChatMessage, remote: ChatMessage): Boolean =
        pending.isPending && pending.direction == "outbound" && remote.direction == "outbound" &&
            pending.serverMessageId.isNotBlank() &&
            (pending.serverMessageId == remote.id || pending.serverMessageId == remote.serverMessageId)

    private fun reconcilePendingCache(
        accountKey: String,
        conversationId: String,
        remoteMessages: List<ChatMessage>,
        pendingMessages: List<ChatMessage>
    ): List<ChatMessage> {
        val resolved = pendingMessages.filter { pending ->
            remoteMessages.any { remote -> pendingMatchesRemote(pending, remote) }
        }
        resolved.forEach { messageCache.removePending(accountKey, conversationId, it.id) }
        val resolvedIds = resolved.mapTo(mutableSetOf()) { it.id }
        return pendingMessages.filterNot { it.id in resolvedIds }
    }

    suspend fun cachePendingMessage(conversationId: String, message: ChatMessage) = withContext(Dispatchers.IO) {
        messageCache.savePending(messageCacheKey(), conversationId, message)
    }

    suspend fun attachPendingMessageId(conversationId: String, localId: String, serverId: String) =
        withContext(Dispatchers.IO) {
            messageCache.attachPendingId(messageCacheKey(), conversationId, localId, serverId)
        }

    suspend fun removePendingMessage(conversationId: String, localId: String) = withContext(Dispatchers.IO) {
        messageCache.removePending(messageCacheKey(), conversationId, localId)
    }

    private fun messagesPath(conversationId: String): String {
        val id = URLEncoder.encode(conversationId, "UTF-8")
        return settings.load().messagesPath.replace("{id}", id)
    }

    suspend fun markConversationRead(conversationId: String): Long {
        val path = messagesPath(conversationId).trimEnd('/')
        if (!path.endsWith("/messages"))
            throw ApiException(400, "A rota de mensagens deve terminar em /messages para sincronizar a leitura.")
        return request(path.removeSuffix("/messages") + "/read", "POST", JSONObject())
            .optLong("read_through_id", 0L)
    }

    private fun firstNonBlank(row: JSONObject, vararg keys: String): String =
        keys.asSequence().map { row.optString(it).trim() }.firstOrNull { it.isNotBlank() }.orEmpty()

    private fun knownMediaType(value: String): String? = when (value.trim().lowercase()) {
        "image", "photo", "picture", "imagem", "foto" -> "image"
        "audio", "voice", "ptt", "voice_note", "áudio", "voz" -> "audio"
        "video", "vídeo", "clip", "gif", "animated_gif" -> "video"
        "sticker", "sticker_image", "figurinha", "figurinha_animada" -> "sticker"
        "document", "file", "attachment", "documento", "arquivo" -> "document"
        else -> null
    }

    private fun placeholderMediaType(text: String): String? {
        val match = Regex("^\\s*\\[(image|photo|video|gif|audio|sticker|document|file)\\]", RegexOption.IGNORE_CASE)
            .find(text) ?: return null
        return knownMediaType(match.groupValues[1])
    }

    private fun parseMessages(items: JSONArray): List<ChatMessage> =
        (0 until items.length()).mapNotNull { i ->
            val row = items.optJSONObject(i) ?: return@mapNotNull null
            val media = row.optJSONObject("media")
            val mime = firstNonBlank(row, "media_mime", "mime_type", "mimetype", "mime")
                .ifBlank { media?.let { firstNonBlank(it, "media_mime", "mime_type", "mimetype", "mime") }.orEmpty() }
            val text = firstNonBlank(row, "text", "caption")
            val rawType = firstNonBlank(row, "type", "message_type", "media_type")
            val type = knownMediaType(rawType) ?: placeholderMediaType(text) ?: rawType.ifBlank { "text" }
            val mediaId = firstNonBlank(row, "media_id").ifBlank { media?.optString("id").orEmpty() }
            val explicitHasMedia = row.optBoolean("has_media", false) ||
                row.optString("has_media").equals("1", ignoreCase = true) ||
                row.optString("has_media").equals("true", ignoreCase = true)
            val hasMedia = explicitHasMedia || mime.isNotBlank() || mediaId.isNotBlank() ||
                type in setOf("image", "audio", "video", "sticker", "document")
            val filename = firstNonBlank(row, "media_filename", "filename", "file_name")
                .ifBlank { media?.let { firstNonBlank(it, "filename", "file_name", "name") }.orEmpty() }
            val reactionsJson = row.optJSONArray("reactions") ?: JSONArray()
            val reactions = (0 until reactionsJson.length()).mapNotNull { index ->
                val reaction = reactionsJson.optJSONObject(index) ?: return@mapNotNull null
                val emoji = reaction.optString("emoji").trim()
                if (emoji.isBlank()) null else MessageReaction(
                    emoji = emoji,
                    count = reaction.optInt("count", 1).coerceAtLeast(1),
                    mine = reaction.optBoolean("mine", false)
                )
            }
            row.optString("id").takeIf { it.isNotBlank() }?.let { id ->
                ChatMessage(id, text, row.optString("direction"), row.optString("created_at"),
                    row.optString("status"), type, hasMedia, mime, filename,
                    serverMessageId = row.optString("whatsapp_id"),
                    reactions = reactions,
                    reactionTargetId = row.optString("reaction_target_id"),
                    reactionTargetVisible = row.optBoolean("reaction_target_visible", false),
                    contextOnly = row.optBoolean("context_only", false))
            }
        }

    suspend fun latestMessages(conversationId: String): MessagePage = withContext(Dispatchers.IO) {
        var key = messageCacheKey()
        val result = request(messagesPath(conversationId) + "?limit=${LocalMessageCache.PAGE_SIZE}")
        key = stableMessageCacheKey()
        val raw = parseMessages(result.optJSONArray("data") ?: JSONArray())
        val contextMessages = raw.filter { it.contextOnly }
        val normalMessages = raw.filterNot { it.contextOnly }
        val pageMessages = normalMessages.takeLast(LocalMessageCache.PAGE_SIZE)
        messageCache.save(key, conversationId, pageMessages)
        messageCache.save(key, conversationId, contextMessages)
        val serverHasMore = result.optBoolean("has_more", normalMessages.size > LocalMessageCache.PAGE_SIZE)
        messageCache.setHasMore(key, conversationId, serverHasMore)
        val page = messageCache.latest(key, conversationId)
        val pending = reconcilePendingCache(key, conversationId, page.messages + contextMessages,
            messageCache.pending(key, conversationId))
        MessagePage(orderMessages(page.messages + contextMessages + pending),
            serverHasMore || page.hasMore, result.optBoolean("window_open", true))
    }

    suspend fun olderMessages(conversationId: String, beforeId: String): MessagePage =
        withContext(Dispatchers.IO) {
            var key = messageCacheKey()
            val cached = messageCache.before(key, conversationId, beforeId)
            if (cached.messages.isNotEmpty()) return@withContext MessagePage(cached.messages, cached.hasMore)
            try {
                val path = messagesPath(conversationId) + "?limit=${LocalMessageCache.PAGE_SIZE}&before_id=" +
                    URLEncoder.encode(beforeId, "UTF-8")
                val result = request(path)
                key = stableMessageCacheKey()
                val raw = parseMessages(result.optJSONArray("data") ?: JSONArray())
                val contextMessages = raw.filter { it.contextOnly }
                val before = beforeId.toLongOrNull() ?: Long.MAX_VALUE
                val older = raw.filterNot { it.contextOnly }
                    .filter { (it.id.toLongOrNull() ?: Long.MAX_VALUE) < before }
                    .sortedBy { it.id.toLongOrNull() ?: Long.MAX_VALUE }
                if (older.isEmpty()) {
                    messageCache.setHasMore(key, conversationId, false)
                    return@withContext MessagePage(orderMessages(contextMessages), false)
                }
                val pageMessages = older.takeLast(LocalMessageCache.PAGE_SIZE)
                messageCache.save(key, conversationId, pageMessages)
                messageCache.save(key, conversationId, contextMessages)
                val serverHasMore = result.optBoolean("has_more", older.size > LocalMessageCache.PAGE_SIZE)
                messageCache.setHasMore(key, conversationId, serverHasMore)
                MessagePage(orderMessages(pageMessages + contextMessages), serverHasMore,
                    result.optBoolean("window_open", true))
            } catch (e: Exception) {
                if (cached.messages.isNotEmpty()) MessagePage(cached.messages, cached.hasMore)
                else throw e
            }
        }

    /** Fetches only new rows plus statuses for the currently loaded window and pending sends. */
    suspend fun syncMessages(
        conversationId: String,
        afterId: String,
        statusIds: List<String>,
        pendingIds: Set<String>
    ): MessageSync = withContext(Dispatchers.IO) {
        var key = messageCacheKey()
        val after = afterId.toLongOrNull() ?: 0L
        val storedPending = messageCache.pending(key, conversationId)
        val allPendingIds = pendingIds + storedPending.map { it.serverMessageId }.filter { it.isNotBlank() }
        val pendingWhatsAppIds = allPendingIds.asSequence()
            .filter { it.isNotBlank() && it.toLongOrNull() == null }
            .distinct().take(50).toList()
        val numericBudget = (50 - pendingWhatsAppIds.size).coerceAtLeast(0)
        val ids = allPendingIds.asSequence().mapNotNull { it.toLongOrNull() }
            .plus(statusIds.asSequence().mapNotNull { it.toLongOrNull() })
            .distinct().take(numericBudget).toList()
        val includedWhatsAppIds = pendingWhatsAppIds.take((50 - ids.size).coerceAtLeast(0))
        val query = buildString {
            append("?after_id=").append(after)
            if (ids.isNotEmpty()) append("&ids=").append(ids.joinToString(","))
            if (includedWhatsAppIds.isNotEmpty())
                append("&wamids=").append(URLEncoder.encode(includedWhatsAppIds.joinToString(","), "UTF-8"))
        }
        val result = request(messagesPath(conversationId) + query)
        key = stableMessageCacheKey()
        val all = parseMessages(result.optJSONArray("data") ?: JSONArray())
        val include = ids.map { it.toString() }.toSet()
        val includeWhatsAppIds = includedWhatsAppIds.toSet()
        val changed = all.filter { message ->
            if (message.contextOnly) true else {
                val id = message.id.toLongOrNull()
                id != null && (id > after || message.id in include ||
                    message.serverMessageId in includeWhatsAppIds)
            }
        }
        reconcilePendingCache(key, conversationId, changed, storedPending)
        messageCache.save(key, conversationId, changed)
        MessageSync(orderMessages(changed), result.optBoolean("window_open", true))
    }

    /** Baixa mídia de uma mensagem pelo endpoint móvel autenticado e guarda no cache privado do app. */
    suspend fun downloadMedia(messageId: String, filename: String, expectedMime: String): MediaAttachment =
        withContext(Dispatchers.IO) {
            val id = messageId.takeIf { it.length in 1..18 && it.all(Char::isDigit) && it.any { c -> c != '0' } }
                ?: throw ApiException(400, "Identificador de mídia inválido.")
            val cfg = settings.load().normalized()
            cfg.validate()?.let { throw ApiException(400, "Configurações: $it") }
            val template = cfg.mediaPath.trim('/')
            val encodedId = URLEncoder.encode(id, "UTF-8")
            val path = if (template.contains("{id}")) template.replace("{id}", encodedId)
                else template.trimEnd('/') + "/" + encodedId
            val cacheDir = File(session.appContext.cacheDir, "whatsapp_media")
            if (!cacheDir.exists() && !cacheDir.mkdirs())
                throw ApiException(500, "Não foi possível preparar o cache privado de mídia.")
            val cached = File(cacheDir, "message_$id.media")
            if (cached.isFile && cached.length() > 0L) {
                cached.setLastModified(System.currentTimeMillis())
                trimMediaCache(cacheDir, cached)
                return@withContext MediaAttachment(cached, expectedMime, filename)
            }

            val token = session.read() ?: throw ApiException(401, "Faça login novamente.")
            val request = Request.Builder().url(cfg.endpoint(path))
                .header("Accept", "image/*,audio/*,video/*,application/pdf,application/octet-stream")
                .header("Authorization", "Bearer $token").get().build()
            client(cfg).newCall(request).execute().use { response ->
                if (response.code in 300..399) {
                    throw ApiException(response.code, "A rota da mídia redirecionou para ${safeLocation(response.header("Location"))}.")
                }
                if (!response.isSuccessful) {
                    val raw = response.body?.string().orEmpty().take(1000)
                    val detail = try { JSONObject(raw).optString("error").ifBlank { "Erro HTTP ${response.code}" } }
                        catch (_: Exception) { "Erro HTTP ${response.code}" }
                    throw ApiException(response.code, detail.take(260))
                }
                val body = response.body ?: throw ApiException(502, "A resposta da mídia veio vazia.")
                if (body.contentLength() > maxMediaBytes)
                    throw ApiException(413, "O arquivo excede o limite de 32 MB.")
                val headerMime = response.header("Content-Type").orEmpty().substringBefore(';').trim()
                val fallbackMime = expectedMime.takeIf { Regex("^[A-Za-z0-9.+-]+/[A-Za-z0-9.+-]+$").matches(it) }
                    ?: "application/octet-stream"
                val mime = headerMime.takeIf { Regex("^[A-Za-z0-9.+-]+/[A-Za-z0-9.+-]+$").matches(it) }
                    ?: fallbackMime
                val temp = File.createTempFile("media_${id}_", ".part", cacheDir)
                try {
                    var total = 0L
                    body.byteStream().use { input ->
                        FileOutputStream(temp).buffered().use { output ->
                            val buffer = ByteArray(16 * 1024)
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                total += count
                                if (total > maxMediaBytes) throw ApiException(413, "O arquivo excede o limite de 32 MB.")
                                output.write(buffer, 0, count)
                            }
                        }
                    }
                    if (total == 0L) throw ApiException(502, "O arquivo de mídia veio vazio.")
                    cached.delete()
                    if (!temp.renameTo(cached)) throw ApiException(500, "Não foi possível salvar a mídia no cache privado.")
                    trimMediaCache(cacheDir, cached)
                    MediaAttachment(cached, mime, filename)
                } catch (e: Exception) {
                    temp.delete()
                    throw e
                }
            }
        }

    /** Baixa a foto do contato pelo endpoint autenticado e usa cache privado versionado. */
    suspend fun downloadContactPhoto(conversationId: String, photoVersion: String): File? =
        withContext(Dispatchers.IO) {
            if (!Regex("^[1-9][0-9]*-[0-9]{7,20}$").matches(conversationId))
                throw ApiException(400, "Conversa inválida para carregar a foto.")
            val cfg = settings.load().normalized()
            cfg.validate()?.let { throw ApiException(400, "Configurações: $it") }
            val token = session.read() ?: throw ApiException(401, "Faça login novamente.")
            val key = java.security.MessageDigest.getInstance("SHA-256")
                .digest("$token:$conversationId:$photoVersion".toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
            val cacheDir = File(session.appContext.cacheDir, "contact_photos")
            if (!cacheDir.exists() && !cacheDir.mkdirs())
                throw ApiException(500, "Não foi possível preparar o cache de fotos.")
            val cached = File(cacheDir, "contact_$key.img")
            if (cached.isFile && cached.length() > 0L) {
                cached.setLastModified(System.currentTimeMillis())
                return@withContext cached
            }
            val path = "contacts/$conversationId/photo"
            val request = Request.Builder().url(cfg.endpoint(path))
                .header("Accept", "image/jpeg,image/png,image/webp")
                .header("Authorization", "Bearer $token").get().build()
            client(cfg).newCall(request).execute().use { response ->
                if (response.code == 404) return@withContext null
                if (response.code in 300..399)
                    throw ApiException(response.code, "A rota da foto redirecionou para ${safeLocation(response.header("Location"))}.")
                if (!response.isSuccessful) {
                    val raw = response.body?.string().orEmpty().take(1000)
                    val detail = try { JSONObject(raw).optString("error").ifBlank { "Erro HTTP ${response.code}" } }
                        catch (_: Exception) { "Erro HTTP ${response.code}" }
                    throw ApiException(response.code, detail.take(260))
                }
                val mime = response.header("Content-Type").orEmpty().substringBefore(';').trim().lowercase()
                if (mime !in setOf("image/jpeg", "image/png", "image/webp"))
                    throw ApiException(502, "A API retornou um formato de foto inválido.")
                val body = response.body ?: throw ApiException(502, "A resposta da foto veio vazia.")
                if (body.contentLength() > 2L * 1024L * 1024L)
                    throw ApiException(413, "A foto excede o limite permitido.")
                val temp = File.createTempFile("contact_${key}_", ".part", cacheDir)
                try {
                    var total = 0L
                    body.byteStream().use { input ->
                        FileOutputStream(temp).buffered().use { output ->
                            val buffer = ByteArray(8 * 1024)
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                total += count
                                if (total > 2L * 1024L * 1024L)
                                    throw ApiException(413, "A foto excede o limite permitido.")
                                output.write(buffer, 0, count)
                            }
                        }
                    }
                    if (total == 0L) throw ApiException(502, "A foto do contato veio vazia.")
                    if (!temp.renameTo(cached)) throw ApiException(500, "Não foi possível salvar a foto em cache.")
                    cacheDir.listFiles()?.filter { it.isFile && it.name.startsWith("contact_") }
                        ?.sortedByDescending { it.lastModified() }?.drop(100)?.forEach { it.delete() }
                    cached
                } catch (e: Exception) {
                    temp.delete()
                    throw e
                }
            }
        }

    private fun trimMediaCache(directory: File, keep: File) {
        val files = directory.listFiles()?.filter { it.isFile && it.name.endsWith(".media") }
            ?.sortedBy { it.lastModified() } ?: return
        var total = files.sumOf { it.length() } + (directory.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".thumb.jpg") }?.sumOf { it.length() } ?: 0L)
        for (file in files) {
            if (total <= maxMediaCacheBytes) break
            if (file.absolutePath == keep.absolutePath) continue
            val size = file.length()
            if (file.delete()) {
                total -= size
                val thumbnail = File(directory, file.name.removeSuffix(".media") + ".thumb.jpg")
                val thumbnailSize = thumbnail.length()
                if (thumbnail.delete()) total -= thumbnailSize
            }
        }
    }

    suspend fun createConversation(phone: String): String {
        val result = request(settings.load().createPath, "POST", JSONObject().put("phone", phone))
        return result.optString("id").takeIf { it.isNotBlank() }
            ?: throw ApiException(502, "A API não retornou o ID da conversa.")
    }

    suspend fun send(conversationId: String, text: String): MessageSendReceipt {
        val id = URLEncoder.encode(conversationId, "UTF-8")
        val result = request(settings.load().sendPath.replace("{id}", id), "POST", JSONObject().put("text", text))
        return MessageSendReceipt(result.optString("id").takeIf { it.isNotBlank() }
            ?: throw ApiException(502, "A API não retornou o ID da mensagem."), result.optString("status"))
    }

    suspend fun templates(conversationId: String): List<MessageTemplate> = withContext(Dispatchers.IO) {
        val cfg = settings.load()
        val accountId = conversationId.substringBefore('-').toLongOrNull()
            ?: throw ApiException(400, "Conversa inválida para carregar templates.")
        val path = cfg.templatesPath + "?account_id=" + accountId
        val rows = request(path).optJSONArray("data") ?: JSONArray()
        (0 until rows.length()).mapNotNull { index ->
            val row = rows.optJSONObject(index) ?: return@mapNotNull null
            val languageValue = row.opt("language")
            val language = when (languageValue) {
                is JSONObject -> languageValue.optString("code")
                else -> languageValue?.toString().orEmpty()
            }
            val name = row.optString("name").trim()
            if (name.isBlank() || language.isBlank()) return@mapNotNull null
            MessageTemplate(name, language, row.optString("category"), row.optString("header"),
                row.optString("body"), row.optInt("header_variables"), row.optInt("variables"))
        }
    }

    suspend fun sendTemplate(
        conversationId: String,
        template: MessageTemplate,
        bodyParameters: List<String>,
        headerParameters: List<String>
    ): MessageSendReceipt {
        val encodedId = URLEncoder.encode(conversationId, "UTF-8")
        val path = settings.load().templateSendPath.replace("{id}", encodedId)
        val body = JSONObject().put("name", template.name).put("language", template.language)
            .put("parameters", JSONArray(bodyParameters)).put("header_parameters", JSONArray(headerParameters))
        val result = request(path, "POST", body)
        return MessageSendReceipt(result.optString("id").takeIf { it.isNotBlank() }
            ?: throw ApiException(502, "A API não retornou o ID da mensagem."), result.optString("status"))
    }

    suspend fun registerDevice(fcmToken: String) {
        request(settings.load().pushPath, "POST",
            JSONObject().put("platform", "android").put("fcm_token", fcmToken))
    }

    suspend fun logout() {
        try { request(settings.load().logoutPath, "POST") } finally { session.clear() }
    }
}
