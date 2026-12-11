package com.amrai.toolwindow.chat;

import com.intellij.ide.BrowserUtil;
import com.intellij.icons.AllIcons;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.ActionToolbar;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.DefaultCompactActionGroup;
import com.intellij.openapi.actionSystem.Presentation;
import com.intellij.openapi.actionSystem.ex.CustomComponentAction;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.options.ShowSettingsUtil;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.SimpleToolWindowPanel;
import com.intellij.ui.components.ActionLink;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.JBUI.CurrentTheme.Link;
import com.intellij.util.ui.components.BorderLayoutPanel;
import com.amrai.CodeGPTBundle;
import com.amrai.CodeGPTKeys;
import com.amrai.Icons;
import com.amrai.actions.toolwindow.ClearChatWindowAction;
import com.amrai.actions.toolwindow.CreateNewConversationAction;
import com.amrai.actions.toolwindow.OpenInEditorAction;
import com.amrai.completions.ConversationType;
import com.amrai.conversations.ConversationService;
import com.amrai.conversations.message.Message;
import com.amrai.psistructure.models.ClassStructure;
import com.amrai.settings.configuration.ConfigurationStateListener;
import com.amrai.settings.models.ModelSettings;
import com.amrai.settings.prompts.PersonaPromptDetailsState;
import com.amrai.settings.prompts.PromptsConfigurable;
import com.amrai.settings.prompts.PromptsSettings;
import com.amrai.settings.service.FeatureType;
import com.amrai.settings.service.ProviderChangeNotifier;
import com.amrai.settings.service.ServiceType;
import com.amrai.settings.service.codegpt.CodeGPTUserDetailsNotifier;
import com.amrai.toolwindow.ToolWindowInitialState;
import com.amrai.toolwindow.chat.ui.ToolWindowFooterNotification;
import com.amrai.toolwindow.chat.ui.textarea.AttachImageNotifier;
import java.awt.CardLayout;
import java.nio.file.Path;
import java.util.Set;
import javax.swing.Icon;
import javax.swing.JComponent;
import javax.swing.JPanel;
import org.jetbrains.annotations.NotNull;

public class ChatToolWindowPanel extends SimpleToolWindowPanel {

  private static final String LANDING_CARD = "LANDING";
  private static final String TABS_CARD = "TABS";

  private final ToolWindowFooterNotification imageFileAttachmentNotification;
  private final ActionLink upgradePlanLink;
  private final ChatToolWindowTabbedPane tabbedPane;
  private final JPanel centerPanel;
  private final CardLayout centerLayout;
  private final Project project;
  private final ChatLandingPanel landingPanel;

  public ChatToolWindowPanel(
      @NotNull Project project,
      @NotNull Disposable parentDisposable) {
    super(true);
    this.project = project;
    imageFileAttachmentNotification = new ToolWindowFooterNotification(() ->
        project.putUserData(CodeGPTKeys.IMAGE_ATTACHMENT_FILE_PATH, ""));
    upgradePlanLink = new ActionLink("Upgrade your plan", event -> {
      BrowserUtil.browse("https://tryproxy.io/#pricing");
    });
    upgradePlanLink.setFont(JBUI.Fonts.smallFont());
    upgradePlanLink.setExternalLinkIcon();
    upgradePlanLink.setVisible(false);

    landingPanel = new ChatLandingPanel(project, this::submitInitialMessage);
    tabbedPane = new ChatToolWindowTabbedPane(parentDisposable);
    tabbedPane.setTabLifecycleCallbacks(this::showTabsView, this::showLandingView);
    centerLayout = new CardLayout();
    centerPanel = new JPanel(centerLayout);
    centerPanel.add(tabbedPane, TABS_CARD);
    centerPanel.add(landingPanel, LANDING_CARD);
    centerLayout.show(centerPanel, LANDING_CARD);

    initToolWindowPanel(project);
    initializeEventListeners(project);
  }

