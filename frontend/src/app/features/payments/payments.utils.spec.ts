import { describe, expect, it } from 'vitest';
import { LedgerStatementEntry } from '../wallet/models/wallet.models';
import {
  buildPaymentLifecycleSteps,
  escapeCsvCell,
  paymentStatusBadgeClass,
  serializeLedgerToCsv,
} from './payments.utils';

describe('payments.utils', () => {
  it('maps every payment status to the expected badge class', () => {
    expect(paymentStatusBadgeClass('SUCCEEDED')).toBe('pill-success');
    expect(paymentStatusBadgeClass('FAILED')).toBe('pill-error');
    expect(paymentStatusBadgeClass('PARTIALLY_REFUNDED')).toBe('pill-warn');
    expect(paymentStatusBadgeClass('REFUNDED')).toBe('pill-warn');
    expect(paymentStatusBadgeClass('REVERSED')).toBe('pill-warn');
    expect(paymentStatusBadgeClass('PENDING')).toBe('pill-warn');
    expect(paymentStatusBadgeClass('PROCESSING')).toBe('pill-warn');
    expect(paymentStatusBadgeClass('INITIATED')).toBe('pill-accent');
  });

  it('builds canonical state machine lifecycle paths', () => {
    expect(buildPaymentLifecycleSteps('SUCCEEDED').map((s) => `${s.label}:${s.state}`)).toEqual([
      'INITIATED:done',
      'PENDING:done',
      'PROCESSING:done',
      'SUCCEEDED:done',
    ]);
    expect(buildPaymentLifecycleSteps('FAILED').at(-1)).toEqual({ label: 'FAILED', state: 'error' });
    expect(buildPaymentLifecycleSteps('REVERSED').at(-1)).toEqual({
      label: 'REVERSED',
      state: 'current',
    });
  });

  it('escapes CSV cells safely and neutralizes formula injection', () => {
    expect(escapeCsvCell('hello, world')).toBe('"hello, world"');
    expect(escapeCsvCell('say "hi"')).toBe('"say ""hi"""');
    expect(escapeCsvCell('=SUM(A1:A2)')).toBe("'=SUM(A1:A2)");
  });

  it('serializes ledger statement entries to CSV preserving exact balanceAfter precision', () => {
    const entries: LedgerStatementEntry[] = [
      {
        id: 'e1',
        journalId: 'j1',
        referenceCode: 'DEP-001',
        txType: 'DEPOSIT',
        currency: 'INR',
        direction: 'CREDIT',
        amount: '1000.0000',
        balanceAfter: '1250.5000',
        description: 'Top-up, card',
        createdAt: '2027-01-02T10:00:00Z',
      },
    ];
    const csv = serializeLedgerToCsv(entries);
    const [header, row] = csv.split('\n');
    expect(header).toBe('createdAt,referenceCode,txType,direction,currency,amount,balanceAfter,journalId,description');
    expect(row).toBe('2027-01-02T10:00:00Z,DEP-001,DEPOSIT,CREDIT,INR,1000.0000,1250.5000,j1,"Top-up, card"');
  });
});
