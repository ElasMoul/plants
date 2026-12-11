-- PLA-128: accounts that had Arabic selected move to English (owner decision, PLA-125).
-- The old value is kept in previous_language so the change can be reversed.
-- Idempotent: migrated rows no longer match 'ar'. Case-insensitive to cover stray variants.
UPDATE users SET previous_language = language, language = 'en'
WHERE lower(language) = 'ar' AND previous_language IS NULL;
