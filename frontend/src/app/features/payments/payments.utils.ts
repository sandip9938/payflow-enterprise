import { LedgerStatementEntry, PaymentStatus } from '../wallet/models/wallet.models';

export type BadgeClass = 'pill-success' | 'pill-warn' | 'pill-error' | 'pill-accent';

export interface LifecycleStep {
  label: string;
  state: 'done' | 'current' | 'error' | 'pending';
}

export function paymentStatusBadgeClass(status: PaymentStatus): BadgeClass {
  switch (status) {
    case 'SUCCEEDED':
      return 'pill-success';
    case 'FAILED':
      return 'pill-error';
    case 'PARTIALLY_REFUNDED':
    case 'REFUNDED':
    case 'REVERSED':
    case 'PENDING':
    case 'PROCESSING':
      return 'pill-warn';
    case 'INITIATED':
    default:
      return 'pill-accent';
  }
}

/**
 * Projects a payment status onto the canonical state machine path:
 * INITIATED -> PENDING -> PROCESSING -> <terminal or active state>.
 */
export function buildPaymentLifecycleSteps(status: PaymentStatus): LifecycleStep[] {
  switch (status) {
    case 'INITIATED':
      return [
        { label: 'INITIATED', state: 'current' },
        { label: 'PENDING', state: 'pending' },
        { label: 'PROCESSING', state: 'pending' },
        { label: 'SUCCEEDED', state: 'pending' },
      ];
    case 'PENDING':
      return [
        { label: 'INITIATED', state: 'done' },
        { label: 'PENDING', state: 'current' },
        { label: 'PROCESSING', state: 'pending' },
        { label: 'SUCCEEDED', state: 'pending' },
      ];
    case 'PROCESSING':
      return [
        { label: 'INITIATED', state: 'done' },
        { label: 'PENDING', state: 'done' },
        { label: 'PROCESSING', state: 'current' },
        { label: 'SUCCEEDED', state: 'pending' },
      ];
    case 'FAILED':
      return [
        { label: 'INITIATED', state: 'done' },
        { label: 'PENDING', state: 'done' },
        { label: 'PROCESSING', state: 'done' },
        { label: 'FAILED', state: 'error' },
      ];
    case 'SUCCEEDED':
      return [
        { label: 'INITIATED', state: 'done' },
        { label: 'PENDING', state: 'done' },
        { label: 'PROCESSING', state: 'done' },
        { label: 'SUCCEEDED', state: 'done' },
      ];
    case 'PARTIALLY_REFUNDED':
    case 'REFUNDED':
    case 'REVERSED':
      return [
        { label: 'INITIATED', state: 'done' },
        { label: 'PENDING', state: 'done' },
        { label: 'PROCESSING', state: 'done' },
        { label: 'SUCCEEDED', state: 'done' },
        { label: status, state: 'current' },
      ];
  }
}

export function escapeCsvCell(value: unknown): string {
  const raw = value === null || value === undefined ? '' : String(value);
  const safe = /^[=+\-@\t\r]/.test(raw) ? `'${raw}` : raw;
  if (/[",\r\n]/.test(safe)) {
    return `"${safe.replaceAll('"', '""')}"`;
  }
  return safe;
}

export function serializeLedgerToCsv(entries: readonly LedgerStatementEntry[]): string {
  const headers = [
    'createdAt',
    'referenceCode',
    'txType',
    'direction',
    'currency',
    'amount',
    'balanceAfter',
    'journalId',
    'description',
  ];
  const lines = [headers.join(',')];
  for (const entry of entries) {
    lines.push(
      [
        entry.createdAt,
        entry.referenceCode,
        entry.txType,
        entry.direction,
        entry.currency,
        entry.amount,
        entry.balanceAfter,
        entry.journalId,
        entry.description ?? '',
      ]
        .map(escapeCsvCell)
        .join(',')
    );
  }
  return lines.join('\n');
}
