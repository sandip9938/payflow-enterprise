import { CashflowDayPoint, LedgerStatementEntry, PaymentStatus, PaymentSummary } from '../models/wallet.models';

export const ACTIVE_DAILY_LIMIT_STATUSES = new Set<PaymentStatus>([
  'INITIATED',
  'PENDING',
  'PROCESSING',
  'SUCCEEDED',
]);

export interface FeePolicyConfig {
  p2pPercent: number;
  p2pFlatFee: number;
  p2pMaxFee?: number | null;
}

export interface JournalPreviewLeg {
  accountLabel: string;
  direction: 'DEBIT' | 'CREDIT';
  amountFormatted: string;
  amountCents: number;
}

export interface TransferFeePreview {
  amountCents: number;
  feeCents: number;
  totalDebitCents: number;
  amountFormatted: string;
  feeFormatted: string;
  totalDebitFormatted: string;
  balanced: boolean;
  legs: JournalPreviewLeg[];
}

export const DEFAULT_FEE_POLICY: FeePolicyConfig = {
  p2pPercent: 0,
  p2pFlatFee: 0,
  p2pMaxFee: null,
};

/**
 * Parses a decimal string or number (max 2 decimals) into exact integer minor units (paise/cents).
 * Returns null for invalid, negative, zero, or >2-decimal inputs.
 */
export function parseAmountToCents(raw: string | number | null | undefined): number | null {
  if (raw === null || raw === undefined) {
    return null;
  }
  const text = String(raw).trim();
  if (!/^\d+(?:\.\d{1,2})?$/.test(text)) {
    return null;
  }
  const [wholePart, fracPart = ''] = text.split('.');
  const cents = Number(wholePart) * 100 + Number(fracPart.padEnd(2, '0'));
  if (!Number.isSafeInteger(cents) || cents <= 0) {
    return null;
  }
  return cents;
}

export function formatLedgerScaleFromCents(cents: number): string {
  const negative = cents < 0;
  const abs = Math.abs(Math.round(cents));
  const whole = Math.floor(abs / 100);
  const frac = String(abs % 100).padStart(2, '0');
  return `${negative ? '-' : ''}${whole}.${frac}00`;
}

export function formatInrParts(raw: number | string | null | undefined): { whole: string; frac: string } {
  const num = Number(raw ?? 0);
  const safe = Number.isFinite(num) ? num : 0;
  const fixed = safe.toFixed(4);
  const [w, f] = fixed.split('.');
  const formattedWhole = Number(w).toLocaleString('en-IN');
  return { whole: `${safe < 0 && !formattedWhole.startsWith('-') ? '-' : ''}${formattedWhole}`, frac: f };
}

/**
 * Computes P2P transfer fee using exact HALF_UP rounding to 2 decimals, mirroring
 * backend FeePolicyService.calculateP2pFee().
 */
export function computeTransferPreview(
  rawAmount: string | number | null | undefined,
  senderLabel: string,
  recipientLabel: string,
  policy: FeePolicyConfig = DEFAULT_FEE_POLICY
): TransferFeePreview | null {
  const amountCents = parseAmountToCents(rawAmount);
  if (amountCents === null) {
    return null;
  }

  // Convert percentage (e.g. 1.50%) using HALF_UP integer arithmetic
  const percentScaled = Math.round(policy.p2pPercent * 100); // basis points
  const percentFeeCents = Math.floor((amountCents * percentScaled + 5000) / 10000);
  const flatFeeCents = Math.round(policy.p2pFlatFee * 100);
  let feeCents = percentFeeCents + flatFeeCents;
  if (policy.p2pMaxFee !== null && policy.p2pMaxFee !== undefined) {
    const maxCents = Math.round(policy.p2pMaxFee * 100);
    if (feeCents > maxCents) {
      feeCents = maxCents;
    }
  }
  if (feeCents < 0) {
    feeCents = 0;
  }

  const totalDebitCents = amountCents + feeCents;
  const legs: JournalPreviewLeg[] = [
    {
      accountLabel: senderLabel,
      direction: 'DEBIT',
      amountCents: totalDebitCents,
      amountFormatted: formatLedgerScaleFromCents(totalDebitCents),
    },
    {
      accountLabel: recipientLabel,
      direction: 'CREDIT',
      amountCents,
      amountFormatted: formatLedgerScaleFromCents(amountCents),
    },
  ];
  if (feeCents > 0) {
    legs.push({
      accountLabel: 'SYSTEM_FEE_REVENUE',
      direction: 'CREDIT',
      amountCents: feeCents,
      amountFormatted: formatLedgerScaleFromCents(feeCents),
    });
  }

  const debits = legs.filter((l) => l.direction === 'DEBIT').reduce((acc, l) => acc + l.amountCents, 0);
  const credits = legs.filter((l) => l.direction === 'CREDIT').reduce((acc, l) => acc + l.amountCents, 0);

  return {
    amountCents,
    feeCents,
    totalDebitCents,
    amountFormatted: formatLedgerScaleFromCents(amountCents),
    feeFormatted: formatLedgerScaleFromCents(feeCents),
    totalDebitFormatted: formatLedgerScaleFromCents(totalDebitCents),
    balanced: debits === credits,
    legs,
  };
}

/**
 * Aggregates ledger statement entries into 7 consecutive UTC day buckets (oldest -> newest).
 */
export function build7DayCashflow(
  entries: readonly LedgerStatementEntry[],
  now: Date = new Date()
): CashflowDayPoint[] {
  const buckets = new Map<string, CashflowDayPoint>();
  const dayFormatter = new Intl.DateTimeFormat('en-US', { month: 'short', day: 'numeric', timeZone: 'UTC' });

  const endUtc = Date.UTC(now.getUTCFullYear(), now.getUTCMonth(), now.getUTCDate());
  for (let offset = 6; offset >= 0; offset--) {
    const dayDate = new Date(endUtc - offset * 86_400_000);
    const key = dayDate.toISOString().slice(0, 10);
    buckets.set(key, {
      dateKey: key,
      label: dayFormatter.format(dayDate),
      inflow: 0,
      outflow: 0,
    });
  }

  for (const entry of entries) {
    const dateKey = entry.createdAt?.slice(0, 10);
    const bucket = dateKey ? buckets.get(dateKey) : undefined;
    if (!bucket) {
      continue;
    }
    const amt = Number(entry.amount);
    if (!Number.isFinite(amt) || amt <= 0) {
      continue;
    }
    if (entry.direction === 'CREDIT') {
      bucket.inflow = Number((bucket.inflow + amt).toFixed(4));
    } else {
      bucket.outflow = Number((bucket.outflow + amt).toFixed(4));
    }
  }

  return Array.from(buckets.values());
}

/**
 * Computes rolling 24h outgoing P2P transfer spend matching backend
 * PaymentRepository.sumOutgoingTransferAmountSince (same currency and active statuses).
 */
export function computeDailyOutgoingUsed(
  payments: readonly PaymentSummary[],
  userId: string | undefined,
  currency: string | undefined
): number {
  if (!userId || !currency) {
    return 0;
  }
  return payments
    .filter(
      (p) =>
        p.paymentType === 'P2P_TRANSFER' &&
        p.initiatedBy === userId &&
        p.currency === currency &&
        ACTIVE_DAILY_LIMIT_STATUSES.has(p.status)
    )
    .reduce((sum, p) => sum + Number(p.amount || 0), 0);
}
