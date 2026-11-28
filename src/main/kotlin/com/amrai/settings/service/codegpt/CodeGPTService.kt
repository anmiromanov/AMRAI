package com.amrai.settings.service.codegpt

import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.thisLogger
import com.intellij.openapi.project.Project
import com.amrai.CodeGPTKeys.CODEGPT_USER_DETAILS
import com.amrai.agent.clients.ProxyAILLMClient
import com.amrai.credentials.CredentialsStore.CredentialKey.CodeGptApiKey
import com.amrai.credentials.CredentialsStore.getCredential
import com.amrai.settings.GeneralSettings
import com.amrai.settings.service.ModelReplacementDialog
import com.amrai.settings.service.ServiceType
import com.amrai.settings.service.codegpt.CodeGPTUserDetailsNotifier.Companion.CODEGPT_USER_DETAILS_TOPIC
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import kotlinx.coroutines.*

@Service(Service.Level.PROJECT)
class CodeGPTService private constructor(val project: Project) {

    companion object {
        private val logger = thisLogger()
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun syncUserDetailsAsync() {
        syncUserDetailsAsync(getCredential(CodeGptApiKey))
    }

    fun syncUserDetailsAsync(apiKey: String?, showDialog: Boolean = false, modalityState: ModalityState? = null) {
        serviceScope.launch {
            try {
                val userDetails = withContext(Dispatchers.IO) {
                    if (apiKey.isNullOrEmpty()) null
                    else ProxyAILLMClient(apiKey).use { client -> client.getUserDetails() }
                }
                if (project.isDisposed) return@launch

                if (userDetails != null) {
                    if (!userDetails.fullName.isNullOrEmpty()) {
                        service<GeneralSettings>().state.run {
                            displayName = userDetails.fullName
                            avatarBase64 = userDetails.avatarBase64 ?: ""
                        }
                    }
                }

                CODEGPT_USER_DETAILS.set(project, userDetails)

                if (showDialog) {
                    val modality = modalityState ?: ModalityState.defaultModalityState()
                    ApplicationManager.getApplication().invokeLater({
                        ModelReplacementDialog.showDialog(ServiceType.PROXYAI)
                    }, modality)
                }
                project.messageBus
                    .syncPublisher<CodeGPTUserDetailsNotifier>(CODEGPT_USER_DETAILS_TOPIC)
                    .userDetailsObtained(userDetails)
            } catch (ex: Exception) {
                if (project.isDisposed) return@launch
                logger.warn(ex)
            }
        }
    }
}
