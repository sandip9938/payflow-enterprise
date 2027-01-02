import { HttpClient, HttpHeaders } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { API_CONFIG } from '../../../core/config/api.config';
import {
  ApiKeyIssuedResponse,
  ApiKeySummaryResponse,
  IssueApiKeyRequest,
  MerchantResponse,
  MerchantSettlementRequest,
  MerchantSettlementResponse,
  OnboardMerchantRequest,
  RefundRequest,
  RefundResponse,
  RegisterWebhookRequest,
  WebhookCreatedResponse,
  WebhookSummaryResponse,
} from '../models/merchant.models';

@Injectable({ providedIn: 'root' })
export class MerchantService {
  private readonly http = inject(HttpClient);
  private readonly baseUrl = API_CONFIG.baseUrl;

  getMyMerchant(): Observable<MerchantResponse> {
    return this.http.get<MerchantResponse>(`${this.baseUrl}/api/v1/merchants/me`);
  }

  onboardMerchant(payload: OnboardMerchantRequest): Observable<MerchantResponse> {
    return this.http.post<MerchantResponse>(`${this.baseUrl}/api/v1/merchants`, payload);
  }

  refundPayment(
    paymentId: string,
    payload: RefundRequest,
    idempotencyKey: string
  ): Observable<RefundResponse> {
    const headers = new HttpHeaders({ 'Idempotency-Key': idempotencyKey });
    return this.http.post<RefundResponse>(
      `${this.baseUrl}/api/v1/payments/${encodeURIComponent(paymentId)}/refunds`,
      payload,
      { headers }
    );
  }

  listApiKeys(): Observable<ApiKeySummaryResponse[]> {
    return this.http.get<ApiKeySummaryResponse[]>(`${this.baseUrl}/api/v1/merchants/me/api-keys`);
  }

  issueApiKey(payload: IssueApiKeyRequest): Observable<ApiKeyIssuedResponse> {
    return this.http.post<ApiKeyIssuedResponse>(
      `${this.baseUrl}/api/v1/merchants/me/api-keys`,
      payload
    );
  }

  revokeApiKey(keyId: string): Observable<void> {
    return this.http.delete<void>(
      `${this.baseUrl}/api/v1/merchants/me/api-keys/${encodeURIComponent(keyId)}`
    );
  }

  listWebhooks(): Observable<WebhookSummaryResponse[]> {
    return this.http.get<WebhookSummaryResponse[]>(`${this.baseUrl}/api/v1/merchants/me/webhooks`);
  }

  registerWebhook(payload: RegisterWebhookRequest): Observable<WebhookCreatedResponse> {
    return this.http.post<WebhookCreatedResponse>(
      `${this.baseUrl}/api/v1/merchants/me/webhooks`,
      payload
    );
  }

  listSettlements(): Observable<MerchantSettlementResponse[]> {
    return this.http.get<MerchantSettlementResponse[]>(
      `${this.baseUrl}/api/v1/merchants/me/settlements`
    );
  }

  requestSettlement(
    payload: MerchantSettlementRequest,
    idempotencyKey: string
  ): Observable<MerchantSettlementResponse> {
    const headers = new HttpHeaders({ 'Idempotency-Key': idempotencyKey });
    return this.http.post<MerchantSettlementResponse>(
      `${this.baseUrl}/api/v1/merchants/me/settlements`,
      payload,
      { headers }
    );
  }
}
