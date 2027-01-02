import { Component, OnDestroy, OnInit, computed, inject, signal } from '@angular/core';
import { Router } from '@angular/router';
import { KycProfile } from '../../core/auth/auth.models';
import { AuthService } from '../../core/auth/auth.service';
import { ToastService } from '../../core/ui/toast.service';
import { SkeletonComponent } from '../../shared/components/skeleton/skeleton.component';

@Component({
  selector: 'pf-profile',
  standalone: true,
  imports: [SkeletonComponent],
  template: `
    <div class="profile-grid">
      <section class="glass-card card">
        <div class="card-head">
          <div>
            <span class="pill pill-accent mono">SESSION /ME</span>
            @if (authService.currentUser(); as user) {
              <h2>{{ user.fullName }}</h2>
              <p class="muted mono email">{{ user.email }}</p>
            } @else {
              <pf-skeleton variant="card" label="Loading user profile" />
            }
          </div>
          <span class="pill pill-success mono">{{ authService.currentUser()?.status || 'ACTIVE' }}</span>
        </div>

        <div class="meta-grid">
          <div class="meta-box">
            <span class="label">User ID</span>
            <span class="value mono">{{ authService.currentUser()?.id }}</span>
          </div>
          <div class="meta-box">
            <span class="label">Roles</span>
            <div class="roles">
              @for (role of authService.roles(); track role) {
                <span class="pill pill-accent mono">{{ role }}</span>
              }
            </div>
          </div>
          <div class="meta-box">
            <span class="label">KYC Tier</span>
            <span class="value mono">
              {{ kyc()?.tier ?? 'TIER_0' }}
              @if (kyc()?.status; as kycStatus) {
                <span
                  class="pill"
                  [class.pill-success]="kycStatus === 'APPROVED'"
                  [class.pill-warn]="kycStatus === 'PENDING'"
                  [class.pill-error]="kycStatus === 'REJECTED'"
                >
                  {{ kycStatus }}
                </span>
              }
            </span>
          </div>
          <div class="meta-box">
            <span class="label">Access Token Expires In</span>
            <span class="value mono countdown" [class.expiring]="secondsLeft() <= 60">
              {{ formattedCountdown() }}
            </span>
          </div>
        </div>

        <div class="actions">
          <button type="button" class="btn btn-ghost" (click)="refreshToken()" [disabled]="refreshing()">
            {{ refreshing() ? 'Refreshing…' : 'Rotate JWT Now' }}
          </button>
          <button type="button" class="btn btn-danger" (click)="logout()">
            Sign Out &amp; Revoke Family
          </button>
        </div>
      </section>

      @if (kyc(); as profile) {
        <section class="glass-card card">
          <span class="pill mono">KYC LIMITS</span>
          <h3>Effective Velocity Caps</h3>
          @if (profile.status === 'REJECTED' && profile.rejectionReason) {
            <p class="rejection-note">
              <strong>Rejection reason:</strong> {{ profile.rejectionReason }}
            </p>
          }
          <div class="limits">
            <div class="limit-row">
              <span class="muted">Max single transaction</span>
              <strong class="mono">{{ profile.limits.maxSingleTransaction }} INR</strong>
            </div>
            <div class="limit-row">
              <span class="muted">Rolling 24h daily transfer</span>
              <strong class="mono">{{ profile.limits.maxDailyTransfer }} INR</strong>
            </div>
            <div class="limit-row">
              <span class="muted">Max single deposit</span>
              <strong class="mono">{{ profile.limits.maxSingleDeposit }} INR</strong>
            </div>
          </div>
        </section>
      }
    </div>
  `,
  styles: `
    .profile-grid {
      display: grid;
      gap: 1.25rem;
    }
    .card {
      padding: 1.65rem;
    }
    .card-head {
      display: flex;
      justify-content: space-between;
      align-items: flex-start;
      gap: 1rem;
      margin-bottom: 1.35rem;
    }
    h2 {
      margin: 0.55rem 0 0.25rem;
      font-size: 1.45rem;
      letter-spacing: -0.02em;
    }
    h3 {
      margin: 0.55rem 0 1rem;
      font-size: 1.1rem;
    }
    .email {
      margin: 0;
      font-size: 0.85rem;
    }
    .meta-grid {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
      gap: 0.9rem;
      margin-bottom: 1.4rem;
    }
    .meta-box {
      padding: 0.85rem 1rem;
      border-radius: var(--radius-md);
      background: var(--bg-input);
      border: 1px solid var(--glass-border);
      display: flex;
      flex-direction: column;
      gap: 0.4rem;
    }
    .label {
      font-size: 0.72rem;
      text-transform: uppercase;
      letter-spacing: 0.05em;
      color: var(--text-muted);
    }
    .value {
      font-size: 0.85rem;
      word-break: break-all;
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 0.4rem;
    }
    .roles {
      display: flex;
      flex-wrap: wrap;
      gap: 0.35rem;
    }
    .countdown {
      font-size: 1.1rem;
      font-weight: 700;
      color: var(--accent-secondary);
    }
    .countdown.expiring {
      color: var(--status-warn-fg);
    }
    .actions {
      display: flex;
      flex-wrap: wrap;
      gap: 0.75rem;
    }
    .limits {
      display: flex;
      flex-direction: column;
      gap: 0.7rem;
    }
    .limit-row {
      display: flex;
      justify-content: space-between;
      align-items: center;
      font-size: 0.9rem;
      padding-bottom: 0.65rem;
      border-bottom: 1px solid var(--glass-border);
    }
    .limit-row:last-child {
      border-bottom: 0;
      padding-bottom: 0;
    }
    .rejection-note {
      margin: 0 0 1rem;
      padding: 0.7rem 0.9rem;
      border-radius: var(--radius-sm);
      background: var(--status-error-bg);
      border: 1px solid var(--status-error-border);
      color: var(--status-error-fg);
      font-size: 0.85rem;
    }
  `,
})
export class ProfileComponent implements OnInit, OnDestroy {
  readonly authService = inject(AuthService);
  private readonly toast = inject(ToastService);
  private readonly router = inject(Router);

