import { Component, inject } from '@angular/core';
import { ActivatedRoute, RouterLink } from '@angular/router';

@Component({
  selector: 'pf-forbidden',
  standalone: true,
  template: `
    <section class="glass-card card">
      <span class="pill pill-error mono">HTTP 403 · FORBIDDEN</span>
      <h2>Access Restricted</h2>
      <p class="muted">
        Your active session does not hold the required role for this screen.
        @if (required) {
          <span>Required: <code class="mono">{{ required }}</code></span>
        }
      </p>
      <div class="actions">
        <a routerLink="/app/me" class="btn btn-primary">Back to Profile</a>
        <a routerLink="/" class="btn btn-ghost">Website Overview</a>
      </div>
    </section>
  `,
  imports: [RouterLink],
  styles: `
    .card {
      max-width: 520px;
      margin: 2rem auto;
      padding: 2rem;
    }
    h2 {
      margin: 0.8rem 0 0.45rem;
    }
    .actions {
      display: flex;
      gap: 0.7rem;
      margin-top: 1.4rem;
    }
  `,
})
export class ForbiddenComponent {
  private readonly route = inject(ActivatedRoute);
  readonly required = this.route.snapshot.queryParamMap.get('required');
}
