import { Component } from '@angular/core';

@Component({
  selector: 'pf-hero-card-stack',
  standalone: true,
  template: `
    <div class="stack-wrap" aria-label="Sample PayFlow platform preview">
      <div class="card-glow" aria-hidden="true"></div>

      <article class="vault-card">
        <div class="card-top">
          <div class="chip-group">
            <svg class="emv-chip" viewBox="0 0 38 28" aria-hidden="true">
              <rect x="1" y="1" width="36" height="26" rx="5" fill="none" stroke="currentColor" stroke-width="1.5" />
              <line x1="12" y1="1" x2="12" y2="27" stroke="currentColor" stroke-width="1.2" />
              <line x1="26" y1="1" x2="26" y2="27" stroke="currentColor" stroke-width="1.2" />
              <line x1="1" y1="10" x2="12" y2="10" stroke="currentColor" stroke-width="1.2" />
              <line x1="26" y1="10" x2="37" y2="10" stroke="currentColor" stroke-width="1.2" />
              <line x1="1" y1="18" x2="12" y2="18" stroke="currentColor" stroke-width="1.2" />
              <line x1="26" y1="18" x2="37" y2="18" stroke="currentColor" stroke-width="1.2" />
            </svg>
            <span class="brand-mark mono">PAYFLOW VAULT</span>
          </div>
          <span class="sample-badge mono">SAMPLE PREVIEW</span>
        </div>

        <div class="card-balance">
          <span class="bal-label mono">DEMO BALANCE · INR</span>
          <strong class="bal-value mono">₹1,24,500<span class="frac">.0000</span></strong>
        </div>

        <div class="card-bottom mono">
          <span>•••• &nbsp;•••• &nbsp;•••• &nbsp;4821</span>
          <span class="tier-tag">TIER_2 · ACTIVE</span>
        </div>
      </article>

      <div class="floating-pills">
        <div class="float-pill pill-recon glass-panel mono">
          <i class="status-dot success"></i>
          <span>RECON: <strong>HEALTHY</strong></span>
        </div>

        <div class="float-pill pill-ledger glass-panel mono">
          <span class="eq-tag">DR = CR</span>
          <span>₹250.0000 balanced</span>
        </div>

        <div class="float-pill pill-webhook glass-panel mono">
          <i class="status-dot accent"></i>
          <span>WEBHOOK <strong>200 OK</strong> · HMAC</span>
        </div>
      </div>
    </div>
  `,
  styles: `
    .stack-wrap {
      position: relative;
      display: flex;
      flex-direction: column;
      align-items: center;
      justify-content: center;
      padding: 2.25rem 0.5rem;
      min-width: 0;
      width: 100%;
    }
    .card-glow {
      position: absolute;
      inset: 14% 8%;
      border-radius: 999px;
      background: radial-gradient(circle, var(--aurora-1) 0%, var(--aurora-2) 55%, transparent 75%);
      filter: blur(36px);
      pointer-events: none;
    }
    .vault-card {
      position: relative;
      z-index: 2;
      width: min(100%, 400px);
      aspect-ratio: 1.586 / 1;
      padding: 1.45rem 1.5rem;
      border-radius: 20px;
      display: flex;
      flex-direction: column;
      justify-content: space-between;
      color: #f8fafc;
      background:
        linear-gradient(135deg, rgba(99, 102, 241, 0.28) 0%, rgba(15, 23, 42, 0.92) 48%, rgba(13, 148, 136, 0.34) 100%),
        #0f172a;
      border: 1px solid rgba(255, 255, 255, 0.22);
      box-shadow:
        0 26px 60px rgba(2, 6, 23, 0.52),
        inset 0 1px 0 rgba(255, 255, 255, 0.26);
      transform: perspective(1000px) rotateY(-6deg) rotateX(4deg);
      transition: transform 280ms ease, box-shadow 280ms ease;
    }
    .vault-card:hover {
      transform: perspective(1000px) rotateY(-2deg) rotateX(2deg) translateY(-4px);
    }
    .card-top {
      display: flex;
      justify-content: space-between;
      align-items: center;
      gap: 0.5rem;
    }
    .chip-group {
      display: flex;
      align-items: center;
      gap: 0.6rem;
    }
    .emv-chip {
      width: 34px;
      height: 25px;
      color: rgba(226, 232, 240, 0.82);
      flex-shrink: 0;
    }
    .brand-mark {
      font-size: 0.72rem;
      font-weight: 700;
      letter-spacing: 0.12em;
      color: rgba(226, 232, 240, 0.92);
    }
    .sample-badge {
      font-size: 0.6rem;
      font-weight: 700;
      letter-spacing: 0.06em;
      padding: 0.18rem 0.5rem;
      border-radius: 999px;
      background: rgba(255, 255, 255, 0.12);
      border: 1px solid rgba(255, 255, 255, 0.22);
      color: #e2e8f0;
      white-space: nowrap;
    }
    .card-balance {
      display: flex;
      flex-direction: column;
      gap: 0.22rem;
    }
    .bal-label {
      font-size: 0.64rem;
      letter-spacing: 0.08em;
      color: rgba(203, 213, 225, 0.78);
    }
    .bal-value {
      font-size: clamp(1.38rem, 3.6vw, 1.92rem);
      font-weight: 700;
      letter-spacing: -0.02em;
      color: #ffffff;
    }
    .frac {
      font-size: 0.62em;
      color: rgba(148, 163, 184, 0.92);
    }
    .card-bottom {
      display: flex;
      justify-content: space-between;
      align-items: center;
      gap: 0.5rem;
      font-size: 0.74rem;
      color: rgba(226, 232, 240, 0.88);
    }
    .tier-tag {
      font-size: 0.64rem;
      color: #5eead4;
      font-weight: 600;
      white-space: nowrap;
    }
    .floating-pills {
      position: relative;
      z-index: 3;
      width: min(100%, 420px);
      display: flex;
      flex-wrap: wrap;
      justify-content: center;
      gap: 0.55rem;
      margin-top: -0.55rem;
    }
    .float-pill {
      display: inline-flex;
      align-items: center;
      gap: 0.45rem;
      padding: 0.42rem 0.78rem;
      border-radius: var(--radius-pill);
      font-size: 0.69rem;
      font-weight: 600;
      color: var(--text-primary);
      border-color: var(--glass-border-strong);
      background: var(--bg-surface-strong);
      white-space: nowrap;
      animation: gentleFloat 4.8s ease-in-out infinite;
    }
    .pill-ledger {
      animation-delay: -1.6s;
    }
    .pill-webhook {
      animation-delay: -3.1s;
    }
    .status-dot {
      width: 7px;
      height: 7px;
      border-radius: 50%;
      display: inline-block;
    }
    .status-dot.success {
      background: var(--status-success-fg);
      box-shadow: 0 0 8px var(--status-success-fg);
    }
    .status-dot.accent {
      background: var(--accent-secondary);
      box-shadow: 0 0 8px var(--accent-secondary);
    }
    .eq-tag {
      padding: 0.1rem 0.36rem;
      border-radius: 5px;
      background: var(--accent-soft);
      color: var(--accent-primary);
      font-weight: 800;
    }
    @keyframes gentleFloat {
      0%, 100% {
        transform: translateY(0);
      }
      50% {
        transform: translateY(-4px);
      }
    }
    @media (max-width: 520px) {
      .stack-wrap {
        padding: 1rem 0;
      }
      .vault-card {
        transform: none;
        padding: 1.15rem 1.1rem;
      }
      .vault-card:hover {
        transform: none;
      }
      .floating-pills {
        margin-top: 0.75rem;
      }
      .float-pill {
        animation: none;
      }
    }
  `,
})
export class HeroCardStackComponent {}
