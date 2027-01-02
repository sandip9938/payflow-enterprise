import { Component, HostListener, computed, inject, signal } from '@angular/core';
import { NavigationEnd, Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { filter } from 'rxjs';
import { AuthService } from '../../../core/auth/auth.service';
import { ErrorBannerComponent } from '../error-banner/error-banner.component';
import { OpenApiModalComponent } from '../openapi-modal.component';
import { QuickJumpComponent } from '../quick-jump/quick-jump.component';
import { ThemeToggleComponent } from '../theme-toggle/theme-toggle.component';
import { ToastContainerComponent } from '../toast-container/toast-container.component';

interface NavLinkItem {
  label: string;
  route: string;
  badge?: string;
}

@Component({
  selector: 'pf-app-shell',
  standalone: true,
  imports: [
    RouterOutlet,
    RouterLink,
    RouterLinkActive,
    ThemeToggleComponent,
    ErrorBannerComponent,
    ToastContainerComponent,
    QuickJumpComponent,
    OpenApiModalComponent,
  ],
  template: `
    <div class="shell">
      <header class="navbar glass-panel">
        <div class="nav-left">
          <a routerLink="/" class="brand">
            <span class="brand-mark">PF</span>
            <span class="brand-name">PayFlow</span>
          </a>

          <div class="mode-switch" role="group" aria-label="View mode switcher">
            <a routerLink="/" class="mode-pill" [class.active]="!isAppMode()">✦ Website</a>
            <a
              [routerLink]="authService.isAuthenticated() ? '/app/dashboard' : '/auth/login'"
              class="mode-pill"
              [class.active]="isAppMode()"
            >
              Live App
            </a>
          </div>
        </div>

        <div class="nav-right">
          <button
            type="button"
            class="cmd-btn"
            (click)="paletteOpen.set(true)"
            aria-label="Open Quick Jump palette"
          >
            <span>Quick Jump</span>
            <kbd class="mono">⌘K</kbd>
          </button>

          <button
            type="button"
            class="btn btn-ghost docs-link"
            (click)="openApiModalOpen.set(true)"
          >
            OpenAPI
          </button>

          <pf-theme-toggle />

          <span class="pill pill-accent mono role-pill">{{ authService.primaryRoleLabel() }}</span>
        </div>
      </header>

      @if (isAppMode()) {
        <div class="workspace-grid">
          <aside class="sidebar glass-card" aria-label="Workspace navigation">
            <nav class="side-nav">
              @for (item of navItems(); track item.route) {
                <a
                  [routerLink]="item.route"
                  routerLinkActive="active"
                  class="side-link"
                >
                  <span>{{ item.label }}</span>
                  @if (item.badge) {
                    <span class="pill mono small-pill">{{ item.badge }}</span>
                  }
                </a>
              }
            </nav>
          </aside>

          <main class="main-content">
            <nav class="mobile-tabs" aria-label="Mobile workspace navigation">
              @for (item of navItems(); track item.route) {
                <a [routerLink]="item.route" routerLinkActive="active" class="mobile-tab">
                  {{ item.label }}
                </a>
              }
            </nav>
            <pf-error-banner />
            <router-outlet />
          </main>
        </div>
      } @else {
        <main class="website-content">
          <pf-error-banner />
          <router-outlet />
        </main>
      }
    </div>

    <pf-quick-jump [open]="paletteOpen()" (close)="paletteOpen.set(false)" />
    <pf-openapi-modal [open]="openApiModalOpen()" (close)="openApiModalOpen.set(false)" />
    <pf-toast-container />
  `,
  styles: `
    .shell {
      max-width: 1280px;
      margin: 0 auto;
      padding: 1rem 1.25rem 3rem;
    }
    .navbar {
      position: sticky;
      top: 0.85rem;
      z-index: 200;
      display: flex;
      justify-content: space-between;
      align-items: center;
      gap: 1rem;
      padding: 0.65rem 0.95rem;
      border-radius: var(--radius-pill);
      margin-bottom: 1.5rem;
    }
    .nav-left,
    .nav-right {
      display: flex;
      align-items: center;
      gap: 0.65rem;
    }
    .brand {
      display: inline-flex;
      align-items: center;
      gap: 0.5rem;
      font-weight: 700;
      letter-spacing: -0.02em;
    }
    .brand-mark {
      display: inline-flex;
      align-items: center;
      justify-content: center;
      width: 28px;
      height: 28px;
      border-radius: 9px;
      font-size: 0.72rem;
      font-weight: 800;
      background: var(--accent-gradient);
      color: var(--accent-contrast);
    }
    .mode-switch {
      display: inline-flex;
      padding: 0.18rem;
      border-radius: var(--radius-pill);
      background: var(--bg-input);
      border: 1px solid var(--glass-border);
    }
    .mode-pill {
      padding: 0.28rem 0.72rem;
      border-radius: var(--radius-pill);
      font-size: 0.76rem;
      font-weight: 600;
      color: var(--text-secondary);
      transition: background-color 180ms ease, color 180ms ease;
    }
    .mode-pill.active {
      background: var(--accent-soft);
      color: var(--text-primary);
    }
    .cmd-btn {
      display: inline-flex;
      align-items: center;
      gap: 0.45rem;
      padding: 0.36rem 0.7rem;
      border-radius: var(--radius-pill);
      border: 1px solid var(--glass-border);
      background: var(--bg-input);
      color: var(--text-secondary);
      font-size: 0.78rem;
      cursor: pointer;
    }
    .cmd-btn kbd {
      font-size: 0.68rem;
      padding: 0.08rem 0.32rem;
      border-radius: 5px;
      border: 1px solid var(--glass-border);
    }
    .docs-link {
      padding: 0.36rem 0.72rem;
      border-radius: var(--radius-pill);
      font-size: 0.76rem;
    }
    .workspace-grid {
      display: grid;
      grid-template-columns: 240px minmax(0, 1fr);
      gap: 1.25rem;
      align-items: start;
    }
    .sidebar {
      padding: 0.75rem;
      position: sticky;
      top: 5.2rem;
    }
    .side-nav {
      display: flex;
      flex-direction: column;
      gap: 0.3rem;
    }
    .side-link {
      display: flex;
      justify-content: space-between;
      align-items: center;
      padding: 0.62rem 0.78rem;
      border-radius: var(--radius-sm);
      font-size: 0.86rem;
      font-weight: 500;
      color: var(--text-secondary);
      transition: background-color 150ms ease, color 150ms ease;
    }
    .side-link:hover,
    .side-link.active {
      background: var(--bg-hover);
      color: var(--text-primary);
    }
    .small-pill {
      font-size: 0.62rem;
      padding: 0.1rem 0.42rem;
    }
    .mobile-tabs {
      display: none;
    }
    .main-content,
    .website-content {
      min-width: 0;
    }
    @media (max-width: 900px) {
      .workspace-grid {
        grid-template-columns: 1fr;
      }
      .sidebar {
        display: none;
      }
      .mobile-tabs {
        display: flex;
        gap: 0.45rem;
        overflow-x: auto;
        padding-bottom: 0.85rem;
      }
      .mobile-tab {
        flex-shrink: 0;
        padding: 0.4rem 0.78rem;
        border-radius: var(--radius-pill);
        border: 1px solid var(--glass-border);
        background: var(--bg-surface);
        font-size: 0.8rem;
        color: var(--text-secondary);
      }
      .mobile-tab.active {
        background: var(--accent-soft);
        color: var(--text-primary);
      }
      .docs-link,
      .cmd-btn span {
        display: none;
      }
    }
  `,
})
export class AppShellComponent {
  readonly authService = inject(AuthService);
  private readonly router = inject(Router);

  readonly paletteOpen = signal(false);
  readonly openApiModalOpen = signal(false);
  readonly currentUrl = signal(this.router.url);

  readonly isAppMode = computed(
    () => this.currentUrl().startsWith('/app') || this.currentUrl().startsWith('/auth') || this.currentUrl().startsWith('/forbidden')
  );

  readonly navItems = computed<NavLinkItem[]>(() => {
    if (!this.authService.isAuthenticated()) {
      return [
        { label: 'Sign In', route: '/auth/login' },
        { label: 'Register', route: '/auth/register' },
      ];
    }
    return [
      { label: 'Dashboard', route: '/app/dashboard', badge: 'HOME' },
      { label: 'Send & Top-Up', route: '/app/transfers', badge: 'USER' },
      { label: 'Payments & Ledger', route: '/app/payments', badge: 'USER' },
      { label: 'KYC & Limits', route: '/app/kyc', badge: 'KYC' },
      { label: 'Profile (/me)', route: '/app/me' },
      { label: 'Merchant Console', route: '/app/merchant', badge: 'MRC' },
      { label: 'Admin Ops', route: '/app/admin', badge: 'OPS' },
    ];
  });

  constructor() {
    this.router.events
      .pipe(filter((event): event is NavigationEnd => event instanceof NavigationEnd))
      .subscribe((event) => this.currentUrl.set(event.urlAfterRedirects));
  }

  @HostListener('document:keydown', ['$event'])
  onShortcut(event: KeyboardEvent): void {
    if ((event.metaKey || event.ctrlKey) && event.key.toLowerCase() === 'k') {
      event.preventDefault();
      this.paletteOpen.update((open) => !open);
    }
  }
}
