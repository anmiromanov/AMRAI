package com.amrai.settings.service.mistral;

import com.intellij.ui.components.JBPasswordField;
import com.intellij.util.ui.FormBuilder;
import com.intellij.util.ui.UI;
import com.amrai.CodeGPTBundle;
import com.amrai.credentials.CredentialsStore;
import com.amrai.ui.UIUtil;
import com.amrai.util.coroutines.AsyncUiLoader;
import javax.swing.JPanel;
import org.jetbrains.annotations.Nullable;

public class MistralSettingsForm {

  private final JBPasswordField apiKeyField;
  private final AsyncUiLoader loader = new AsyncUiLoader();

  public MistralSettingsForm(MistralSettingsState settings) {
    apiKeyField = new JBPasswordField();
    apiKeyField.setColumns(30);
    loadApiKey();
  }

  public JPanel getForm() {
    return FormBuilder.createFormBuilder()
        .addComponent(UI.PanelFactory.grid()
            .add(UI.PanelFactory.panel(apiKeyField)
                .withLabel(CodeGPTBundle.get("settingsConfigurable.shared.apiKey.label"))
                .resizeX(false)
                .withComment(
                    "You can find the API key in your <a href=\"https://console.mistral.ai/api-keys\">Mistral Console</a>.")
                .withCommentHyperlinkListener(UIUtil::handleHyperlinkClicked))
            .createPanel())
        .addComponentFillVertically(new JPanel(), 0)
        .getPanel();
  }

  public MistralSettingsState getCurrentState() {
    var state = new MistralSettingsState();
    return state;
  }

  public void resetForm() {
    var cached = CredentialsStore.getCachedCredential(
        CredentialsStore.CredentialKey.MistralApiKey.INSTANCE);
    apiKeyField.setText(cached);
    if (cached == null) {
      loadApiKey();
    }
  }

  public @Nullable String getApiKey() {
    var apiKey = new String(apiKeyField.getPassword());
    return apiKey.isEmpty() ? null : apiKey;
  }

  public void dispose() {
    loader.dispose();
  }

  private void loadApiKey() {
    loader.loadAsync(
        () -> CredentialsStore.getCredential(CredentialsStore.CredentialKey.MistralApiKey.INSTANCE),
        value -> {
          // The user may have started typing while PasswordSafe was being read; don't clobber their input.
          if (apiKeyField.getPassword().length == 0) {
            apiKeyField.setText(value);
          }
        });
  }
}
