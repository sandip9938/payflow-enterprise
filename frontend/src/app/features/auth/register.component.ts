import { Component, computed, inject, signal } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { AuthService } from '../../core/auth/auth.service';
import { ErrorStateService } from '../../core/http/error-state.service';
import { ToastService } from '../../core/ui/toast.service';

const PASSWORD_PATTERN = /^(?=.*[a-z])(?=.*[A-Z])(?=.*\d)(?=.*[^A-Za-z\d\s]).+$/;

@Component({
  selector: 'pf-register',
  standalone: true,
  imports: [ReactiveFormsModule, RouterLink],
  template: `
    <section class="auth-card glass-card">
      <div class="header">
        <span class="pill pill-success mono">ONBOARDING</span>
        <h2>Create your PayFlow account</h2>
        <p class="muted">Automatically provisions an INR personal wallet secured with BCrypt(12).</p>
      </div>

      <form [formGroup]="form" (ngSubmit)="submit()" novalidate>
        <div class="field">
          <label for="reg-name">Full name</label>
          <input id="reg-name" type="text" formControlName="fullName" placeholder="Alice Rivera" autocomplete="name" />
          @if (form.controls.fullName.touched && form.controls.fullName.invalid) {
            <span class="field-error">Full name must be between 2 and 150 characters.</span>
          }
        </div>

        <div class="field">
          <label for="reg-email">Email</label>
          <input id="reg-email" type="email" formControlName="email" placeholder="alice@payflow.dev" autocomplete="email" />
          @if (form.controls.email.touched && form.controls.email.invalid) {
            <span class="field-error">Enter a valid email address.</span>
          }
        </div>

        <div class="field">
          <label for="reg-password">Password</label>
          <input id="reg-password" type="password" formControlName="password" placeholder="Min 12 characters" autocomplete="new-password" />
          <ul class="pw-rules mono">
            <li [class.ok]="rules().length">12–72 chars (≤72 UTF-8 bytes)</li>
            <li [class.ok]="rules().upper">Uppercase letter</li>
            <li [class.ok]="rules().lower">Lowercase letter</li>
            <li [class.ok]="rules().digit">Digit (0–9)</li>
            <li [class.ok]="rules().special">Special character</li>
          </ul>
        </div>

        <button type="submit" class="btn btn-primary submit" [disabled]="submitting()">
          {{ submitting() ? 'Creating account…' : 'Create Account' }}
        </button>
      </form>

      <p class="footer muted">
        Already have an account?
        <a routerLink="/auth/login" class="link">Sign in</a>
      </p>
    </section>
  `,
  styles: `
    .auth-card {
      max-width: 460px;
      margin: 1.5rem auto;
      padding: 2rem;
    }
    .header h2 {
      margin: 0.7rem 0 0.3rem;
      font-size: 1.45rem;
      letter-spacing: -0.02em;
    }
    .header p {
      margin: 0 0 1.35rem;
      font-size: 0.87rem;
    }
    form {
      display: flex;
      flex-direction: column;
      gap: 0.95rem;
    }
    .pw-rules {
      list-style: none;
      margin: 0.35rem 0 0;
      padding: 0;
      display: grid;
      grid-template-columns: 1fr 1fr;
      gap: 0.2rem 0.6rem;
      font-size: 0.72rem;
      color: var(--text-muted);
    }
    .pw-rules li.ok {
      color: var(--status-success-fg);
    }
    .pw-rules li::before {
      content: '○ ';
    }
    .pw-rules li.ok::before {
      content: '● ';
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
export class RegisterComponent {
  private readonly fb = inject(FormBuilder);
  private readonly authService = inject(AuthService);
  private readonly errorState = inject(ErrorStateService);
  private readonly toast = inject(ToastService);
  private readonly router = inject(Router);

  readonly submitting = signal(false);
  private readonly passwordVal = signal('');

  readonly form = this.fb.nonNullable.group({
    fullName: ['', [Validators.required, Validators.minLength(2), Validators.maxLength(150)]],
    email: ['', [Validators.required, Validators.email, Validators.maxLength(255)]],
    password: ['', [Validators.required, Validators.minLength(12), Validators.maxLength(72), Validators.pattern(PASSWORD_PATTERN)]],
  });

  readonly rules = computed(() => {
    const pw = this.passwordVal();
    const utf8Bytes = typeof TextEncoder !== 'undefined' ? new TextEncoder().encode(pw).length : pw.length;
    return {
      length: pw.length >= 12 && pw.length <= 72 && utf8Bytes <= 72,
      upper: /[A-Z]/.test(pw),
      lower: /[a-z]/.test(pw),
      digit: /\d/.test(pw),
      special: /[^A-Za-z\d\s]/.test(pw),
    };
  });

  constructor() {
    this.form.controls.password.valueChanges.subscribe((val) => this.passwordVal.set(val));
  }

  submit(): void {
    this.errorState.clear();
    if (this.form.invalid || !this.rules().length) {
      this.form.markAllAsTouched();
      return;
    }
    this.submitting.set(true);
    this.authService.register(this.form.getRawValue()).subscribe({
      next: (res) => {
        this.submitting.set(false);
        this.toast.show('success', 'Account created', `Welcome to PayFlow, ${res.user.fullName}.`);
        void this.router.navigateByUrl('/app/me');
      },
      error: () => {
        this.submitting.set(false);
      },
    });
  }
}
