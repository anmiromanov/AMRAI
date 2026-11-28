package com.amrai.settings.service.custom

import com.intellij.openapi.components.service
import com.intellij.openapi.options.Configurable
import com.amrai.settings.models.ModelSettings
import com.amrai.settings.service.custom.form.CustomServiceForm
import com.amrai.util.coroutines.EdtDispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import javax.swing.JComponent

class CustomServiceConfigurable : Configurable {

    private val coroutineScope = CoroutineScope(SupervisorJob() + EdtDispatchers.Default)
    private lateinit var component: CustomServiceForm

    override fun getDisplayName(): String {
        return "AMRAI: Custom Service"
    }

    override fun createComponent(): JComponent {
        component = CustomServiceForm(service<CustomServicesSettings>(), coroutineScope)
        return component.getForm()
    }

    override fun isModified(): Boolean = component.isModified()

    override fun apply() {
        component.applyChanges()
        ModelSettings.getInstance()
            .syncWithAvailableCustomOpenAIModels(component.getSelectedServiceId())
    }

    override fun reset() {
        component.resetForm()
    }

    override fun disposeUIResources() {
        coroutineScope.cancel()
    }
}
