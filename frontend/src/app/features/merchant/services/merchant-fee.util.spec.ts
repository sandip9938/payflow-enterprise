import { describe, expect, it } from 'vitest';
import {
  computeFeeBpsCents,
  computeFeeDisplayFromBps,
  computeNetAmountFormatted,
  divideRoundHalfEven,
  formatBpsLabel,
  validateRefundAmount,
} from './merchant-fee.util';

describe('merchant-fee.util', () => {
  it('applies exact ROUND_HALF_EVEN banker rounding on midpoints', () => {
    // 5 / 2 = 2.5 -> rounds to even 2
    expect(divideRoundHalfEven(5, 2)).toBe(2);
    // 7 / 2 = 3.5 -> rounds to even 4
    expect(divideRoundHalfEven(7, 2)).toBe(4);
    expect(computeFeeBpsCents('1.00', 150)).toBe(2); // 1.5c -> even 2
    expect(computeFeeBpsCents('1000.00', 150)).toBe(1500); // ₹15.00
  });

  it('formats basis-point labels and net amounts accurately', () => {
    expect(formatBpsLabel(150)).toBe('150 bps = 1.50%');
    expect(computeNetAmountFormatted('250.0000', '3.7500')).toBe('246.2500');
    expect(computeFeeDisplayFromBps('250.0000', 150)).toEqual({
      fee: '3.7500',
      net: '246.2500',
    });
  });

  it('validates refund amounts against positive decimal rules and remaining refundable balance', () => {
    expect(validateRefundAmount('0', 100).valid).toBe(false);
    expect(validateRefundAmount('-10', 100).valid).toBe(false);
    expect(validateRefundAmount('10.123', 100).valid).toBe(false);
    expect(validateRefundAmount('100.01', 100).valid).toBe(false);
    expect(validateRefundAmount('40.50', 100)).toEqual({ valid: true, amount: 40.5 });
    expect(validateRefundAmount('100.00', 100)).toEqual({ valid: true, amount: 100 });
  });
});
