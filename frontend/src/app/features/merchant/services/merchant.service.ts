import { HttpClient, HttpHeaders, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { API_CONFIG } from '../../../core/config/api.config';
import { PagedResponse } from '../../wallet/models/wallet.models';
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
  WebhookDeliveryResponse,
  WebhookPingResponse,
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

  listWebhookDeliveries(
    filter: { webhookId?: string; status?: string; page?: number; size?: number } = {}
  ): Observable<PagedResponse<WebhookDeliveryResponse>> {
    let params = new HttpParams()
      .set('page', String(filter.page ?? 0))
      .set('size', String(filter.size ?? 20));
    if (filter.webhookId) {
      params = params.set('webhookId', filter.webhookId);
    }
    if (filter.status) {
      params = params.set('status', filter.status);
    }
    return this.http.get<PagedResponse<WebhookDeliveryResponse>>(
      `${this.baseUrl}/api/v1/merchants/me/webhook-deliveries`,
      { params }
    );
  }

  pingWebhook(webhookId: string): Observable<WebhookPingResponse> {
    return this.http.post<WebhookPingResponse>(
      `${this.baseUrl}/api/v1/merchants/me/webhooks/${encodeURIComponent(webhookId)}/ping`,
      {}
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
