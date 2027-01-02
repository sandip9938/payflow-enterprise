import { Component, inject } from '@angular/core';
import { ActivatedRoute } from '@angular/router';

@Component({
  selector: 'pf-placeholder-view',
  standalone: true,
  template: `
    <section class="glass-card card">
      <span class="pill pill-accent mono">{{ route.snapshot.data['badge'] || 'MODULE' }}</span>
      <h2>{{ route.snapshot.data['title'] }}</h2>
      <p class="muted">{{ route.snapshot.data['description'] }}</p>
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
  readonly route = inject(ActivatedRoute);
}
