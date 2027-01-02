import { HttpClient, HttpHeaders, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { API_CONFIG } from '../../../core/config/api.config';
import {
  AccountSummary,
  DepositRequest,
  DepositResponse,
  LedgerDirection,
  LedgerStatementEntry,
  PagedResponse,
  PaymentStatus,
  PaymentSummary,
  PaymentType,
  TransferRequest,
  TransferResponse,
} from '../models/wallet.models';

export interface LedgerQueryParams {
  from?: string;
  to?: string;
  direction?: LedgerDirection;
  page?: number;
  size?: number;
}

export interface PaymentQueryParams {
  accountId?: string;
  status?: PaymentStatus;
  paymentType?: PaymentType;
  from?: string;
  to?: string;
  page?: number;
  size?: number;
}

@Injectable({ providedIn: 'root' })
export class WalletService {
  private readonly http = inject(HttpClient);

  listAccounts(): Observable<AccountSummary[]> {
    return this.http.get<AccountSummary[]>(`${API_CONFIG.baseUrl}/api/v1/accounts`);
  }

  getAccountLedger(
    accountId: string,
    query: LedgerQueryParams = {}
  ): Observable<PagedResponse<LedgerStatementEntry>> {
    let params = new HttpParams();
    if (query.from) params = params.set('from', query.from);
    if (query.to) params = params.set('to', query.to);
    if (query.direction) params = params.set('direction', query.direction);
    if (query.page !== undefined) params = params.set('page', String(query.page));
    if (query.size !== undefined) params = params.set('size', String(query.size));

    return this.http.get<PagedResponse<LedgerStatementEntry>>(
      `${API_CONFIG.baseUrl}/api/v1/accounts/${accountId}/ledger`,
      { params }
    );
  }

  listPayments(query: PaymentQueryParams = {}): Observable<PagedResponse<PaymentSummary>> {
    let params = new HttpParams();
    if (query.accountId) params = params.set('accountId', query.accountId);
    if (query.status) params = params.set('status', query.status);
    if (query.paymentType) params = params.set('paymentType', query.paymentType);
    if (query.from) params = params.set('from', query.from);
    if (query.to) params = params.set('to', query.to);
    if (query.page !== undefined) params = params.set('page', String(query.page));
    if (query.size !== undefined) params = params.set('size', String(query.size));

    return this.http.get<PagedResponse<PaymentSummary>>(
      `${API_CONFIG.baseUrl}/api/v1/payments`,
      { params }
    );
  }

  getPayment(paymentId: string): Observable<PaymentSummary> {
    return this.http.get<PaymentSummary>(
      `${API_CONFIG.baseUrl}/api/v1/payments/${encodeURIComponent(paymentId)}`
    );
  }

  deposit(request: DepositRequest, idempotencyKey: string): Observable<DepositResponse> {
    const headers = new HttpHeaders({ 'Idempotency-Key': idempotencyKey });
    return this.http.post<DepositResponse>(
      `${API_CONFIG.baseUrl}/api/v1/payments/deposits`,
      request,
      { headers }
    );
  }

  transfer(request: TransferRequest, idempotencyKey: string): Observable<TransferResponse> {
    const headers = new HttpHeaders({ 'Idempotency-Key': idempotencyKey });
    return this.http.post<TransferResponse>(
      `${API_CONFIG.baseUrl}/api/v1/transfers`,
      request,
      { headers }
    );
  }
}
