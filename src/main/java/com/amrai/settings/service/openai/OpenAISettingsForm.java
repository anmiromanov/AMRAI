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
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import org.jetbrains.annotations.Nullable;

public class OpenAISettingsForm {

  private final JBPasswordField apiKeyField;
  private final JBTextField organizationField;
  private final JBCheckBox codeCompletionsEnabledCheckBox;
  private final AsyncUiLoader loader = new AsyncUiLoader();

  // Whether the user has typed in the field; guards the async load from clobbering their edit.
  private boolean apiKeyEdited = false;
  // True while PasswordSafe is being read, so callers don't treat an empty field as a deliberate clear.
  private volatile boolean apiKeyLoading = true;

  public OpenAISettingsForm(OpenAISettingsState settings) {
    apiKeyField = new JBPasswordField();
    apiKeyField.setColumns(30);
    apiKeyField.getDocument().addDocumentListener(new DocumentListener() {
      @Override
      public void insertUpdate(DocumentEvent e) {
        apiKeyEdited = true;
      }

      @Override
      public void removeUpdate(DocumentEvent e) {
        apiKeyEdited = true;
      }

      @Override
      public void changedUpdate(DocumentEvent e) {
      }
    });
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

  /** True while the initial PasswordSafe read is still in flight. */
  public boolean isApiKeyLoading() {
    return apiKeyLoading;
  }

  private void loadApiKey() {
    apiKeyLoading = true;
    loader.loadAsync(
        () -> CredentialsStore.getCredential(CredentialKey.OpenaiApiKey.INSTANCE),
        value -> {
          // Only populate the field if the user hasn't touched it; an intentional clear must survive.
          if (!apiKeyEdited) {
            apiKeyField.setText(value);
          }
          apiKeyLoading = false;
        });
  }
}
