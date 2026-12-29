-- Keep the Flyway schema aligned with Train.userId.
-- Nullable to preserve compatibility with existing train records.
ALTER TABLE train
    ADD COLUMN IF NOT EXISTS user_id VARCHAR(255);
