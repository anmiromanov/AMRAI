package com.amrai.conversations.converter;

import com.fasterxml.jackson.core.type.TypeReference;
import com.amrai.conversations.ConversationsContainer;
import com.amrai.util.BaseConverter;

public class ConversationsConverter extends BaseConverter<ConversationsContainer> {

  public ConversationsConverter() {
    super(new TypeReference<>() {});
  }
}