  private void initializeEventListeners(Project project) {
    var messageBusConnection = project.getMessageBus().connect();
    messageBusConnection.subscribe(ConfigurationStateListener.Companion.getTOPIC(),
        (ConfigurationStateListener) state -> tabbedPane.refreshChatFontSize());
    messageBusConnection.subscribe(AttachImageNotifier.IMAGE_ATTACHMENT_FILE_PATH_TOPIC,
        (AttachImageNotifier) filePath -> imageFileAttachmentNotification.show(
            Path.of(filePath).getFileName().toString(),
            "File path: " + filePath));
    messageBusConnection.subscribe(ProviderChangeNotifier.getTOPIC(),
        (ProviderChangeNotifier) provider -> {
          if (provider == ServiceType.PROXYAI) {
            var userDetails = CodeGPTKeys.CODEGPT_USER_DETAILS.get(project);
            upgradePlanLink.setVisible(userDetails != null);
          } else {
            upgradePlanLink.setVisible(false);
          }
        });
    messageBusConnection.subscribe(CodeGPTUserDetailsNotifier.getCODEGPT_USER_DETAILS_TOPIC(),
        (CodeGPTUserDetailsNotifier) userDetails -> {
          if (userDetails != null) {
            var provider = ModelSettings.getInstance()
                .getServiceForFeature(FeatureType.CHAT);
            upgradePlanLink.setVisible(provider == ServiceType.PROXYAI);
          }
        });
  }

  public ChatToolWindowTabbedPane getChatTabbedPane() {
    return tabbedPane;
  }

  public ChatToolWindowTabPanel createAndSelectNewTabPanel(@NotNull ToolWindowInitialState initialState) {
    return createAndSelectConversationTab(initialState);
  }

  public ChatToolWindowTabPanel createAndSelectNewTabPanel() {
    var conversation = ConversationService.getInstance().startConversation(project);
    return createAndSelectConversationTab(new ToolWindowInitialState(conversation));
  }

  public ChatToolWindowTabPanel createAndSelectConversationTab(ToolWindowInitialState initialState) {
    var panel = new ChatToolWindowTabPanel(project, initialState);
    tabbedPane.addNewTab(panel);
    showTabsView();
    return panel;
  }

  public void showTabsView() {
    centerLayout.show(centerPanel, TABS_CARD);
  }

  public void requestFocusForInput() {
    tabbedPane.tryFindActiveTabPanel()
        .ifPresentOrElse(
            ChatToolWindowTabPanel::requestFocusForTextArea,
            () -> {
              if (landingPanel != null) {
                landingPanel.requestFocusForTextArea();
              }
            });
  }

  public void showLandingView() {
    centerPanel.add(landingPanel, LANDING_CARD);
    centerLayout.show(centerPanel, LANDING_CARD);
    landingPanel.requestFocusForTextArea();
    centerPanel.revalidate();
    centerPanel.repaint();
  }

  private void submitInitialMessage(
      Message message,
      Set<ClassStructure> psiStructure,
      ToolWindowInitialState initialState
  ) {
    if (landingPanel == null) {
      return;
    }

    var tabPanel = createAndSelectNewTabPanel(initialState);
    tabPanel.restoreDraftState(initialState);
    tabPanel.sendMessage(message, ConversationType.DEFAULT, psiStructure);
  }

  public void clearImageNotifications(Project project) {
    imageFileAttachmentNotification.hideNotification();

    project.putUserData(CodeGPTKeys.IMAGE_ATTACHMENT_FILE_PATH, "");
  }

  private void initToolWindowPanel(Project project) {
    Runnable onAddNewTab = () -> {
      createAndSelectNewTabPanel();
      repaint();
      revalidate();
    };

    ApplicationManager.getApplication().invokeLater(() -> {
      setToolbar(new BorderLayoutPanel()
          .addToLeft(createActionToolbar(project, tabbedPane, onAddNewTab).getComponent())
          .addToRight(upgradePlanLink));
      setContent(new BorderLayoutPanel()
          .addToCenter(centerPanel)
          .addToBottom(imageFileAttachmentNotification));
    });
  }

  private ActionToolbar createActionToolbar(
      Project project,
      ChatToolWindowTabbedPane tabbedPane,
      Runnable onAddNewTab) {
    var actionGroup = new DefaultCompactActionGroup("TOOLBAR_ACTION_GROUP", false);
    actionGroup.add(new CreateNewConversationAction(onAddNewTab));
    actionGroup.add(
        new ClearChatWindowAction(() -> tabbedPane.resetCurrentlyActiveTabPanel(project)));
    actionGroup.addSeparator();
    actionGroup.add(new OpenInEditorAction());
    actionGroup.addSeparator();
    actionGroup.add(new AcceptAllChangesAction(tabbedPane));
    actionGroup.add(new AdjustChatFontSizeAction(
        CodeGPTBundle.get("toolwindow.chat.toolbar.decreaseFontSize"),
        CodeGPTBundle.get("toolwindow.chat.toolbar.decreaseFontSize.description"),
        AllIcons.General.Remove,
        -1,
        tabbedPane));
    actionGroup.add(new AdjustChatFontSizeAction(
        CodeGPTBundle.get("toolwindow.chat.toolbar.increaseFontSize"),
        CodeGPTBundle.get("toolwindow.chat.toolbar.increaseFontSize.description"),
        AllIcons.General.Add,
        1,
        tabbedPane));
    actionGroup.addSeparator();
    actionGroup.add(new SelectedPersonaActionLink(project));

    var toolbar = ActionManager.getInstance()
        .createActionToolbar("NAVIGATION_BAR_TOOLBAR", actionGroup, true);
    toolbar.setTargetComponent(this);
    return toolbar;
  }

