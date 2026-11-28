package com.amrai.credentials

import com.intellij.credentialStore.CredentialAttributes
import com.intellij.credentialStore.generateServiceName
import com.intellij.ide.passwordSafe.PasswordSafe
import com.intellij.openapi.application.ApplicationManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.future.future
import kotlinx.coroutines.withContext
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap

object CredentialsStore {

    private val credentialsMap = ConcurrentHashMap<String, String>()

    /**
     * Synchronous read that never blocks the calling thread on a cold [PasswordSafe] lookup:
     * only the already warmed cache is consulted. Use [loadCredential] (or preload via [warmUp])
     * when the value may not be cached yet and the call happens off a background thread.
     */
    @JvmStatic
    fun getCredential(keyModel: CredentialKey): String? = getCachedCredential(keyModel)

    /**
     * Loads the credential, reading from [PasswordSafe] on [Dispatchers.IO] if it isn't cached yet.
     * Safe to call from coroutines running on the EDT; the calling thread is never blocked.
     */
    suspend fun loadCredential(keyModel: CredentialKey): String? = withContext(Dispatchers.IO) {
        getOrLoadCredential(keyModel)
    }

    /**
     * Java-friendly counterpart of [loadCredential] returning a [Future] so that Swing forms can
     * bridge it with `FutureCallback.nonBlockingGetUIThread`.
     */
    @JvmStatic
    fun loadCredentialAsync(keyModel: CredentialKey): CompletableFuture<String?> =
        GlobalScope.future(Dispatchers.IO) { loadCredential(keyModel) }

    /**
     * Returns the credential only if it is already present in the in-memory cache. Never touches
     * [PasswordSafe], so it is safe to call from the EDT (e.g. from `isModified()`).
     */
    @JvmStatic
    fun getCachedCredential(keyModel: CredentialKey): String? =
        credentialsMap[keyModel.value]?.takeIf { it.isNotEmpty() }

    /**
     * Populates the in-memory cache without blocking the calling thread, so that UI paths can rely
     * on [getCachedCredential].
     */
    fun warmUp(vararg keys: CredentialKey) {
        val uncached = keys.filter { !credentialsMap.containsKey(it.value) }
        if (uncached.isEmpty()) return
        ApplicationManager.getApplication().executeOnPooledThread {
            uncached.forEach { key -> runCatching { getOrLoadCredential(key) } }
        }
    }

    private fun getOrLoadCredential(keyModel: CredentialKey): String? =
        credentialsMap.getOrPut(keyModel.value) {
            PasswordSafe.instance.getPassword(
                CredentialAttributes(
                    generateServiceName("AMRAI", keyModel.value)
                )
            ) ?: ""
        }.takeIf { !it.isNullOrEmpty() }

    fun setCredential(keyModel: CredentialKey, password: String?) {
        val prevPassword = credentialsMap[keyModel.value]
        credentialsMap[keyModel.value] = password.orEmpty()

        if (prevPassword != password) {
            val credentialAttributes =
                CredentialAttributes(generateServiceName("AMRAI", keyModel.value))
            PasswordSafe.instance.setPassword(credentialAttributes, password)
        }
    }

    fun isCredentialSet(keyModel: CredentialKey): Boolean = !getCachedCredential(keyModel).isNullOrEmpty()

    sealed class CredentialKey {
        abstract val value: String

        data object CodeGptApiKey : CredentialKey() {
            override val value: String = "CODEGPT_API_KEY"
        }

        data object OpenaiApiKey : CredentialKey() {
            override val value: String = "OPENAI_API_KEY"
        }

        @Deprecated("Only for migration")
        data class CustomServiceApiKey(val name: String) : CredentialKey() {
            override val value: String = "CUSTOM_SERVICE_API_KEY:$name"
        }

        data class CustomServiceApiKeyById(val id: String) : CredentialKey() {
            override val value: String = "CUSTOM_SERVICE_API_KEY_ID:$id"
        }

        @Deprecated("Only for migration")
        data object CustomServiceApiKeyLegacy : CredentialKey() {
            override val value: String = "CUSTOM_SERVICE_API_KEY"
        }

        data object AnthropicApiKey : CredentialKey() {
            override val value: String = "ANTHROPIC_API_KEY"
        }

        data object GoogleApiKey : CredentialKey() {
            override val value: String = "GOOGLE_API_KEY"
        }

        data object OllamaApikey : CredentialKey() {
            override val value: String = "OLLAMA_API_KEY"
        }

        data object MistralApiKey : CredentialKey() {
            override val value: String = "MISTRAL_API_KEY"
        }

        data object InceptionApiKey : CredentialKey() {
            override val value: String = "INCEPTION_API_KEY"
        }
    }
}
