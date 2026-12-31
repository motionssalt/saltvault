-- Round 2.1: Add nullable encrypted copy of API key so admin can re-view/copy keys
-- created from this point forward. Existing legacy rows keep key_enc = NULL and can
-- be rotated to generate a new viewable key. Never touches slots or session rows.
ALTER TABLE api_keys ADD COLUMN key_enc TEXT;
