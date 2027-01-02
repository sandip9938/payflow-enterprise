import { Component, EventEmitter, Output, inject, signal } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { ToastService } from '../../core/ui/toast.service';
import { MerchantResponse } from './models/merchant.models';
import { MerchantService } from './services/merchant.service';

const BUSINESS_CATEGORIES = [
  'RETAIL',
  'SAAS',
  'FOOD',
  'MARKETPLACE',
  'EDUCATION',
  'TRAVEL',
  'OTHER',
] as const;

@Component({
  selector: 'pf-merchant-onboarding-modal',
  standalone: true,
  imports: [ReactiveFormsModule],
  template: `
    <section class="glass-card onboard-card">
      <div class="onboard-head">
        <span class="pill pill-accent mono">MERCHANT ONBOARDING</span>
        <h2>Launch your PayFlow Merchant Account</h2>
        <p class="muted subtitle">
          Onboard in seconds to provision a dedicated merchant wallet, enable S2S checkout API keys,
          and accept basis-point fee payments with instant compensating refunds.
        </p>
      </div>

      <form [formGroup]="form" (ngSubmit)="submit()" novalidate>
        <div class="form-grid">
          <div class="field">
            <label for="mrc-name">Business Name</label>
            <input
              id="mrc-name"
              type="text"
              maxlength="150"
              formControlName="businessName"
              placeholder="PayFlow Coffee Co."
            />
            @if (form.controls.businessName.touched && form.controls.businessName.invalid) {
              <span class="field-error">Enter a business name (1–150 characters).</span>
            }
          </div>

          <div class="field">
            <label for="mrc-category">Business Category</label>
            <select id="mrc-category" formControlName="businessCategory">
              @for (cat of categories; track cat) {
                <option [value]="cat">{{ cat }}</option>
              }
            </select>
          </div>

          <div class="field">
            <label for="mrc-currency">Default Currency (ISO-4217)</label>
            <input
              id="mrc-currency"
              type="text"
              class="mono"
              maxlength="3"
              formControlName="defaultCurrency"
              placeholder="INR"
            />
            @if (form.controls.defaultCurrency.touched && form.controls.defaultCurrency.invalid) {
              <span class="field-error">Enter a 3-letter uppercase currency code (e.g., INR).</span>
            }
          </div>
        </div>

        <div class="actions">
          <button type="submit" class="btn btn-primary" [disabled]="submitting() || form.invalid">
            {{ submitting() ? 'Provisioning Wallet…' : 'Create Merchant Account' }}
          </button>
        </div>
      </form>
    </section>
  `,
  styles: `
    .onboard-card {
      padding: clamp(1.6rem, 4vw, 2.4rem);
      display: flex;
      flex-direction: column;
      gap: 1.35rem;
      background:
        radial-gradient(28rem 18rem at 12% 15%, var(--aurora-1), transparent 65%),
        var(--bg-surface);
    }
    .onboard-head h2 {
      margin: 0.65rem 0 0.35rem;
      font-size: clamp(1.4rem, 3vw, 1.85rem);
      letter-spacing: -0.025em;
    }
    .subtitle {
      margin: 0;
      font-size: 0.92rem;
      max-width: 60ch;
      line-height: 1.55;
    }
    .form-grid {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(210px, 1fr));
      gap: 0.9rem;
    }
    .actions {
      margin-top: 1.15rem;
    }
  `,
})
export class MerchantOnboardingModalComponent {
  @Output() onboarded = new EventEmitter<MerchantResponse>();

  private readonly fb = inject(FormBuilder);
  private readonly merchantService = inject(MerchantService);
  private readonly toast = inject(ToastService);

  readonly categories = BUSINESS_CATEGORIES;
  readonly submitting = signal(false);

  readonly form = this.fb.nonNullable.group({
    businessName: ['', [Validators.required, Validators.pattern(/\S/), Validators.maxLength(150)]],
    businessCategory: ['RETAIL', [Validators.required, Validators.maxLength(80)]],
    defaultCurrency: ['INR', [Validators.required, Validators.pattern(/^[A-Z]{3}$/)]],
  });

  submit(): void {
    if (this.form.invalid) {
      this.form.markAllAsTouched();
      return;
    }
    const raw = this.form.getRawValue();
    this.submitting.set(true);
    this.merchantService
      .onboardMerchant({
        businessName: raw.businessName.trim(),
        businessCategory: raw.businessCategory,
        defaultCurrency: raw.defaultCurrency.trim().toUpperCase(),
      })
      .subscribe({
        next: (merchant) => {
          this.submitting.set(false);
          this.toast.show(
            'success',
            'Merchant Onboarded',
            `${merchant.businessName} wallet provisioned.`
          );
          this.onboarded.emit(merchant);
        },
        error: () => this.submitting.set(false),
      });
  }
}