  readonly kyc = signal<KycProfile | null>(null);
  readonly refreshing = signal(false);
  readonly nowMs = signal(Date.now());
  private timerId?: ReturnType<typeof setInterval>;

  readonly secondsLeft = computed(() => {
    const exp = this.authService.tokenExpiresAtMs();
    if (!exp) {
      return 0;
    }
    return Math.max(0, Math.floor((exp - this.nowMs()) / 1000));
  });

  readonly formattedCountdown = computed(() => {
    const total = this.secondsLeft();
    const mm = String(Math.floor(total / 60)).padStart(2, '0');
    const ss = String(total % 60).padStart(2, '0');
    return `${mm}:${ss}`;
  });

  ngOnInit(): void {
    this.timerId = setInterval(() => this.nowMs.set(Date.now()), 1000);
    this.authService.loadMe().subscribe({ error: () => {} });
    this.authService.loadMyKyc().subscribe({
      next: (profile) => this.kyc.set(profile),
      error: () => {},
    });
  }

  ngOnDestroy(): void {
    if (this.timerId) {
      clearInterval(this.timerId);
    }
  }

  refreshToken(): void {
    this.refreshing.set(true);
    this.authService.refresh().subscribe({
      next: () => {
        this.refreshing.set(false);
        this.nowMs.set(Date.now());
        this.toast.show('success', 'Token rotated', 'Issued a fresh HS256 access token.');
      },
      error: () => {
        this.refreshing.set(false);
      },
    });
  }

  logout(): void {
    this.authService.logout().subscribe(() => {
      this.toast.show('info', 'Signed out', 'Refresh token family revoked.');
      void this.router.navigateByUrl('/auth/login');
    });
  }
}
