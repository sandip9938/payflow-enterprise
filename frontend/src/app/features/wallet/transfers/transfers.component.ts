import { Component, DestroyRef, OnInit, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { ActivatedRoute } from '@angular/router';
import { AuthService } from '../../../core/auth/auth.service';
import { ErrorStateService } from '../../../core/http/error-state.service';
import { ToastService } from '../../../core/ui/toast.service';
import { AccountSummary, DepositResponse, TransferResponse } from '../models/wallet.models';
import {
  DEFAULT_FEE_POLICY,
  computeTransferPreview,
  formatInrParts,
  parseAmountToCents,
} from '../services/fee-preview.util';
import { IdempotencyKeyController } from '../services/idempotency-key.util';
import { WalletService } from '../services/wallet.service';

type TransferTab = 'transfer' | 'deposit';

const UUID_PATTERN = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const AMOUNT_PATTERN = /^\d+(?:\.\d{1,2})?$/;
const PRESET_AMOUNTS = [500, 2000, 10000] as const;

@Component({
  selector: 'pf-transfers',
  standalone: true,
  imports: [ReactiveFormsModule],
  template: `
    <div class="transfers-wrap">
      <section class="glass-card header-bar">
        <div>
          <span class="pill pill-accent mono">IDEMPOTENT MONEY MOVEMENT</span>
          <h2>Send P2P &amp; Top-Up</h2>
          <p class="muted subtitle">
            Every request carries a UUID v4 <code class="mono">Idempotency-Key</code> so retries safely replay the cached result without double debiting.
          </p>
        </div>

        <div class="balance-chip glass-panel">
          <span class="subtle small">Active Wallet Balance</span>
          <strong class="mono balance-val">
            ₹{{ balanceParts().whole }}<span class="frac">.{{ balanceParts().frac }}</span>
          </strong>
          <span class="mono subtle small">{{ activeAccount()?.accountNumber || '—' }}</span>
        </div>
      </section>

      <div class="tab-bar" role="tablist">
        @if (canTransfer()) {
          <button
            type="button"
            role="tab"
            class="tab-btn"
            [class.active]="activeTab() === 'transfer'"
            (click)="switchTab('transfer')"
          >
            ↗ Send P2P Transfer
          </button>
        }
        @if (canDeposit()) {
          <button
            type="button"
            role="tab"
            class="tab-btn"
            [class.active]="activeTab() === 'deposit'"
            (click)="switchTab('deposit')"
          >
            + Simulated Top-Up
          </button>
        }
      </div>

      @if (activeTab() === 'deposit' && canDeposit()) {
        <section class="glass-card form-card">
          <div class="idem-bar mono">
            <div class="idem-left">
              <span class="idem-label">Idempotency-Key</span>
              <code class="idem-key">{{ depositKey.key() }}</code>
              @if (depositKey.lastStatus() === 'failed') {
                <span class="pill pill-warn">RETRY SAFE</span>
              }
            </div>
            <div class="idem-actions">
              <button type="button" class="btn btn-ghost xs-btn" (click)="copyKey(depositKey.key())">Copy</button>
              <button type="button" class="btn btn-ghost xs-btn" (click)="resetDepositIntent()">Regenerate</button>
            </div>
          </div>

          <div class="chips">
            @for (preset of presets; track preset) {
              <button type="button" class="chip-btn mono" (click)="selectDepositPreset(preset)">
                +₹{{ preset.toLocaleString('en-IN') }}
              </button>
            }
          </div>

          <form [formGroup]="depositForm" (ngSubmit)="submitDeposit()" novalidate>
            <div class="field">
              <label for="dep-amount">Amount (INR, max 2 decimals)</label>
              <input id="dep-amount" type="text" inputmode="decimal" formControlName="amount" placeholder="1000.00" />
              @if (depositForm.controls.amount.touched && depositForm.controls.amount.invalid) {
                <span class="field-error">Enter a positive amount with at most 2 decimal places.</span>
              }
            </div>

            <div class="field">
              <label for="dep-note">Description (optional)</label>
              <input id="dep-note" type="text" maxlength="500" formControlName="description" placeholder="Simulated wallet top-up" />
              @if (depositForm.controls.description.touched && depositForm.controls.description.invalid) {
                <span class="field-error">Description must be 500 characters or fewer.</span>
              }
            </div>

            @if (depositPayloadChanged()) {
              <p class="warn-note">
                Payload modified since this key was last submitted. Reusing this key will surface RFC 7807 <strong>409 IDEMPOTENCY_KEY_REUSED</strong>.
              </p>
            }

            <div class="form-actions">
              <button type="submit" class="btn btn-primary" [disabled]="submitting() || !activeAccount()">
                {{ submitting() ? 'Processing…' : 'Submit Top-Up' }}
              </button>
              @if (lastDepositResult()) {
                <button
                  type="button"
                  class="btn btn-ghost"
                  (click)="submitDeposit()"
                  [disabled]="submitting() || depositPayloadChanged() || depositKey.lastStatus() !== 'succeeded'"
                >
                  Replay Same Key
                </button>
                <button type="button" class="btn btn-ghost" (click)="resetDepositIntent()">
                  New Top-Up
                </button>
              }
            </div>
          </form>

          @if (lastDepositResult(); as res) {
            <div class="result-box glass-panel mono">
              <div class="res-head">
                <span class="pill pill-success">{{ res.status }}</span>
                <span>{{ depositKey.attemptCount() > 1 ? 'Idempotent Replay Verified' : 'Journal Committed' }}</span>
              </div>
              <div class="res-grid">
                <div><span class="subtle">External Ref</span><strong>{{ res.externalRef }}</strong></div>
                <div><span class="subtle">Journal ID</span><strong>{{ res.journalId }}</strong></div>
                <div><span class="subtle">Amount</span><strong>₹{{ res.amount }}</strong></div>
                <div><span class="subtle">New Balance</span><strong>₹{{ res.newBalance }}</strong></div>
              </div>
            </div>
          }
        </section>
      } @else if (canTransfer()) {
        <div class="transfer-grid">
          <section class="glass-card form-card">
            <div class="idem-bar mono">
              <div class="idem-left">
                <span class="idem-label">Idempotency-Key</span>
                <code class="idem-key">{{ transferKey.key() }}</code>
                @if (transferKey.lastStatus() === 'failed') {
                  <span class="pill pill-warn">RETRY SAFE</span>
                }
              </div>
              <div class="idem-actions">
                <button type="button" class="btn btn-ghost xs-btn" (click)="copyKey(transferKey.key())">Copy</button>
                <button type="button" class="btn btn-ghost xs-btn" (click)="resetTransferIntent()">Regenerate</button>
              </div>
            </div>

            <form [formGroup]="transferForm" (ngSubmit)="submitTransfer()" novalidate>
              <div class="field">
                <label for="trf-dest">Recipient Wallet Account UUID</label>
                <input
                  id="trf-dest"
                  type="text"
                  class="mono"
                  formControlName="destinationAccountId"
                  placeholder="00000000-0000-0000-0000-000000000000"
                />
                @if (transferForm.controls.destinationAccountId.touched && transferForm.controls.destinationAccountId.invalid) {
                  <span class="field-error">Enter a valid recipient wallet UUID.</span>
                }
              </div>

              <div class="field">
                <label for="trf-amount">Transfer Amount (INR, max 2 decimals)</label>
                <input id="trf-amount" type="text" inputmode="decimal" formControlName="amount" placeholder="250.00" />
                @if (transferForm.controls.amount.touched && transferForm.controls.amount.invalid) {
                  <span class="field-error">Enter a positive amount with at most 2 decimal places.</span>
                }
              </div>

              <div class="field">
                <label for="trf-note">Note (optional)</label>
                <input id="trf-note" type="text" maxlength="500" formControlName="description" placeholder="Dinner split" />
                @if (transferForm.controls.description.touched && transferForm.controls.description.invalid) {
                  <span class="field-error">Note must be 500 characters or fewer.</span>
                }
              </div>

              @if (transferPayloadChanged()) {
                <p class="warn-note">
                  Payload modified since this key was last submitted. Reusing this key will surface RFC 7807 <strong>409 IDEMPOTENCY_KEY_REUSED</strong>.
                </p>
              }

              <div class="form-actions">
                <button type="submit" class="btn btn-primary" [disabled]="submitting() || !activeAccount()">
                  {{ submitting() ? 'Posting Journal…' : 'Send P2P Transfer' }}
                </button>
                @if (lastTransferResult()) {
                  <button
                    type="button"
                    class="btn btn-ghost"
                    (click)="submitTransfer()"
                    [disabled]="submitting() || transferPayloadChanged() || transferKey.lastStatus() !== 'succeeded'"
                  >
                    Replay Same Key
                  </button>
                  <button type="button" class="btn btn-ghost" (click)="resetTransferIntent()">
                    New Transfer
                  </button>
                }
              </div>
            </form>

            @if (lastTransferResult(); as res) {
              <div class="result-box glass-panel mono">
                <div class="res-head">
                  <span class="pill pill-success">{{ res.status }}</span>
                  <span>{{ transferKey.attemptCount() > 1 ? 'Idempotent Replay Verified' : 'Journal Committed' }}</span>
                </div>
                <div class="res-grid">
                  <div><span class="subtle">External Ref</span><strong>{{ res.externalRef }}</strong></div>
                  <div><span class="subtle">Journal ID</span><strong>{{ res.journalId }}</strong></div>
                  <div><span class="subtle">Fee</span><strong>₹{{ res.feeAmount }}</strong></div>
                  <div><span class="subtle">Total Debited</span><strong>₹{{ res.totalDebited }}</strong></div>
                  <div><span class="subtle">New Balance</span><strong>₹{{ res.newSourceBalance }}</strong></div>
                </div>
              </div>
            }
          </section>

          <aside class="glass-card preview-card">
            <span class="pill pill-accent mono">LIVE DOUBLE-ENTRY PREVIEW</span>
            <h3>Balanced Journal Legs</h3>
            <p class="muted preview-note">
              Authoritative fee policy is enforced server-side in <code class="mono">payment-service</code> (default preview: 0% + ₹0.00).
            </p>

            @if (journalPreview(); as preview) {
              <div class="legs">
                @for (leg of preview.legs; track leg.accountLabel + leg.direction) {
                  <div class="leg-row mono">
                    <div class="leg-left">
                      <span
                        class="dir-badge"
                        [class.debit]="leg.direction === 'DEBIT'"
                        [class.credit]="leg.direction === 'CREDIT'"
                      >
                        {{ leg.direction }}
                      </span>
                      <span class="leg-acct">{{ leg.accountLabel }}</span>
                    </div>
                    <strong>₹{{ leg.amountFormatted }}</strong>
                  </div>
                }
              </div>

              <div class="invariant mono">
                <span class="pill pill-success">SUM(DEBIT) == SUM(CREDIT)</span>
                <strong>₹{{ preview.totalDebitFormatted }}</strong>
              </div>
            } @else {
              <p class="subtle preview-empty">Enter a valid transfer amount to preview the balanced ledger legs.</p>
            }
          </aside>
        </div>
      }
    </div>
  `,
  styles: `
    .transfers-wrap {
      display: flex;
      flex-direction: column;
      gap: 1.15rem;
    }
    .header-bar {
      display: flex;
      flex-wrap: wrap;
      justify-content: space-between;
      align-items: center;
      gap: 1rem;
      padding: 1.4rem 1.5rem;
    }
    .header-bar h2 {
      margin: 0.45rem 0 0.25rem;
      font-size: 1.4rem;
    }
    .subtitle {
      margin: 0;
      font-size: 0.86rem;
      max-width: 56ch;
    }
    .balance-chip {
      padding: 0.75rem 1.1rem;
      display: flex;
      flex-direction: column;
      gap: 0.2rem;
      min-width: 210px;
    }
    .balance-val {
      font-size: 1.35rem;
    }
    .frac {
      font-size: 0.72em;
      color: var(--text-muted);
    }
    .small {
      font-size: 0.72rem;
    }
    .tab-bar {
      display: inline-flex;
      align-self: flex-start;
      padding: 0.25rem;
      border-radius: var(--radius-pill);
      background: var(--bg-input);
      border: 1px solid var(--glass-border);
      gap: 0.25rem;
    }
    .tab-btn {
      padding: 0.48rem 1rem;
      border-radius: var(--radius-pill);
      border: 0;
      background: transparent;
      color: var(--text-secondary);
      font-weight: 600;
      font-size: 0.84rem;
      cursor: pointer;
    }
    .tab-btn.active {
      background: var(--accent-soft);
      color: var(--text-primary);
    }
    .transfer-grid {
      display: grid;
      grid-template-columns: minmax(0, 1.35fr) minmax(280px, 1fr);
      gap: 1.25rem;
      align-items: start;
    }
    .form-card,
    .preview-card {
      padding: 1.45rem 1.5rem;
    }
    .idem-bar {
      display: flex;
      flex-wrap: wrap;
      justify-content: space-between;
      align-items: center;
      gap: 0.65rem;
      padding: 0.65rem 0.85rem;
      border-radius: var(--radius-md);
      background: var(--bg-input);
      border: 1px solid var(--glass-border);
      margin-bottom: 1.1rem;
      font-size: 0.72rem;
    }
    .idem-left {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 0.5rem;
      min-width: 0;
    }
    .idem-label {
      color: var(--text-muted);
      text-transform: uppercase;
      letter-spacing: 0.04em;
    }
    .idem-key {
      color: var(--accent-secondary);
      word-break: break-all;
    }
    .idem-actions {
      display: flex;
      gap: 0.4rem;
    }
    .xs-btn {
      padding: 0.25rem 0.55rem;
      font-size: 0.7rem;
    }
    .chips {
      display: flex;
      flex-wrap: wrap;
      gap: 0.55rem;
      margin-bottom: 1rem;
    }
    .chip-btn {
      padding: 0.42rem 0.85rem;
      border-radius: var(--radius-pill);
      border: 1px solid var(--glass-border);
      background: var(--bg-surface);
      font-size: 0.8rem;
      font-weight: 600;
      cursor: pointer;
    }
    .chip-btn:hover {
      background: var(--accent-soft);
      border-color: var(--accent-primary);
    }
    form {
      display: flex;
      flex-direction: column;
      gap: 0.95rem;
    }
    .warn-note {
      margin: 0;
      padding: 0.65rem 0.85rem;
      border-radius: var(--radius-sm);
      background: var(--status-warn-bg);
      border: 1px solid var(--status-warn-border);
      color: var(--status-warn-fg);
      font-size: 0.8rem;
    }
    .form-actions {
      display: flex;
      flex-wrap: wrap;
      gap: 0.65rem;
      margin-top: 0.2rem;
    }
    .result-box {
      margin-top: 1.25rem;
      padding: 1rem;
      border-color: var(--status-success-border);
    }
    .res-head {
      display: flex;
      justify-content: space-between;
      align-items: center;
      gap: 0.5rem;
      margin-bottom: 0.75rem;
      font-size: 0.8rem;
    }
    .res-grid {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(170px, 1fr));
      gap: 0.65rem;
      font-size: 0.76rem;
    }
    .res-grid div {
      display: flex;
      flex-direction: column;
      gap: 0.15rem;
      word-break: break-all;
    }
    .preview-card h3 {
      margin: 0.5rem 0 0.25rem;
      font-size: 1.05rem;
    }
    .preview-note {
      margin: 0 0 1rem;
      font-size: 0.8rem;
    }
    .legs {
      display: flex;
      flex-direction: column;
      gap: 0.6rem;
    }
    .leg-row {
      display: flex;
      justify-content: space-between;
      align-items: center;
      gap: 0.75rem;
      padding: 0.65rem 0.75rem;
      border-radius: var(--radius-sm);
      background: var(--bg-input);
      border: 1px solid var(--glass-border);
      font-size: 0.78rem;
    }
    .leg-left {
      display: flex;
      align-items: center;
      gap: 0.5rem;
      min-width: 0;
    }
    .leg-acct {
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
    }
    .dir-badge {
      padding: 0.14rem 0.42rem;
      border-radius: 5px;
      font-size: 0.64rem;
      font-weight: 700;
    }
    .dir-badge.debit {
      background: var(--status-error-bg);
      color: var(--status-error-fg);
    }
    .dir-badge.credit {
      background: var(--status-success-bg);
      color: var(--status-success-fg);
    }
    .invariant {
      margin-top: 1rem;
      padding-top: 0.85rem;
      border-top: 1px solid var(--glass-border);
      display: flex;
      justify-content: space-between;
      align-items: center;
      font-size: 0.82rem;
    }
    .preview-empty {
      font-size: 0.84rem;
      margin: 0.5rem 0 0;
    }
    @media (max-width: 960px) {
      .transfer-grid {
        grid-template-columns: 1fr;
      }
    }
  `,
})
export class TransfersComponent implements OnInit {
  private readonly fb = inject(FormBuilder);
  private readonly route = inject(ActivatedRoute);
  private readonly destroyRef = inject(DestroyRef);
  private readonly authService = inject(AuthService);
  private readonly walletService = inject(WalletService);
  private readonly errorState = inject(ErrorStateService);
  private readonly toast = inject(ToastService);

  readonly presets = PRESET_AMOUNTS;
  readonly canTransfer = computed(() => this.authService.hasAnyRole(['ROLE_USER', 'ROLE_MERCHANT']));
  readonly canDeposit = computed(() => this.authService.hasAnyRole(['ROLE_USER', 'ROLE_ADMIN']));
  readonly activeTab = signal<TransferTab>('transfer');
  readonly accounts = signal<AccountSummary[]>([]);
  readonly submitting = signal(false);

  readonly depositKey = new IdempotencyKeyController();
  readonly transferKey = new IdempotencyKeyController();

  readonly lastDepositResult = signal<DepositResponse | null>(null);
  readonly lastTransferResult = signal<TransferResponse | null>(null);

  private readonly transferAmountSig = signal('');
  private readonly transferDestSig = signal('');
  private readonly depositAmountSig = signal('');
  private readonly depositNoteSig = signal('');
  private readonly transferNoteSig = signal('');

  readonly activeAccount = computed<AccountSummary | null>(() => {
    const list = this.accounts();
    return list.find((a) => a.accountType === 'PERSONAL') ?? (list.length > 0 ? list[0] : null);
  });

  readonly balanceParts = computed(() => formatInrParts(this.activeAccount()?.balance));

  readonly journalPreview = computed(() =>
    computeTransferPreview(
      this.transferAmountSig(),
      this.activeAccount()?.accountNumber || 'Sender Wallet',
      this.transferDestSig().trim() ? `${this.transferDestSig().trim().slice(0, 8)}…` : 'Recipient Wallet',
      DEFAULT_FEE_POLICY
    )
  );

  readonly depositPayloadChanged = computed(() => {
    const acct = this.activeAccount();
    if (!acct) return false;
    return this.depositKey.hasPayloadChangedSinceAttempt(
      JSON.stringify({ a: acct.id, amt: this.depositAmountSig().trim(), d: this.depositNoteSig().trim() })
    );
  });

  readonly transferPayloadChanged = computed(() => {
    const acct = this.activeAccount();
    if (!acct) return false;
    return this.transferKey.hasPayloadChangedSinceAttempt(
      JSON.stringify({
        s: acct.id,
        d: this.transferDestSig().trim(),
        amt: this.transferAmountSig().trim(),
        n: this.transferNoteSig().trim(),
      })
    );
  });

  readonly depositForm = this.fb.nonNullable.group({
    amount: ['500.00', [Validators.required, Validators.pattern(AMOUNT_PATTERN)]],
    description: ['', [Validators.maxLength(500)]],
  });

  readonly transferForm = this.fb.nonNullable.group({
    destinationAccountId: ['', [Validators.required, Validators.pattern(UUID_PATTERN)]],
    amount: ['', [Validators.required, Validators.pattern(AMOUNT_PATTERN)]],
    description: ['', [Validators.maxLength(500)]],
  });

  constructor() {
    this.depositAmountSig.set(this.depositForm.controls.amount.value);
    this.depositForm.controls.amount.valueChanges.subscribe((v) => this.depositAmountSig.set(v));
    this.depositForm.controls.description.valueChanges.subscribe((v) => this.depositNoteSig.set(v));
    this.transferForm.controls.amount.valueChanges.subscribe((v) => this.transferAmountSig.set(v));
    this.transferForm.controls.destinationAccountId.valueChanges.subscribe((v) => this.transferDestSig.set(v));
    this.transferForm.controls.description.valueChanges.subscribe((v) => this.transferNoteSig.set(v));
  }

  ngOnInit(): void {
    this.route.queryParamMap
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((params) => {
        this.activeTab.set(this.resolveAllowedTab(params.get('tab')));
      });
    this.walletService.listAccounts().subscribe({
      next: (accts) => this.accounts.set(accts),
      error: () => {},
    });
  }

  switchTab(tab: TransferTab): void {
    if ((tab === 'transfer' && !this.canTransfer()) || (tab === 'deposit' && !this.canDeposit())) {
      return;
    }
    this.errorState.clear();
    this.activeTab.set(tab);
  }

  private resolveAllowedTab(requested: string | null): TransferTab {
    if (requested === 'deposit' && this.canDeposit()) {
      return 'deposit';
    }
    if (requested === 'transfer' && this.canTransfer()) {
      return 'transfer';
    }
    return this.canTransfer() ? 'transfer' : 'deposit';
  }

  selectDepositPreset(amount: number): void {
    this.depositForm.controls.amount.setValue(amount.toFixed(2));
  }

  submitDeposit(): void {
    this.errorState.clear();
    const acct = this.activeAccount();
    if (!acct || this.depositForm.invalid || parseAmountToCents(this.depositForm.controls.amount.value) === null) {
      this.depositForm.markAllAsTouched();
      return;
    }
    const raw = this.depositForm.getRawValue();
    const fingerprint = JSON.stringify({ a: acct.id, amt: raw.amount.trim(), d: raw.description.trim() });
    const key = this.depositKey.recordAttempt(fingerprint);

    this.submitting.set(true);
    this.walletService
      .deposit(
        {
          accountId: acct.id,
          amount: Number(raw.amount),
          currency: acct.currency,
          ...(raw.description.trim() ? { description: raw.description.trim() } : {}),
        },
        key
      )
      .subscribe({
        next: (res) => {
          this.submitting.set(false);
          this.depositKey.markSucceeded();
          this.lastDepositResult.set(res);
          this.updateAccountBalance(acct.id, res.newBalance);
          this.toast.show(
            'success',
            this.depositKey.attemptCount() > 1 ? 'Idempotent Replay' : 'Top-Up Complete',
            `New balance: ₹${res.newBalance}`
          );
        },
        error: () => {
          this.submitting.set(false);
          this.depositKey.markFailed();
        },
      });
  }

  submitTransfer(): void {
    this.errorState.clear();
    const acct = this.activeAccount();
    if (!acct || this.transferForm.invalid || parseAmountToCents(this.transferForm.controls.amount.value) === null) {
      this.transferForm.markAllAsTouched();
      return;
    }
    const raw = this.transferForm.getRawValue();
    const fingerprint = JSON.stringify({
      s: acct.id,
      d: raw.destinationAccountId.trim(),
      amt: raw.amount.trim(),
      n: raw.description.trim(),
    });
    const key = this.transferKey.recordAttempt(fingerprint);

    this.submitting.set(true);
    this.walletService
      .transfer(
        {
          sourceAccountId: acct.id,
          destinationAccountId: raw.destinationAccountId.trim(),
          amount: Number(raw.amount),
          currency: acct.currency,
          ...(raw.description.trim() ? { description: raw.description.trim() } : {}),
        },
        key
      )
      .subscribe({
        next: (res) => {
          this.submitting.set(false);
          this.transferKey.markSucceeded();
          this.lastTransferResult.set(res);
          this.updateAccountBalance(acct.id, res.newSourceBalance);
          this.toast.show(
            'success',
            this.transferKey.attemptCount() > 1 ? 'Idempotent Replay' : 'Transfer Complete',
            `Total debited: ₹${res.totalDebited}`
          );
        },
        error: () => {
          this.submitting.set(false);
          this.transferKey.markFailed();
        },
      });
  }

  resetDepositIntent(): void {
    this.depositKey.regenerate();
    this.lastDepositResult.set(null);
    this.errorState.clear();
  }

  resetTransferIntent(): void {
    this.transferKey.regenerate();
    this.lastTransferResult.set(null);
    this.errorState.clear();
  }

  copyKey(key: string): void {
    navigator.clipboard?.writeText(key).catch(() => {});
    this.toast.show('info', 'Copied', 'Idempotency-Key copied to clipboard.');
  }

  private updateAccountBalance(accountId: string, newBalance: number): void {
    if (newBalance === null || newBalance === undefined) {
      return;
    }
    this.accounts.update((list) =>
      list.map((acct) => (acct.id === accountId ? { ...acct, balance: newBalance } : acct))
    );
  }
}
