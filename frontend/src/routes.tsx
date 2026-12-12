import type { RouteObject } from 'react-router'
import { PasswordChangeGate } from './features/auth/PasswordChangeGate'
import { RequireAuth } from './features/auth/RequireAuth'
import { AdminHomePage } from './pages/AdminHomePage'
import { ChangePasswordPage } from './pages/ChangePasswordPage'
import { HomePage } from './pages/HomePage'
import { KycPendingPage } from './pages/KycPendingPage'
import { LoginPage } from './pages/LoginPage'
import { NotFoundPage } from './pages/NotFoundPage'
import { ProductsPage } from './pages/ProductsPage'
import { SignupPage } from './pages/SignupPage'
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

          // Any logged-in user.
          {
            element: <RequireAuth />,
            children: [
              { path: 'change-password', element: <ChangePasswordPage /> },
              { path: 'kyc-pending', element: <KycPendingPage /> },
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
