import { Component, OnInit, inject, signal } from '@angular/core';
import { AbstractControl, FormBuilder, ReactiveFormsModule, ValidationErrors, Validators } from '@angular/forms';
import { ToastService } from '../../core/ui/toast.service';
import { WebhookSummaryResponse } from './models/merchant.models';
import { OneTimeSecretModalComponent } from './one-time-secret-modal.component';
import { MerchantService } from './services/merchant.service';

export const WEBHOOK_EVENTS = [
  'PAYMENT_SUCCEEDED',
  'REFUND_SUCCEEDED',
  'SETTLEMENT_PAID',
] as const;

export function httpsUrlValidator(control: AbstractControl): ValidationErrors | null {
  const raw = String(control.value ?? '').trim();
  if (!raw) {
    return null;
  }
  try {
    const parsed = new URL(raw);
    if (parsed.protocol !== 'https:') {
      return { httpsRequired: true };
    }
    return null;
  } catch {
    return { invalidUrl: true };
  }
}

@Component({
  selector: 'pf-webhooks',
  standalone: true,
  imports: [ReactiveFormsModule, OneTimeSecretModalComponent],
  template: `
    <div class="wh-stack">
      <section class="glass-card card">
        <div>
          <span class="pill mono">TRANSACTIONAL OUTBOX</span>
          <h3>Webhook Endpoints &amp; Signing</h3>
          <p class="muted subtitle">
            Register an <code class="mono">HTTPS</code> endpoint to receive <code class="mono">HMAC-SHA256</code> signed events via <code class="mono">X-PayFlow-Signature</code>.
          </p>
        </div>

        <form [formGroup]="form" (ngSubmit)="register()" novalidate>
          <div class="field">
            <label for="wh-url">Endpoint URL (HTTPS required)</label>
            <input
              id="wh-url"
              type="url"
              class="mono"
              maxlength="512"
              formControlName="url"
              placeholder="https://merchant.example/webhooks/payflow"
            />
            @if (form.controls.url.touched && form.controls.url.invalid) {
              <span class="field-error">Enter a valid HTTPS webhook URL (max 512 chars).</span>
            }
          </div>

          <div class="field">
            <label>Subscribed Events</label>
            <div class="event-chips">
              @for (ev of eventOptions; track ev) {
                <button
                  type="button"
                  class="chip-btn mono"
                  [class.selected]="selectedEvents().includes(ev)"
                  (click)="toggleEvent(ev)"
                >
                  {{ selectedEvents().includes(ev) ? '✓ ' : '+ ' }}{{ ev }}
                </button>
              }
            </div>
            @if (eventsError()) {
              <span class="field-error">{{ eventsError() }}</span>
            }
          </div>

          <div>
            <button type="submit" class="btn btn-primary" [disabled]="submitting()">
              {{ submitting() ? 'Registering…' : 'Register Webhook Endpoint' }}
            </button>
          </div>
        </form>

        @if (endpoints().length === 0 && !loading()) {
          <p class="muted empty">No webhook endpoints registered yet.</p>
        } @else {
          <div class="table-wrap">
            <table>
              <thead>
                <tr>
                  <th>Endpoint URL</th>
                  <th>Subscribed Events</th>
                  <th>Status</th>
                  <th>Created</th>
                </tr>
              </thead>
              <tbody class="mono">
                @for (ep of endpoints(); track ep.id) {
                  <tr>
                    <td class="break">{{ ep.url }}</td>
                    <td>
                      <div class="ev-list">
                        @for (ev of ep.events; track ev) {
                          <span class="pill">{{ ev }}</span>
                        }
                      </div>
                    </td>
                    <td>
                      <span
                        class="pill"
                        [class.pill-success]="ep.status === 'ACTIVE'"
                        [class.pill-warn]="ep.status !== 'ACTIVE'"
                      >
                        {{ ep.status }}
                      </span>
                    </td>
                    <td class="nowrap">{{ ep.createdAt }}</td>
                  </tr>
                }
              </tbody>
            </table>
          </div>
        }
      </section>

      <section class="glass-card card">
        <div class="delivery-head">
          <div>
            <span class="pill pill-accent mono">HMAC-SHA256 DELIVERY CONTRACT</span>
            <h3>Outbox Delivery Log</h3>
          </div>
          <div class="legend mono">
            <span class="pill pill-success">DELIVERED</span>
            <span class="pill pill-warn">RETRY</span>
            <span class="pill pill-error">FAILED_PERMANENT</span>
          </div>
        </div>
        <p class="info-note">
          Per-attempt delivery log queries (<code class="mono">GET /api/v1/merchants/me/webhook-deliveries</code>) are not exposed yet by <code class="mono">merchant-service</code>. Dispatched events use <code class="mono">FOR UPDATE SKIP LOCKED</code> with exponential backoff and send masked <code class="mono">X-PayFlow-Signature: t=&lt;unix&gt;,v1=••••</code>.
        </p>
      </section>
    </div>

    <pf-one-time-secret-modal
      [secret]="signingSecret()"
      title="Save Your Webhook Signing Secret"
      warning="Use this HMAC-SHA256 secret to verify X-PayFlow-Signature headers. Once closed, it is wiped from browser memory and omitted from list responses."
      (closed)="clearSecret()"
    />
  `,
  styles: `
    .wh-stack {
      display: flex;
      flex-direction: column;
      gap: 1.15rem;
    }
    .card {
      padding: 1.4rem 1.5rem;
      display: flex;
      flex-direction: column;
      gap: 0.95rem;
    }
    h3 {
      margin: 0.45rem 0 0.2rem;
      font-size: 1.15rem;
    }
    .subtitle {
      margin: 0;
      font-size: 0.84rem;
    }
    form {
      display: flex;
      flex-direction: column;
      gap: 0.9rem;
    }
    .event-chips {
      display: flex;
      flex-wrap: wrap;
      gap: 0.45rem;
    }
    .chip-btn {
      padding: 0.38rem 0.78rem;
      border-radius: var(--radius-pill);
      border: 1px solid var(--glass-border);
      background: var(--bg-input);
      font-size: 0.72rem;
      font-weight: 600;
      cursor: pointer;
    }
    .chip-btn.selected {
      background: var(--accent-soft);
      border-color: var(--accent-primary);
      color: var(--accent-primary);
    }
    .table-wrap {
      overflow-x: auto;
    }
    table {
      width: 100%;
      border-collapse: collapse;
      font-size: 0.76rem;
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
    .ev-list {
      display: flex;
      flex-wrap: wrap;
      gap: 0.3rem;
    }
    .break {
      word-break: break-all;
    }
    .nowrap {
      white-space: nowrap;
    }
    .delivery-head {
      display: flex;
      flex-wrap: wrap;
      justify-content: space-between;
      align-items: flex-start;
      gap: 0.75rem;
    }
    .legend {
      display: flex;
      flex-wrap: wrap;
      gap: 0.4rem;
    }
    .info-note {
      margin: 0;
      padding: 0.72rem 0.9rem;
      border-radius: var(--radius-sm);
      background: var(--bg-input);
      border: 1px solid var(--glass-border);
      font-size: 0.82rem;
      color: var(--text-secondary);
      line-height: 1.5;
    }
    .empty {
      margin: 0.25rem 0 0;
      font-size: 0.86rem;
    }
  `,
})
export class WebhooksComponent implements OnInit {
  private readonly fb = inject(FormBuilder);
  private readonly merchantService = inject(MerchantService);
  private readonly toast = inject(ToastService);

