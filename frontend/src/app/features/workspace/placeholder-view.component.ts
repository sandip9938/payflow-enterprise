import { Component, inject } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { ActivatedRoute } from '@angular/router';

@Component({
  selector: 'pf-placeholder-view',
  standalone: true,
  template: `
    <section class="glass-card card">
      <span class="pill pill-accent mono">{{ data()['badge'] || 'MODULE' }}</span>
      <h2>{{ data()['title'] }}</h2>
      <p class="muted">{{ data()['description'] }}</p>
      <p class="subtle mono hint">Role guard verified · Ready for upcoming Milestone 7 screen</p>
    </section>
  `,
  styles: `
    .card {
      padding: 1.75rem;
    }
    h2 {
      margin: 0.7rem 0 0.4rem;
      font-size: 1.35rem;
    }
    .hint {
      font-size: 0.78rem;
      margin-top: 1.25rem;
    }
  `,
})
export class PlaceholderViewComponent {
  private readonly route = inject(ActivatedRoute);
  readonly data = toSignal(this.route.data, { initialValue: this.route.snapshot.data });
}
