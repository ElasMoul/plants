package com.plantpal.user.entity;

public enum ReasoningModelPreference {
  DEEPSEEK_R1,
  GITHUB_O4_MINI,
  GITHUB_GPT41_MINI,
  OLLAMA_QWEN4,
  ANTHROPIC_CLAUDE,
  DEEPSEEK_FLASH,

  /**
   * @deprecated retired local model name. Kept so older stored values and clients still parse;
   *     routing treats it identically to {@link #OLLAMA_QWEN4}.
   */
  @Deprecated
  OLLAMA_GEMMA3,

  /**
   * @deprecated retired local model name, treated identically to {@link #OLLAMA_QWEN4}.
   */
  @Deprecated
  OLLAMA_LLAVA
}
