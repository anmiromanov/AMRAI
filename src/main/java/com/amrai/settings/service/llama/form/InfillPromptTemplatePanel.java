package com.amrai.settings.service.llama.form;

import com.amrai.codecompletions.InfillPromptTemplate;
import com.amrai.codecompletions.InfillRequest;

public class InfillPromptTemplatePanel extends BasePromptTemplatePanel<InfillPromptTemplate> {

  public InfillPromptTemplatePanel(
      InfillPromptTemplate initiallySelectedTemplate,
      boolean enabled) {
    super(
        InfillPromptTemplate.class,
        initiallySelectedTemplate,
        enabled,
        "settingsConfigurable.service.llama.infillTemplate.comment");
  }

  @Override
  protected String buildPromptDescription(InfillPromptTemplate template) {
    return template.buildPrompt(new InfillRequest
        .Builder("PREFIX", "SUFFIX", 0)
        .build());
  }
}
