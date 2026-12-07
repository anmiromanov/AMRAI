package com.amrai.agent.clients

import com.intellij.openapi.diagnostic.Logger
import com.intellij.util.net.ssl.CertificateManager
import com.amrai.settings.advanced.AdvancedSettings
import com.amrai.settings.advanced.AdvancedSettingsState
import com.amrai.settings.configuration.ConfigurationSettings
import io.ktor.client.*
import io.ktor.client.call.*
import io.ktor.client.engine.apache5.*
import io.ktor.client.plugins.*
import io.ktor.client.plugins.api.*
import io.ktor.client.plugins.logging.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.util.*
import io.ktor.utils.io.*
import kotlinx.io.readByteArray
import org.apache.hc.client5.http.auth.AuthScope
import org.apache.hc.client5.http.auth.UsernamePasswordCredentials
import org.apache.hc.client5.http.impl.async.HttpAsyncClientBuilder
import org.apache.hc.client5.http.impl.auth.BasicCredentialsProvider
import org.apache.hc.client5.http.impl.routing.DefaultProxyRoutePlanner
import org.apache.hc.core5.http.HttpHost
import java.net.Proxy
import java.util.Collections
import java.util.WeakHashMap

/**
 * Provides configured Ktor HttpClient instances with proxy support for Agent mode.
 */
object HttpClientProvider {

    private val logger = Logger.getInstance(HttpClientProvider::class.java)

    /**
     * Bodies of failed responses keyed by the response they belong to. The SSE plugin throws
     * before the body reaches Koog, so without this cache the provider's actual error message
     * (`Missing reasoning_content ...`, `Invalid tool_call_id ...`) is lost and only the generic
     * Ktor "Expected status code 200" text survives.
     *
     * Entries are consumed (removed) by [recordedFailedResponseBody] so that error bodies are not
     * retained after the message has been extracted. The weak keys additionally let the GC drop
     * entries for responses that are no longer referenced without an explicit read.
     */
    private val failedResponseBodies = Collections.synchronizedMap(WeakHashMap<HttpResponse, String>())

    private val failedResponseBodyKey = AttributeKey<String>("AmraiFailedResponseBody")

    /**
     * Ktor's SSE plugin throws on a non-2xx status before the body is handed to the caller. This
     * plugin snapshots the failed response (which keeps the body readable) and remembers its text
     * so [extractDetailedErrorMessage] can surface the provider's message.
     */
    @OptIn(InternalAPI::class)
    private val failedResponseBodySaving = createClientPlugin("FailedResponseBodySaving") {
        client.plugin(HttpSend).intercept { request ->
            val call = execute(request)
            if (call.response.status.isSuccess()) {
                return@intercept call
            }

            val savedCall = runCatching { call.save() }.getOrElse {
                logger.info("Failed to save response body for ${call.request.url}: ${it.message}")
                return@intercept call
            }
            // Read the saved raw content directly: bodyAsText() would run the receive pipeline,
            // and the SSE plugin would throw again because the request is still marked as SSE.
            val body = runCatching {
                savedCall.response.rawContent.readBuffer().readByteArray().toString(Charsets.UTF_8)
            }.getOrNull()
            if (body != null) {
                recordFailedResponseBody(savedCall.response, body)
            }
            savedCall
        }
    }

    /**
     * Creates a Ktor HttpClient configured with proxy settings from AdvancedSettings.
     * Supports both HTTP and SOCKS proxies with optional authentication.
     */
    fun createHttpClient(): HttpClient {
        val advancedSettings = AdvancedSettings.getCurrentState()
        val debugModeEnabled = ConfigurationSettings.getState().debugModeEnabled
        return HttpClient(Apache5) {
            install(failedResponseBodySaving)

            engine {
                configureProxy(advancedSettings)
            }

            install(HttpTimeout) {
                connectTimeoutMillis = advancedSettings.connectTimeout.toLong() * 1000
                requestTimeoutMillis = advancedSettings.readTimeout.toLong() * 1000
                socketTimeoutMillis = advancedSettings.readTimeout.toLong() * 1000
            }

            if (debugModeEnabled) {
                install(Logging) {
                    logger = object : io.ktor.client.plugins.logging.Logger {
                        override fun log(message: String) {
                            HttpClientProvider.logger.info("[KtorHTTP] $message")
                        }
                    }
                    level = LogLevel.ALL
                    sanitizeHeader { header ->
                        header.equals("Authorization", ignoreCase = true)
                            || header.equals("Proxy-Authorization", ignoreCase = true)
                            || header.equals("X-Api-Key", ignoreCase = true)
                            || header.equals("Api-Key", ignoreCase = true)
                    }
                }
            }
        }
    }

