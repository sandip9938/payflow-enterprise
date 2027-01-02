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

export type ApiKeyStatus = 'ACTIVE' | 'REVOKED';

export interface IssueApiKeyRequest {
  label: string;
  expiresAt?: string;
}

export interface ApiKeyIssuedResponse {
  id: string;
  keyPrefix: string;
  apiKey: string;
  label: string;
  status: ApiKeyStatus;
  expiresAt: string | null;
  createdAt: string;
}

export interface ApiKeySummaryResponse {
  id: string;
  keyPrefix: string;
  label: string;
  status: ApiKeyStatus;
  lastUsedAt: string | null;
  expiresAt: string | null;
  createdAt: string;
}

export type WebhookEndpointStatus = 'ACTIVE' | 'DISABLED';

export interface RegisterWebhookRequest {
  url: string;
  events: string[];
}

export interface WebhookCreatedResponse {
  id: string;
  url: string;
  signingSecret: string;
  events: string[];
  status: WebhookEndpointStatus;
  createdAt: string;
}

export interface WebhookSummaryResponse {
  id: string;
  url: string;
  events: string[];
  status: WebhookEndpointStatus;
  createdAt: string;
}

export type MerchantSettlementStatus = 'REQUESTED' | 'APPROVED' | 'PAID' | 'REJECTED';

export interface MerchantSettlementRequest {
  amount: number;
  currency: string;
  bankReference?: string;
}

export interface MerchantSettlementResponse {
  id: string;
  merchantId: string;
  sourceAccountId: string;
  journalId: string | null;
  amount: number | string;
  currency: string;
  bankReference: string | null;
  status: MerchantSettlementStatus;
  reviewedBy: string | null;
  createdAt: string;
  updatedAt: string;
}

export type DeliveryLogStatus = 'DELIVERED' | 'RETRY' | 'FAILED_PERMANENT';

export interface WebhookDeliveryResponse {
  id: string;
  outboxEventId: string;
  webhookEndpointId: string;
  endpointUrl: string;
  eventType: string;
  attemptNumber: number;
  httpStatus: number | null;
  responseSnippet: string | null;
  deliveryStatus: DeliveryLogStatus;
  outboxStatus: string;
  nextAttemptAt: string | null;
  maskedSignature: string;
  deliveredAt: string;
}

export interface WebhookPingResponse {
  eventId: string;
  webhookEndpointId: string;
  eventType: string;
  queuedAt: string;
}
