package com.amrai.completions;

import com.amrai.conversations.Conversation;
import com.amrai.conversations.message.Message;
import com.amrai.events.CodeGPTEvent;
import javax.swing.JPanel;

public interface CompletionResponseEventListener {

  default void handleMessage(String message) {
  }

  default void handleError(ChatError error, Throwable ex) {
  }

  default void handleTokensExceeded(Conversation conversation, Message message) {
  }

  default void handleCompleted(String fullMessage) {
  }

  default void handleCompleted(String fullMessage, ChatCompletionParameters callParameters) {
  }

  default void handleCodeGPTEvent(CodeGPTEvent event) {
  }

  default void handleRequestOpen() {
  }
}
