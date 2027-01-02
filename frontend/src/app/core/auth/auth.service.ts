import { HttpClient } from '@angular/common/http';
import { Injectable, computed, inject, signal } from '@angular/core';
import { Observable, catchError, finalize, of, tap, throwError } from 'rxjs';
import { API_CONFIG } from '../config/api.config';
import {
  AuthResponse,
  KycProfile,
  LoginPayload,
  RegisterPayload,
  RoleName,
  UserProfile,
  decodeJwtExpiryMs,
} from './auth.models';

const STORAGE_KEY = 'payflow-auth-session';

interface StoredSession {
  accessToken: string;
  refreshToken: string;
  user: UserProfile;
  expiresAtMs: number | null;
}

@Injectable({ providedIn: 'root' })
export class AuthService {
  private readonly http = inject(HttpClient);

  private readonly accessTokenSig = signal<string | null>(null);
  private readonly refreshTokenSig = signal<string | null>(null);
  private readonly userSig = signal<UserProfile | null>(null);
  private readonly expiresAtMsSig = signal<number | null>(null);

  readonly accessToken = this.accessTokenSig.asReadonly();
  readonly refreshToken = this.refreshTokenSig.asReadonly();
  readonly currentUser = this.userSig.asReadonly();
  readonly tokenExpiresAtMs = this.expiresAtMsSig.asReadonly();
  readonly isAuthenticated = computed(() => Boolean(this.accessTokenSig() && this.userSig()));
  readonly roles = computed<RoleName[]>(() => this.userSig()?.roles ?? []);

  constructor() {
    this.restoreSession();
  }

  register(payload: RegisterPayload): Observable<AuthResponse> {
    return this.http
      .post<AuthResponse>(`${API_CONFIG.baseUrl}/api/v1/auth/register`, payload)
      .pipe(tap((res) => this.persistSession(res)));
  }

  login(payload: LoginPayload): Observable<AuthResponse> {
    return this.http
      .post<AuthResponse>(`${API_CONFIG.baseUrl}/api/v1/auth/login`, payload)
      .pipe(tap((res) => this.persistSession(res)));
  }

  refresh(): Observable<AuthResponse> {
    const token = this.refreshTokenSig();
    if (!token) {
      this.clearSession();
      return throwError(() => new Error('No refresh token available'));
    }
    return this.http
      .post<AuthResponse>(`${API_CONFIG.baseUrl}/api/v1/auth/refresh`, { refreshToken: token })
      .pipe(tap((res) => this.persistSession(res)));
  }

  logout(): Observable<void> {
    const refreshToken = this.refreshTokenSig();
    const accessToken = this.accessTokenSig();
    if (!refreshToken || !accessToken) {
      this.clearSession();
      return of(undefined);
    }
    return this.http
      .post<void>(`${API_CONFIG.baseUrl}/api/v1/auth/logout`, { refreshToken })
      .pipe(
        catchError(() => of(undefined)),
        finalize(() => this.clearSession())
      );
  }

  loadMe(): Observable<UserProfile> {
    return this.http.get<UserProfile>(`${API_CONFIG.baseUrl}/api/v1/auth/me`).pipe(
      tap((profile) => {
        this.userSig.set(profile);
        this.writeStorage();
      })
    );
  }

  loadMyKyc(): Observable<KycProfile> {
    return this.http.get<KycProfile>(`${API_CONFIG.baseUrl}/api/v1/kyc/me`);
  }

  hasRole(role: RoleName): boolean {
    return this.roles().includes(role);
  }

  hasAnyRole(allowed: readonly RoleName[]): boolean {
    const current = this.roles();
    return allowed.some((role) => current.includes(role));
  }

  primaryRoleLabel(): string {
    const list = this.roles();
    if (list.includes('ROLE_ADMIN')) return 'ADMIN';
    if (list.includes('ROLE_AUDITOR')) return 'AUDITOR';
    if (list.includes('ROLE_MERCHANT')) return 'MERCHANT';
    if (list.includes('ROLE_USER')) return 'USER';
    return 'GUEST';
  }

  clearSession(): void {
    this.accessTokenSig.set(null);
    this.refreshTokenSig.set(null);
    this.userSig.set(null);
    this.expiresAtMsSig.set(null);
    try {
      localStorage.removeItem(STORAGE_KEY);
    } catch {
      // Ignore storage errors
    }
  }

  private persistSession(res: AuthResponse): void {
    const decodedExp = decodeJwtExpiryMs(res.accessToken);
    const expiresAtMs = decodedExp ?? Date.now() + res.expiresIn * 1000;
    this.accessTokenSig.set(res.accessToken);
    this.refreshTokenSig.set(res.refreshToken);
    this.userSig.set(res.user);
    this.expiresAtMsSig.set(expiresAtMs);
    this.writeStorage();
  }

  private writeStorage(): void {
    const accessToken = this.accessTokenSig();
    const refreshToken = this.refreshTokenSig();
    const user = this.userSig();
    if (!accessToken || !refreshToken || !user) {
      return;
    }
    try {
      const payload: StoredSession = {
        accessToken,
        refreshToken,
        user,
        expiresAtMs: this.expiresAtMsSig(),
      };
      localStorage.setItem(STORAGE_KEY, JSON.stringify(payload));
    } catch {
      // Ignore storage errors
    }
  }

  private restoreSession(): void {
    try {
      const raw = localStorage.getItem(STORAGE_KEY);
      if (!raw) {
        return;
      }
      const parsed = JSON.parse(raw) as Partial<StoredSession>;
      if (parsed.accessToken && parsed.refreshToken && parsed.user) {
        this.accessTokenSig.set(parsed.accessToken);
        this.refreshTokenSig.set(parsed.refreshToken);
        this.userSig.set(parsed.user);
        this.expiresAtMsSig.set(parsed.expiresAtMs ?? decodeJwtExpiryMs(parsed.accessToken));
      }
    } catch {
      this.clearSession();
    }
  }
}
