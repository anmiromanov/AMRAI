package com.amrai.toolwindow.chat;

import static com.intellij.openapi.ui.Messages.OK;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.Project;
import com.amrai.EncodingManager;
import com.amrai.codecompletions.CompletionProgressNotifier;
import com.amrai.completions.ChatCompletionParameters;
import com.amrai.completions.ChatError;
import com.amrai.completions.CompletionResponseEventListener;
import com.amrai.conversations.Conversation;
import com.amrai.conversations.ConversationService;
import com.amrai.conversations.message.Message;
import com.amrai.events.CodeGPTEvent;
import com.amrai.toolwindow.chat.ui.ChatMessageResponseBody;
import com.amrai.toolwindow.chat.ui.textarea.TotalTokensPanel;
import com.amrai.toolwindow.ui.ResponseMessagePanel;
import com.amrai.toolwindow.ui.UserMessagePanel;
import com.amrai.ui.OverlayUtil;
import com.amrai.ui.textarea.UserInputPanel;
import java.util.concurrent.ConcurrentLinkedQueue;
import javax.swing.Timer;

abstract class ToolWindowCompletionResponseEventListener implements
    CompletionResponseEventListener {

  private static final int UPDATE_INTERVAL_MS = 20;

  private final Project project;
  private final EncodingManager encodingManager;
  private final ResponseMessagePanel responsePanel;
  private final UserMessagePanel userMessagePanel;
  private ChatMessageResponseBody responseContainer;
  private final TotalTokensPanel totalTokensPanel;
  private final UserInputPanel userInputPanel;

  private final Timer updateTimer = new Timer(UPDATE_INTERVAL_MS, e -> processBufferedMessages());
  private final ConcurrentLinkedQueue<String> messageBuffer = new ConcurrentLinkedQueue<>();
  private boolean stopped = false;
  private boolean streamResponseReceived = false;

  public ToolWindowCompletionResponseEventListener(
      Project project,
      UserMessagePanel userMessagePanel,
      ResponseMessagePanel responsePanel,
      TotalTokensPanel totalTokensPanel,
      UserInputPanel userInputPanel) {
    this.encodingManager = EncodingManager.getInstance();
    this.project = project;
    this.userMessagePanel = userMessagePanel;
    this.responsePanel = responsePanel;
    this.totalTokensPanel = totalTokensPanel;
    this.userInputPanel = userInputPanel;
  }

  public abstract void handleTokensExceededPolicyAccepted();

  private ChatMessageResponseBody getResponseContainer() {
    if (responseContainer == null && responsePanel != null) {
      responseContainer = responsePanel.getResponseComponent();
    }
    return responseContainer;
  }

  @Override
  public void handleRequestOpen() {
    updateTimer.start();
  }

  @Override
  public void handleMessage(String partialMessage) {
    streamResponseReceived = true;

    try {
      var ongoingTokens = encodingManager.countTokens(partialMessage);
      messageBuffer.offer(partialMessage);
      ApplicationManager.getApplication().invokeLater(() ->
          totalTokensPanel.update(totalTokensPanel.getTokenDetails().getTotal() + ongoingTokens)
      );
    } catch (Exception e) {
      var container = getResponseContainer();
      if (container != null) {
        container.displayError("Something went wrong.");
      }
      throw new RuntimeException("Error while updating the content", e);
    }
  }

  @Override
  public void handleError(ChatError error, Throwable ex) {
    ApplicationManager.getApplication().invokeLater(() -> {
      try {
        if ("insufficient_quota".equals(error.getCode())) {
          var container = getResponseContainer();
          if (container != null) {
            container.displayQuotaExceeded();
          }
        } else {
          var container = getResponseContainer();
          if (container != null) {
            container.displayError(error.getMessage());
          }
        }
      } finally {
        stopStreaming(responseContainer);
      }
    });
  }

  @Override
  public void handleTokensExceeded(Conversation conversation, Message message) {
    ApplicationManager.getApplication().invokeLater(() -> {
      var answer = OverlayUtil.showTokenLimitExceededDialog();
      if (answer == OK) {
        ConversationService.getInstance().discardTokenLimits(conversation);
        handleTokensExceededPolicyAccepted();
      } else {
        stopStreaming(responseContainer);
      }
    });
  }

  @Override
  public void handleCompleted(String fullMessage, ChatCompletionParameters callParameters) {
    ApplicationManager.getApplication().invokeLater(() -> {
      if (fullMessage != null) {
        ConversationService.getInstance().saveMessage(fullMessage, callParameters);

        try {
          responsePanel.enableAllActions(true);
          if (!streamResponseReceived && !fullMessage.isEmpty()) {
            var container = getResponseContainer();
            if (container != null) {
              container.withResponse(fullMessage);
            }
          }
          totalTokensPanel.updateUserPromptTokens(userInputPanel.getText());
          totalTokensPanel.updateConversationTokens(callParameters.getConversation());
        } finally {
          stopStreaming(responseContainer);
        }
      }
    });
  }

  @Override
  public void handleCodeGPTEvent(CodeGPTEvent event) {
    var container = getResponseContainer();
    if (container != null) {
      container.handleCodeGPTEvent(event);
    }
  }

  private void processBufferedMessages() {
    if (messageBuffer.isEmpty()) {
      if (stopped) {
        updateTimer.stop();
      }
      return;
    }

    StringBuilder accumulatedMessage = new StringBuilder();
    String message;
    while ((message = messageBuffer.poll()) != null) {
      accumulatedMessage.append(message);
    }

    var container = getResponseContainer();
    if (container != null) {
      container.updateMessage(accumulatedMessage.toString());
    }
  }

  private void stopStreaming(ChatMessageResponseBody responseContainer) {
    stopped = true;
    userInputPanel.setSubmitEnabled(true);
    userInputPanel.setStopEnabled(false);
    userMessagePanel.enableAllActions(true);
    responsePanel.enableAllActions(true);
    if (responseContainer != null) {
      responseContainer.hideCaret();
      responseContainer.finishThinking();
    }
    CompletionProgressNotifier.update(project, false);
  }
}
