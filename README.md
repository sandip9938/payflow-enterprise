# FinTech – PayFlow Enterprise

> **Status:** Architecture & Project Planning Complete — Implementation starting with **Issue #1**  
> **Architecture:** Modular Monolith · Double-Entry Ledger · Transactional Outbox  
> **Stack:** Java 21 · Spring Boot 3.4 · Spring Security 6 · Spring Data JPA · PostgreSQL 16 · Flyway · Maven · Docker · Angular 18+ (Milestone 7)

---

## Overview

**PayFlow Enterprise** is an industry-grade **Digital Wallet, Double-Entry Ledger, and Merchant Payment Orchestration Platform** built solo, issue-by-issue, using real FinTech engineering practices:

- **Immutable Double-Entry Ledger** (`DEBIT` / `CREDIT` journals balancing to zero, `NUMERIC(19, 4)` + `BigDecimal`)
- **Idempotent Money-Moving APIs** (`Idempotency-Key` with SHA-256 request hash verification)
- **Concurrency & Deadlock Safety** (deterministic ascending `account_id` `PESSIMISTIC_WRITE` row locking)
- **Payment State Machine** (`INITIATED → PENDING → PROCESSING → SUCCEEDED / FAILED / PARTIALLY_REFUNDED / REFUNDED / REVERSED`)
- **Reliable Webhooks via Transactional Outbox** (HMAC-SHA256 signatures, exponential backoff, `FOR UPDATE SKIP LOCKED`)
- **Role-Based Access Control** (`ROLE_USER`, `ROLE_MERCHANT`, `ROLE_ADMIN`, `ROLE_AUDITOR`) with short-lived JWT + rotating hashed refresh tokens
- **Compliance & Operations** (KYC tiers, velocity/risk alerts, immutable audit logs, daily ledger reconciliation)

*(Note: Features listed above represent the planned roadmap. Check closed issues and merged PRs for currently implemented & verified functionality.)*

---

## Documentation

- [Architecture & Engineering Blueprint](docs/architecture.md) — Business analysis, ADRs, Mermaid diagrams, 18-table PostgreSQL schema, API catalog, security & logging strategy
- [Development Roadmap & GitHub Backlog](docs/roadmap.md) — 7 Milestones, strict 16-step Git workflow, labels, and all 30 issues

---

## Branching Strategy

- `main` — Production-ready releases only
- `develop` — Integration branch (PR-only, no direct pushes)
- `feature/issue-XX-short-name` — Individual feature branches
- `fix/issue-XX-short-name` — Individual bug-fix branches

---

## Getting Started

Local build, database setup, and run instructions will be added in **Issue #1** (`chore: initialize Spring Boot 3.4 project skeleton, Maven setup, and baseline config`).
