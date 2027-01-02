import { Routes } from '@angular/router';
import { authGuard, roleGuard } from './core/auth/auth.guards';

export const APP_ROUTES: Routes = [
  {
    path: '',
    loadComponent: () =>
      import('./features/landing/landing.component').then((m) => m.LandingComponent),
  },
  {
    path: 'auth/login',
    loadComponent: () =>
      import('./features/auth/login.component').then((m) => m.LoginComponent),
  },
  {
    path: 'auth/register',
    loadComponent: () =>
      import('./features/auth/register.component').then((m) => m.RegisterComponent),
  },
  {
    path: 'forbidden',
    loadComponent: () =>
      import('./features/errors/forbidden.component').then((m) => m.ForbiddenComponent),
  },
  {
    path: 'app/dashboard',
    canActivate: [roleGuard(['ROLE_USER', 'ROLE_MERCHANT', 'ROLE_ADMIN', 'ROLE_AUDITOR'])],
    loadComponent: () =>
      import('./features/wallet/dashboard/wallet-dashboard.component').then(
        (m) => m.WalletDashboardComponent
      ),
  },
  {
    path: 'app/me',
    canActivate: [authGuard],
    loadComponent: () =>
      import('./features/auth/profile.component').then((m) => m.ProfileComponent),
  },
  {
    path: 'app/payments',
    canActivate: [roleGuard(['ROLE_USER', 'ROLE_MERCHANT', 'ROLE_ADMIN', 'ROLE_AUDITOR'])],
    loadComponent: () =>
      import('./features/payments/payments-page.component').then((m) => m.PaymentsPageComponent),
  },
  {
    path: 'app/wallets',
    canActivate: [roleGuard(['ROLE_USER', 'ROLE_MERCHANT', 'ROLE_ADMIN', 'ROLE_AUDITOR'])],
    data: { defaultTab: 'ledger' },
    loadComponent: () =>
      import('./features/payments/payments-page.component').then((m) => m.PaymentsPageComponent),
  },
  {
    path: 'app/kyc',
    canActivate: [roleGuard(['ROLE_USER', 'ROLE_MERCHANT'])],
    loadComponent: () =>
      import('./features/kyc/kyc-page.component').then((m) => m.KycPageComponent),
  },
  {
    path: 'app/transfers',
    canActivate: [roleGuard(['ROLE_USER', 'ROLE_MERCHANT', 'ROLE_ADMIN'])],
    loadComponent: () =>
      import('./features/wallet/transfers/transfers.component').then((m) => m.TransfersComponent),
  },
  {
    path: 'app/merchant',
    canActivate: [roleGuard(['ROLE_MERCHANT'])],
    data: {
      badge: 'MERCHANT',
      title: 'Merchant Console',
      description: 'Manage hashed S2S API keys, checkout payments, webhook endpoints, and settlement payout requests.',
    },
    loadComponent: () =>
      import('./features/workspace/placeholder-view.component').then((m) => m.PlaceholderViewComponent),
  },
  {
    path: 'app/admin',
    canActivate: [roleGuard(['ROLE_ADMIN', 'ROLE_AUDITOR'])],
    loadComponent: () =>
      import('./features/admin/admin-ops.component').then((m) => m.AdminOpsComponent),
  },
  { path: '**', redirectTo: '' },
];
