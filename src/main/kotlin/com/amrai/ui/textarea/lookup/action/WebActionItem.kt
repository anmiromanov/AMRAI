package com.amrai.ui.textarea.lookup.action

import com.intellij.icons.AllIcons
import com.intellij.openapi.project.Project
import com.amrai.CodeGPTBundle
import com.amrai.settings.service.FeatureType
import com.amrai.settings.models.ModelSettings
import com.amrai.settings.service.ServiceType
import com.amrai.ui.textarea.UserInputPanel
import com.amrai.ui.textarea.header.tag.TagManager
import com.amrai.ui.textarea.header.tag.WebTagDetails

class WebActionItem(private val tagManager: TagManager) : AbstractLookupActionItem() {

    override val displayName: String =
        CodeGPTBundle.get("suggestionActionItem.webSearch.displayName")
    override val icon = AllIcons.General.Web
    override val enabled: Boolean
        get() = enabled()

    fun enabled(): Boolean {
        if (ModelSettings.getInstance().getServiceForFeature(FeatureType.CHAT) != ServiceType.PROXYAI) {
            return false
        }
        return tagManager.getTags().none { it is WebTagDetails }
    }

    override fun execute(project: Project, userInputPanel: UserInputPanel) {
        userInputPanel.addTag(WebTagDetails())
    }
}