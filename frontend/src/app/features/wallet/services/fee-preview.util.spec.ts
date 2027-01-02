import { describe, expect, it } from 'vitest';
import { LedgerStatementEntry, PaymentStatus, PaymentSummary } from '../models/wallet.models';
import {
  build7DayCashflow,
  computeDailyOutgoingUsed,
  computeTransferPreview,
  formatInrParts,
  parseAmountToCents,
} from './fee-preview.util';

describe('fee-preview.util', () => {
  it('parses valid amounts with max 2 decimals into exact integer cents', () => {
    expect(parseAmountToCents('100')).toBe(10000);
    expect(parseAmountToCents('19.99')).toBe(1999);
    expect(parseAmountToCents('0.01')).toBe(1);
    expect(parseAmountToCents('0.00')).toBeNull();
    expect(parseAmountToCents('-10')).toBeNull();
    expect(parseAmountToCents('10.123')).toBeNull();
    expect(parseAmountToCents('abc')).toBeNull();
  });

  it('builds balanced 2-leg preview when fee policy is zero', () => {
    const preview = computeTransferPreview('250.50', 'PFW-A', 'PFW-B', {
      p2pPercent: 0,
      p2pFlatFee: 0,
    });
    expect(preview).not.toBeNull();
    expect(preview!.balanced).toBe(true);
    expect(preview!.legs).toHaveLength(2);
    expect(preview!.feeCents).toBe(0);
    expect(preview!.totalDebitFormatted).toBe('250.5000');
  });

  it('builds balanced 3-leg preview with HALF_UP percent + flat fee and optional cap', () => {
    const preview = computeTransferPreview('1000.00', 'PFW-A', 'PFW-B', {
      p2pPercent: 1.5,
      p2pFlatFee: 2.0,
    });
    expect(preview).not.toBeNull();
    expect(preview!.balanced).toBe(true);
    expect(preview!.legs).toHaveLength(3);
    expect(preview!.feeCents).toBe(1700);
    expect(preview!.feeFormatted).toBe('17.0000');
    expect(preview!.totalDebitFormatted).toBe('1017.0000');
    expect(preview!.legs[2].accountLabel).toBe('SYSTEM_FEE_REVENUE');

    // Max fee cap applied
    const capped = computeTransferPreview('10000.00', 'PFW-A', 'PFW-B', {
      p2pPercent: 2.0,
      p2pFlatFee: 5.0,
      p2pMaxFee: 50.0,
    });
    expect(capped!.feeFormatted).toBe('50.0000');
    expect(capped!.totalDebitFormatted).toBe('10050.0000');
    expect(capped!.balanced).toBe(true);

    // Half-up rounding check: 1.50% of 1.00 = 0.015 -> rounds up to 0.02
    const rounded = computeTransferPreview('1.00', 'PFW-A', 'PFW-B', {
      p2pPercent: 1.5,
      p2pFlatFee: 0,
    });
    expect(rounded!.feeFormatted).toBe('0.0200');
    expect(rounded!.balanced).toBe(true);
  });

  it('aggregates 7-day cashflow buckets accurately in UTC', () => {
    const now = new Date('2027-01-07T12:00:00Z');
    const entries: LedgerStatementEntry[] = [
      {
        id: '1', journalId: 'j1', referenceCode: 'R1', txType: 'DEPOSIT', currency: 'INR',
        direction: 'CREDIT', amount: '1000.0000', balanceAfter: '1000.0000', description: null,
        createdAt: '2027-01-07T08:00:00Z',
      },
      {
        id: '2', journalId: 'j2', referenceCode: 'R2', txType: 'P2P_TRANSFER', currency: 'INR',
        direction: 'DEBIT', amount: '250.2500', balanceAfter: '749.7500', description: null,
        createdAt: '2027-01-07T09:00:00Z',
      },
      {
        id: '3', journalId: 'j3', referenceCode: 'R3', txType: 'DEPOSIT', currency: 'INR',
        direction: 'CREDIT', amount: '500.0000', balanceAfter: '500.0000', description: null,
        createdAt: '2026-12-20T09:00:00Z', // outside 7-day window
      },
    ];

    const points = build7DayCashflow(entries, now);
    expect(points).toHaveLength(7);
    expect(points[6].dateKey).toBe('2027-01-07');
    expect(points[6].inflow).toBe(1000);
    expect(points[6].outflow).toBe(250.25);
    expect(points[0].inflow).toBe(0);
  });

  it('formats INR balance parts preserving 4 decimal precision', () => {
    expect(formatInrParts('12500.5')).toEqual({ whole: '12,500', frac: '5000' });
  });

  it('computes daily outgoing P2P spend matching backend currency and active status rules', () => {
    const makePayment = (
      id: string,
      status: PaymentStatus,
      amount: string,
      overrides: Partial<PaymentSummary> = {}
    ): PaymentSummary => ({
      id,
      externalRef: `EXT-${id}`,
      paymentType: 'P2P_TRANSFER',
      sourceAccountId: 'acct-src',
      destinationAccountId: 'acct-dst',
      merchantId: null,
      journalId: null,
      originalPaymentId: null,
      amount,
      feeAmount: '0.0000',
      currency: 'INR',
      status,
      failureReason: null,
      initiatedBy: 'user-1',
      createdAt: '2027-01-07T08:00:00Z',
      updatedAt: '2027-01-07T08:00:00Z',
      ...overrides,
    });

    const payments: PaymentSummary[] = [
      makePayment('1', 'INITIATED', '100.0000'),
      makePayment('2', 'PENDING', '50.2500'),
      makePayment('3', 'PROCESSING', '25.5000'),
      makePayment('4', 'SUCCEEDED', '200.0000'),
      makePayment('5', 'FAILED', '999.0000'),
      makePayment('6', 'REVERSED', '500.0000'),
      makePayment('7', 'REFUNDED', '400.0000'),
      makePayment('8', 'PARTIALLY_REFUNDED', '300.0000'),
      makePayment('9', 'SUCCEEDED', '700.0000', { currency: 'USD' }),
      makePayment('10', 'SUCCEEDED', '600.0000', { initiatedBy: 'user-2' }),
      makePayment('11', 'SUCCEEDED', '800.0000', { paymentType: 'DEPOSIT' }),
    ];

    expect(computeDailyOutgoingUsed(payments, 'user-1', 'INR')).toBeCloseTo(375.75, 4);
    expect(computeDailyOutgoingUsed(payments, undefined, 'INR')).toBe(0);
    expect(computeDailyOutgoingUsed(payments, 'user-1', undefined)).toBe(0);
  });
});
