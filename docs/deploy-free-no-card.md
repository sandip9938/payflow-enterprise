# Free 24×7 Deployment Guide (No Credit Card): Neon + Render + Vercel

Deploy **PayFlow Enterprise** with **zero credit card** and **zero student email required**:
- **Database:** [Neon.tech](https://neon.tech) — Free PostgreSQL 16 (4 databases in 1 project)
- **Backend (5 Spring Boot services):** [Render.com](https://render.com) — Free Blueprint (`render.yaml`, 512 MB RAM JVM tuning)
- **Frontend (Angular 19 SPA):** [Vercel.com](https://vercel.com) — Permanently free CDN + same-origin proxy (`frontend/vercel.json`)

> **Free-tier note:** Render free services sleep after 15 minutes of inactivity (~30–50s wake-up on the first API call). Vercel frontend loads instantly 24×7.

---

## Step 1 — Create Free PostgreSQL on Neon
1. Sign in at <https://neon.tech> with GitHub or Google.
2. Create project `payflow-enterprise` (Region: **AWS Singapore** to match Render).
3. Inside the Neon SQL Editor (or Databases tab), create **4 databases**:
   ```sql
   CREATE DATABASE payflow_identity;
   CREATE DATABASE payflow_ledger;
   CREATE DATABASE payflow_payment;
   CREATE DATABASE payflow_merchant;
   ```
4. Note your Neon host, username, and password. Your JDBC URLs look like:
   ```text
   jdbc:postgresql://<NEON_HOST>/payflow_identity?sslmode=require
   jdbc:postgresql://<NEON_HOST>/payflow_ledger?sslmode=require
   jdbc:postgresql://<NEON_HOST>/payflow_payment?sslmode=require
   jdbc:postgresql://<NEON_HOST>/payflow_merchant?sslmode=require
   ```

## Step 2 — Generate 2 Strong Shared Secrets (Keep Private!)
Run locally in PowerShell (or bash `openssl`):
```bash
openssl rand -base64 48   # JWT_SECRET
openssl rand -hex 32      # INTERNAL_SERVICE_TOKEN
```
Use the **exact same** `JWT_SECRET` and `INTERNAL_SERVICE_TOKEN` across all 4 domain services.

## Step 3 — Deploy Backend Blueprint on Render
1. Sign in at <https://render.com> with GitHub.
2. Click **New → Blueprint** → select `sandip9938/payflow-enterprise` (branch `chore/oracle-free-deploy` until merged to `main`/`develop`).
3. Fill the prompted env vars for each service:
   - `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` (matching each service's Neon DB URL above)
   - `JWT_SECRET` & `INTERNAL_SERVICE_TOKEN` (same value on all 4 domain services)
   - `CORS_ALLOWED_ORIGINS` on `payflow-api-gateway`: your Vercel URL from Step 4 (e.g., `https://payflow-enterprise.vercel.app`)
4. Click **Apply** and wait for all 5 services to report **Live**.
   *(If Render assigns different `*.onrender.com` slugs, update the `*_SERVICE_URL` env vars and `frontend/vercel.json` to match.)*

## Step 4 — Deploy Frontend on Vercel
1. Sign in at <https://vercel.com> with GitHub.
2. Click **Add New → Project** → import `sandip9938/payflow-enterprise`.
3. Set **Root Directory** to `frontend`.
4. Leave Build Command (`npm run build`) and Output Directory (`dist/payflow-frontend/browser`) — auto-read from `frontend/vercel.json`.
5. Click **Deploy**. Copy your live URL (e.g. `https://payflow-enterprise.vercel.app`) and paste it into `payflow-api-gateway`'s `CORS_ALLOWED_ORIGINS` on Render.

## Step 5 — Verify Live Deployment
- Open `https://<your-app>.vercel.app` (loads instantly with self-hosted `Inter` + `JetBrains Mono` fonts).
- Check `https://<your-app>.vercel.app/actuator/health` → `{"status":"UP",...}`.
- Register an account and log in!

---

## Optional: Keep Render Awake (Avoid Cold Start)
You can ping `https://payflow-api-gateway.onrender.com/actuator/health` every 14 minutes via a free monitor such as <https://uptimerobot.com> (keep within Render's free monthly instance hours).
