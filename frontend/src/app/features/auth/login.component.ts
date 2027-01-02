import { Component, inject, signal } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { AuthService } from '../../core/auth/auth.service';
import { ErrorStateService } from '../../core/http/error-state.service';
import { ToastService } from '../../core/ui/toast.service';

@Component({
  selector: 'pf-login',
  standalone: true,
  imports: [ReactiveFormsModule, RouterLink],
  template: `
    <section class="auth-card glass-card">
      <div class="header">
        <span class="pill pill-accent mono">JWT AUTH</span>
        <h2>Sign in to PayFlow</h2>
        <p class="muted">Short-lived HS256 access tokens with transparent refresh rotation.</p>
      </div>

      <form [formGroup]="form" (ngSubmit)="submit()" novalidate>
        <div class="field">
          <label for="login-email">Email</label>
          <input id="login-email" type="email" formControlName="email" placeholder="alice@payflow.dev" autocomplete="email" />
          @if (form.controls.email.touched && form.controls.email.invalid) {
            <span class="field-error">Enter a valid email address.</span>
          }
        </div>

        <div class="field">
          <label for="login-password">Password</label>
          <input id="login-password" type="password" formControlName="password" placeholder="••••••••••••" autocomplete="current-password" />
          @if (form.controls.password.touched && form.controls.password.invalid) {
            <span class="field-error">Password is required.</span>
          }
        </div>

        <button type="submit" class="btn btn-primary submit" [disabled]="submitting()">
          {{ submitting() ? 'Signing in…' : 'Sign In' }}
        </button>
      </form>

      <p class="footer muted">
        New to PayFlow?
        <a routerLink="/auth/register" class="link">Create an account</a>
      </p>
    </section>
  `,
  styles: `
    .auth-card {
      max-width: 440px;
      margin: 1.5rem auto;
      padding: 2rem;
    }
    .header h2 {
      margin: 0.7rem 0 0.3rem;
      font-size: 1.45rem;
      letter-spacing: -0.02em;
    }
    .header p {
      margin: 0 0 1.4rem;
      font-size: 0.87rem;
    }
    form {
      display: flex;
      flex-direction: column;
      gap: 1rem;
    }
    .submit {
      width: 100%;
      margin-top: 0.35rem;
    }
    .footer {
      margin: 1.25rem 0 0;
      text-align: center;
      font-size: 0.84rem;
    }
    .link {
      color: var(--accent-primary);
      font-weight: 600;
    }
  `,
})
export class LoginComponent {
  private readonly fb = inject(FormBuilder);
  private readonly authService = inject(AuthService);
  private readonly errorState = inject(ErrorStateService);
  private readonly toast = inject(ToastService);
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);

  readonly submitting = signal(false);

  readonly form = this.fb.nonNullable.group({
    email: ['', [Validators.required, Validators.email]],
    password: ['', [Validators.required]],
  });

  submit(): void {
    this.errorState.clear();
    if (this.form.invalid) {
      this.form.markAllAsTouched();
      return;
    }
    this.submitting.set(true);
    this.authService.login(this.form.getRawValue()).subscribe({
      next: (res) => {
        this.submitting.set(false);
        this.toast.show('success', 'Signed in', `Welcome back, ${res.user.fullName}.`);
        const raw = this.route.snapshot.queryParamMap.get('returnUrl');
        const returnUrl =
          raw && raw.startsWith('/') && !raw.startsWith('//') && !raw.startsWith('/auth/')
            ? raw
            : '/app/me';
        void this.router.navigateByUrl(returnUrl);
      },
      error: () => {
        this.submitting.set(false);
      },
    });
  }
}
