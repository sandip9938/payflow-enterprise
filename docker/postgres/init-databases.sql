-- Database-per-service logical isolation for local Docker Compose development.
-- Note: payflow_identity is created automatically via POSTGRES_DB.
CREATE DATABASE payflow_ledger;
CREATE DATABASE payflow_payment;
CREATE DATABASE payflow_merchant;
CREATE DATABASE payflow_webhook;
