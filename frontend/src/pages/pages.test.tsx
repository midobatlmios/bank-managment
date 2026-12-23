import { delay, http, HttpResponse, type HttpHandler, type JsonBodyType } from 'msw'
import type { RouteObject } from 'react-router'
import { describe, expect, it } from 'vitest'
import type { Account } from '../features/accounts/accountsApi'
import type { User } from '../features/auth/authSlice'
import type { StaffUser } from '../features/users/usersApi'
import { routes } from '../routes'
import { authResponse } from '../test/data'
import { renderRoute } from '../test/renderRoute'
import { server } from '../test/server'

// The design pass (task 7B.3) in one test: every route the app has shows the shared
// PageHeader, never a spinner while it waits (the shared LoadingState instead), and the
// list pages show the shared EmptyState when there is nothing to list.
//
// The routes are read from routes.tsx itself, so a new page without a line below fails the
// first test until someone adds it here, and so gets checked too.

type Role = User['role']

interface Check {
  /** The address to open (the route's :params filled in). */
  open: string
  /** Who is logged in; nobody when left out. */
  as?: Role
  /** The page asks the API for something first, so it shows a LoadingState meanwhile. */
  loads?: boolean
  /** Answers that leave the page with nothing to list: then it shows an EmptyState. */
  empty?: HttpHandler[]
}

const emptyPage = { content: [], page: 0, size: 20, totalElements: 0, totalPages: 0 }

const account41: Account = {
  id: 41,
  accountNumber: '127001000000000000004101',
  ownerUserId: 7,
  ownerDisplayName: 'Amina B.',
  productCode: 'CURRENT',
  currency: 'MAD',
  balance: 0,
  overdraftLimit: 0,
  dailyTransferLimit: 5000,
  perTransferLimit: 2000,
  status: 'ACTIVE',
  openedAt: '2026-12-01T10:00:00Z',
  closedAt: null,
  frozen: false,
}

const customer41: StaffUser = {
  id: 41,
  email: 'amina.benali@example.com',
  firstName: 'Amina',
  lastName: 'Benali',
  phone: '+212600000000',
  dateOfBirth: '1990-04-12',
  nationalId: 'AB123456',
  language: 'FR',
  role: 'CUSTOMER',
  status: 'ACTIVE',
  kycStatus: 'VERIFIED',
  kycNote: null,
  kycReviewedBy: 3,
  kycReviewedAt: '2026-12-01T10:00:00Z',
  failedLoginAttempts: 0,
  lockedUntil: null,
  lastLoginAt: null,
  mustChangePassword: false,
  createdAt: '2026-11-30T10:00:00Z',
  updatedAt: '2026-12-01T10:00:00Z',
}

const json = (body: JsonBodyType) => () => HttpResponse.json(body)

// One line per route pattern of routes.tsx.
const CHECKS: Record<string, Check> = {
  '/': { open: '/', as: 'CUSTOMER', loads: true, empty: [http.get('/api/accounts/my', json([])), http.get('/api/products', json([]))] },
  '/products': { open: '/products', loads: true, empty: [http.get('/api/products', json([]))] },
  '/login': { open: '/login' },
  '/signup': { open: '/signup' },
  '/forgot-password': { open: '/forgot-password' },
  '/reset-password': { open: '/reset-password?token=abc' },
  '/change-password': { open: '/change-password', as: 'CUSTOMER' },
  '/kyc-pending': { open: '/kyc-pending', as: 'CUSTOMER' },
  '/profile': { open: '/profile', as: 'CUSTOMER', loads: true },
  '/notifications': { open: '/notifications', as: 'CUSTOMER', loads: true, empty: [http.get('/api/notifications/my', json(emptyPage))] },
  '/notifications/settings': { open: '/notifications/settings', as: 'CUSTOMER', loads: true },
  '/accounts/:accountId': {
    open: '/accounts/41',
    as: 'CUSTOMER',
    loads: true,
    empty: [http.get('/api/accounts/41', json(account41)), http.get('/api/accounts/41/statement', json(emptyPage))],
  },
  '/transfers/:transferId': { open: '/transfers/77', as: 'CUSTOMER', loads: true },
  '/transfers/ref/:reference': { open: '/transfers/ref/3f2c9a1e-7d4b-4c55-9a51-0d6c1b2e8f10', as: 'CUSTOMER', loads: true },
  '/transfer': { open: '/transfer', as: 'CUSTOMER', loads: true },
  '/transfers': { open: '/transfers', as: 'CUSTOMER', loads: true, empty: [http.get('/api/transfers/my', json(emptyPage))] },
  '/alerts': { open: '/alerts', as: 'CUSTOMER', loads: true, empty: [http.get('/api/fraud/alerts/my', json(emptyPage))] },
  '/alerts/:alertId': { open: '/alerts/5', as: 'CUSTOMER', loads: true, empty: [http.get('/api/fraud/alerts/my', json(emptyPage))] },
  '/back-office': { open: '/back-office', as: 'ADMIN', loads: true },
  '/back-office/kyc': { open: '/back-office/kyc', as: 'EMPLOYEE', loads: true, empty: [http.post('/api/users/search', json(emptyPage)), http.get('/api/users/search', json(emptyPage))] },
  '/back-office/customers': {
    open: '/back-office/customers?q=nobody',
    as: 'EMPLOYEE',
    loads: true,
    empty: [http.post('/api/users/search', json(emptyPage)), http.get('/api/users/search', json(emptyPage))],
  },
  '/back-office/customers/:userId': {
    open: '/back-office/customers/41',
    as: 'EMPLOYEE',
    loads: true,
    empty: [http.get('/api/users/41', json(customer41)), http.post('/api/accounts/search', json(emptyPage)), http.get('/api/accounts/search', json(emptyPage)), http.get('/api/products', json([]))],
  },
  '/back-office/cash': { open: '/back-office/cash', as: 'EMPLOYEE' },
  // Only sends the visitor on to the approvals page, with the operation marked.
  '/back-office/cash/:reference': { open: '/back-office/cash/CASH-1', as: 'EMPLOYEE', loads: true },
  '/back-office/approvals': { open: '/back-office/approvals', as: 'EMPLOYEE', loads: true, empty: [http.get('/api/cash/operations', json([]))] },
  '/back-office/alerts': {
    open: '/back-office/alerts',
    as: 'EMPLOYEE',
    loads: true,
    empty: [http.post('/api/fraud/alerts/search', json(emptyPage)), http.get('/api/fraud/alerts', json(emptyPage))],
  },
  '/back-office/alerts/:alertId': { open: '/back-office/alerts/5', as: 'EMPLOYEE', loads: true },
  '/back-office/held-transfers': {
    open: '/back-office/held-transfers',
    as: 'EMPLOYEE',
    loads: true,
    empty: [http.post('/api/transfers/search', json(emptyPage)), http.get('/api/transfers/search', json(emptyPage)), http.get('/api/fraud/alerts', json(emptyPage))],
  },
  '/back-office/users': { open: '/back-office/users', as: 'ADMIN', loads: true, empty: [http.post('/api/users/search', json(emptyPage)), http.get('/api/users/search', json(emptyPage))] },
  '/back-office/products': { open: '/back-office/products', as: 'ADMIN', loads: true },
  '/back-office/fraud-rules': { open: '/back-office/fraud-rules', as: 'ADMIN', loads: true },
  '/back-office/reconciliation': { open: '/back-office/reconciliation', as: 'ADMIN', loads: true, empty: [http.get('/api/admin/reconciliation/runs', json(emptyPage))] },
  '/back-office/reconciliation/:runId': { open: '/back-office/reconciliation/21', as: 'ADMIN', loads: true },
  '*': { open: '/no/such/page' },
}

