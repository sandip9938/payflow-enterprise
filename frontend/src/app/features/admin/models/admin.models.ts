export type ReconciliationStatus = 'HEALTHY' | 'DISCREPANCIES_FOUND';

export type DiscrepancyType =
  | 'CURRENCY_IMBALANCE'
  | 'JOURNAL_IMBALANCE'
  | 'ACCOUNT_BALANCE_DRIFT';

export interface CurrencyBalanceSummary {
  currency: string;
  totalDebits: number | string;
  totalCredits: number | string;
  difference: number | string;
  balanced: boolean;
}

export interface ReconciliationDiscrepancy {
  type: DiscrepancyType;
  currency: string;
  entityId: string | null;
  referenceCode: string | null;
  expected: number | string;
  actual: number | string;
  difference: number | string;
  detail: string;
}

export interface ReconciliationReport {
  status: ReconciliationStatus;
  checkedAt: string;
  currenciesChecked: number;
  journalsChecked: number;
  accountsChecked: number;
  currencySummaries: CurrencyBalanceSummary[];
  discrepancies: ReconciliationDiscrepancy[];
}

export type KycTier = 'TIER_0' | 'TIER_1' | 'TIER_2';
export type KycStatus = 'PENDING' | 'APPROVED' | 'REJECTED';

export interface KycDecisionRequest {
  decision: KycStatus;
  tier?: KycTier;
  rejectionReason?: string;
}

export interface AdminKycProfileResponse {
  id: string;
  userId: string;
  tier: KycTier;
  status: KycStatus;
  documentType: string;
  documentLast4: string;
  verifiedBy: string | null;
  verifiedAt: string | null;
  rejectionReason: string | null;
  createdAt: string;
  updatedAt: string;
  limits: {
    maxSingleTransaction: number;
    maxDailyTransfer: number;
    maxSingleDeposit: number;
  };
}

export interface KycQueueItem {
  id: string;
  status: KycStatus;
  tier: KycTier | null;
  documentType: string | null;
  documentLast4: string | null;
  rejectionReason: string | null;
  verifiedBy: string | null;
  verifiedAt: string | null;
  note?: string;
}

export type SettlementStatus = 'REQUESTED' | 'APPROVED' | 'PAID' | 'REJECTED';

export interface SettlementDecisionRequest {
  decision: SettlementStatus;
  bankReference?: string;
}

export interface SettlementResponse {
  id: string;
  merchantId: string;
  sourceAccountId: string;
  journalId: string | null;
  amount: number | string;
  currency: string;
  bankReference: string | null;
  status: SettlementStatus;
  reviewedBy: string | null;
  createdAt: string;
  updatedAt: string;
}

export type RiskAlertStatus = 'OPEN' | 'RESOLVED_SAFE' | 'CONFIRMED_FRAUD';
export type RiskSeverity = 'LOW' | 'MEDIUM' | 'HIGH';

export interface RiskAlertResponse {
  id: string;
  paymentId: string | null;
  userId: string;
  ruleCode: string;
  severity: RiskSeverity;
  status: RiskAlertStatus;
  details: string | null;
  reviewedBy: string | null;
  reviewedAt: string | null;
  createdAt: string;
}

export interface ResolveRiskAlertRequest {
  status: RiskAlertStatus;
  note?: string;
}

export interface AuditLogResponse {
  id: string;
  actorUserId: string | null;
  actorRole: string | null;
  action: string;
  entityType: string;
  entityId: string | null;
  correlationId: string | null;
  ipAddress: string | null;
  metadata: string | null;
  createdAt: string;
}

export interface UpdateAccountStatusRequest {
  status: 'ACTIVE' | 'FROZEN' | 'CLOSED';
  reason?: string;
}

export interface RiskAlertFilter {
  status?: RiskAlertStatus | '';
  severity?: RiskSeverity | '';
  userId?: string;
  ruleCode?: string;
  page?: number;
  size?: number;
}

export interface AuditLogFilter {
  action?: string;
  entityType?: string;
  entityId?: string;
  actorUserId?: string;
  correlationId?: string;
  from?: string;
  to?: string;
  page?: number;
  size?: number;
}

export interface KycListFilter {
  status?: KycStatus | '';
  page?: number;
  size?: number;
}

export interface SettlementListFilter {
  status?: SettlementStatus | '';
  page?: number;
  size?: number;
}

export interface AccountListFilter {
  query?: string;
  status?: 'ACTIVE' | 'FROZEN' | 'CLOSED' | '';
  accountType?: string;
  page?: number;
  size?: number;
}
