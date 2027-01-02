import { Component, Input, inject } from '@angular/core';
import { ToastService } from '../../../core/ui/toast.service';
import { AccountSummary } from '../models/wallet.models';

@Component({
  selector: 'pf-virtual-card',
  standalone: true,
  template: `
    <article class="vcard" [class.frozen]="account?.status === 'FROZEN'" [class.closed]="account?.status === 'CLOSED'">
      <div class="sheen" aria-hidden="true"></div>

      <div class="row-top">
        <div class="brand-lockup">
          <span class="chip" aria-hidden="true"></span>
          <span class="eyebrow mono">PAYFLOW · {{ account?.currency || 'INR' }} LIABILITY</span>
        </div>
        <span
          class="status-badge mono"
          [class.active]="account?.status === 'ACTIVE'"
          [class.warn]="account?.status === 'FROZEN'"
          [class.danger]="account?.status === 'CLOSED'"
        >
          <span class="dot"></span>
          {{ account?.status || 'ACTIVE' }}
        </span>
      </div>

      <div class="account-num mono" [title]="account?.accountNumber || ''">
        {{ formatAccountNumber(account?.accountNumber) }}
      </div>

      <div class="row-bottom">
        <div class="holder-col">
          <span class="meta-label">Account Holder</span>
          <strong class="holder-name">{{ holderName || 'PayFlow Member' }}</strong>
        </div>

        <div class="right-col">
          <span class="tier-chip mono">{{ kycTier }}</span>
          @if (account?.id) {
            <button
              type="button"
              class="copy-id mono"
              (click)="copyId(account!.id)"
              title="Copy Wallet UUID for P2P transfers"
            >
              Copy UUID
            </button>
          }
        </div>
      </div>
    </article>
  `,
  styles: `
    .vcard {
      position: relative;
      overflow: hidden;
      border-radius: 22px;
      padding: 1.45rem 1.5rem;
      min-height: 204px;
      display: flex;
      flex-direction: column;
      justify-content: space-between;
      color: #f8fafc;
      background:
        radial-gradient(24rem 14rem at 15% 15%, rgba(129, 140, 248, 0.55), transparent 62%),
        radial-gradient(22rem 14rem at 90% 90%, rgba(45, 212, 191, 0.42), transparent 60%),
        linear-gradient(145deg, #0f172a 0%, #172036 52%, #0b1120 100%);
      border: 1px solid rgba(255, 255, 255, 0.16);
      box-shadow:
        0 20px 44px rgba(0, 0, 0, 0.36),
        inset 0 1px 0 rgba(255, 255, 255, 0.24);
      transition: transform 220ms ease, box-shadow 220ms ease;
    }
    :host-context([data-theme='light']) .vcard {
      color: #0f172a;
      background:
        radial-gradient(24rem 14rem at 14% 14%, rgba(79, 70, 229, 0.26), transparent 62%),
        radial-gradient(22rem 14rem at 90% 88%, rgba(13, 148, 136, 0.24), transparent 62%),
        linear-gradient(145deg, #ffffff 0%, #eef2ff 52%, #e6f4f1 100%);
      border-color: rgba(15, 23, 42, 0.14);
      box-shadow:
        0 18px 36px rgba(15, 23, 42, 0.13),
        inset 0 1px 0 rgba(255, 255, 255, 0.9);
    }
    .vcard:hover {
      transform: translateY(-2px);
    }
    .vcard.frozen {
      filter: saturate(0.45);
    }
    .sheen {
      position: absolute;
      inset: 0;
      pointer-events: none;
      background: linear-gradient(115deg, rgba(255, 255, 255, 0.16) 0%, transparent 38%, rgba(255, 255, 255, 0.04) 72%, transparent 100%);
    }
    .row-top,
    .row-bottom,
    .account-num {
      position: relative;
      z-index: 1;
    }
    .row-top {
      display: flex;
      justify-content: space-between;
      align-items: center;
      gap: 0.75rem;
    }
    .brand-lockup {
      display: flex;
      align-items: center;
      gap: 0.65rem;
    }
    .chip {
      width: 34px;
      height: 24px;
      border-radius: 6px;
      background: linear-gradient(135deg, #e2e8f0 0%, #94a3b8 55%, #f8fafc 100%);
      border: 1px solid rgba(15, 23, 42, 0.22);
      box-shadow: inset 0 0 0 2px rgba(255, 255, 255, 0.25);
    }
    .eyebrow {
      font-size: 0.68rem;
      letter-spacing: 0.12em;
      opacity: 0.85;
      font-weight: 600;
    }
    .status-badge {
      display: inline-flex;
      align-items: center;
      gap: 0.35rem;
      padding: 0.2rem 0.58rem;
      border-radius: 999px;
      font-size: 0.66rem;
      font-weight: 700;
      background: rgba(15, 23, 42, 0.28);
      border: 1px solid rgba(255, 255, 255, 0.22);
    }
    :host-context([data-theme='light']) .status-badge {
      background: rgba(255, 255, 255, 0.75);
      border-color: rgba(15, 23, 42, 0.14);
    }
    .dot {
      width: 7px;
      height: 7px;
      border-radius: 50%;
      background: #94a3b8;
    }
    .status-badge.active .dot {
      background: #34d399;
      box-shadow: 0 0 8px #34d399;
    }
    .status-badge.warn .dot {
      background: #fbbf24;
    }
    .status-badge.danger .dot {
      background: #fb7185;
    }
    .account-num {
      font-size: clamp(0.84rem, 1.4vw, 1.02rem);
      font-weight: 600;
      letter-spacing: 0.06em;
      text-shadow: 0 1px 1px rgba(0, 0, 0, 0.25);
      margin: 1.4rem 0;
      white-space: nowrap;
      overflow: hidden;
      text-overflow: ellipsis;
    }
    :host-context([data-theme='light']) .account-num {
      text-shadow: 0 1px 0 rgba(255, 255, 255, 0.7);
    }
    .row-bottom {
      display: flex;
      justify-content: space-between;
      align-items: flex-end;
      gap: 0.75rem;
    }
    .holder-col {
      display: flex;
      flex-direction: column;
      gap: 0.15rem;
      min-width: 0;
    }
    .meta-label {
      font-size: 0.64rem;
      text-transform: uppercase;
      letter-spacing: 0.08em;
      opacity: 0.72;
    }
    .holder-name {
      font-size: 0.92rem;
      letter-spacing: 0.02em;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
    }
    .right-col {
      display: flex;
      align-items: center;
      gap: 0.45rem;
      flex-shrink: 0;
    }
    .tier-chip {
      font-size: 0.66rem;
      font-weight: 700;
      padding: 0.22rem 0.52rem;
      border-radius: 6px;
      background: rgba(99, 102, 241, 0.28);
      border: 1px solid rgba(165, 180, 252, 0.42);
    }
    :host-context([data-theme='light']) .tier-chip {
      background: rgba(79, 70, 229, 0.12);
      border-color: rgba(79, 70, 229, 0.3);
      color: #3730a3;
    }
    .copy-id {
      font-size: 0.66rem;
      font-weight: 600;
      padding: 0.22rem 0.55rem;
      border-radius: 6px;
      cursor: pointer;
      background: rgba(255, 255, 255, 0.14);
      border: 1px solid rgba(255, 255, 255, 0.24);
      color: inherit;
    }
    :host-context([data-theme='light']) .copy-id {
      background: rgba(15, 23, 42, 0.06);
      border-color: rgba(15, 23, 42, 0.16);
    }
    .copy-id:hover {
      opacity: 0.88;
    }
  `,
})
export class VirtualCardComponent {
  @Input() account: AccountSummary | null = null;
  @Input() holderName = '';
  @Input() kycTier = 'TIER_0';

  private readonly toast = inject(ToastService);

  formatAccountNumber(raw?: string): string {
    if (!raw) {
      return 'PFW-P-•••• •••• ••••';
    }
    const clean = raw.trim();
    if (clean.length <= 10) {
      return clean;
    }
    return clean.replace(/(.{4})/g, '$1 ').trim();
  }

  copyId(id: string): void {
    navigator.clipboard?.writeText(id).catch(() => {});
    this.toast.show('info', 'Wallet UUID copied', 'Share this ID to receive P2P transfers.');
  }
}
