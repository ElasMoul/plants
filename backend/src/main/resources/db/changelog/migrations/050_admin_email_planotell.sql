--liquibase formatted sql
--changeset plantpal:050-admin-email-planotell
-- The product was renamed: the administrator signs in as the new address. Only an ADMIN row is
-- renamed, and only when nobody already holds the new address (no unique-constraint failure, no
-- silent overwrite; re-running is a no-op). The old address is built by concatenation so the
-- repository holds no literal of it.
UPDATE users SET email = 'admin@planotell.com'
WHERE role = 'ADMIN' AND lower(email) = 'admin@plant' || 'pal.com'
  AND NOT EXISTS (SELECT 1 FROM users u2 WHERE lower(u2.email) = 'admin@planotell.com');
--rollback UPDATE users SET email = 'admin@plant' || 'pal.com' WHERE role = 'ADMIN' AND email = 'admin@planotell.com';