    /**
     * Installs failed-response body saving on an arbitrary client, mirroring
     * [createHttpClient]. Returns a new client; the plugin configuration is inherited by
     * clients derived from it through [HttpClient.config].
     */
    fun HttpClient.installFailedResponseBodySaving(): HttpClient = config {
        install(failedResponseBodySaving)
    }

    /**
     * Remembers the error body of [response] for [extractDetailedErrorMessage]. The entry is removed
     * once [recordedFailedResponseBody] reads it.
     */
    fun recordFailedResponseBody(response: HttpResponse, body: String) {
        failedResponseBodies[response] = body
        runCatching { response.call.attributes.put(failedResponseBodyKey, body) }
    }

    /**
     * Returns the body previously captured for [response] and removes it from the registry, so the
     * error text is retained only until it has been used. The lookup goes through the call
     * attributes too, because Ktor's SSE plugin wraps the failing response into a saved copy
     * before throwing; those attributes are shared with the original request and may outlive the
     * response identity, so they are cleared as well.
     */
    internal fun recordedFailedResponseBody(response: HttpResponse?): String? {
        if (response == null) return null

        val fromRegistry = failedResponseBodies.remove(response)

        val fromCallAttributes = runCatching {
            response.call.attributes.getOrNull(failedResponseBodyKey)
        }.getOrNull()
        if (fromCallAttributes != null) {
            runCatching { response.call.attributes.remove(failedResponseBodyKey) }
        }

        return fromRegistry ?: fromCallAttributes
    }

    private fun Apache5EngineConfig.configureProxy(settings: AdvancedSettingsState) {
        val proxyHost = settings.proxyHost
        val proxyPort = settings.proxyPort

        if (proxyHost.isBlank() || proxyPort == 0) {
            logger.info("No proxy configured for Agent mode")
            customizeClient {
                sslContext = CertificateManager.getInstance().sslContext
            }
            return
        }

        logger.info("Configuring Agent mode with ${settings.proxyType} proxy: $proxyHost:$proxyPort")

        val proxy = createProxy(settings) ?: run {
            logger.warn("Invalid proxy type configured: ${settings.proxyType}")
            customizeClient {
                sslContext = CertificateManager.getInstance().sslContext
            }
            return
        }

        customizeClient {
            sslContext = CertificateManager.getInstance().sslContext

            setRoutePlanner(DefaultProxyRoutePlanner(proxy))

            if (settings.isProxyAuthSelected) {
                configureProxyAuthentication(settings, proxy, this)
            }
        }
    }

    private fun createProxy(settings: AdvancedSettingsState): HttpHost? {
        return when (settings.proxyType) {
            Proxy.Type.HTTP -> HttpHost("http", settings.proxyHost, settings.proxyPort)
            Proxy.Type.SOCKS -> HttpHost("socks", settings.proxyHost, settings.proxyPort)
            else -> null
        }
    }

    private fun configureProxyAuthentication(
        settings: AdvancedSettingsState,
        proxy: HttpHost,
        clientBuilder: HttpAsyncClientBuilder
    ) {
        val username = settings.proxyUsername ?: ""
        if (username.isNotBlank()) {
            logger.info("Configuring proxy authentication for user: $username")

            val credentialsProvider = BasicCredentialsProvider()
            credentialsProvider.setCredentials(
                AuthScope(proxy),
                UsernamePasswordCredentials(
                    username,
                    settings.proxyPassword?.toCharArray() ?: charArrayOf()
                )
            )

            clientBuilder.setDefaultCredentialsProvider(credentialsProvider)
        }
    }
}
