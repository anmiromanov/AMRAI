package com.amrai.settings.configuration;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.ui.ComponentValidator;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.ui.ValidationInfo;
import com.intellij.ui.EnumComboBoxModel;
import com.intellij.ui.TitledSeparator;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBTextField;
import com.intellij.ui.components.fields.IntegerField;
import com.intellij.util.ui.FormBuilder;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.components.BorderLayoutPanel;
import com.amrai.CodeGPTBundle;
import java.awt.Component;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

public class ConfigurationComponent {

  private final JPanel mainPanel;
  private final JBCheckBox checkForPluginUpdatesCheckBox;
  private final JBCheckBox checkForNewScreenshotsCheckBox;
  private final JBCheckBox methodNameGenerationCheckBox;
  private final JBCheckBox autoFormattingCheckBox;
  private final IntegerField maxTokensField;
  private final IntegerField maxAgentIterationsField;
  private final ComboBox<ReasoningEffortLevel> reasoningEffortComboBox;
  private final JBTextField temperatureField;
  private final CodeCompletionConfigurationForm codeCompletionForm;
  private final ChatCompletionConfigurationForm chatCompletionForm;
  private final ContextSuggestionConfigurationForm contextSuggestionForm;
  private final ScreenshotConfigurationForm screenshotForm;

  public ConfigurationComponent(
      Disposable parentDisposable,
      ConfigurationSettingsState configuration) {
    temperatureField = new JBTextField(12);
    temperatureField.setText(String.valueOf(configuration.getTemperature()));

    var temperatureFieldValidator = createTemperatureInputValidator(parentDisposable,
        temperatureField);
    temperatureField.getDocument().addDocumentListener(new DocumentListener() {
      @Override
      public void insertUpdate(DocumentEvent e) {
        temperatureFieldValidator.revalidate();
      }

      @Override
      public void removeUpdate(DocumentEvent e) {
        temperatureFieldValidator.revalidate();
      }

      @Override
      public void changedUpdate(DocumentEvent e) {
        temperatureFieldValidator.revalidate();
      }
    });

    maxTokensField = new IntegerField();
    maxTokensField.setColumns(12);
    maxTokensField.setValue(configuration.getMaxTokens());

    maxAgentIterationsField = new IntegerField();
    maxAgentIterationsField.setColumns(12);
    maxAgentIterationsField.setValue(configuration.getMaxAgentIterations());

    reasoningEffortComboBox = new ComboBox<>(new EnumComboBoxModel<>(ReasoningEffortLevel.class));
    reasoningEffortComboBox.setSelectedItem(configuration.getReasoningEffort());
    reasoningEffortComboBox.setRenderer(new DefaultListCellRenderer() {
      @Override
      public Component getListCellRendererComponent(
          JList<?> list,
          Object value,
          int index,
          boolean isSelected,
          boolean cellHasFocus) {
        var displayValue =
            value instanceof ReasoningEffortLevel level ? level.displayName() : value;
        return super.getListCellRendererComponent(
            list, displayValue, index, isSelected, cellHasFocus);
      }
    });

    checkForPluginUpdatesCheckBox = new JBCheckBox(
        CodeGPTBundle.get("configurationConfigurable.checkForPluginUpdates.label"),
        configuration.getCheckForPluginUpdates());
    checkForNewScreenshotsCheckBox = new JBCheckBox(
        CodeGPTBundle.get("configurationConfigurable.checkForNewScreenshots.label"),
        configuration.getCheckForNewScreenshots());
    methodNameGenerationCheckBox = new JBCheckBox(
        CodeGPTBundle.get("configurationConfigurable.enableMethodNameGeneration.label"),
        configuration.getMethodNameGenerationEnabled());
    autoFormattingCheckBox = new JBCheckBox(
        CodeGPTBundle.get("configurationConfigurable.autoFormatting.label"),
        configuration.getAutoFormattingEnabled());

    codeCompletionForm = new CodeCompletionConfigurationForm();
    chatCompletionForm = new ChatCompletionConfigurationForm();
    contextSuggestionForm = new ContextSuggestionConfigurationForm();
    screenshotForm = new ScreenshotConfigurationForm();
    screenshotForm.loadState(configuration.getScreenshotWatchPaths());

    mainPanel = FormBuilder.createFormBuilder()
        .addComponent(checkForPluginUpdatesCheckBox)
        .addComponent(checkForNewScreenshotsCheckBox)
        .addComponent(methodNameGenerationCheckBox)
        .addComponent(autoFormattingCheckBox)
        .addVerticalGap(4)
        .addComponent(new TitledSeparator(
            CodeGPTBundle.get("configurationConfigurable.section.assistant.title")))
        .addComponent(createAssistantConfigurationForm())
        .addComponent(new TitledSeparator(
            CodeGPTBundle.get("configurationConfigurable.section.screenshots.title")))
        .addComponent(screenshotForm.createPanel())
        .addComponent(new TitledSeparator(
            CodeGPTBundle.get("configurationConfigurable.section.codeCompletion.title")))
        .addComponent(codeCompletionForm.createPanel())
        .addComponent(new TitledSeparator(
            CodeGPTBundle.get("configurationConfigurable.section.chatCompletion.title")))
        .addComponent(chatCompletionForm.createPanel())
        .addComponent(new TitledSeparator(
            CodeGPTBundle.get("configurationConfigurable.section.contextSuggestions.title")))
        .addComponent(contextSuggestionForm.createPanel())
        .addComponentFillVertically(new JPanel(), 0)
        .getPanel();
  }

