package com.amrai.toolwindow.chat;

import static java.util.Objects.requireNonNull;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.ComponentContainer;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowAnchor;
import com.intellij.openapi.wm.ToolWindowManager;
import com.intellij.ui.content.Content;
import com.amrai.CodeGPTBundle;
import com.amrai.Icons;
import com.amrai.completions.ConversationType;
import com.amrai.conversations.Conversation;
import com.amrai.conversations.message.Message;
import com.amrai.settings.prompts.PromptsSettings;
import com.amrai.toolwindow.ProxyAIToolWindowFactory;
import com.amrai.toolwindow.ToolWindowInitialState;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;
import org.jetbrains.annotations.NotNull;

@Service(Service.Level.PROJECT)
public final class ChatToolWindowContentManager {

  private final Project project;

  public ChatToolWindowContentManager(Project project) {
    this.project = project;
  }

  public void sendMessageInNewTab(Message message, ConversationType conversationType) {
    createNewTabPanel().sendMessage(message, conversationType);
  }

  public void sendMessage(Message message) {
    sendMessage(message, ConversationType.DEFAULT);
  }

  public void sendMessage(Message message, ConversationType conversationType) {
    getToolWindow().show();

    var startInNewWindow = ApplicationManager.getApplication().getService(PromptsSettings.class)
        .getState()
        .getChatActions()
        .getStartInNewWindow();
    if (startInNewWindow) {
      createNewTabPanel().sendMessage(message, conversationType);
      return;
    }

    tryFindActiveChatTabPanel()
        .orElseGet(this::createNewTabPanel)
        .sendMessage(message, conversationType);
  }

  public Optional<ChatToolWindowTabPanel> tryFindActiveChatTabPanel() {
    return tryFindChatTabbedPane().flatMap(ChatToolWindowTabbedPane::tryFindActiveTabPanel);
  }

  public void displayConversation(@NotNull Conversation conversation) {
    displayChatTab();
    tryFindChatToolWindowPanel().ifPresent(chatPanel -> chatPanel.getChatTabbedPane()
        .tryFindTabTitle(conversation.getId())
        .ifPresentOrElse(
            title -> chatPanel.getChatTabbedPane()
                .setSelectedIndex(chatPanel.getChatTabbedPane().indexOfTab(title)),
            () -> chatPanel.createAndSelectConversationTab(
                new ToolWindowInitialState(conversation))));
  }

  public ChatToolWindowTabPanel createNewTabPanel() {
    displayChatTab();
    return tryFindChatToolWindowPanel()
        .map(ChatToolWindowPanel::createAndSelectNewTabPanel)
        .orElseThrow();
  }

  public void displayChatTab() {
    var toolWindow = getToolWindow();
    toolWindow.show();

    var contentManager = toolWindow.getContentManager();
    tryFindFirstChatTabContent().ifPresentOrElse(
        contentManager::setSelectedContent,
        () -> contentManager.setSelectedContent(requireNonNull(contentManager.getContent(0)))
    );
  }

  public Optional<ChatToolWindowTabbedPane> tryFindChatTabbedPane() {
    var chatTabContent = tryFindFirstChatTabContent();
    if (chatTabContent.isPresent()) {
      var chatToolWindowPanel = (ChatToolWindowPanel) chatTabContent.get().getComponent();
      return Optional.of(chatToolWindowPanel.getChatTabbedPane());
    }
    return Optional.empty();
  }

  public Optional<ChatToolWindowPanel> tryFindChatToolWindowPanel() {
    return tryFindFirstChatTabContent()
        .map(ComponentContainer::getComponent)
        .filter(component -> component instanceof ChatToolWindowPanel)
        .map(component -> (ChatToolWindowPanel) component);
  }

  public void resetAll() {
    tryFindChatTabbedPane().ifPresent(ChatToolWindowTabbedPane::clearAll);
  }

  public @NotNull ToolWindow getToolWindow() {
    var toolWindowManager = ToolWindowManager.getInstance(project);
    var toolWindow = toolWindowManager.getToolWindow("AMRAI");
    if (toolWindow != null) {
      return toolWindow;
    }

    var registeredToolWindow = toolWindowManager.registerToolWindow(
        "AMRAI",
        true,
        ToolWindowAnchor.RIGHT);
    registeredToolWindow.setIcon(Icons.DefaultSmall);
    registeredToolWindow.setStripeTitle(CodeGPTBundle.get("project.label"));
    new ProxyAIToolWindowFactory().createToolWindowContent(project, registeredToolWindow);
    return registeredToolWindow;
  }

  private Optional<Content> tryFindFirstChatTabContent() {
    return Arrays.stream(getToolWindow().getContentManager().getContents())
        .filter(content -> "Chat".equals(content.getTabName()))
        .findFirst();
  }

  public void clearAllTags() {
    tryFindActiveChatTabPanel().ifPresent(ChatToolWindowTabPanel::clearAllTags);
  }
}
