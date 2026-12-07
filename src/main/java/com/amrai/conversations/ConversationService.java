package com.amrai.conversations;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.amrai.completions.ChatToolCall;
import com.amrai.completions.ChatCompletionParameters;
import com.amrai.conversations.message.Message;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jetbrains.annotations.NotNull;

@Service
public final class ConversationService {

  private static final Logger LOG = Logger.getInstance(ConversationService.class);

  private final ConversationsState conversationState = ConversationsState.getInstance();

  private ConversationService() {
  }

  public static ConversationService getInstance() {
    return ApplicationManager.getApplication().getService(ConversationService.class);
  }

  public List<Conversation> getSortedConversations() {
    var snapshot = new ArrayList<>(conversationState.conversations);
    var insertionOrder = new IdentityHashMap<Conversation, Integer>();
    for (int i = 0; i < snapshot.size(); i++) {
      insertionOrder.put(snapshot.get(i), i);
    }
    snapshot.sort((left, right) -> {
      int byUpdatedOn = right.getUpdatedOn().compareTo(left.getUpdatedOn());
      if (byUpdatedOn != 0) {
        return byUpdatedOn;
      }
      // Ties are resolved by the original list order so that the most recently
      // appended conversation stays first instead of changing between reads.
      return Integer.compare(
          insertionOrder.getOrDefault(right, 0),
          insertionOrder.getOrDefault(left, 0));
    });
    return snapshot;
  }

  public Conversation createConversation() {
    var conversation = new Conversation();
    conversation.setId(UUID.randomUUID());
    conversation.setCreatedOn(LocalDateTime.now());
    conversation.setUpdatedOn(LocalDateTime.now());
    return conversation;
  }

  public void addConversation(Conversation conversation) {
    conversationState.conversations.add(conversation);
  }

  public void saveMessage(String response, ChatCompletionParameters callParameters) {
    var conversation = callParameters.getConversation();
    var message = callParameters.getMessage();
    var conversationMessages = conversation.getMessages();
    if (callParameters.getRetry() && !conversationMessages.isEmpty()) {
      var messageToBeSaved = conversationMessages.stream()
          .filter(item -> item.getId().equals(message.getId()))
          .findFirst().orElseThrow();
      messageToBeSaved.setResponse(response);
      saveConversation(conversation);
      return;
    }

    message.setResponse(response);
    conversation.addMessage(message);
    saveConversation(conversation);
  }

  public void saveMessage(@NotNull Conversation conversation, @NotNull Message message) {
    conversation.setUpdatedOn(LocalDateTime.now());
    var messages = conversation.getMessages();
    var existingIndex = -1;
    for (int i = 0; i < messages.size(); i++) {
      if (Objects.equals(messages.get(i).getId(), message.getId())) {
        existingIndex = i;
        break;
      }
    }
    if (existingIndex >= 0) {
      messages.set(existingIndex, message);
    } else {
      conversation.addMessage(message);
    }
    saveConversation(conversation);
  }

  public void saveAssistantMessageWithToolCalls(@NotNull Conversation conversation, @NotNull Message message, List<ChatToolCall> toolCalls) {
    if (toolCalls != null && !toolCalls.isEmpty()) {
      for (ChatToolCall toolCall : toolCalls) {
        message.addToolCall(toolCall);
      }
    }
    conversation.setUpdatedOn(LocalDateTime.now());
    saveConversation(conversation);
  }

  public void saveAssistantMessageWithToolCalls(ChatCompletionParameters callParameters, List<ChatToolCall> toolCalls) {
    saveAssistantMessageWithToolCalls(callParameters.getConversation(), callParameters.getMessage(), toolCalls);
  }

  public void saveToolExecutionResults(@NotNull Conversation conversation, @NotNull Message message, Map<String, String> toolExecutionResults) {
    if (toolExecutionResults != null && !toolExecutionResults.isEmpty()) {
      toolExecutionResults.forEach(message::addToolCallResult);
    }
    saveConversation(conversation);
  }

  public void saveConversation(Conversation conversation) {
    conversation.setUpdatedOn(LocalDateTime.now());
    var conversations = conversationState.conversations;
    conversations.removeIf(c -> c.getId().equals(conversation.getId()));
    conversations.add(conversation);
    conversationState.setCurrentConversation(conversation);
  }

  public Conversation startConversation(Project project) {
    return startConversation(project != null ? project.getBasePath() : null);
  }

  private Conversation startConversation(String projectPath) {
    var conversation = createConversation();
    conversation.setProjectPath(projectPath);
    conversationState.setCurrentConversation(conversation);
    addConversation(conversation);
    return conversation;
  }

  public void clearAll() {
    conversationState.conversations.clear();
    conversationState.setCurrentConversation(null);
  }

  public void deleteConversation(Conversation conversation) {
    conversationState.conversations.removeIf(it -> it.getId().equals(conversation.getId()));
  }

  public void deleteSelectedConversation() {
    var nextConversation = getPreviousConversation();
    if (nextConversation.isEmpty()) {
      nextConversation = getNextConversation();
    }

    var currentConversation = ConversationsState.getCurrentConversation();
    if (currentConversation != null) {
      deleteConversation(currentConversation);
      nextConversation.ifPresent(conversationState::setCurrentConversation);
    } else {
      throw new RuntimeException("Tried to delete a conversation that hasn't been set");
    }
  }

  public void discardTokenLimits(Conversation conversation) {
    conversation.discardTokenLimits();
    saveConversation(conversation);
  }

  public Optional<Conversation> getPreviousConversation() {
    return tryGetNextOrPreviousConversation(true);
  }

  public Optional<Conversation> getNextConversation() {
    return tryGetNextOrPreviousConversation(false);
  }

  private Optional<Conversation> tryGetNextOrPreviousConversation(boolean isPrevious) {
    var currentConversation = ConversationsState.getCurrentConversation();
    if (currentConversation != null) {
      var sortedConversations = getSortedConversations();
      for (int i = 0; i < sortedConversations.size(); i++) {
        var conversation = sortedConversations.get(i);
        if (conversation != null && conversation.getId().equals(currentConversation.getId())) {
          // higher index indicates older conversation
          var previousIndex = isPrevious ? i + 1 : i - 1;
          if (isPrevious ? previousIndex < sortedConversations.size() : previousIndex != -1) {
            return Optional.of(sortedConversations.get(previousIndex));
          }
        }
      }
    }
    return Optional.empty();
  }
}
