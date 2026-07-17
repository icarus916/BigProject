USE little_blue_note;

-- Existing Docker volumes were created with a non-generated post id.
-- This migration is safe when seeded ids already exist: MySQL continues at MAX(id) + 1.
ALTER TABLE lbn_post
  MODIFY COLUMN id BIGINT NOT NULL AUTO_INCREMENT;
