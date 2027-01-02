import { Injectable, signal } from '@angular/core';

export type ToastTone = 'success' | 'info' | 'warn' | 'error';

export interface ToastItem {
  id: number;
  tone: ToastTone;
  title: string;
  message?: string;
}

@Injectable({ providedIn: 'root' })
export class ToastService {
  private nextId = 1;
  readonly toasts = signal<ToastItem[]>([]);

  show(tone: ToastTone, title: string, message?: string, durationMs = 4500): void {
    const id = this.nextId++;
    this.toasts.update((items) => [...items, { id, tone, title, message }]);
    if (durationMs > 0) {
      setTimeout(() => this.dismiss(id), durationMs);
    }
  }

  dismiss(id: number): void {
    this.toasts.update((items) => items.filter((item) => item.id !== id));
  }
}
