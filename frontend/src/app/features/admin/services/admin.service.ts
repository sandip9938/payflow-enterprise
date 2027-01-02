import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { API_CONFIG } from '../../../core/config/api.config';
import { AccountSummary, PagedResponse } from '../../wallet/models/wallet.models';
import {
  AdminKycProfileResponse,
  AuditLogFilter,
  AuditLogResponse,
  KycDecisionRequest,
  ReconciliationReport,
  ResolveRiskAlertRequest,
  RiskAlertFilter,
  RiskAlertResponse,
  SettlementDecisionRequest,
  SettlementResponse,
  UpdateAccountStatusRequest,
} from '../models/admin.models';

@Injectable({ providedIn: 'root' })
export class AdminService {
  private readonly http = inject(HttpClient);
  private readonly baseUrl = API_CONFIG.baseUrl;

  runReconciliation(): Observable<ReconciliationReport> {
    return this.http.get<ReconciliationReport>(`${this.baseUrl}/api/v1/admin/reconciliation/run`);
  }

  decideKyc(profileId: string, payload: KycDecisionRequest): Observable<AdminKycProfileResponse> {
    return this.http.patch<AdminKycProfileResponse>(
      `${this.baseUrl}/api/v1/admin/kyc/${encodeURIComponent(profileId)}/decision`,
      payload
    );
  }

  decideSettlement(
    settlementId: string,
    payload: SettlementDecisionRequest
  ): Observable<SettlementResponse> {
    return this.http.patch<SettlementResponse>(
      `${this.baseUrl}/api/v1/admin/settlements/${encodeURIComponent(settlementId)}/decision`,
      payload
    );
  }

  listRiskAlerts(filter: RiskAlertFilter = {}): Observable<PagedResponse<RiskAlertResponse>> {
    let params = new HttpParams()
      .set('page', String(filter.page ?? 0))
      .set('size', String(filter.size ?? 10));
    if (filter.status) {
      params = params.set('status', filter.status);
    }
    if (filter.severity) {
      params = params.set('severity', filter.severity);
    }
    if (filter.userId?.trim()) {
      params = params.set('userId', filter.userId.trim());
    }
    if (filter.ruleCode?.trim()) {
      params = params.set('ruleCode', filter.ruleCode.trim());
    }
    return this.http.get<PagedResponse<RiskAlertResponse>>(
      `${this.baseUrl}/api/v1/admin/risk-alerts`,
      { params }
    );
  }

  resolveRiskAlert(
    alertId: string,
    payload: ResolveRiskAlertRequest
  ): Observable<RiskAlertResponse> {
    return this.http.patch<RiskAlertResponse>(
      `${this.baseUrl}/api/v1/admin/risk-alerts/${encodeURIComponent(alertId)}`,
      payload
    );
  }

  getAccount(accountId: string): Observable<AccountSummary> {
    return this.http.get<AccountSummary>(
      `${this.baseUrl}/api/v1/accounts/${encodeURIComponent(accountId)}`
    );
  }

  updateAccountStatus(
    accountId: string,
    payload: UpdateAccountStatusRequest
  ): Observable<AccountSummary> {
    return this.http.patch<AccountSummary>(
      `${this.baseUrl}/api/v1/admin/accounts/${encodeURIComponent(accountId)}/status`,
      payload
    );
  }

  listAuditLogs(filter: AuditLogFilter = {}): Observable<PagedResponse<AuditLogResponse>> {
    let params = new HttpParams()
      .set('page', String(filter.page ?? 0))
      .set('size', String(filter.size ?? 20));
    if (filter.action?.trim()) {
      params = params.set('action', filter.action.trim());
    }
    if (filter.entityType?.trim()) {
      params = params.set('entityType', filter.entityType.trim());
    }
    if (filter.entityId?.trim()) {
      params = params.set('entityId', filter.entityId.trim());
    }
    if (filter.actorUserId?.trim()) {
      params = params.set('actorUserId', filter.actorUserId.trim());
    }
    if (filter.correlationId?.trim()) {
      params = params.set('correlationId', filter.correlationId.trim());
    }
    if (filter.from?.trim()) {
      params = params.set('from', filter.from.trim());
    }
    if (filter.to?.trim()) {
      params = params.set('to', filter.to.trim());
    }
    return this.http.get<PagedResponse<AuditLogResponse>>(
      `${this.baseUrl}/api/v1/admin/audit-logs`,
      { params }
    );
  }
}
