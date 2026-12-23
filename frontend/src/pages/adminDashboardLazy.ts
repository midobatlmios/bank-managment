import { lazyPage } from '../shell/lazyPage'

// The admin's part of the back-office home (task 7B.11), a file of its own: only an admin's
// browser downloads it, and the charts library with it (DESIGN §15 "Bundle split"). Defined here
// and not in the page, so routes.tsx can list it with the other lazy files for the tests.
export const LazyAdminDashboard = lazyPage(() => import('./AdminDashboard'), 'AdminDashboard')
