import { describe, expect, it } from 'vitest';
import { IdempotencyKeyController, generateUuidV4 } from './idempotency-key.util';

const UUID_V4_REGEX = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;

describe('IdempotencyKeyController', () => {
  it('generates valid UUID v4 keys', () => {
    const key = generateUuidV4();
    expect(key).toMatch(UUID_V4_REGEX);
  });

  it('preserves the exact same key across retries and detects payload changes', () => {
    const ctrl = new IdempotencyKeyController();
    const initialKey = ctrl.key();
    expect(initialKey).toMatch(UUID_V4_REGEX);
    expect(ctrl.attemptCount()).toBe(0);

    const fp1 = '{"amount":"100.00"}';
    expect(ctrl.recordAttempt(fp1)).toBe(initialKey);
    expect(ctrl.attemptCount()).toBe(1);
    expect(ctrl.hasPayloadChangedSinceAttempt(fp1)).toBe(false);

    // Simulate network failure -> key stays unchanged for safe retry
    ctrl.markFailed();
    expect(ctrl.lastStatus()).toBe('failed');
    expect(ctrl.key()).toBe(initialKey);

    // Mutating payload flags potential 409 IDEMPOTENCY_KEY_REUSED warning
    expect(ctrl.hasPayloadChangedSinceAttempt('{"amount":"200.00"}')).toBe(true);

    // Retry with same payload keeps same key
    expect(ctrl.recordAttempt(fp1)).toBe(initialKey);
    expect(ctrl.attemptCount()).toBe(2);
    ctrl.markSucceeded();
    expect(ctrl.lastStatus()).toBe('succeeded');
  });

  it('regenerates a fresh UUID v4 and resets attempt state for the next intent', () => {
    const ctrl = new IdempotencyKeyController();
    const first = ctrl.key();
    ctrl.recordAttempt('{"amount":"50.00"}');
    ctrl.markSucceeded();

    const next = ctrl.regenerate();
    expect(next).toMatch(UUID_V4_REGEX);
    expect(next).not.toBe(first);
    expect(ctrl.attemptCount()).toBe(0);
    expect(ctrl.lastStatus()).toBe('idle');
    expect(ctrl.lastSubmittedFingerprint()).toBeNull();
  });
});
