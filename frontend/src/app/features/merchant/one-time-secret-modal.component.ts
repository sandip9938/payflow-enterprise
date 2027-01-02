import { Component, EventEmitter, HostListener, Input, Output, signal } from '@angular/core';

@Component({
  selector: 'pf-one-time-secret-modal',
  standalone: true,
  template: `
    @if (secret) {
      <div class="backdrop" (click)="dismiss()">
        <div
          class="modal glass-card"
          role="dialog"
          aria-modal="true"
          [attr.aria-label]="title"
          (click)="$event.stopPropagation()"
        >
          <header class="modal-head">
            <div>
              <span class="pill pill-warn mono">SHOWN ONCE ONLY</span>
              <h3>{{ title }}</h3>
            </div>
            <button type="button" class="btn btn-ghost close-btn" (click)="dismiss()" aria-label="Close secret modal">
              ✕
            </button>
          </header>

          @if (keyPrefix) {
            <p class="mono muted small">Prefix stored: <strong>{{ keyPrefix }}</strong></p>
          }

          <div class="secret-box mono">
            <code>{{ secret }}</code>
            <button type="button" class="btn btn-primary copy-btn" (click)="copySecret()">
              {{ copied() ? 'Copied' : 'Copy' }}
            </button>
          </div>

          <p class="warn-note">
            {{ warning }}
          </p>

          <div class="modal-actions">
            <button type="button" class="btn btn-ghost" (click)="dismiss()">
              I Have Saved This Secret
            </button>
          </div>
        </div>
      </div>
    }
  `,
  styles: `
    .backdrop {
      position: fixed;
      inset: 0;
      z-index: 1060;
      display: flex;
      justify-content: center;
      align-items: center;
      padding: 1rem;
      background: rgba(5, 8, 16, 0.72);
      backdrop-filter: blur(7px);
    }
    .modal {
      width: min(560px, 100%);
      padding: 1.45rem;
      display: flex;
      flex-direction: column;
      gap: 0.9rem;
      background: var(--bg-surface-strong);
      border-color: var(--glass-border-strong);
    }
    .modal-head {
      display: flex;
      justify-content: space-between;
      align-items: flex-start;
      gap: 0.75rem;
    }
    .modal-head h3 {
      margin: 0.45rem 0 0;
      font-size: 1.18rem;
    }
    .close-btn {
      padding: 0.32rem 0.62rem;
    }
    .secret-box {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      justify-content: space-between;
      gap: 0.65rem;
      padding: 0.85rem;
      border-radius: var(--radius-sm);
      background: var(--bg-input);
      border: 1px solid var(--accent-primary);
      font-size: 0.8rem;
      word-break: break-all;
    }
    .secret-box code {
      flex: 1;
      min-width: 180px;
      color: var(--accent-secondary);
      font-weight: 700;
    }
    .copy-btn {
      padding: 0.4rem 0.85rem;
      font-size: 0.78rem;
    }
    .warn-note {
      margin: 0;
      padding: 0.68rem 0.85rem;
      border-radius: var(--radius-sm);
      background: var(--status-warn-bg);
      border: 1px solid var(--status-warn-border);
      color: var(--status-warn-fg);
      font-size: 0.82rem;
      line-height: 1.5;
    }
    .modal-actions {
      display: flex;
      justify-content: flex-end;
    }
    .small {
      margin: 0;
      font-size: 0.76rem;
    }
  `,
})
export class OneTimeSecretModalComponent {
  private readonly secretSig = signal<string | null>(null);

  @Input() set secret(value: string | null) {
    this.secretSig.set(value);
    if (!value) {
      this.copied.set(false);
    }
  }
  get secret(): string | null {
    return this.secretSig();
  }

  @Input() title = 'Save Your API Key';
  @Input() keyPrefix: string | null = null;
  @Input() warning =
    'This plaintext secret will never be shown again. Only the prefix and SHA-256 hash are stored in PostgreSQL.';

  @Output() closed = new EventEmitter<void>();

  readonly copied = signal(false);

  copySecret(): void {
    const val = this.secretSig();
    if (!val) {
      return;
    }
    navigator.clipboard?.writeText(val).catch(() => {});
    this.copied.set(true);
  }

  dismiss(): void {
    this.secretSig.set(null);
    this.copied.set(false);
    this.closed.emit();
  }

  @HostListener('document:keydown', ['$event'])
  onKeydown(event: KeyboardEvent): void {
    if (this.secretSig() && event.key === 'Escape') {
      event.preventDefault();
      this.dismiss();
    }
  }
}
