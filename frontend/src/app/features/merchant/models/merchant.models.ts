import { PaymentStatus, PaymentType } from '../../wallet/models/wallet.models';

export type MerchantStatus = 'PENDING' | 'ACTIVE' | 'SUSPENDED';

export interface OnboardMerchantRequest {
  businessName: string;
  businessCategory: string;
  defaultCurrency: string;
}

export interface MerchantResponse {
  id: string;
  ownerUserId: string;
  businessName: string;
  businessCategory: string;
  feeBps: number;
  defaultCurrency: string;
  walletAccountId: string | null;
  status: MerchantStatus;
  createdAt: string;
}

export interface RefundRequest {
  amount: number;
  reason?: string;
}

export interface RefundResponse {
  id: string;
  externalRef: string;
  paymentType: PaymentType;
  originalPaymentId: string;
  originalPaymentStatus: PaymentStatus;
  sourceAccountId: string;
  destinationAccountId: string;
  journalId: string;
  originalJournalId: string;
  amount: number | string;
  totalRefunded: number | string;
  remainingRefundable: number | string;
  currency: string;
  status: PaymentStatus;
  createdAt: string;
}
