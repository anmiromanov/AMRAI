package com.amrai.settings.service.openai;

import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBPasswordField;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.ui.FormBuilder;
import com.amrai.CodeGPTBundle;
import com.amrai.credentials.CredentialsStore;
import com.amrai.credentials.CredentialsStore.CredentialKey;
import com.amrai.ui.UIUtil;
import com.amrai.util.coroutines.AsyncUiLoader;
import javax.swing.JPanel;
import org.jetbrains.annotations.Nullable;

public class OpenAISettingsForm {

  private final JBPasswordField apiKeyField;
  private final JBTextField organizationField;
  private final JBCheckBox codeCompletionsEnabledCheckBox;
  private final AsyncUiLoader loader = new AsyncUiLoader();

  public OpenAISettingsForm(OpenAISettingsState settings) {
    apiKeyField = new JBPasswordField();
    apiKeyField.setColumns(30);
    organizationField = new JBTextField(settings.getOrganization(), 30);
    codeCompletionsEnabledCheckBox = new JBCheckBox(
        CodeGPTBundle.get("codeCompletionsForm.enableFeatureText"),
        settings.isCodeCompletionsEnabled());
    loadApiKey();
  }

  public JPanel getForm() {
    return FormBuilder.createFormBuilder()
        .addLabeledComponent(
            CodeGPTBundle.get("settingsConfigurable.shared.apiKey.label"), apiKeyField)
        .addComponentToRightColumn(
            UIUtil.createComment("settingsConfigurable.service.openai.apiKey.comment")
        )
        .addLabeledComponent(
            CodeGPTBundle.get("settingsConfigurable.service.openai.organization.label"),
            organizationField)
        .addComponentToRightColumn(
            UIUtil.createComment("settingsConfigurable.section.openai.organization.comment")
        )
        .addComponent(codeCompletionsEnabledCheckBox)
        .addComponentFillVertically(new JPanel(), 0)
        .getPanel();
  }

  public @Nullable String getApiKey() {
    var apiKey = new String(apiKeyField.getPassword());
    return apiKey.isEmpty() ? null : apiKey;
  }

  public OpenAISettingsState getCurrentState() {
    var state = new OpenAISettingsState();
    state.setOrganization(organizationField.getText());
    state.setCodeCompletionsEnabled(codeCompletionsEnabledCheckBox.isSelected());
    return state;
  }

  public void resetForm() {
    var state = OpenAISettings.getCurrentState();
    var cached = CredentialsStore.getCachedCredential(CredentialKey.OpenaiApiKey.INSTANCE);
    apiKeyField.setText(cached);
    if (cached == null) {
      loadApiKey();
    }
    organizationField.setText(state.getOrganization());
    codeCompletionsEnabledCheckBox.setSelected(state.isCodeCompletionsEnabled());
  }

  public void dispose() {
    loader.dispose();
  }

  private void loadApiKey() {
    loader.loadAsync(
        () -> CredentialsStore.getCredential(CredentialKey.OpenaiApiKey.INSTANCE),
        value -> {
          // The user may have started typing while PasswordSafe was being read; don't clobber their input.
          if (apiKeyField.getPassword().length == 0) {
            apiKeyField.setText(value);
          }
        });
  }
}
