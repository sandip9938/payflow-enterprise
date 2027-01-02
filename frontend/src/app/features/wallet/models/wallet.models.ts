export type AccountType =
  | 'PERSONAL'
  | 'MERCHANT'
  | 'SYSTEM_CLEARING'
  | 'SYSTEM_FEE_REVENUE'
  | 'SYSTEM_SETTLEMENT';

export type AccountStatus = 'ACTIVE' | 'FROZEN' | 'CLOSED';
export type LedgerDirection = 'DEBIT' | 'CREDIT';
export type JournalTxType =
  | 'DEPOSIT'
  | 'P2P_TRANSFER'
  | 'MERCHANT_PAYMENT'
  | 'REFUND'
  | 'REVERSAL'
  | 'SETTLEMENT';
export type PaymentType =
  | 'DEPOSIT'
  | 'P2P_TRANSFER'
  | 'MERCHANT_PAYMENT'
  | 'REFUND'
  | 'REVERSAL';
export type PaymentStatus =
  | 'INITIATED'
  | 'PENDING'
  | 'PROCESSING'
  | 'SUCCEEDED'
  | 'FAILED'
  | 'PARTIALLY_REFUNDED'
  | 'REFUNDED'
  | 'REVERSED';

export interface AccountSummary {
  id: string;
  accountNumber: string;
  ownerUserId: string | null;
  merchantId: string | null;
  accountType: AccountType;
  currency: string;
  balance: number | string;
  status: AccountStatus;
  version: number;
  createdAt: string;
}

export interface LedgerStatementEntry {
  id: string;
  journalId: string;
  referenceCode: string;
  txType: JournalTxType;
  currency: string;
  direction: LedgerDirection;
  amount: number | string;
  balanceAfter: number | string;
  description: string | null;
  createdAt: string;
}

export interface PagedResponse<T> {
  content: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
  first: boolean;
  last: boolean;
  hasNext: boolean;
  hasPrevious: boolean;
}

export interface DepositRequest {
  accountId: string;
  amount: number;
  currency: string;
  description?: string;
}

export interface DepositResponse {
  id: string;
  externalRef: string;
  paymentType: PaymentType;
  sourceAccountId: string;
  destinationAccountId: string;
  journalId: string;
  amount: number;
  feeAmount: number;
  currency: string;
  status: PaymentStatus;
  newBalance: number;
  createdAt: string;
}

export interface TransferRequest {
  sourceAccountId: string;
  destinationAccountId: string;
  amount: number;
  currency: string;
  description?: string;
}

export interface TransferResponse {
  id: string;
  externalRef: string;
  paymentType: PaymentType;
  sourceAccountId: string;
  destinationAccountId: string;
  journalId: string;
  amount: number;
  feeAmount: number;
  totalDebited: number;
  currency: string;
  status: PaymentStatus;
  newSourceBalance: number;
  createdAt: string;
}

export interface PaymentSummary {
  id: string;
  externalRef: string;
  paymentType: PaymentType;
  sourceAccountId: string;
  destinationAccountId: string;
  merchantId: string | null;
  journalId: string | null;
  originalPaymentId: string | null;
  amount: number | string;
  feeAmount: number | string;
  currency: string;
  status: PaymentStatus;
  failureReason: string | null;
  initiatedBy: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface CashflowDayPoint {
  dateKey: string;
  label: string;
  inflow: number;
  outflow: number;
}
