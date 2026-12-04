package br.com.prodatastelecom.zapapi

import android.content.Context
import java.net.URI

data class ServerConfig(
    val baseUrl: String = BuildConfig.PLATFORM_BASE_URL,
    val apiPrefix: String = "mobile-api/v1",
    val loginPath: String = "auth/login",
    val conversationsPath: String = "conversations",
    val messagesPath: String = "conversations/{id}/messages",
    val sendPath: String = "conversations/{id}/messages",
    val conversationActionPath: String = "conversations/{id}/actions",
    val templatesPath: String = "templates",
    val templateSendPath: String = "conversations/{id}/templates",
    val createPath: String = "conversations",
    val contactsPath: String = "contacts",
    val mediaPath: String = "media/{id}",
    val mediaSendPath: String = "conversations/{id}/media",
    val pushPath: String = "devices",
    val logoutPath: String = "auth/logout",
    val workspace: String = "",
    val connectionTimeoutSeconds: String = "20",
    val readTimeoutSeconds: String = "30",
    val forceHttps: Boolean = true,
    val debugMode: Boolean = false
) {
    companion object {
        const val OFFICIAL_BASE_URL = "https://zapapi.inf.br"
        const val OFFICIAL_HOST = "zapapi.inf.br"
        const val OFFICIAL_API_PREFIX = "mobile-api/v1"
        private val OFFICIAL_ROUTES = mapOf(
            "loginPath" to "auth/login",
            "conversationsPath" to "conversations",
            "messagesPath" to "conversations/{id}/messages",
            "sendPath" to "conversations/{id}/messages",
            "templatesPath" to "templates",
            "templateSendPath" to "conversations/{id}/templates",
            "createPath" to "conversations",
            "contactsPath" to "contacts",
            "mediaPath" to "media/{id}",
            "mediaSendPath" to "conversations/{id}/media",
            "pushPath" to "devices",
            "logoutPath" to "auth/logout"
        )
    }

    /** O cliente mobile só pode enviar credenciais ao host e contrato oficial. */
    fun validate(): String? {
        val uri = try { URI(baseUrl.trim()) } catch (_: Exception) { return "URL base inválida." }
        val allowedBasePaths = setOf("", "/", "/$OFFICIAL_API_PREFIX", "/$OFFICIAL_API_PREFIX/")
        if (uri.scheme?.lowercase() != "https" || uri.host?.lowercase() != OFFICIAL_HOST ||
            uri.port !in setOf(-1, 443) || uri.userInfo != null || uri.query != null ||
            uri.fragment != null || uri.path !in allowedBasePaths)
            return "O servidor deve ser https://zapapi.inf.br (API móvel oficial)."
        if (apiPrefix.trim('/') != OFFICIAL_API_PREFIX)
            return "O prefixo oficial é /mobile-api/v1."
        val routeValues = listOf(loginPath, conversationsPath, messagesPath, sendPath, conversationActionPath, templatesPath,
            templateSendPath, createPath, contactsPath, mediaPath, mediaSendPath, pushPath, logoutPath)
        val officialRouteValues = listOf("auth/login", "conversations", "conversations/{id}/messages",
            "conversations/{id}/messages", "conversations/{id}/actions", "templates", "conversations/{id}/templates",
            "conversations", "contacts", "media/{id}", "conversations/{id}/media", "devices", "auth/logout")
        if (routeValues != officialRouteValues)
            return "As rotas da API são fixas e devem seguir o contrato oficial do ZapApi."
        if (workspace.isNotBlank())
            return "O tenant é definido pela sessão autenticada, não por um workspace enviado pelo app."
        if (connectionTimeoutSeconds.toIntOrNull() !in 5..120 || readTimeoutSeconds.toIntOrNull() !in 5..120)
            return "Os timeouts devem estar entre 5 e 120 segundos."
        return null
    }

    /** Ignora configurações legadas e mantém toda chamada sob o contrato mobile oficial. */
    fun normalized(): ServerConfig = copy(
        baseUrl = OFFICIAL_BASE_URL,
        apiPrefix = OFFICIAL_API_PREFIX,
        loginPath = OFFICIAL_ROUTES.getValue("loginPath"),
        conversationsPath = OFFICIAL_ROUTES.getValue("conversationsPath"),
        messagesPath = OFFICIAL_ROUTES.getValue("messagesPath"),
        sendPath = OFFICIAL_ROUTES.getValue("sendPath"),
        templatesPath = OFFICIAL_ROUTES.getValue("templatesPath"),
        templateSendPath = OFFICIAL_ROUTES.getValue("templateSendPath"),
        createPath = OFFICIAL_ROUTES.getValue("createPath"),
        contactsPath = OFFICIAL_ROUTES.getValue("contactsPath"),
        mediaPath = OFFICIAL_ROUTES.getValue("mediaPath"),
        mediaSendPath = OFFICIAL_ROUTES.getValue("mediaSendPath"),
        pushPath = OFFICIAL_ROUTES.getValue("pushPath"),
        logoutPath = OFFICIAL_ROUTES.getValue("logoutPath"),
        workspace = ""
    )

    fun endpoint(path: String): String {
        val safe = normalized()
        val relative = path.trimStart('/')
        require(relative.isNotBlank() && !relative.startsWith("http", ignoreCase = true) &&
            relative.split('/', '?', '&', '=').none { it == "." || it == ".." }) {
            "A rota deve ser relativa ao contrato mobile oficial."
        }
        return "${safe.baseUrl}/${safe.apiPrefix}/$relative"
    }
}

