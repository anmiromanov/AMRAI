package com.amrai.credentials

import com.intellij.credentialStore.CredentialAttributes
import com.intellij.credentialStore.generateServiceName
import com.intellij.ide.passwordSafe.PasswordSafe
import com.intellij.openapi.application.ApplicationManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

object CredentialsStore {

    private val credentialsMap = ConcurrentHashMap<String, String>()

    /**
     * Synchronous read. Returns the value from the in-memory cache when it is already warmed;
     * otherwise falls back to reading [PasswordSafe] (blocking the calling thread), keeping the
     * historical behaviour for background/network callers. Never call this from the EDT for a cold
     * key: use [getCachedCredential] + [loadCredential] (or [warmUp]) in UI code instead.
     */
    @JvmStatic
    fun getCredential(keyModel: CredentialKey): String? =
        credentialsMap[keyModel.value]?.takeIf { it.isNotEmpty() } ?: getOrLoadCredential(keyModel)

    /**
     * Loads the credential, reading from [PasswordSafe] on [Dispatchers.IO] if it isn't cached yet.
     * Safe to call from coroutines running on the EDT; the calling thread is never blocked.
     */
    suspend fun loadCredential(keyModel: CredentialKey): String? = withContext(Dispatchers.IO) {
        getOrLoadCredential(keyModel)
    }

    /**
     * Returns the credential only if it is already present in the in-memory cache. Never touches
     * [PasswordSafe], so it is safe to call from the EDT (e.g. from `isModified()`).
     */
    @JvmStatic
    fun getCachedCredential(keyModel: CredentialKey): String? =
        credentialsMap[keyModel.value]?.takeIf { it.isNotEmpty() }

    /**
     * Populates the in-memory cache without blocking the calling thread, so that UI paths can rely
     * on [getCachedCredential]. The optional [onCompleted] callback is invoked on the EDT once the
     * cache has been warmed, so that UI built from a possibly-cold cache can be refreshed.
     */
    @JvmStatic
    @JvmOverloads
    fun warmUp(vararg keys: CredentialKey, onCompleted: (() -> Unit)? = null) {
        val uncached = keys.filter { !credentialsMap.containsKey(it.value) }
        if (uncached.isEmpty()) {
            onCompleted?.let { ApplicationManager.getApplication().invokeLater(it) }
            return
        }
        ApplicationManager.getApplication().executeOnPooledThread {
            uncached.forEach { key -> runCatching { getOrLoadCredential(key) } }
            onCompleted?.let { ApplicationManager.getApplication().invokeLater(it) }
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

    fun isCredentialSet(keyModel: CredentialKey): Boolean = !getCredential(keyModel).isNullOrEmpty()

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

        data object DeepSeekApiKey : CredentialKey() {
            override val value: String = "DEEPSEEK_API_KEY"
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
