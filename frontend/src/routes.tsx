import type { ReactNode } from 'react'
import type { RouteObject } from 'react-router'
import { PasswordChangeGate } from './features/auth/PasswordChangeGate'
import { RequireAuth } from './features/auth/RequireAuth'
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
import { AppShell } from './shell/AppShell'
import { backOfficeItems, type MenuItem } from './menu'
import { BackOfficeHomePage } from './pages/BackOfficeHomePage'
import { KycQueuePage } from './pages/KycQueuePage'
import { ApprovalsPage, CashOperationLink } from './pages/ApprovalsPage'
import { CashDeskPage } from './pages/CashDeskPage'
import { HeldTransfersPage } from './pages/HeldTransfersPage'
import { UsersPage } from './pages/UsersPage'
import { ProductsAdminPage } from './pages/ProductsAdminPage'
import { FraudRulesPage } from './pages/FraudRulesPage'
import { ReconciliationPage } from './pages/ReconciliationPage'
import { StaffAlertPage } from './pages/StaffAlertPage'
import { StaffAlertsPage } from './pages/StaffAlertsPage'
import { CustomerPage } from './pages/CustomerPage'
import { CustomersPage } from './pages/CustomersPage'
import { NotBuiltPage } from './pages/NotBuiltPage'

// The page each back-office entry opens. A task that builds a screen adds it here; until
// then the entry shows the "not built yet" page.
const backOfficePages: Record<string, ReactNode> = {
  '/back-office': <BackOfficeHomePage />,
  '/back-office/kyc': <KycQueuePage />,
  '/back-office/customers': <CustomersPage />,
  '/back-office/cash': <CashDeskPage />,
  '/back-office/approvals': <ApprovalsPage />,
  '/back-office/alerts': <StaffAlertsPage />,
  '/back-office/held-transfers': <HeldTransfersPage />,
  '/back-office/users': <UsersPage />,
  '/back-office/products': <ProductsAdminPage />,
  '/back-office/fraud-rules': <FraudRulesPage />,
  '/back-office/reconciliation': <ReconciliationPage />,
}

// Pages under an entry, behind the entry's gate (paths relative to the entry's own).
const backOfficeSubPages: Record<string, RouteObject[]> = {
  // Staff KYC notifications link here (DESIGN §10).
  '/back-office/customers': [{ path: ':userId', element: <CustomerPage /> }],
  // CASH_APPROVAL_NEEDED links here (§10); it goes to employees only, like the cash desk's gate.
  '/back-office/cash': [{ path: ':reference', element: <CashOperationLink /> }],
  // FRAUD_ALERT_* staff notifications link here (§10).
  '/back-office/alerts': [{ path: ':alertId', element: <StaffAlertPage /> }],
}

// A menu entry becomes a gate with the entry's roles around its page, so who sees the entry
// and who may open its address come from the same line in menu.tsx. Its sub-pages
// (/back-office/customers/42) are behind the same gate.
function backOfficeRoute(item: MenuItem): RouteObject {
  const page = backOfficePages[item.path] ?? <NotBuiltPage item={item} />
  return {
    element: <RequireAuth roles={item.roles} />,
    children: [
      { path: item.path.slice(1), element: page },
      ...(backOfficeSubPages[item.path] ?? []).map((sub) => ({ ...sub, path: `${item.path.slice(1)}/${sub.path}` })),
    ],
  }
}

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

          // Back office (DESIGN §6.3), one gate per menu entry, with the entry's own roles.
          ...backOfficeItems.map(backOfficeRoute),

          // '*' matches any address no other route matched: the 404 page, still inside the shell.
          { path: '*', element: <NotFoundPage /> },
        ],
      },
    ],
  },
]

