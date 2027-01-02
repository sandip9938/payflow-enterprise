import { Component, inject } from '@angular/core';
import { ThemeService } from '../../../core/theme/theme.service';

@Component({
  selector: 'pf-theme-toggle',
  standalone: true,
  template: `
    <button
      type="button"
      class="theme-toggle"
      (click)="themeService.toggle()"
      [attr.aria-label]="'Switch to ' + (themeService.theme() === 'dark' ? 'Light' : 'Dark') + ' theme'"
      [attr.title]="themeService.theme() === 'dark' ? 'Obsidian Aurora (Dark)' : 'Porcelain Glass (Light)'"
    >
      <span class="icon">{{ themeService.theme() === 'dark' ? '☾' : '☀' }}</span>
      <span class="label">{{ themeService.theme() === 'dark' ? 'Dark' : 'Light' }}</span>
    </button>
  `,
  styles: `
    .theme-toggle {
      display: inline-flex;
      align-items: center;
      gap: 0.4rem;
      padding: 0.38rem 0.72rem;
      border-radius: var(--radius-pill);
      border: 1px solid var(--glass-border);
      background: var(--bg-surface);
      color: var(--text-primary);
      font-size: 0.78rem;
      font-weight: 600;
      cursor: pointer;
      transition: background-color 180ms ease, border-color 180ms ease;
    }
    .theme-toggle:hover {
      background: var(--bg-hover);
      border-color: var(--glass-border-strong);
    }
    .icon {
      font-size: 0.85rem;
      line-height: 1;
    }
    @media (max-width: 640px) {
      .label {
        display: none;
      }
    }
  `,
})
export class ThemeToggleComponent {
  readonly themeService = inject(ThemeService);
}
