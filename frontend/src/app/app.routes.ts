import { Routes } from '@angular/router';
import { authGuard, roleGuard } from './core/auth/auth.guards';

export const APP_ROUTES: Routes = [
  {
    path: '',
    loadComponent: () =>
      import('./features/website/landing.component').then((m) => m.LandingComponent),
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
    path: 'app/wallets',
    canActivate: [roleGuard(['ROLE_USER', 'ROLE_MERCHANT', 'ROLE_ADMIN', 'ROLE_AUDITOR'])],
    data: {
      badge: 'WALLET & LEDGER',
      title: 'Wallets & Double-Entry Statements',
      description: 'Inspect personal and merchant wallet balances alongside paginated immutable ledger entries.',
    },
    loadComponent: () =>
      import('./features/workspace/placeholder-view.component').then((m) => m.PlaceholderViewComponent),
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
    data: {
      badge: 'OPS & COMPLIANCE',
      title: 'Admin Operations Center',
      description: 'Review KYC submissions, freeze/unfreeze accounts, resolve risk alerts, query audit logs, and run reconciliation.',
    },
    loadComponent: () =>
      import('./features/workspace/placeholder-view.component').then((m) => m.PlaceholderViewComponent),
  },
  { path: '**', redirectTo: '' },
];
