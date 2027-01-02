import { Component, inject } from '@angular/core';
import { ErrorStateService } from '../../../core/http/error-state.service';
import { ToastService } from '../../../core/ui/toast.service';

@Component({
  selector: 'pf-error-banner',
  standalone: true,
  template: `
    @if (errorState.activeError(); as problem) {
      <section class="error-banner glass-panel" role="alert" aria-live="assertive">
        <div class="header-row">
          <div class="title-group">
            <span class="pill pill-error mono">HTTP {{ problem.status || 'ERR' }}</span>
            <strong class="title">{{ problem.title }}</strong>
            <span class="code mono">{{ problem.errorCode }}</span>
          </div>
          <button type="button" class="dismiss" (click)="errorState.clear()" aria-label="Dismiss error">
            ✕
          </button>
        </div>

        <p class="detail">{{ problem.detail }}</p>

        @if (problem.fieldErrors?.length) {
          <ul class="field-list">
            @for (item of problem.fieldErrors; track item.field + item.message) {
              <li>
                <span class="mono field-name">{{ item.field }}</span>: {{ item.message }}
              </li>
            }
          </ul>
        }

        <div class="meta-row mono">
          <span>
            correlationId: <strong>{{ problem.correlationId }}</strong>
            <button type="button" class="copy-btn" (click)="copyCorrelationId(problem.correlationId)">
              Copy
            </button>
          </span>
          @if (problem.instance) {
            <span>instance: {{ problem.instance }}</span>
          }
          <span>{{ problem.timestamp }}</span>
        </div>
      </section>
    }
  `,
  styles: `
    .error-banner {
      margin: 0 0 1.1rem;
      padding: 0.95rem 1.1rem;
      border-color: var(--status-error-border);
      background: var(--status-error-bg);
    }
    .header-row {
      display: flex;
      justify-content: space-between;
      align-items: center;
      gap: 0.75rem;
    }
    .title-group {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 0.5rem;
    }
    .title {
      color: var(--status-error-fg);
      font-size: 0.92rem;
    }
    .code {
      font-size: 0.76rem;
      color: var(--text-secondary);
    }
    .detail {
      margin: 0.55rem 0 0.45rem;
      font-size: 0.87rem;
      color: var(--text-primary);
    }
    .field-list {
      margin: 0.35rem 0 0.55rem 1.1rem;
      padding: 0;
      font-size: 0.82rem;
      color: var(--status-error-fg);
    }
    .field-name {
      font-weight: 600;
    }
    .meta-row {
      display: flex;
      flex-wrap: wrap;
      gap: 0.85rem;
      font-size: 0.72rem;
      color: var(--text-secondary);
      border-top: 1px solid var(--status-error-border);
      padding-top: 0.45rem;
      margin-top: 0.45rem;
    }
    .dismiss,
    .copy-btn {
      background: transparent;
      border: 1px solid var(--status-error-border);
      border-radius: 6px;
      color: var(--status-error-fg);
      cursor: pointer;
      padding: 0.15rem 0.45rem;
      font-size: 0.72rem;
    }
    .copy-btn {
      margin-left: 0.35rem;
    }
  `,
})
export class ErrorBannerComponent {
  readonly errorState = inject(ErrorStateService);
  private readonly toast = inject(ToastService);

  copyCorrelationId(correlationId: string): void {
    navigator.clipboard?.writeText(correlationId).catch(() => {});
    this.toast.show('info', 'Copied', `Correlation ID ${correlationId} copied.`);
  }
}