  private static class AcceptAllChangesAction extends DumbAwareAction {

    private final ChatToolWindowTabbedPane tabbedPane;

    AcceptAllChangesAction(ChatToolWindowTabbedPane tabbedPane) {
      super(
          CodeGPTBundle.get("toolwindow.chat.toolbar.acceptAllChanges"),
          CodeGPTBundle.get("toolwindow.chat.toolbar.acceptAllChanges.description"),
          Icons.GreenCheckmark);
      this.tabbedPane = tabbedPane;
    }

    @Override
    public @NotNull ActionUpdateThread getActionUpdateThread() {
      return ActionUpdateThread.EDT;
    }

    @Override
    public void actionPerformed(@NotNull AnActionEvent e) {
      tabbedPane.tryFindActiveTabPanel().ifPresent(ChatToolWindowTabPanel::applyAllChanges);
    }

    @Override
    public void update(@NotNull AnActionEvent e) {
      var hasPendingChanges = tabbedPane.tryFindActiveTabPanel()
          .map(ChatToolWindowTabPanel::hasPendingChanges)
          .orElse(false);
      e.getPresentation().setEnabled(hasPendingChanges);
    }
  }

  private static class AdjustChatFontSizeAction extends DumbAwareAction {

    private final int delta;
    private final ChatToolWindowTabbedPane tabbedPane;

    AdjustChatFontSizeAction(
        String text,
        String description,
        Icon icon,
        int delta,
        ChatToolWindowTabbedPane tabbedPane) {
      super(text, description, icon);
      this.delta = delta;
      this.tabbedPane = tabbedPane;
    }

    @Override
    public @NotNull ActionUpdateThread getActionUpdateThread() {
      return ActionUpdateThread.EDT;
    }

    @Override
    public void actionPerformed(@NotNull AnActionEvent e) {
      ChatFontSize.adjust(delta);
      tabbedPane.refreshChatFontSize();
    }

    @Override
    public void update(@NotNull AnActionEvent e) {
      e.getPresentation().setEnabled(ChatFontSize.canAdjust(delta));
    }
  }

  private static class SelectedPersonaActionLink extends DumbAwareAction implements
      CustomComponentAction {

    private final Project project;

    SelectedPersonaActionLink(Project project) {
      this.project = project;
    }

    private void showPromptsSettingsDialog() {
      ShowSettingsUtil.getInstance()
          .showSettingsDialog(project, PromptsConfigurable.class);
    }

    @Override
    @NotNull
    public JComponent createCustomComponent(
        @NotNull Presentation presentation,
        @NotNull String place) {
      var selectedPersona = getSelectedPersona();
      var personaName = selectedPersona.getName();
      if (personaName == null) {
        personaName = "No persona selected";
      }

      var link = new ActionLink(personaName, (e) -> {
        showPromptsSettingsDialog();
      });
      link.setExternalLinkIcon();
      if (selectedPersona.getDisabled()) {
        link.setToolTipText("Persona is disabled");
        link.setForeground(JBUI.CurrentTheme.Label.disabledForeground());
      }
      link.setFont(JBUI.Fonts.smallFont());
      link.setBorder(JBUI.Borders.empty(0, 4));
      return link;
    }

    @Override
    public void updateCustomComponent(
        @NotNull JComponent component,
        @NotNull Presentation presentation) {
      if (component instanceof ActionLink actionLink) {
        var selectedPersona = getSelectedPersona();
        var personaName = selectedPersona.getName();
        if (personaName == null) {
          personaName = "No persona selected";
        }

        if (selectedPersona.getDisabled()) {
          actionLink.setText(personaName + " (disabled)");
          actionLink.setForeground(Link.Foreground.DISABLED);
        } else {
          actionLink.setText(personaName);
          actionLink.setForeground(Link.Foreground.ENABLED);
        }
      }
    }

    @Override
    public void actionPerformed(@NotNull AnActionEvent e) {
    }

    private PersonaPromptDetailsState getSelectedPersona() {
      return ApplicationManager.getApplication().getService(PromptsSettings.class)
          .getState()
          .getPersonas()
          .getSelectedPersona();
    }
  }
}
