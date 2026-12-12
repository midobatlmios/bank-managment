import type { RouteObject } from 'react-router'
import { PasswordChangeGate } from './features/auth/PasswordChangeGate'
import { RequireAuth } from './features/auth/RequireAuth'
import { AdminHomePage } from './pages/AdminHomePage'
import { AlertsPage } from './pages/AlertsPage'
import { ChangePasswordPage } from './pages/ChangePasswordPage'
import { ForgotPasswordPage } from './pages/ForgotPasswordPage'
import { HomePage } from './pages/HomePage'
import { KycPendingPage } from './pages/KycPendingPage'
import { LoginPage } from './pages/LoginPage'
import { NotFoundPage } from './pages/NotFoundPage'
import { NotificationSettingsPage } from './pages/NotificationSettingsPage'
import { NotificationsPage } from './pages/NotificationsPage'
import { ProductsPage } from './pages/ProductsPage'
import { ProfilePage } from './pages/ProfilePage'
import { ResetPasswordPage } from './pages/ResetPasswordPage'
import { SignupPage } from './pages/SignupPage'
import { StatementPage } from './pages/StatementPage'
import { TransferDetailsPage } from './pages/TransferDetailsPage'
import { TransferPage } from './pages/TransferPage'
import { TransfersPage } from './pages/TransfersPage'
import { StaffHomePage } from './pages/StaffHomePage'
import { AppShell } from './shell/AppShell'

// Every page is a child of the shell route: the shell (top bar + menu) is drawn once, and
// only the part inside it (the <Outlet />) changes when the address changes.
// The same list is used by the real app (browser router) and by the tests (memory router).
//
// Gates are routes without a path: they wrap a group of pages and decide whether to show
// them (RequireAuth: logged in, the right role), so each page doesn't repeat the check.
export const routes: RouteObject[] = [
  {
    element: <AppShell />,
    children: [
      {
        // A temporary password must be changed first, whatever page is asked for.
        element: <PasswordChangeGate />,
        children: [
          // Public pages.
          { index: true, element: <HomePage /> },
          { path: 'products', element: <ProductsPage /> },
          { path: 'login', element: <LoginPage /> },
          { path: 'signup', element: <SignupPage /> },
          { path: 'forgot-password', element: <ForgotPasswordPage /> },
          // The address in the reset email (auth-service: FRONTEND_URL + /reset-password?token=...).
          { path: 'reset-password', element: <ResetPasswordPage /> },

          // Any logged-in user.
          {
            element: <RequireAuth />,
            children: [
              { path: 'change-password', element: <ChangePasswordPage /> },
              { path: 'kyc-pending', element: <KycPendingPage /> },
              // GET /api/users/me: any role, each user their own data.
              { path: 'profile', element: <ProfilePage /> },
              // Every user has an inbox and settings (staff get their own types, §10).
              { path: 'notifications', element: <NotificationsPage /> },
              { path: 'notifications/settings', element: <NotificationSettingsPage /> },
              // The server decides who may read it (owner or staff; anyone else gets 404).
              { path: 'accounts/:accountId', element: <StatementPage /> },
              // Owner or staff, like the statement; the Cancel button is for customers only.
              { path: 'transfers/:transferId', element: <TransferDetailsPage /> },
            ],
          },

          // Customers only: staff don't send transfers from here (POST /api/transfers is CUSTOMER).
          {
            element: <RequireAuth roles={['CUSTOMER']} />,
            children: [
              { path: 'transfer', element: <TransferPage /> },
              // GET /api/transfers/my is CUSTOMER only.
              { path: 'transfers', element: <TransfersPage /> },
              // GET /api/fraud/alerts/my is CUSTOMER only.
              { path: 'alerts', element: <AlertsPage /> },
            ],
          },

          // Back office (DESIGN §6.3).
          { element: <RequireAuth roles={['EMPLOYEE', 'ADMIN']} />, children: [{ path: 'staff', element: <StaffHomePage /> }] },
          { element: <RequireAuth roles={['ADMIN']} />, children: [{ path: 'admin', element: <AdminHomePage /> }] },

          // '*' matches any address no other route matched: the 404 page, still inside the shell.
          { path: '*', element: <NotFoundPage /> },
        ],
      },
    ],
  },
]
