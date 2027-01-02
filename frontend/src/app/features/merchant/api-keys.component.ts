import { Component, OnInit, inject, signal } from '@angular/core';
import { AbstractControl, FormBuilder, ReactiveFormsModule, ValidationErrors, Validators } from '@angular/forms';
import { ToastService } from '../../core/ui/toast.service';
import { SkeletonComponent } from '../../shared/components/skeleton/skeleton.component';
import { toUtcIso } from '../admin/audit-logs.component';
import { ApiKeySummaryResponse } from './models/merchant.models';
import { OneTimeSecretModalComponent } from './one-time-secret-modal.component';
import { MerchantService } from './services/merchant.service';

export function futureIsoValidator(control: AbstractControl): ValidationErrors | null {
  const iso = toUtcIso(String(control.value ?? ''));
  if (!iso) {
    return null;
  }
  const ts = Date.parse(iso);
  if (Number.isNaN(ts) || ts <= Date.now()) {
    return { mustBeFuture: true };
  }
  return null;
}

@Component({
  selector: 'pf-api-keys',
  standalone: true,
  imports: [ReactiveFormsModule, OneTimeSecretModalComponent, SkeletonComponent],
  template: `
    <section class="glass-card card">
      <div class="card-head">
        <div>
          <span class="pill mono">S2S AUTHENTICATION</span>
          <h3>Hashed API Keys Manager</h3>
          <p class="muted subtitle">
            Keys are hashed with <code class="mono">SHA-256</code> before storage. Only the key prefix and metadata are kept after creation.
          </p>
        </div>
      </div>

      <form class="issue-form" [formGroup]="form" (ngSubmit)="issue()" novalidate>
        <div class="field grow">
          <label for="ak-label">Key Label</label>
          <input id="ak-label" type="text" maxlength="120" formControlName="label" placeholder="Checkout Backend Prod" />
          @if (form.controls.label.touched && form.controls.label.invalid) {
            <span class="field-error">Enter a non-empty label (max 120 chars).</span>
          }
        </div>
        <div class="field">
          <label for="ak-expires">Expires At (optional, UTC)</label>
          <input id="ak-expires" type="datetime-local" class="mono" formControlName="expiresAt" />
          @if ((form.controls.expiresAt.touched || form.controls.expiresAt.dirty) && form.controls.expiresAt.invalid) {
            <span class="field-error">Expiry must be in the future.</span>
          }
        </div>
        <button type="submit" class="btn btn-primary issue-btn" [disabled]="issuing() || form.invalid">
          {{ issuing() ? 'Generating…' : '+ Generate API Key' }}
        </button>
      </form>

      @if (loading() && keys().length === 0) {
        <pf-skeleton variant="table" [rows]="4" label="Loading API keys" />
      } @else if (keys().length === 0) {
        <p class="muted empty">No API keys issued yet.</p>
      } @else {
        <div class="table-wrap">
          <table>
            <thead>
              <tr>
                <th>Label</th>
                <th>Key Prefix</th>
                <th>Status</th>
                <th>Last Used</th>
                <th>Expires</th>
                <th>Created</th>
                <th>Action</th>
              </tr>
            </thead>
            <tbody class="mono">
              @for (key of keys(); track key.id) {
                <tr>
                  <td class="sans"><strong>{{ key.label }}</strong></td>
                  <td>{{ key.keyPrefix }}••••</td>
                  <td>
                    <span
                      class="pill"
                      [class.pill-success]="key.status === 'ACTIVE'"
                      [class.pill-error]="key.status === 'REVOKED'"
                    >
                      {{ key.status }}
                    </span>
                  </td>
                  <td class="nowrap">{{ key.lastUsedAt || 'Never' }}</td>
                  <td class="nowrap">{{ key.expiresAt || 'Never' }}</td>
                  <td class="nowrap">{{ key.createdAt }}</td>
                  <td>
                    @if (key.status === 'ACTIVE') {
                      <button
                        type="button"
                        class="btn btn-danger xs-btn"
                        [disabled]="revokingId() === key.id"
                        (click)="confirmRevoke.set(key)"
                      >
                        Revoke
                      </button>
                    } @else {
                      <span class="subtle small">Revoked</span>
                    }
                  </td>
                </tr>
              }
            </tbody>
          </table>
        </div>
      }
    </section>

    <pf-one-time-secret-modal
      [secret]="issuedSecret()"
      [keyPrefix]="issuedPrefix()"
      title="Save Your New API Key"
      warning="Copy this plaintext API key now — once closed, it is wiped from browser memory and only its prefix and SHA-256 hash remain in PostgreSQL."
      (closed)="clearSecret()"
    />

    @if (confirmRevoke(); as target) {
      <div class="modal-backdrop" (click)="confirmRevoke.set(null)">
        <div
          class="modal glass-card"
          role="dialog"
          aria-modal="true"
          aria-label="Confirm API Key Revocation"
          (click)="$event.stopPropagation()"
        >
          <span class="pill pill-error mono">IRREVERSIBLE REVOKE</span>
          <h3>Revoke "{{ target.label }}"?</h3>
          <p class="muted mono small">Prefix: {{ target.keyPrefix }}••••</p>
          <p class="muted small">Requests signed with this key will immediately fail with <strong>401 Unauthorized</strong>.</p>
          <div class="modal-actions">
            <button type="button" class="btn btn-ghost" (click)="confirmRevoke.set(null)">Cancel</button>
            <button
              type="button"
              class="btn btn-danger"
              [disabled]="revokingId() === target.id"
              (click)="revoke(target)"
            >
              {{ revokingId() === target.id ? 'Revoking…' : 'Confirm Revoke' }}
            </button>
          </div>
        </div>
      </div>
    }
  `,
  styles: `
    .card {
      padding: 1.4rem 1.5rem;
      display: flex;
      flex-direction: column;
      gap: 0.95rem;
    }
    .card-head h3 {
      margin: 0.45rem 0 0.2rem;
      font-size: 1.15rem;
    }
    .subtitle {
      margin: 0;
      font-size: 0.84rem;
    }
    .issue-form {
      display: flex;
      flex-wrap: wrap;
      align-items: flex-end;
      gap: 0.65rem;
    }
    .grow {
      flex: 1;
      min-width: 220px;
    }
    .issue-btn {
      height: 41px;
      white-space: nowrap;
    }
    .table-wrap {
      overflow-x: auto;
    }
    table {
      width: 100%;
      border-collapse: collapse;
      font-size: 0.77rem;
    }
    th,
    td {
      text-align: left;
      padding: 0.62rem 0.7rem;
      border-bottom: 1px solid var(--glass-border);
      vertical-align: middle;
    }
    th {
      color: var(--text-muted);
      font-weight: 600;
    }
    .sans {
      font-family: var(--font-sans);
    }
    .nowrap {
      white-space: nowrap;
    }
    .xs-btn {
      padding: 0.28rem 0.6rem;
      font-size: 0.72rem;
    }
    .small {
      font-size: 0.74rem;
    }
    .empty {
      margin: 0.25rem 0 0;
      font-size: 0.86rem;
    }
    .modal-backdrop {
      position: fixed;
      inset: 0;
      z-index: 1050;
      display: flex;
      justify-content: center;
      align-items: center;
      padding: 1rem;
      background: rgba(5, 8, 16, 0.64);
      backdrop-filter: blur(6px);
    }
    .modal {
      width: min(440px, 100%);
      padding: 1.4rem;
      display: flex;
      flex-direction: column;
      gap: 0.75rem;
      background: var(--bg-surface-strong);
      border-color: var(--glass-border-strong);
    }
    .modal h3,
    .modal p {
      margin: 0;
    }
    .modal-actions {
      display: flex;
      justify-content: flex-end;
      gap: 0.6rem;
    }
  `,
})
export class ApiKeysComponent implements OnInit {
  private readonly fb = inject(FormBuilder);
  private readonly merchantService = inject(MerchantService);
  private readonly toast = inject(ToastService);