  readonly eventOptions = WEBHOOK_EVENTS;
  readonly loading = signal(false);
  readonly submitting = signal(false);
  readonly endpoints = signal<WebhookSummaryResponse[]>([]);
  readonly selectedEvents = signal<string[]>(['PAYMENT_SUCCEEDED', 'REFUND_SUCCEEDED']);
  readonly eventsError = signal<string | null>(null);
  readonly signingSecret = signal<string | null>(null);

  readonly form = this.fb.nonNullable.group({
    url: ['', [Validators.required, Validators.maxLength(512), httpsUrlValidator]],
  });

  ngOnInit(): void {
    this.loading.set(true);
    this.merchantService.listWebhooks().subscribe({
      next: (list) => {
        this.loading.set(false);
        this.endpoints.set(list);
      },
      error: () => this.loading.set(false),
    });
  }

  toggleEvent(event: string): void {
    this.eventsError.set(null);
    this.selectedEvents.update((list) =>
      list.includes(event) ? list.filter((e) => e !== event) : [...list, event]
    );
  }

  register(): void {
    this.eventsError.set(null);
    if (this.form.invalid) {
      this.form.markAllAsTouched();
      return;
    }
    if (this.selectedEvents().length === 0) {
      this.eventsError.set('Select at least one webhook event.');
      return;
    }
    this.submitting.set(true);
    this.merchantService
      .registerWebhook({
        url: this.form.getRawValue().url.trim(),
        events: [...this.selectedEvents()],
      })
      .subscribe({
        next: (res) => {
          this.submitting.set(false);
          this.signingSecret.set(res.signingSecret);
          this.endpoints.update((list) => [
            {
              id: res.id,
              url: res.url,
              events: res.events,
              status: res.status,
              createdAt: res.createdAt,
            },
            ...list,
          ]);
          this.form.reset({ url: '' });
          this.toast.show('success', 'Webhook Registered', 'Save the signing secret from the modal.');
        },
        error: () => this.submitting.set(false),
      });
  }

  clearSecret(): void {
    this.signingSecret.set(null);
  }
}
