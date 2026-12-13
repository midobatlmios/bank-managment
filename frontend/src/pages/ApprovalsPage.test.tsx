import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { beforeEach, describe, expect, it } from 'vitest'
import type { User } from '../features/auth/authSlice'
import type { Account, AccountSearchResult } from '../features/accounts/accountsApi'
import { cashRetry, type CashOperation } from '../features/cash/cashApi'
import { authResponse, productsHandler } from '../test/data'
import { renderRoute } from '../test/renderRoute'
import { server } from '../test/server'

const withKey = (base: string) => base + String(97n - (BigInt(base) % 97n)).padStart(2, '0')
const SARA = withKey('1270010000000000000041')
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/

// Two employees: Karim (9) takes the cash, Nadia (12) is the second pair of eyes.
const KARIM = 9
const NADIA = 12

const sara: AccountSearchResult = {
  id: 41,
  accountNumber: SARA,
  ownerUserId: 7,
  ownerDisplayName: 'Sara B.',
  productCode: 'CURRENT',
  currency: 'MAD',
  balance: 250,
  status: 'ACTIVE',
  frozen: false,
  openedAt: '2026-12-11T10:00:00Z',
}

type Decide = (id: number, decision: string) => Response | undefined

/**
 * The ledger's cash desk and approvals, like the server: 50,000 or more waits as
 * PENDING_APPROVAL; the requester can't decide their own (403); a decided operation leaves the
 * list, and a second decision gets 409. `override` may answer a decision first (failures).
 */
function bank(me: number, { pending = [] as CashOperation[], override }: { pending?: CashOperation[]; override?: Decide } = {}) {
  const state = { balance: sara.balance, operations: [...pending] }
  const decisions: { id: number; decision: string; key: string | null }[] = []
  const deposits: { key: string | null; body: unknown }[] = []
  let nextId = 900
  const role: User['role'] = 'EMPLOYEE'
  server.use(
    http.post('/auth/refresh', () => HttpResponse.json(authResponse({ id: me, role, firstName: me === KARIM ? 'Karim' : 'Nadia' }))),
    productsHandler(),
    http.post('/api/accounts/search', () => HttpResponse.json({ content: [{ ...sara, balance: state.balance }], page: 0, size: 1, totalElements: 1, totalPages: 1 })),
    http.get('/api/accounts/41', () =>
      HttpResponse.json({ ...sara, balance: state.balance, overdraftLimit: 0, dailyTransferLimit: 20000, perTransferLimit: 10000, closedAt: null } satisfies Account),
    ),
    http.post('/api/cash/deposits', async ({ request }) => {
      const body = (await request.json()) as { accountId: number; amount: string }
      deposits.push({ key: request.headers.get('Idempotency-Key'), body })
      const operation = pendingOperation(nextId++, Number(body.amount), me)
      if (Number(body.amount) >= 50000) {
        state.operations.push(operation)
        return HttpResponse.json(operation, { status: 202 })
      }
      state.balance += Number(body.amount)
      return HttpResponse.json({ ...operation, status: 'COMPLETED' }, { status: 201 })
    }),
    http.get('/api/cash/operations', ({ request }) => {
      expect(new URL(request.url).searchParams.get('status')).toBe('PENDING_APPROVAL')
      return HttpResponse.json(state.operations)
    }),
    http.post('/api/cash/operations/:id/:decision', ({ params, request }) => {
      const id = Number(params.id)
      const decision = String(params.decision)
      decisions.push({ id, decision, key: request.headers.get('Idempotency-Key') })
      const special = override?.(id, decision)
      if (special) return special
      const operation = state.operations.find((o) => o.id === id)
      if (!operation) {
        return HttpResponse.json({ code: 'INVALID_STATE', message: 'Only pending cash operations can be approved or rejected', errors: [] }, { status: 409 })
      }
      if (operation.requestedBy === me) {
        return HttpResponse.json({ code: 'FORBIDDEN', message: 'The requester cannot approve or reject their own cash operation', errors: [] }, { status: 403 })
      }
      state.operations = state.operations.filter((o) => o.id !== id)
      if (decision === 'approve') state.balance += operation.amount
      return HttpResponse.json({ ...operation, status: decision === 'approve' ? 'COMPLETED' : 'REJECTED', approvedBy: me })
    }),
  )
  return { state, decisions, deposits }
}

