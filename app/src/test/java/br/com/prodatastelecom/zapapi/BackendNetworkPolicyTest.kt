package br.com.prodatastelecom.zapapi

import java.io.IOException
import java.lang.reflect.Proxy
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackendNetworkPolicyTest {
    @Test
    fun defaultContractTargetsOnlyTheOfficialMobileApi() {
        val config = ServerConfig()
        assertNull(config.validate())
        assertEquals(
            "https://zapapi.inf.br/mobile-api/v1/auth/login",
            config.endpoint("auth/login")
        )
        assertTrue(ZapApiNetworkPolicy.allows(
            "https://zapapi.inf.br/mobile-api/v1/conversations".toHttpUrl()
        ))
    }

    @Test
    fun rejectsAlternateHostsPrefixesAndClientSelectedTenants() {
        assertNotNull(ServerConfig(baseUrl = "https://graph.facebook.com").validate())
        assertNotNull(ServerConfig(baseUrl = "https://evil.example").validate())
        assertNotNull(ServerConfig(apiPrefix = "v1").validate())
        assertNotNull(ServerConfig(workspace = "another-tenant").validate())
        assertNotNull(ServerConfig(templatesPath = "v1/templates").validate())
        assertNotNull(ServerConfig(mediaSendPath = "v1/media").validate())
    }

    @Test
    fun legacyConfigurationNormalizesToTheOfficialHostAndRoutes() {
        val normalized = ServerConfig(
            baseUrl = "https://graph.facebook.com",
            apiPrefix = "v25.0",
            loginPath = "me",
            workspace = "another-tenant"
        ).normalized()

        assertEquals("https://zapapi.inf.br", normalized.baseUrl)
        assertEquals("mobile-api/v1", normalized.apiPrefix)
        assertEquals("auth/login", normalized.loginPath)
        assertEquals("", normalized.workspace)
    }

    @Test
    fun conversationActionsStayOnTheFixedMobileApiRoute() {
        val config = ServerConfig()
        assertNull(config.validate())
        assertEquals("conversations/{id}/actions", config.conversationActionPath)
        assertNotNull(ServerConfig(conversationActionPath = "https://evil.example/actions").validate())
    }

    @Test
    fun interceptorStopsMetaHostBeforeProceedingToTheNetwork() {
        val request = Request.Builder()
            .url("https://graph.facebook.com/v25.0/me")
            .build()
        var proceeded = false
        val chain = Proxy.newProxyInstance(
            Interceptor.Chain::class.java.classLoader,
            arrayOf(Interceptor.Chain::class.java)
        ) { _, method, _ ->
            when (method.name) {
                "request" -> request
                "proceed" -> {
                    proceeded = true
                    throw AssertionError("The blocked request reached the network chain")
                }
                else -> null
            }
        } as Interceptor.Chain

        var blocked = false
        try {
            ZapApiHostGuard().intercept(chain)
        } catch (_: IOException) {
            blocked = true
        }

        assertTrue("Meta host must be blocked", blocked)
        assertFalse("No request may be sent to Meta", proceeded)
    }

    @Test
    fun rejectsMetaGoogleAndNonMobileApiUrlsInTheAppOwnedClient() {
        val rejected = listOf(
            "https://graph.facebook.com/v25.0/me",
            "https://lookaside.fbsbx.com/media",
            "https://fcm.googleapis.com/v1/projects/example/messages:send",
            "https://zapapi.inf.br/v1/conversations",
            "https://evil.zapapi.inf.br/mobile-api/v1/conversations",
            "http://zapapi.inf.br/mobile-api/v1/conversations"
        )
        rejected.forEach { url ->
            assertFalse(url, ZapApiNetworkPolicy.allows(url.toHttpUrl()))
        }
    }
}