  readonly loading = signal(false);
  readonly issuing = signal(false);
  readonly revokingId = signal<string | null>(null);
  readonly keys = signal<ApiKeySummaryResponse[]>([]);
  readonly issuedSecret = signal<string | null>(null);
  readonly issuedPrefix = signal<string | null>(null);
  readonly confirmRevoke = signal<ApiKeySummaryResponse | null>(null);

  readonly form = this.fb.nonNullable.group({
    label: ['', [Validators.required, Validators.pattern(/\S/), Validators.maxLength(120)]],
    expiresAt: ['', [futureIsoValidator]],
  });

  ngOnInit(): void {
    this.loading.set(true);
    this.merchantService.listApiKeys().subscribe({
      next: (list) => {
        this.loading.set(false);
        this.keys.set(list);
      },
      error: () => this.loading.set(false),
    });
  }

  issue(): void {
    if (this.form.invalid) {
      this.form.markAllAsTouched();
      return;
    }
    this.issuing.set(true);
    const raw = this.form.getRawValue();
    const expiresAt = toUtcIso(raw.expiresAt);
    this.merchantService
      .issueApiKey({
        label: raw.label.trim(),
        ...(expiresAt ? { expiresAt } : {}),
      })
      .subscribe({
      next: (res) => {
        this.issuing.set(false);
        this.issuedSecret.set(res.apiKey);
        this.issuedPrefix.set(res.keyPrefix);
        this.keys.update((list) => [
          {
            id: res.id,
            keyPrefix: res.keyPrefix,
            label: res.label,
            status: res.status,
            lastUsedAt: null,
            expiresAt: res.expiresAt,
            createdAt: res.createdAt,
          },
          ...list,
        ]);
        this.form.reset({ label: '', expiresAt: '' });
        this.toast.show('success', 'API Key Generated', 'Save the key from the one-time modal.');
      },
      error: () => this.issuing.set(false),
    });
  }

  clearSecret(): void {
    this.issuedSecret.set(null);
    this.issuedPrefix.set(null);
  }

  revoke(target: ApiKeySummaryResponse): void {
    this.revokingId.set(target.id);
    this.merchantService.revokeApiKey(target.id).subscribe({
      next: () => {
        this.revokingId.set(null);
        this.confirmRevoke.set(null);
        this.keys.update((list) =>
          list.map((k) => (k.id === target.id ? { ...k, status: 'REVOKED' } : k))
        );
        this.toast.show('info', 'API Key Revoked', `${target.keyPrefix}•••• is now revoked.`);
      },
      error: () => this.revokingId.set(null),
    });
  }
}
