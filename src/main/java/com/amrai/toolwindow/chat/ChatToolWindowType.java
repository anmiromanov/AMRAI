package com.amrai.toolwindow.chat;

public enum ChatToolWindowType {
  CODEGPT_CHAT("AMRAI Chat"),
  CODEGPT_CHAT_WITHOUT_PERSONA("AMRAI Chat without Persona"),
  CODEGPT_CHAT_WITH_PERSONA("AMRAI Chat with Persona");

  private final String name;

  ChatToolWindowType(String name) {
    this.name = name;
  }
}
