package com.amrai.settings.configuration

import com.intellij.openapi.components.service
import com.intellij.openapi.ui.DialogPanel
import com.intellij.ui.PortField
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.JBUI
import com.amrai.CodeGPTBundle
import java.awt.Toolkit
import javax.swing.JSpinner
import javax.swing.SpinnerNumberModel

class ChatCompletionConfigurationForm {

    private val editModeByDefaultCheckBox = JBCheckBox(
        CodeGPTBundle.get("configurationConfigurable.section.chatCompletion.editModeByDefault.title"),
        service<ConfigurationSettings>().state.chatCompletionSettings.chatEditModeByDefault
    )

    private val editorContextTagCheckBox = JBCheckBox(
        CodeGPTBundle.get("configurationConfigurable.section.chatCompletion.editorContextTag.title"),
        service<ConfigurationSettings>().state.chatCompletionSettings.editorContextTagEnabled
    )

    private val editorContextTagFileLimitField = PortField().apply {
        number = EditorContextSettings.normalizeAutoFileLimit(
            service<ConfigurationSettings>().state.chatCompletionSettings.editorContextTagFileLimit
        )
    }

    private val psiStructureCheckBox = JBCheckBox(
        CodeGPTBundle.get("configurationConfigurable.section.chatCompletion.psiStructure.title"),
        service<ConfigurationSettings>().state.chatCompletionSettings.psiStructureEnabled
    )

    private val psiStructureAnalyzeDepthField = PortField().apply {
        number = service<ConfigurationSettings>().state.chatCompletionSettings.psiStructureAnalyzeDepth
    }

    private val clickableLinksCheckBox = JBCheckBox(
        CodeGPTBundle.get("configurationConfigurable.section.chatCompletion.clickableLinks.title"),
        service<ConfigurationSettings>().state.chatCompletionSettings.clickableLinksEnabled
    )

    private val chatFontSizeField = JSpinner(
        SpinnerNumberModel(
            ChatFontSizeSettings.normalizeOffset(
                service<ConfigurationSettings>().state.chatCompletionSettings.chatFontSizeOffset
            ),
            ChatFontSizeSettings.MIN_OFFSET,
            ChatFontSizeSettings.MAX_OFFSET,
            1
        )
    )

    private val sendWithAltEnterCheckBox = JBCheckBox(
        Toolkit.getProperty("AWT.alt", "Alt"),
        service<ConfigurationSettings>().state.chatCompletionSettings.sendWithAltEnter
    )

    private val sendWithCtrlEnterCheckBox = JBCheckBox(
        Toolkit.getProperty("AWT.ctrl", "Ctrl"),
        service<ConfigurationSettings>().state.chatCompletionSettings.sendWithCtrlEnter
    )

    private val sendWithShiftEnterCheckBox = JBCheckBox(
        Toolkit.getProperty("AWT.shift", "Shift"),
        service<ConfigurationSettings>().state.chatCompletionSettings.sendWithShiftEnter
    )

    fun createPanel(): DialogPanel {
        return panel {
            row {
                cell(editModeByDefaultCheckBox)
                    .comment(CodeGPTBundle.get("configurationConfigurable.section.chatCompletion.editModeByDefault.description"))
            }
            row {
                cell(clickableLinksCheckBox)
                    .comment(CodeGPTBundle.get("configurationConfigurable.section.chatCompletion.clickableLinks.description"))
            }
            row {
                label(
                    CodeGPTBundle.get("configurationConfigurable.section.chatCompletion.chatFontSize.title"),
                )
                cell(chatFontSizeField)
                    .comment(CodeGPTBundle.get("configurationConfigurable.section.chatCompletion.chatFontSize.description"))
            }
            row {
                cell(editorContextTagCheckBox)
                    .comment(CodeGPTBundle.get("configurationConfigurable.section.chatCompletion.editorContextTag.description"))
            }
            row {
                label(
                    CodeGPTBundle.get("configurationConfigurable.section.chatCompletion.editorContextTagLimit.title"),
                )
                cell(editorContextTagFileLimitField)
                    .comment(CodeGPTBundle.get("configurationConfigurable.section.chatCompletion.editorContextTagLimit.description"))
            }
            row {
                cell(psiStructureCheckBox)
                    .comment(CodeGPTBundle.get("configurationConfigurable.section.chatCompletion.psiStructure.description"))
            }
            row {
                label(
                    CodeGPTBundle.get("configurationConfigurable.section.chatCompletion.psiStructure.analyzeDepth.title"),
                )
                cell(psiStructureAnalyzeDepthField)
                    .comment(CodeGPTBundle.get("configurationConfigurable.section.chatCompletion.psiStructure.analyzeDepth.comment"))
            }
            group(CodeGPTBundle.get("configurationConfigurable.section.chatCompletion.sendMessageShortcut.title")) {
                row {
                    comment(CodeGPTBundle.get("configurationConfigurable.section.chatCompletion.sendMessageShortcut.description"))
                }
                row {
                    cell(sendWithCtrlEnterCheckBox)
                }
                row {
                    cell(sendWithAltEnterCheckBox)
                }
                row {
                    cell(sendWithShiftEnterCheckBox)
                }
            }
        }.withBorder(JBUI.Borders.emptyLeft(16))
    }

    fun resetForm(prevState: ChatCompletionSettingsState) {
        editModeByDefaultCheckBox.isSelected = prevState.chatEditModeByDefault
        editorContextTagCheckBox.isSelected = prevState.editorContextTagEnabled
        editorContextTagFileLimitField.number =
            EditorContextSettings.normalizeAutoFileLimit(prevState.editorContextTagFileLimit)
        psiStructureCheckBox.isSelected = prevState.psiStructureEnabled
        psiStructureAnalyzeDepthField.number = prevState.psiStructureAnalyzeDepth
        clickableLinksCheckBox.isSelected = prevState.clickableLinksEnabled
        chatFontSizeField.value =
            ChatFontSizeSettings.normalizeOffset(prevState.chatFontSizeOffset)
        sendWithAltEnterCheckBox.isSelected = prevState.sendWithAltEnter
        sendWithCtrlEnterCheckBox.isSelected = prevState.sendWithCtrlEnter
        sendWithShiftEnterCheckBox.isSelected = prevState.sendWithShiftEnter
    }

    fun getFormState(): ChatCompletionSettingsState {
        return ChatCompletionSettingsState().apply {
            this.chatEditModeByDefault = editModeByDefaultCheckBox.isSelected
            this.editorContextTagEnabled = editorContextTagCheckBox.isSelected
            this.editorContextTagFileLimit =
                EditorContextSettings.normalizeAutoFileLimit(editorContextTagFileLimitField.number)
            this.psiStructureEnabled = psiStructureCheckBox.isSelected
            this.psiStructureAnalyzeDepth = psiStructureAnalyzeDepthField.number
            this.clickableLinksEnabled = clickableLinksCheckBox.isSelected
            this.chatFontSizeOffset =
                ChatFontSizeSettings.normalizeOffset(chatFontSizeField.value as Int)
            this.sendWithAltEnter = sendWithAltEnterCheckBox.isSelected
            this.sendWithCtrlEnter = sendWithCtrlEnterCheckBox.isSelected
            this.sendWithShiftEnter = sendWithShiftEnterCheckBox.isSelected
        }
    }
}
