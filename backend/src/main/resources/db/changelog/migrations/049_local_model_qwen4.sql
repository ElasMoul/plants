--liquibase formatted sql
--changeset plantpal:049-local-model-qwen4
-- The local text model is now Qwen 4. It has no vision, so the local vision option is no longer
-- offered. Stored vision preferences are left alone: no user is moved to a hosted model.
UPDATE users SET reasoning_model_preference = 'OLLAMA_QWEN4'
WHERE reasoning_model_preference = 'OLLAMA_GEMMA3';
UPDATE ai_model_settings SET id = 'REASONING:OLLAMA_QWEN4' WHERE id = 'REASONING:OLLAMA_GEMMA3';
DELETE FROM ai_model_settings WHERE id = 'VISION:OLLAMA_GEMMA3';
--rollback UPDATE users SET reasoning_model_preference = 'OLLAMA_GEMMA3' WHERE reasoning_model_preference = 'OLLAMA_QWEN4';
--rollback UPDATE ai_model_settings SET id = 'REASONING:OLLAMA_GEMMA3' WHERE id = 'REASONING:OLLAMA_QWEN4';
--rollback INSERT INTO ai_model_settings (id, visible) VALUES ('VISION:OLLAMA_GEMMA3', true);
