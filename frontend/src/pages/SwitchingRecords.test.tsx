import { act, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { delay, http, HttpResponse } from 'msw'
import { beforeEach, describe, expect, it } from 'vitest'
import type { User } from '../features/auth/authSlice'
import { authResponse } from '../test/data'
import { renderRoute } from '../test/renderRoute'
import { server } from '../test/server'

// Going straight from one record to another on the same page: the browser's Back button, held
// down, offers earlier pages, so record 1 can follow record 2 with nothing in between. The page
// must start again: nothing of the first record under the second one's address, neither its data
// nor what was typed for it.

const at = '2026-12-13T10:00:00Z'
const page = (content: unknown[]) => HttpResponse.json({ content, page: 0, size: 20, totalElements: content.length, totalPages: content.length ? 1 : 0 })

const user = (id: number) => ({
  id, email: `user${id}@example.com`, firstName: `First${id}`, lastName: 'Customer', phone: '+212600000001', dateOfBirth: '1990-03-15', nationalId: '******56',
  language: 'FR', role: 'CUSTOMER', status: 'ACTIVE', kycStatus: 'PENDING', kycNote: null, kycReviewedBy: null, kycReviewedAt: null, failedLoginAttempts: 0,
  lockedUntil: null, lastLoginAt: null, mustChangePassword: false, createdAt: at, updatedAt: at,
})
const alert = (id: number) => ({
  id, reference: `a-${id}`, userId: 21, accountId: 41, transferReference: `t-${id}`, triggeredRules: ['HIGH_AMOUNT'], riskScore: 70, severity: 'HIGH', decision: 'REVIEW',
  status: 'OPEN', customerResponse: null, assignedTo: null, resolutionNotes: null, resolvedAt: null, resolvedBy: null, createdAt: at, updatedAt: at,
})
const account = (id: number) => ({
  id, accountNumber: `12700100000000000000000${id}`, ownerUserId: 21, ownerDisplayName: 'A. B.', productCode: 'CURRENT', currency: 'MAD', balance: id * 1111, overdraftLimit: 0,
  dailyTransferLimit: 20000, perTransferLimit: 10000, status: 'ACTIVE', openedAt: at, closedAt: null, frozen: false, activeFreezes: [],
})
const line = (id: number) => ({ postingId: id, createdAt: at, description: `Line of account ${id}`, entryType: 'DEPOSIT', direction: 'CREDIT', amount: 5, currency: 'MAD', balanceAfter: id * 1111 })
const transfer = (id: number) => ({
  id, reference: `t-${id}`, status: 'COMPLETED', fromAccountId: 41, amount: 100, currency: 'MAD', description: `Transfer number ${id}`, holdReason: null, holdExpiresAt: null,
  failureCode: null, createdAt: at, completedAt: at,
})

/** Record 2 as asked: at once, never answered (a slow network), or not found. */
let second: 'found' | 'slow' | 'missing'
beforeEach(() => void (second = 'found'))

function bank(role: User['role']) {
  const one = (path: string, body: (id: number) => object) =>
    http.get(path, async ({ params }) => {
      const id = Number(params.id)
      if (id === 2 && second === 'slow') await delay('infinite')
      if (id === 2 && second === 'missing') return HttpResponse.json({ code: 'NOT_FOUND', message: 'Not found', errors: [] }, { status: 404 })
      return HttpResponse.json(body(id))
    })
  server.use(
    http.post('/auth/refresh', () => HttpResponse.json(authResponse({ id: 12, role }))),
    http.get('/api/accounts/my', () => HttpResponse.json([])),
    one('/api/users/:id', user),
    one('/api/fraud/alerts/:id', alert),
    one('/api/transfers/:id', transfer),
    one('/api/accounts/:id/statement', (id) => ({ content: [line(id)], page: 0, size: 20, totalElements: 1, totalPages: 1 })),
    one('/api/accounts/:id/balance-history', (id) => ({ accountId: id, currency: 'MAD', points: [] })),
    one('/api/accounts/:id', account),
    http.post('/api/accounts/search', () => page([])),
    http.get('/api/transfers', () => page([])),
    http.get('/api/users', () => page([])),
    http.get('/api/products', () => HttpResponse.json([])),
  )
}

const PAGES: { name: string; path: (id: number) => string; role: User['role']; first: string | RegExp }[] = [
  { name: 'customer', path: (id) => `/back-office/customers/${id}`, role: 'EMPLOYEE', first: 'First1 Customer' },
  { name: 'staff alert', path: (id) => `/back-office/alerts/${id}`, role: 'EMPLOYEE', first: 'Alert #1' },
  { name: 'statement', path: (id) => `/accounts/${id}`, role: 'EMPLOYEE', first: /Line of account 1/ },
  { name: 'statement (its balance)', path: (id) => `/accounts/${id}`, role: 'EMPLOYEE', first: /Balance MAD 1,111\.00/ },
  { name: 'transfer', path: (id) => `/transfers/${id}`, role: 'CUSTOMER', first: 'Transfer number 1' },
]

describe.each(PAGES)('$name page', ({ path, role, first }) => {
  it.each(['slow', 'missing'] as const)('record 2 is %s: nothing of record 1 stays', async (answer) => {
    second = answer
    bank(role)
    const { router } = renderRoute(path(1))
    expect((await screen.findAllByText(first))[0]).toBeInTheDocument()

    await act(() => router.navigate(path(2)))

    await waitFor(() => expect(screen.queryAllByText(first)).toEqual([]), { timeout: 500 })
  })
})

describe('what was typed for record 1 is not there for record 2', () => {
  // The dangerous case is a record 2 already in the cache: it shows at once, so the form never
  // leaves the screen in between. Hence 2 → 1 → 2.
  it.each([
    ['the notes of a fraud decision', '/back-office/alerts', 'Notes'],
    ['the reason of a freeze', '/accounts', 'Reason for a new freeze'],
  ])('%s', async (_name, base, label) => {
    bank('EMPLOYEE')
    const { router } = renderRoute(`${base}/2`)
    await screen.findByLabelText(label)
    await act(() => router.navigate('/back-office'))
    await act(() => router.navigate(`${base}/1`))
    await userEvent.type(await screen.findByLabelText(label), 'only about record 1')

    await act(() => router.navigate(`${base}/2`))

    expect(await screen.findByLabelText(label)).toHaveValue('')
  })
})
