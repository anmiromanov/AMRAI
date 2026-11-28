package com.amrai.settings.service.mistral;

import com.intellij.ui.components.JBPasswordField;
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

public class MistralSettingsForm {

  private final JBPasswordField apiKeyField;
  private final AsyncUiLoader loader = new AsyncUiLoader();

  // Whether the user has typed in the field; guards the async load from clobbering their edit.
  private boolean apiKeyEdited = false;
  // True while PasswordSafe is being read, so callers don't treat an empty field as a deliberate clear.
  private volatile boolean apiKeyLoading = true;

  public MistralSettingsForm(MistralSettingsState settings) {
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

  /** True while the initial PasswordSafe read is still in flight. */
  public boolean isApiKeyLoading() {
    return apiKeyLoading;
  }

  private void loadApiKey() {
    apiKeyLoading = true;
    loader.loadAsync(
        () -> CredentialsStore.getCredential(CredentialsStore.CredentialKey.MistralApiKey.INSTANCE),
        value -> {
          // Only populate the field if the user hasn't touched it; an intentional clear must survive.
          if (!apiKeyEdited) {
            apiKeyField.setText(value);
          }
          apiKeyLoading = false;
        });
  }
}
