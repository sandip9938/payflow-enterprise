import { Component, inject } from '@angular/core';
import { ToastService } from '../../../core/ui/toast.service';

@Component({
  selector: 'pf-toast-container',
  standalone: true,
  template: `
    <div class="toast-stack" aria-live="polite" aria-atomic="true">
      @for (toast of toastService.toasts(); track toast.id) {
        <div class="toast glass-panel" [attr.data-tone]="toast.tone">
          <div class="body">
            <strong class="title">{{ toast.title }}</strong>
            @if (toast.message) {
              <p class="msg">{{ toast.message }}</p>
            }
          </div>
          <button type="button" class="close" (click)="toastService.dismiss(toast.id)" aria-label="Close">
            ✕
          </button>
        </div>
      }
    </div>
  `,
  styles: `
    .toast-stack {
      position: fixed;
      right: 1.25rem;
      bottom: 1.25rem;
      display: flex;
      flex-direction: column;
      gap: 0.6rem;
      z-index: 900;
      max-width: 340px;
      pointer-events: none;
    }
    .toast {
      pointer-events: auto;
      display: flex;
      align-items: flex-start;
      gap: 0.75rem;
      padding: 0.78rem 0.95rem;
      background: var(--bg-surface-strong);
    }
    .toast[data-tone='success'] {
      border-color: var(--status-success-border);
    }
    .toast[data-tone='error'] {
      border-color: var(--status-error-border);
    }
    .toast[data-tone='warn'] {
      border-color: var(--status-warn-border);
    }
    .toast[data-tone='info'] {
      border-color: var(--status-info-border);
    }
    .body {
      flex: 1;
      min-width: 0;
    }
    .title {
      font-size: 0.84rem;
    }
    .msg {
      margin: 0.2rem 0 0;
      font-size: 0.78rem;
      color: var(--text-secondary);
    }
    .close {
      background: transparent;
      border: 0;
      color: var(--text-muted);
      cursor: pointer;
      padding: 0;
      font-size: 0.85rem;
    }
  `,
})
export class ToastContainerComponent {
  readonly toastService = inject(ToastService);
}
