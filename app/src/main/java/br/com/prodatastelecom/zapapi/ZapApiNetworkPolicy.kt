package br.com.prodatastelecom.zapapi

import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException

/** Allowlist applied to every app-owned OkHttp request before any bytes are sent. */
internal object ZapApiNetworkPolicy {
    fun allows(url: HttpUrl): Boolean =
        url.isHttps && url.host == ServerConfig.OFFICIAL_HOST && url.port == 443 &&
            url.encodedPath.startsWith("/${ServerConfig.OFFICIAL_API_PREFIX}/")

    fun requireAllowed(url: HttpUrl) {
        if (!allows(url)) throw IOException("Blocked request outside https://zapapi.inf.br/mobile-api/v1.")
    }
}

internal class ZapApiHostGuard : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        ZapApiNetworkPolicy.requireAllowed(chain.request().url)
        return chain.proceed(chain.request())
    }
}
