-- PayFlow Enterprise Merchant Service baseline migration
-- Establishes Flyway schema versioning and required PostgreSQL extensions.
-- Domain tables are introduced in subsequent versioned migrations (V6+).

CREATE EXTENSION IF NOT EXISTS pgcrypto;
