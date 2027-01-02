export type RoleName = 'ROLE_USER' | 'ROLE_MERCHANT' | 'ROLE_ADMIN' | 'ROLE_AUDITOR';

export type UserStatus = 'ACTIVE' | 'LOCKED' | 'DISABLED';

export interface UserProfile {
  id: string;
  email: string;
  fullName: string;
  status: UserStatus;
  roles: RoleName[];
  createdAt: string;
}

export interface AuthResponse {
  accessToken: string;
  refreshToken: string;
  tokenType: string;
  expiresIn: number;
  refreshTokenExpiresAt: string;
  user: UserProfile;
}

export interface RegisterPayload {
  email: string;
  password: string;
  fullName: string;
}

export interface LoginPayload {
  email: string;
  password: string;
}

export interface KycLimits {
  maxSingleTransaction: number;
  maxDailyTransfer: number;
  maxSingleDeposit: number;
}

export interface KycProfile {
  id: string | null;
  userId: string;
  tier: 'TIER_0' | 'TIER_1' | 'TIER_2';
  status: 'PENDING' | 'APPROVED' | 'REJECTED' | null;
  documentType: string | null;
  documentLast4: string | null;
  verifiedAt: string | null;
  rejectionReason: string | null;
  limits: KycLimits;
}

export function decodeJwtExpiryMs(token: string | null): number | null {
  if (!token) {
    return null;
  }
  const parts = token.split('.');
  if (parts.length !== 3) {
    return null;
  }
  try {
    const base64 = parts[1].replaceAll('-', '+').replaceAll('_', '/');
    const padded = base64.padEnd(Math.ceil(base64.length / 4) * 4, '=');
    const payload = JSON.parse(atob(padded)) as { exp?: number };
    return typeof payload.exp === 'number' ? payload.exp * 1000 : null;
  } catch {
    return null;
  }
}
