import { HttpClient, HttpHeaders } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { API_CONFIG } from '../../../core/config/api.config';
import {
  MerchantResponse,
  OnboardMerchantRequest,
  RefundRequest,
  RefundResponse,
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
}
