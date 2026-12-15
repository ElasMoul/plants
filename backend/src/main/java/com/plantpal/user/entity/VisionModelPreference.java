package com.plantpal.user.entity;

public enum VisionModelPreference {
  GITHUB_GPT4O,
  GITHUB_GPT41,
  PLANTNET,
  ANTHROPIC_CLAUDE,
  DEEPSEEK_FLASH,

  /**
   * @deprecated there is no local vision model. Kept so stored values still parse; it is reported
   *     unavailable and a scan that uses it fails.
   */
  @Deprecated
  OLLAMA_GEMMA3,

  /**
   * @deprecated there is no local vision model; treated identically to {@link #OLLAMA_GEMMA3}.
   */
  @Deprecated
  OLLAMA_LLAVA
}
