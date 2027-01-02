import { formatLedgerScaleFromCents, parseAmountToCents } from '../../wallet/services/fee-preview.util';

/**
 * Banker's rounding (ROUND_HALF_EVEN) for integer numerator / denominator.
 */
export function divideRoundHalfEven(numerator: number, denominator: number): number {
  const quotient = Math.floor(numerator / denominator);
  const remainder = numerator % denominator;
  const twiceRemainder = remainder * 2;
  if (twiceRemainder < denominator) {
    return quotient;
  }
  if (twiceRemainder > denominator) {
    return quotient + 1;
  }
  return quotient % 2 === 0 ? quotient : quotient + 1;
}

/**
 * Computes basis-point platform fee using exact integer ROUND_HALF_EVEN to cents.
 */
export function computeFeeBpsCents(grossAmount: number | string, feeBps: number): number {
  const grossCents = parseAmountToCents(String(Number(grossAmount || 0).toFixed(2)));
  if (grossCents === null || feeBps <= 0) {
    return 0;
  }
  return divideRoundHalfEven(grossCents * Math.round(feeBps), 10_000);
}

export function formatBpsLabel(feeBps: number): string {
  const pct = (feeBps / 100).toFixed(2);
  return `${feeBps} bps = ${pct}%`;
}

export function computeNetAmountFormatted(
  grossAmount: number | string,
  feeAmount: number | string
): string {
  const gross = Number(grossAmount || 0);
  const fee = Number(feeAmount || 0);
  const net = Math.max(0, gross - fee);
  return net.toFixed(4);
}

export function computeFeeDisplayFromBps(
  grossAmount: number | string,
  feeBps: number
): { fee: string; net: string } {
  const grossNum = Number(grossAmount || 0);
  const feeCents = computeFeeBpsCents(grossNum, feeBps);
  const feeNum = feeCents / 100;
  return {
    fee: formatLedgerScaleFromCents(feeCents),
    net: Math.max(0, grossNum - feeNum).toFixed(4),
  };
}

export interface RefundValidationResult {
  valid: boolean;
  amount: number | null;
  error?: string;
}

export function validateRefundAmount(
  rawAmount: string | number | null | undefined,
  remainingRefundable: number
): RefundValidationResult {
  const cents = parseAmountToCents(rawAmount);
  if (cents === null) {
    return {
      valid: false,
      amount: null,
      error: 'Enter a positive amount with at most 2 decimal places.',
    };
  }
  const remainingCents = Math.round(Number(remainingRefundable || 0) * 100);
  if (cents > remainingCents) {
    return {
      valid: false,
      amount: null,
      error: `Refund exceeds remaining refundable balance (₹${(remainingCents / 100).toFixed(2)}).`,
    };
  }
  return { valid: true, amount: cents / 100 };
}
