import type { RouteObject } from 'react-router'
import { ChangePasswordPage } from './pages/ChangePasswordPage'
import { LoginPage } from './pages/LoginPage'
import { NotFoundPage } from './pages/NotFoundPage'
import { HomePage } from './pages/HomePage'
import { ProductsPage } from './pages/ProductsPage'
import { AppShell } from './shell/AppShell'

// Every page is a child of the shell route: the shell (top bar + menu) is drawn once, and
// only the part inside it (the <Outlet />) changes when the address changes.
// The same list is used by the real app (browser router) and by the tests (memory router).
export const routes: RouteObject[] = [
  {
    element: <AppShell />,
    children: [
      { index: true, element: <HomePage /> },
      { path: 'products', element: <ProductsPage /> },
      { path: 'login', element: <LoginPage /> },
      { path: 'change-password', element: <ChangePasswordPage /> },
      // '*' matches any address no other route matched: the 404 page, still inside the shell.
      { path: '*', element: <NotFoundPage /> },
    ],
  },
]
