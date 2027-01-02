import { Component, Input } from '@angular/core';

@Component({
  selector: 'pf-skeleton',
  standalone: true,
  template: `
    @if (variant === 'table') {
      <div class="sk-stack" role="status" aria-busy="true" [attr.aria-label]="label">
        @for (r of rowIndices; track r) {
          <div class="sk-table-row">
            <span class="sk sk-bar sk-w-20"></span>
            <span class="sk sk-bar sk-w-30"></span>
            <span class="sk sk-bar sk-w-20"></span>
            <span class="sk sk-bar sk-w-15"></span>
          </div>
        }
      </div>
    } @else if (variant === 'card') {
      <div class="sk-card" role="status" aria-busy="true" [attr.aria-label]="label">
        <span class="sk sk-pill"></span>
        <span class="sk sk-title"></span>
        <span class="sk sk-bar sk-w-60"></span>
        <span class="sk sk-bar sk-w-40"></span>
      </div>
    } @else {
      <div class="sk-stack" role="status" aria-busy="true" [attr.aria-label]="label">
        @for (r of rowIndices; track r) {
          <span class="sk sk-bar" [style.height]="height"></span>
        }
      </div>
    }
  `,
  styles: `
    :host {
      display: block;
    }
    .sk-stack {
      display: flex;
      flex-direction: column;
      gap: 0.65rem;
    }
    .sk-card {
      display: flex;
      flex-direction: column;
      gap: 0.75rem;
      padding: 0.25rem 0;
    }
    .sk-table-row {
      display: grid;
      grid-template-columns: minmax(0, 1.2fr) minmax(0, 1.8fr) minmax(0, 1fr) minmax(0, 0.8fr);
      gap: 0.75rem;
      padding: 0.55rem 0;
      border-bottom: 1px solid var(--glass-border);
    }
    .sk-pill {
      width: 112px;
      height: 22px;
      border-radius: var(--radius-pill);
    }
    .sk-title {
      width: min(260px, 68%);
      height: 30px;
      border-radius: var(--radius-sm);
    }
    .sk-bar {
      width: 100%;
      height: 16px;
      border-radius: 8px;
    }
    .sk-w-60 { width: 60%; }
    .sk-w-40 { width: 40%; }
    .sk-w-30 { width: 95%; }
    .sk-w-20 { width: 80%; }
    .sk-w-15 { width: 70%; margin-left: auto; }
  `,
})
export class SkeletonComponent {
  @Input() variant: 'lines' | 'table' | 'card' = 'lines';
  @Input() rows = 3;
  @Input() height = '16px';
  @Input() label = 'Loading content';

  get rowIndices(): number[] {
    return Array.from({ length: Math.max(1, this.rows) }, (_, i) => i);
  }
}
