package com.amrai.conversations.converter;

import com.fasterxml.jackson.core.type.TypeReference;
import com.amrai.conversations.Conversation;
import com.amrai.util.BaseConverter;

public class ConversationConverter extends BaseConverter<Conversation> {

  public ConversationConverter() {
    super(new TypeReference<>() {});
  }
}
