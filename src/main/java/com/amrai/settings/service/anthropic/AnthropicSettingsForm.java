package com.amrai.settings.service.anthropic;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.ui.components.JBPasswordField;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.ui.FormBuilder;
import com.intellij.util.ui.UI;
import com.amrai.CodeGPTBundle;
import com.amrai.credentials.CredentialsStore;
import com.amrai.ui.UIUtil;
import com.amrai.util.coroutines.AsyncUiLoader;
import javax.swing.JPanel;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import org.jetbrains.annotations.Nullable;

public class AnthropicSettingsForm {

  private final JBPasswordField apiKeyField;
  private final JBTextField apiVersionField;
  private final JBTextField modelField;
  private final JBTextField baseHostField;
  private final AsyncUiLoader loader = new AsyncUiLoader();

  // Whether the user has typed in the field; guards the async load from clobbering their edit.
  private boolean apiKeyEdited = false;
  // True while PasswordSafe is being read, so callers don't treat an empty field as a deliberate clear.
  private volatile boolean apiKeyLoading = true;

  public AnthropicSettingsForm(AnthropicSettingsState settings) {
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
    apiVersionField = new JBTextField(settings.getApiVersion(), 35);
    modelField = new JBTextField(settings.getModel(), 35);
    baseHostField = new JBTextField(settings.getBaseHost(), 35);
    loadApiKey();
  }

  public JPanel getForm() {
    return FormBuilder.createFormBuilder()
        .addComponent(UI.PanelFactory.grid()
            .add(UI.PanelFactory.panel(apiKeyField)
                .withLabel(CodeGPTBundle.get("settingsConfigurable.shared.apiKey.label"))
                .resizeX(false)
                .withComment(
                    CodeGPTBundle.get("settingsConfigurable.service.anthropic.apiKey.comment"))
                .withCommentHyperlinkListener(UIUtil::handleHyperlinkClicked))
            .add(UI.PanelFactory.panel(apiVersionField)
                .withLabel(CodeGPTBundle.get("shared.apiVersion"))
                .withComment(CodeGPTBundle.get(
                    "settingsConfigurable.service.anthropic.apiVersion.comment"))
                .withCommentHyperlinkListener(UIUtil::handleHyperlinkClicked)
                .resizeX(false))
            .add(UI.PanelFactory.panel(modelField)
                .withLabel(CodeGPTBundle.get("settingsConfigurable.shared.model.label"))
                .withComment(CodeGPTBundle.get(
                    "settingsConfigurable.service.anthropic.model.comment"))
                .resizeX(false))
            .add(UI.PanelFactory.panel(baseHostField)
                .withLabel(CodeGPTBundle.get("settingsConfigurable.shared.baseHost.label"))
                .withComment("Optional: Custom API endpoint (e.g., https://api.anthropic.com)")
                .resizeX(false))
            .createPanel())
        .addComponentFillVertically(new JPanel(), 0)
        .getPanel();
  }

  public AnthropicSettingsState getCurrentState() {
    var state = new AnthropicSettingsState();
    state.setModel(modelField.getText());
    state.setApiVersion(apiVersionField.getText());
    state.setBaseHost(baseHostField.getText());
    return state;
  }

  public void resetForm() {
    var state = AnthropicSettings.getCurrentState();
    var cached = CredentialsStore.getCachedCredential(
        CredentialsStore.CredentialKey.AnthropicApiKey.INSTANCE);
    apiKeyField.setText(cached);
    if (cached == null) {
      loadApiKey();
    }
    apiVersionField.setText(state.getApiVersion());
    modelField.setText(state.getModel());
    baseHostField.setText(state.getBaseHost());
  }

  public @Nullable String getApiKey() {
    var apiKey = new String(apiKeyField.getPassword());
    return apiKey.isEmpty() ? null : apiKey;
  }

  /** True while the initial PasswordSafe read is still in flight. */
  public boolean isApiKeyLoading() {
    return apiKeyLoading;
  }

  public void dispose() {
    loader.dispose();
  }

  private void loadApiKey() {
    apiKeyLoading = true;
    loader.loadAsync(
        () -> CredentialsStore.getCredential(CredentialsStore.CredentialKey.AnthropicApiKey.INSTANCE),
        value -> {
          // Only populate the field if the user hasn't touched it; an intentional clear must survive.
          if (!apiKeyEdited) {
            apiKeyField.setText(value);
          }
          apiKeyLoading = false;
        });
  }
}
