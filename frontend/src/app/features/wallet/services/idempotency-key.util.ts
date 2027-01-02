import { signal } from '@angular/core';

export function generateUuidV4(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID();
  }
  const bytes = new Uint8Array(16);
  if (typeof crypto !== 'undefined' && typeof crypto.getRandomValues === 'function') {
    crypto.getRandomValues(bytes);
  } else {
    for (let i = 0; i < bytes.length; i++) {
      bytes[i] = Math.floor(Math.random() * 256);
    }
  }
  bytes[6] = (bytes[6] & 0x0f) | 0x40;
  bytes[8] = (bytes[8] & 0x3f) | 0x80;
  const hex = Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('');
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`;
}

/**
 * Tracks a single money-moving form intent's Idempotency-Key lifecycle:
 * - Generates a fresh UUID v4 per intent.
 * - Preserves the exact same key across network retries / replay checks.
 * - Flags when the payload has been mutated after a key was already sent.
 * - Regenerates explicitly when starting a new intent.
 */
export class IdempotencyKeyController {
  readonly key = signal<string>(generateUuidV4());
  readonly attemptCount = signal<number>(0);
  readonly lastSubmittedFingerprint = signal<string | null>(null);
  readonly lastStatus = signal<'idle' | 'submitted' | 'succeeded' | 'failed'>('idle');

  recordAttempt(fingerprint: string): string {
    const activeKey = this.key();
    this.attemptCount.update((c) => c + 1);
    this.lastSubmittedFingerprint.set(fingerprint);
    this.lastStatus.set('submitted');
    return activeKey;
  }

  markSucceeded(): void {
    this.lastStatus.set('succeeded');
  }

  markFailed(): void {
    // Keep the exact same key so a retry stays safe against ambiguous timeouts.
    this.lastStatus.set('failed');
  }

  hasPayloadChangedSinceAttempt(currentFingerprint: string): boolean {
    const prev = this.lastSubmittedFingerprint();
    return prev !== null && prev !== currentFingerprint;
  }

  regenerate(): string {
    const fresh = generateUuidV4();
    this.key.set(fresh);
    this.attemptCount.set(0);
    this.lastSubmittedFingerprint.set(null);
    this.lastStatus.set('idle');
    return fresh;
  }
}
