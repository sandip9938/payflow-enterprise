import { Component, OnInit, inject, signal } from '@angular/core';
import { AbstractControl, FormBuilder, FormsModule, ReactiveFormsModule, ValidationErrors, Validators } from '@angular/forms';
import { ToastService } from '../../core/ui/toast.service';
import { SkeletonComponent } from '../../shared/components/skeleton/skeleton.component';
import { PagedResponse } from '../wallet/models/wallet.models';
import { DeliveryLogStatus, WebhookDeliveryResponse, WebhookSummaryResponse } from './models/merchant.models';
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
  imports: [FormsModule, ReactiveFormsModule, OneTimeSecretModalComponent, SkeletonComponent],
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

        @if (loading() && endpoints().length === 0) {
          <pf-skeleton variant="table" [rows]="4" label="Loading webhook endpoints" />
        } @else if (endpoints().length === 0) {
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
                  <th>Test</th>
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
                    <td>
                      <button
                        type="button"
                        class="btn btn-ghost xs-btn"
                        [disabled]="ep.status !== 'ACTIVE' || pingingId() === ep.id"
                        (click)="sendPing(ep.id)"
                      >
                        {{ pingingId() === ep.id ? 'Sending…' : 'Send Test Ping' }}
                      </button>
                    </td>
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
            <span class="pill pill-accent mono">HMAC-SHA256 DELIVERY LOG</span>
            <h3>Outbox Delivery Attempts</h3>
          </div>
          <div class="filter-bar">
            <select
              class="status-select mono"
              name="webhookId"
              [(ngModel)]="webhookIdFilter"
              (ngModelChange)="loadDeliveries(0)"
              aria-label="Filter webhook endpoint"
            >
              <option value="">All Endpoints</option>
              @for (ep of endpoints(); track ep.id) {
                <option [value]="ep.id">{{ ep.url }}</option>
              }
            </select>
            <select
              class="status-select mono"
              name="deliveryStatus"
              [(ngModel)]="deliveryStatusFilter"
              (ngModelChange)="loadDeliveries(0)"
              aria-label="Filter delivery status"
            >
              <option value="">All Statuses</option>
              <option value="DELIVERED">DELIVERED</option>
              <option value="RETRY">RETRY</option>
              <option value="FAILED_PERMANENT">FAILED_PERMANENT</option>
            </select>
            <button type="button" class="btn btn-ghost xs-btn" (click)="loadDeliveries(0)" [disabled]="deliveriesLoading()">
              {{ deliveriesLoading() ? 'Refreshing…' : '↻ Refresh' }}
            </button>
          </div>
        </div>

        @if (deliveriesLoading() && deliveries().length === 0) {
          <pf-skeleton variant="table" [rows]="4" label="Loading webhook delivery logs" />
        } @else if (deliveries().length === 0) {
          <p class="muted empty">No webhook delivery attempts recorded yet. Trigger a payment or click <strong>Send Test Ping</strong>.</p>
        } @else {
          <div class="table-wrap">
            <table>
              <thead>
                <tr>
                  <th>Event</th>
                  <th>Status</th>
                  <th class="num">HTTP</th>
                  <th class="num">Attempt</th>
                  <th>Next Retry / Detail</th>
                  <th>Signature</th>
                  <th>Delivered At</th>
                </tr>
              </thead>
              <tbody class="mono">
                @for (d of deliveries(); track d.id) {
                  <tr>
                    <td><strong>{{ d.eventType }}</strong></td>
                    <td>
                      <span
                        class="pill"
                        [class.pill-success]="d.deliveryStatus === 'DELIVERED'"
                        [class.pill-warn]="d.deliveryStatus === 'RETRY'"
                        [class.pill-error]="d.deliveryStatus === 'FAILED_PERMANENT'"
                      >
                        {{ d.deliveryStatus }}
                      </span>
                    </td>
                    <td class="num">{{ d.httpStatus ?? '—' }}</td>
                    <td class="num">#{{ d.attemptNumber }}</td>
                    <td class="small detail-cell">
                      @if (d.deliveryStatus === 'RETRY' && d.nextAttemptAt) {
                        <div>Next retry: {{ d.nextAttemptAt }}</div>
                        @if (d.responseSnippet) {
                          <div class="muted snippet" [title]="d.responseSnippet">{{ d.responseSnippet }}</div>
                        }
                      } @else if (d.deliveryStatus === 'FAILED_PERMANENT') {
                        <span class="snippet" [title]="d.responseSnippet || 'Permanent failure'">{{ d.responseSnippet || 'Permanent failure' }}</span>
                      } @else {
                        <span class="muted snippet" [title]="d.responseSnippet || 'OK'">{{ d.responseSnippet || 'OK' }}</span>
                      }
                    </td>
                    <td class="break small">{{ d.maskedSignature }}</td>
                    <td class="nowrap">{{ d.deliveredAt }}</td>
                  </tr>
                }
              </tbody>
            </table>
          </div>

          @if (deliveryPageMeta(); as p) {
            <div class="pager mono">
              <span class="subtle small">Page {{ p.page + 1 }} of {{ p.totalPages || 1 }} · {{ p.totalElements }} attempts</span>
              <div class="pager-btns">
                <button type="button" class="btn btn-ghost xs-btn" [disabled]="!p.hasPrevious || deliveriesLoading()" (click)="loadDeliveries(p.page - 1)">
                  ← Prev
                </button>
                <button type="button" class="btn btn-ghost xs-btn" [disabled]="!p.hasNext || deliveriesLoading()" (click)="loadDeliveries(p.page + 1)">
                  Next →
                </button>
              </div>
            </div>
          }
        }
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
    .filter-bar {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 0.5rem;
    }
    .status-select {
      padding: 0.3rem 0.55rem;
      border-radius: 8px;
      border: 1px solid var(--glass-border);
      background: var(--bg-input);
      font-size: 0.72rem;
    }
    .xs-btn {
      padding: 0.28rem 0.6rem;
      font-size: 0.7rem;
    }
    .num {
      text-align: right;
      white-space: nowrap;
    }
    .small {
      font-size: 0.7rem;
    }
    .detail-cell {
      max-width: 240px;
    }
    .snippet {
      display: block;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
      max-width: 240px;
    }
    .pager {
      display: flex;
      flex-wrap: wrap;
      justify-content: space-between;
      align-items: center;
      gap: 0.6rem;
    }
    .pager-btns {
      display: flex;
      gap: 0.4rem;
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
  readonly pingingId = signal<string | null>(null);
  readonly deliveriesLoading = signal(false);
  readonly endpoints = signal<WebhookSummaryResponse[]>([]);
  readonly deliveries = signal<WebhookDeliveryResponse[]>([]);
  readonly deliveryPageMeta = signal<PagedResponse<WebhookDeliveryResponse> | null>(null);
  readonly selectedEvents = signal<string[]>(['PAYMENT_SUCCEEDED', 'REFUND_SUCCEEDED']);
  readonly eventsError = signal<string | null>(null);
  readonly signingSecret = signal<string | null>(null);

  webhookIdFilter = '';
  deliveryStatusFilter: DeliveryLogStatus | '' = '';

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
    this.loadDeliveries(0);
  }

  loadDeliveries(page: number): void {
    this.deliveriesLoading.set(true);
    this.merchantService
      .listWebhookDeliveries({
        webhookId: this.webhookIdFilter || undefined,
        status: this.deliveryStatusFilter || undefined,
        page,
        size: 20,
      })
      .subscribe({
        next: (res) => {
          this.deliveriesLoading.set(false);
          this.deliveries.set(res.content);
          this.deliveryPageMeta.set(res);
        },
        error: () => this.deliveriesLoading.set(false),
      });
  }

  sendPing(webhookId: string): void {
    this.pingingId.set(webhookId);
    this.merchantService.pingWebhook(webhookId).subscribe({
      next: (res) => {
        this.pingingId.set(null);
        this.toast.show(
          'info',
          'Test Ping Queued',
          `${res.eventType} queued for outbox dispatch.`
        );
        this.loadDeliveries(0);
      },
      error: () => this.pingingId.set(null),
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
