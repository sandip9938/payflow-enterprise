# Deploy PayFlow Enterprise 24×7 for Free (Oracle Cloud Always Free)

This guide deploys **all 8 PayFlow Enterprise containers** plus **Caddy automatic HTTPS** on a single **Oracle Cloud Always Free ARM VM** (₹0/month, 24×7 uptime — ideal for a permanent live resume link).

## 1. Create a Free Domain (DuckDNS)
1. Sign in at <https://www.duckdns.org>.
2. Reserve a subdomain (for example `payflow-enterprise.duckdns.org`).
3. Leave the IP blank for now; you will update it in Step 3.

## 2. Provision an Oracle Cloud Always Free VM
1. Sign in / create an account at <https://www.oracle.com/cloud/free/> (card is verification only, ₹0 charge).
2. Create a Compute Instance:
   - **Image:** Ubuntu 24.04 Minimal (aarch64)
   - **Shape:** `VM.Standard.A1.Flex` — **2–4 OCPUs, 12–24 GB RAM** (Always Free eligible)
   - Download your SSH private key.
3. Under **Networking → VCN → Security Lists → Default Security List**, add Ingress Rules:
   - TCP port `80` from `0.0.0.0/0` (HTTP → HTTPS redirect & ACME SSL challenge)
   - TCP port `443` from `0.0.0.0/0` (HTTPS)
   - Keep `5432` and `8080–8085` **closed**.

## 3. Point Domain & Configure Firewall on VM
Update your DuckDNS record to the VM's **Public IPv4**, then SSH into the VM:

```bash
ssh -i /path/to/key.key ubuntu@<VM_PUBLIC_IP>

# Open ports 80/443 in Ubuntu iptables (Oracle images block them by default)
sudo iptables -I INPUT 6 -m state --state NEW -p tcp --dport 80 -j ACCEPT
sudo iptables -I INPUT 6 -m state --state NEW -p tcp --dport 443 -j ACCEPT
sudo netfilter-persistent save

# Install Docker Engine + Compose plugin
curl -fsSL https://get.docker.com | sh
sudo usermod -aG docker ubuntu
newgrp docker
```

## 4. Clone Repo, Generate Secrets & Launch
```bash
git clone https://github.com/sandip9938/payflow-enterprise.git
cd payflow-enterprise

cp .env.prod.example .env.prod
nano .env.prod
```

Generate strong secrets and paste them into `.env.prod`:

```bash
echo "JWT_SECRET=$(openssl rand -base64 48)"
echo "INTERNAL_SERVICE_TOKEN=$(openssl rand -hex 32)"
echo "POSTGRES_PASSWORD=$(openssl rand -hex 32)"
```

Set `DOMAIN=payflow-enterprise.duckdns.org` (your real DuckDNS hostname), then start the stack:

```bash
docker compose -f docker-compose.prod.yml --env-file .env.prod up -d --build
```

*(First build compiles the 6 Java services and Angular SPA — allow ~5–8 minutes.)*

## 5. Verify HTTPS & Health
```bash
docker compose -f docker-compose.prod.yml ps
curl -fsS https://payflow-enterprise.duckdns.org/healthz
curl -fsS https://payflow-enterprise.duckdns.org/actuator/health
```

- **Live URL:** `https://payflow-enterprise.duckdns.org`
- **Production guards enabled automatically:**
  - `SPRING_PROFILES_ACTIVE=prod` on all 6 Spring Boot services
  - `payflow.outbox.allow-insecure-http=false` (SSRF + HTTPS-only webhooks)
  - `CORS_ALLOWED_ORIGINS=https://${DOMAIN}` (strict single-origin)
  - Postgres (`5432`) and microservices (`8080–8085`) are never exposed publicly
  - Caddy automatically obtains and renews Let's Encrypt TLS certificates