function pendingOperation(id: number, amount: number, requestedBy: number, more: Partial<CashOperation> = {}): CashOperation {
  return {
    id,
    reference: `6a1f0c2e-1d4b-4c55-9a51-0d6c1b2e8${String(id).padStart(3, '0')}`,
    type: 'DEPOSIT',
    accountId: 41,
    amount,
    currency: 'MAD',
    status: 'PENDING_APPROVAL',
    requestedBy,
    approvedBy: null,
    failureCode: null,
    journalEntryId: null,
    createdAt: '2026-12-13T10:00:00Z',
    updatedAt: '2026-12-13T10:00:00Z',
    ...more,
  }
}

const list = () => screen.findByRole('table', { name: 'Cash operations waiting for approval' })
const rows = async () => within(await list()).getAllByRole('row').slice(1)

beforeEach(() => {
  cashRetry.delaysMs = [0, 0]
})

describe('approvals', () => {
  it('a 60,000 deposit needs a second employee', async () => {
    // Karim takes 60,000 at the counter: it waits, and he can't approve it himself.
    const shared = bank(KARIM)
    const first = renderRoute('/back-office/cash')
    const form = within(await screen.findByRole('form', { name: 'Cash operation' }))
    await userEvent.type(form.getByLabelText('Account number'), SARA)
    await form.findByText('Sara B.')
    await userEvent.type(form.getByLabelText('Amount'), '60000')
    await userEvent.click(form.getByRole('button', { name: 'Review' }))
    await userEvent.click(within(await screen.findByRole('region', { name: 'Review' })).getByRole('button', { name: 'Confirm deposit' }))
    expect(await screen.findByText(/waiting for a second person's approval\. Nothing has moved yet\./)).toBeInTheDocument()
    expect(shared.state.balance).toBe(250)

    await first.router.navigate('/back-office/approvals')
    const [mine] = await rows()
    expect(mine).toHaveTextContent(/Deposit.*MAD\s60,000\.00/)
    expect(mine).toHaveTextContent('You')
    expect(mine).toHaveTextContent('A colleague decides')
    expect(within(mine).queryByRole('button')).not.toBeInTheDocument()
    first.unmount()

    // Nadia, the second employee, approves it: now the money moves.
    const pending = [...shared.state.operations]
    const { state, decisions } = bank(NADIA, { pending })
    renderRoute('/back-office/approvals')
    const [row] = await rows()
    expect(row).toHaveTextContent(`Staff #${KARIM}`)
    expect(await within(row).findByText('Sara B.')).toBeInTheDocument()
    await userEvent.click(within(row).getByRole('button', { name: 'Approve' }))

    const dialog = await screen.findByRole('dialog', { name: 'Approve this operation?' })
    expect(dialog).toHaveTextContent(/MAD\s60,000\.00 paid in \(Sara B\./)
    await userEvent.click(within(dialog).getByRole('button', { name: 'Approve' }))

    expect(await screen.findByText(/^Approved: deposit of MAD\s60,000\.00 recorded\.$/)).toBeInTheDocument()
    expect(decisions).toEqual([{ id: pending[0].id, decision: 'approve', key: expect.stringMatching(UUID) }])
    expect(state.balance).toBe(60250)
    // The list was fetched again by itself: empty now.
    expect(await screen.findByText('Nothing is waiting for approval.')).toBeInTheDocument()
  })

  it('reject moves nothing and empties the list', async () => {
    const { state, decisions } = bank(NADIA, { pending: [pendingOperation(1, 75000, KARIM, { type: 'WITHDRAWAL' })] })
    renderRoute('/back-office/approvals')

    const [row] = await rows()
    await userEvent.click(within(row).getByRole('button', { name: 'Reject' }))
    const dialog = await screen.findByRole('dialog', { name: 'Reject this operation?' })
    expect(dialog).toHaveTextContent('Nothing moves')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Reject' }))

    expect(await screen.findByText(/^Rejected: withdrawal of MAD\s75,000\.00\. No money moved\.$/)).toBeInTheDocument()
    expect(decisions.map((d) => d.decision)).toEqual(['reject'])
    expect(state.balance).toBe(250)
    expect(await screen.findByText('Nothing is waiting for approval.')).toBeInTheDocument()
  })

  it("a colleague's earlier decision (409) shows the server's words, and the list is fetched again", async () => {
    const { state } = bank(NADIA, {
      pending: [pendingOperation(1, 60000, KARIM)],
      override: () => {
        state.operations = [] // someone else approved it a moment ago
        return HttpResponse.json({ code: 'INVALID_STATE', message: 'Only pending cash operations can be approved or rejected', errors: [] }, { status: 409 })
      },
    })
    renderRoute('/back-office/approvals')

    await userEvent.click(within((await rows())[0]).getByRole('button', { name: 'Approve' }))
    const dialog = await screen.findByRole('dialog')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Approve' }))

    expect(await within(dialog).findByText('Only pending cash operations can be approved or rejected')).toBeInTheDocument()
    expect(within(dialog).queryByRole('button', { name: 'Approve' })).not.toBeInTheDocument()
    await userEvent.click(within(dialog).getByRole('button', { name: 'Close' }))
    expect(await screen.findByText('Nothing is waiting for approval.')).toBeInTheDocument()
  })

  it('an approval that fails (422) says why', async () => {
    bank(NADIA, {
      pending: [pendingOperation(1, 90000, KARIM, { type: 'WITHDRAWAL' })],
      override: () => HttpResponse.json({ code: 'INSUFFICIENT_FUNDS', message: 'Insufficient funds', errors: [] }, { status: 422 }),
    })
    renderRoute('/back-office/approvals')

    await userEvent.click(within((await rows())[0]).getByRole('button', { name: 'Approve' }))
    const dialog = await screen.findByRole('dialog')
    expect(dialog).toHaveTextContent('the cash can be paid out after this')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Approve' }))

    expect(await within(dialog).findByText('Insufficient funds')).toBeInTheDocument()
  })

  it('no answer: Try again sends the SAME key', async () => {
    let down = true
    const { decisions } = bank(NADIA, {
      pending: [pendingOperation(1, 60000, KARIM)],
      override: () => (down ? HttpResponse.json({ code: 'SERVICE_UNAVAILABLE', message: 'down', errors: [] }, { status: 503 }) : undefined),
    })
    renderRoute('/back-office/approvals')

    await userEvent.click(within((await rows())[0]).getByRole('button', { name: 'Approve' }))
    const dialog = await screen.findByRole('dialog')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Approve' }))
    expect(await within(dialog).findByText(/we don't know whether your decision was recorded/)).toBeInTheDocument()
    expect(decisions).toHaveLength(3) // the first send and two automatic retries

    down = false
    await userEvent.click(within(dialog).getByRole('button', { name: 'Try again' }))
    expect(await screen.findByText(/^Approved: deposit of MAD\s60,000\.00 recorded\.$/)).toBeInTheDocument()
    expect(new Set(decisions.map((d) => d.key)).size).toBe(1)
  })

  it("the notification's link marks its operation; a decided one is said", async () => {
    const waiting = pendingOperation(1, 60000, KARIM)
    bank(NADIA, { pending: [pendingOperation(2, 55000, KARIM), waiting] })
    const { router } = renderRoute(`/back-office/cash/${waiting.reference}`)

    const marked = await screen.findByRole('row', { name: `Operation ${waiting.reference}` })
    expect(router.state.location.pathname).toBe('/back-office/approvals')
    expect(marked).toHaveClass('Mui-selected')
    expect(screen.getByRole('row', { name: `Operation ${pendingOperation(2, 0, 0).reference}` })).not.toHaveClass('Mui-selected')

    // Deciding it here removes the mark: no "someone decided it" about one's own decision.
    await userEvent.click(within(marked).getByRole('button', { name: 'Approve' }))
    await userEvent.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Approve' }))
    expect(await screen.findByText(/^Approved: deposit of MAD\s60,000\.00 recorded\.$/)).toBeInTheDocument()
    expect(router.state.location.search).toBe('')
    expect(await screen.findByText('1 operation waiting')).toBeInTheDocument()
    // React Router applies the new address in a transition: the screen follows a moment later.
    await waitFor(() => expect(screen.queryByText(/no longer waiting/)).not.toBeInTheDocument())
  })

  it('an operation no longer waiting is said', async () => {
    bank(NADIA)
    renderRoute('/back-office/approvals?ref=gone')

    expect(await screen.findByText(/no longer waiting: someone decided it, or it expired/)).toBeInTheDocument()
    expect(screen.getByText('Nothing is waiting for approval.')).toBeInTheDocument()
  })

  it('an admin may decide too (the menu shows Approvals to all staff)', async () => {
    bank(NADIA, { pending: [pendingOperation(1, 60000, KARIM)] })
    server.use(http.post('/auth/refresh', () => HttpResponse.json(authResponse({ id: 3, role: 'ADMIN' }))))
    renderRoute('/back-office/approvals')

    expect(within((await rows())[0]).getByRole('button', { name: 'Approve' })).toBeInTheDocument()
  })
})
