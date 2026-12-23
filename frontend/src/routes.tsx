import type { ReactNode } from 'react'
import type { RouteObject } from 'react-router'
import { PasswordChangeGate } from './features/auth/PasswordChangeGate'
import { RequireAuth } from './features/auth/RequireAuth'
import { NotFoundPage } from './pages/NotFoundPage'
import { AppShell } from './shell/AppShell'
import { lazyPage } from './shell/lazyPage'
import { backOfficeItems, type MenuItem } from './menu'
import { LazyAdminDashboard } from './pages/adminDashboardLazy'
import { NotBuiltPage } from './pages/NotBuiltPage'

// Each page is its own file, downloaded the first time it is opened (task 7B.2, DESIGN §15
// "Second round"): the login page doesn't download the back office, and the charts library
// comes only with the pages that draw charts. Until the file has arrived, the shell shows the
// shared PageSkeleton (AppShell's Suspense). The 404 and "not built yet" pages are tiny and
// stay in the main file.
const AlertLink = lazyPage(() => import('./pages/AlertsPage'), 'AlertLink')
const AlertsPage = lazyPage(() => import('./pages/AlertsPage'), 'AlertsPage')
const ChangePasswordPage = lazyPage(() => import('./pages/ChangePasswordPage'), 'ChangePasswordPage')
const ForgotPasswordPage = lazyPage(() => import('./pages/ForgotPasswordPage'), 'ForgotPasswordPage')
const HomePage = lazyPage(() => import('./pages/HomePage'), 'HomePage')
const KycPendingPage = lazyPage(() => import('./pages/KycPendingPage'), 'KycPendingPage')
const LoginPage = lazyPage(() => import('./pages/LoginPage'), 'LoginPage')
const NotificationSettingsPage = lazyPage(() => import('./pages/NotificationSettingsPage'), 'NotificationSettingsPage')
const NotificationsPage = lazyPage(() => import('./pages/NotificationsPage'), 'NotificationsPage')
const ProductsPage = lazyPage(() => import('./pages/ProductsPage'), 'ProductsPage')
const ProfilePage = lazyPage(() => import('./pages/ProfilePage'), 'ProfilePage')
const ResetPasswordPage = lazyPage(() => import('./pages/ResetPasswordPage'), 'ResetPasswordPage')
const SignupPage = lazyPage(() => import('./pages/SignupPage'), 'SignupPage')
const StatementPage = lazyPage(() => import('./pages/StatementPage'), 'StatementPage')
const TransferDetailsPage = lazyPage(() => import('./pages/TransferDetailsPage'), 'TransferDetailsPage')
const TransferReferenceLink = lazyPage(() => import('./pages/TransferDetailsPage'), 'TransferReferenceLink')
const TransferPage = lazyPage(() => import('./pages/TransferPage'), 'TransferPage')
const TransfersPage = lazyPage(() => import('./pages/TransfersPage'), 'TransfersPage')
const BackOfficeHomePage = lazyPage(() => import('./pages/BackOfficeHomePage'), 'BackOfficeHomePage')
const KycQueuePage = lazyPage(() => import('./pages/KycQueuePage'), 'KycQueuePage')
const ApprovalsPage = lazyPage(() => import('./pages/ApprovalsPage'), 'ApprovalsPage')
const CashOperationLink = lazyPage(() => import('./pages/ApprovalsPage'), 'CashOperationLink')
const CashDeskPage = lazyPage(() => import('./pages/CashDeskPage'), 'CashDeskPage')
const HeldTransfersPage = lazyPage(() => import('./pages/HeldTransfersPage'), 'HeldTransfersPage')
const UsersPage = lazyPage(() => import('./pages/UsersPage'), 'UsersPage')
const ProductsAdminPage = lazyPage(() => import('./pages/ProductsAdminPage'), 'ProductsAdminPage')
const FraudRulesPage = lazyPage(() => import('./pages/FraudRulesPage'), 'FraudRulesPage')
const ReconciliationPage = lazyPage(() => import('./pages/ReconciliationPage'), 'ReconciliationPage')
const ReconciliationRunPage = lazyPage(() => import('./pages/ReconciliationPage'), 'ReconciliationRunPage')
const StaffAlertPage = lazyPage(() => import('./pages/StaffAlertPage'), 'StaffAlertPage')
const StaffAlertsPage = lazyPage(() => import('./pages/StaffAlertsPage'), 'StaffAlertsPage')
const CustomerPage = lazyPage(() => import('./pages/CustomerPage'), 'CustomerPage')
const CustomersPage = lazyPage(() => import('./pages/CustomersPage'), 'CustomersPage')

// Every lazy page, so the tests can download them all before they start (test/setup.ts).
export const lazyPages = [
  AlertLink, TransferReferenceLink, AlertsPage, ChangePasswordPage, ForgotPasswordPage, HomePage, KycPendingPage, LoginPage,
  NotificationSettingsPage, NotificationsPage, ProductsPage, ProfilePage, ResetPasswordPage, SignupPage,
  StatementPage, TransferDetailsPage, TransferPage, TransfersPage, BackOfficeHomePage, KycQueuePage,
  ApprovalsPage, CashOperationLink, CashDeskPage, HeldTransfersPage, UsersPage, ProductsAdminPage,
  FraudRulesPage, ReconciliationPage, ReconciliationRunPage, StaffAlertPage, StaffAlertsPage, CustomerPage, CustomersPage,
  LazyAdminDashboard, // a part of BackOfficeHomePage, not a page
]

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
  // RECONCILIATION_FAILED links here (§10); it goes to admins only, like the list.
  '/back-office/reconciliation': [{ path: ':runId', element: <ReconciliationRunPage /> }],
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
              // Transfer notifications link here (DESIGN §10).
              { path: 'transfers/ref/:reference', element: <TransferReferenceLink /> },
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
              // Fraud notifications link here (DESIGN §10).
              { path: 'alerts/:alertId', element: <AlertLink /> },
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