class ServerConfigStore(context: Context) {
    private val prefs = context.getSharedPreferences("ponte_mobile_server", Context.MODE_PRIVATE)

    /** Pins old installations to the official endpoint; returns true when session scope changed. */
    fun migrateToOfficialServer(): Boolean {
        val stored = loadStored()
        val canonical = stored.normalized()
        val sessionScopeChanged = stored.validate() != null
        if (stored != canonical) saveUnchecked(canonical)
        return sessionScopeChanged
    }

    private fun loadStored(): ServerConfig {
        val defaults = ServerConfig()
        return ServerConfig(
            baseUrl = prefs.getString("baseUrl", defaults.baseUrl) ?: defaults.baseUrl,
            apiPrefix = prefs.getString("apiPrefix", defaults.apiPrefix) ?: defaults.apiPrefix,
            loginPath = prefs.getString("loginPath", defaults.loginPath) ?: defaults.loginPath,
            conversationsPath = prefs.getString("conversationsPath", defaults.conversationsPath) ?: defaults.conversationsPath,
            messagesPath = prefs.getString("messagesPath", defaults.messagesPath) ?: defaults.messagesPath,
            sendPath = prefs.getString("sendPath", defaults.sendPath) ?: defaults.sendPath,
            conversationActionPath = prefs.getString("conversationActionPath", defaults.conversationActionPath) ?: defaults.conversationActionPath,
            templatesPath = prefs.getString("templatesPath", defaults.templatesPath) ?: defaults.templatesPath,
            templateSendPath = prefs.getString("templateSendPath", defaults.templateSendPath) ?: defaults.templateSendPath,
            createPath = prefs.getString("createPath", defaults.createPath) ?: defaults.createPath,
            contactsPath = prefs.getString("contactsPath", defaults.contactsPath) ?: defaults.contactsPath,
            mediaPath = prefs.getString("mediaPath", defaults.mediaPath) ?: defaults.mediaPath,
            mediaSendPath = prefs.getString("mediaSendPath", defaults.mediaSendPath) ?: defaults.mediaSendPath,
            pushPath = prefs.getString("pushPath", defaults.pushPath) ?: defaults.pushPath,
            logoutPath = prefs.getString("logoutPath", defaults.logoutPath) ?: defaults.logoutPath,
            workspace = prefs.getString("workspace", defaults.workspace) ?: defaults.workspace,
            connectionTimeoutSeconds = prefs.getString("connectionTimeoutSeconds", defaults.connectionTimeoutSeconds) ?: defaults.connectionTimeoutSeconds,
            readTimeoutSeconds = prefs.getString("readTimeoutSeconds", defaults.readTimeoutSeconds) ?: defaults.readTimeoutSeconds,
            forceHttps = prefs.getBoolean("forceHttps", true),
            debugMode = prefs.getBoolean("debugMode", false)
        )
    }

    fun load(): ServerConfig = loadStored().normalized()

    fun save(config: ServerConfig) {
        val error = config.validate()
        require(error == null) { error ?: "Configuração inválida." }
        saveUnchecked(config.normalized())
    }

    private fun saveUnchecked(safe: ServerConfig) {
        prefs.edit()
            .putString("baseUrl", safe.baseUrl)
            .putString("apiPrefix", safe.apiPrefix)
            .putString("loginPath", safe.loginPath)
            .putString("conversationsPath", safe.conversationsPath)
            .putString("messagesPath", safe.messagesPath)
            .putString("sendPath", safe.sendPath)
            .putString("templatesPath", safe.templatesPath)
            .putString("templateSendPath", safe.templateSendPath)
            .putString("createPath", safe.createPath)
            .putString("contactsPath", safe.contactsPath)
            .putString("mediaPath", safe.mediaPath)
            .putString("mediaSendPath", safe.mediaSendPath)
            .putString("pushPath", safe.pushPath)
            .putString("logoutPath", safe.logoutPath)
            .putString("workspace", safe.workspace)
            .putString("connectionTimeoutSeconds", safe.connectionTimeoutSeconds)
            .putString("readTimeoutSeconds", safe.readTimeoutSeconds)
            .putBoolean("forceHttps", safe.forceHttps)
            .putBoolean("debugMode", safe.debugMode)
            .apply()
    }

    fun reset() { prefs.edit().clear().apply() }
}