  public JPanel getPanel() {
    return mainPanel;
  }

  public ConfigurationSettingsState getCurrentFormState() {
    var state = new ConfigurationSettingsState();
    state.setMaxTokens(maxTokensField.getValue());
    state.setMaxAgentIterations(maxAgentIterationsField.getValue());
    var selectedReasoningEffort =
        (ReasoningEffortLevel) reasoningEffortComboBox.getSelectedItem();
    state.setReasoningEffort(
        selectedReasoningEffort != null ? selectedReasoningEffort : ReasoningEffortLevel.DEFAULT);
    state.setTemperature(Float.parseFloat(temperatureField.getText()));
    state.setCheckForPluginUpdates(checkForPluginUpdatesCheckBox.isSelected());
    state.setCheckForNewScreenshots(checkForNewScreenshotsCheckBox.isSelected());
    state.setMethodNameGenerationEnabled(methodNameGenerationCheckBox.isSelected());
    state.setAutoFormattingEnabled(autoFormattingCheckBox.isSelected());
    state.setCodeCompletionSettings(codeCompletionForm.getFormState());
    state.setChatCompletionSettings(chatCompletionForm.getFormState());
    state.setContextSuggestionSettings(contextSuggestionForm.getFormState());

    var screenshotPaths = screenshotForm.getState();
    state.getScreenshotWatchPaths().clear();
    state.getScreenshotWatchPaths().addAll(screenshotPaths);

    return state;
  }

  public void resetForm() {
    var configuration = ConfigurationSettings.getState();
    maxTokensField.setValue(configuration.getMaxTokens());
    maxAgentIterationsField.setValue(configuration.getMaxAgentIterations());
    reasoningEffortComboBox.setSelectedItem(configuration.getReasoningEffort());
    temperatureField.setText(String.valueOf(configuration.getTemperature()));
    checkForPluginUpdatesCheckBox.setSelected(configuration.getCheckForPluginUpdates());
    checkForNewScreenshotsCheckBox.setSelected(configuration.getCheckForNewScreenshots());
    methodNameGenerationCheckBox.setSelected(configuration.getMethodNameGenerationEnabled());
    autoFormattingCheckBox.setSelected(configuration.getAutoFormattingEnabled());
    codeCompletionForm.resetForm(configuration.getCodeCompletionSettings());
    chatCompletionForm.resetForm(configuration.getChatCompletionSettings());
    contextSuggestionForm.resetForm(configuration.getContextSuggestionSettings());
    screenshotForm.loadState(configuration.getScreenshotWatchPaths());
  }

  // Formatted keys are not referenced in the messages bundle file
  private void addAssistantFormLabeledComponent(
      FormBuilder formBuilder,
      String labelKey,
      String commentKey,
      JComponent component) {
    var commentLabel = new JBLabel(CodeGPTBundle.get(commentKey));
    commentLabel.setFont(JBUI.Fonts.smallFont());
    commentLabel.setForeground(JBUI.CurrentTheme.ContextHelp.FOREGROUND);
    commentLabel.setBorder(JBUI.Borders.emptyTop(2));

    var panel = new BorderLayoutPanel();
    panel.addToTop(component);
    panel.addToCenter(commentLabel);

    formBuilder.addLabeledComponent(
        new JBLabel(CodeGPTBundle.get(labelKey))
            .withBorder(JBUI.Borders.emptyLeft(2)),
        panel,
        true
    );
  }

  private JPanel createAssistantConfigurationForm() {
    var formBuilder = FormBuilder.createFormBuilder();
    addAssistantFormLabeledComponent(
        formBuilder,
        "configurationConfigurable.section.assistant.temperatureField.label",
        "configurationConfigurable.section.assistant.temperatureField.comment",
        temperatureField);
    addAssistantFormLabeledComponent(
        formBuilder,
        "configurationConfigurable.section.assistant.maxTokensField.label",
        "configurationConfigurable.section.assistant.maxTokensField.comment",
        maxTokensField);
    addAssistantFormLabeledComponent(
        formBuilder,
        "configurationConfigurable.section.assistant.maxAgentIterationsField.label",
        "configurationConfigurable.section.assistant.maxAgentIterationsField.comment",
        maxAgentIterationsField);
    addAssistantFormLabeledComponent(
        formBuilder,
        "configurationConfigurable.section.assistant.reasoningEffortField.label",
        "configurationConfigurable.section.assistant.reasoningEffortField.comment",
        reasoningEffortComboBox);

    var form = formBuilder.getPanel();
    form.setBorder(JBUI.Borders.emptyLeft(16));
    return form;
  }

  private ComponentValidator createTemperatureInputValidator(
      Disposable parentDisposable,
      JBTextField component) {
    var validator = new ComponentValidator(parentDisposable)
        .withValidator(() -> {
          var valueText = component.getText();
          try {
            var value = Double.parseDouble(valueText);
            if (value > 1.0 || value < 0.0) {
              return new ValidationInfo(
                  CodeGPTBundle.get("validation.error.mustBeBetweenZeroAndOne"),
                  component);
            }
          } catch (NumberFormatException _) {
            return new ValidationInfo(
                CodeGPTBundle.get("validation.error.mustBeNumber"),
                component);
          }

          return null;
        })
        .andStartOnFocusLost()
        .installOn(component);
    validator.enableValidation();
    return validator;
  }
}
