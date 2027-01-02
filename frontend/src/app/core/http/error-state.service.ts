import { Injectable, signal } from '@angular/core';
import { ProblemDetail } from './problem-detail.model';

@Injectable({ providedIn: 'root' })
export class ErrorStateService {
  readonly activeError = signal<ProblemDetail | null>(null);

  setError(problem: ProblemDetail): void {
    this.activeError.set(problem);
  }

  clear(): void {
    this.activeError.set(null);
  }
}
