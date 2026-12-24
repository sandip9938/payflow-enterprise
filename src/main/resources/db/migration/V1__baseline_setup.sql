-- PayFlow Enterprise baseline migration (Issue #2)
-- Establishes Flyway schema versioning and required PostgreSQL extensions.
-- Domain tables are introduced strictly in subsequent versioned migrations (V2+).

CREATE EXTENSION IF NOT EXISTS pgcrypto;