// Every path pattern in the route tree, joined with its parents': '/back-office/customers/:userId'.
function patterns(list: RouteObject[], parent = ''): string[] {
  return list.flatMap((route) => {
    const own = route.index ? parent || '/' : route.path === '*' ? '*' : route.path ? `${parent}/${route.path}`.replace('//', '/') : null
    const children = route.children ? patterns(route.children, own && own !== '*' ? own.replace(/\/$/, '') : parent) : []
    return own ? [own, ...children] : children
  })
}

// Nobody, or a session for this role (the startup refresh answers with it).
function logInAs(role: Role | undefined) {
  if (role) server.use(http.post('/auth/refresh', () => HttpResponse.json(authResponse({ role, kycStatus: 'VERIFIED' }))))
}

// Every API call waits for ever: the page stays in its loading state.
function apiNeverAnswers() {
  server.use(
    http.all('/api/*', async () => {
      await delay('infinite')
      return HttpResponse.json({})
    }),
  )
}

const pageHeaderTitle = () => document.querySelector('.PageHeader-root h1')
const spinner = () => document.querySelector('.MuiCircularProgress-root')
const loadingState = () => document.querySelector('.LoadingState-root')
const emptyState = () => document.querySelector('.EmptyState-root')
// expect.poll gives up after 1 s by default: too short with many test files running at once.
const patiently = { timeout: 5000 }

// Each test waits for the startup session check before it ends. The app shares one refresh
// call at a time (session.ts); a test that ended while its refresh was still on the way would
// leave the next test joining that call, whose answer goes to the old test's store.
async function sessionChecked(store: ReturnType<typeof renderRoute>['store']) {
  await expect.poll(() => store.getState().auth.sessionChecked, patiently).toBe(true)
}

describe('every page (design pass, 7B.3)', () => {
  it('has a line in this test for every route of the app', () => {
    const found = [...new Set(patterns(routes))].sort()
    expect(found).toEqual(Object.keys(CHECKS).sort())
  })

  const all = Object.entries(CHECKS)
  const loading = all.filter(([, check]) => check.loads)
  const listing = all.filter(([, check]) => check.empty)

  it.each(all)('%s shows the PageHeader, and no spinner while it waits', async (_pattern, check) => {
    logInAs(check.as)
    apiNeverAnswers()
    const { store } = renderRoute(check.open)

    await expect.poll(pageHeaderTitle, patiently).not.toBeNull()
    expect(spinner()).toBeNull()
    await sessionChecked(store)
  })

  it.each(loading)('%s shows the shared LoadingState while it waits', async (_pattern, check) => {
    logInAs(check.as)
    apiNeverAnswers()
    const { store } = renderRoute(check.open)

    await sessionChecked(store)
    await expect.poll(loadingState, patiently).not.toBeNull()
    expect(spinner()).toBeNull()
  })

  it.each(listing)('%s shows the shared EmptyState when there is nothing to list', async (_pattern, check) => {
    logInAs(check.as)
    server.use(...check.empty!)
    const { store } = renderRoute(check.open)

    await sessionChecked(store)
    await expect.poll(emptyState, patiently).not.toBeNull()
    expect(pageHeaderTitle()).not.toBeNull()
  })
})
