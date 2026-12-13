import { screen, within } from '@testing-library/react'
import userEvent, { PointerEventsCheckLevel } from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { beforeEach, describe, expect, it } from 'vitest'
import type { Account, AccountSearchResult, StatementLine } from '../features/accounts/accountsApi'
import { checkCashAmount, needsApproval } from '../features/cash/cashAmount'
import { cashRetry, type CashOperation } from '../features/cash/cashApi'
import { authResponse, productsHandler } from '../test/data'
import { renderRoute } from '../test/renderRoute'
import { server } from '../test/server'

const withKey = (base: string) => base + String(97n - (BigInt(base) % 97n)).padStart(2, '0')
const SARA = withKey('1270010000000000000041')
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/

const saraAccount: AccountSearchResult = {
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

interface Sent {
  path: string
  key: string | null
  body: unknown
}

type Answer = (sent: Sent) => Response | Promise<Response>

/**
 * The ledger as the cash desk and the statement use it, logged in as an employee. A COMPLETED
 * deposit adds its line to the statement and its amount to the balance, like PostingService.
 * `answer` decides each POST /api/cash/... (default: like the server, 201 or 202 from 50,000).
 */
function bank(account: AccountSearchResult = saraAccount, answer?: Answer) {
  const state = { balance: account.balance, lines: [] as StatementLine[] }
  const sent: Sent[] = []
  const operation = (body: { accountId: number; amount: string }, type: CashOperation['type'], status: CashOperation['status']): CashOperation => ({
    id: 900 + sent.length,
    reference: '6a1f0c2e-1d4b-4c55-9a51-0d6c1b2e8f10',
    type,
    accountId: body.accountId,
    amount: Number(body.amount),
    currency: 'MAD',
    status,
    requestedBy: 15,
    approvedBy: null,
    failureCode: null,
    journalEntryId: status === 'COMPLETED' ? 77 : null,
    createdAt: '2026-12-13T10:00:00Z',
    updatedAt: '2026-12-13T10:00:00Z',
  })
  const serverAnswer: Answer = ({ path, body }) => {
    const request = body as { accountId: number; amount: string }
    const type = path.endsWith('deposits') ? 'DEPOSIT' : 'WITHDRAWAL'
    if (Number(request.amount) >= 50000) return HttpResponse.json(operation(request, type, 'PENDING_APPROVAL'), { status: 202 })
    const signed = type === 'DEPOSIT' ? Number(request.amount) : -Number(request.amount)
    state.balance += signed
    state.lines.unshift({
      postingId: 500 + state.lines.length,
      createdAt: '2026-12-13T10:00:00Z',
      entryType: type,
      direction: type === 'DEPOSIT' ? 'CREDIT' : 'DEBIT',
      amount: Number(request.amount),
      balanceAfter: state.balance,
      currency: 'MAD',
      description: type === 'DEPOSIT' ? 'Cash deposit' : 'Cash withdrawal',
      reference: 'ref',
    })
    return HttpResponse.json(operation(request, type, 'COMPLETED'), { status: 201 })
  }
  const cash = async ({ request }: { request: Request }) => {
    const one = { path: new URL(request.url).pathname, key: request.headers.get('Idempotency-Key'), body: await request.json() }
    sent.push(one)
    return (answer ?? serverAnswer)(one)
  }
  const full = (): Account => ({ ...account, balance: state.balance, overdraftLimit: 0, dailyTransferLimit: 20000, perTransferLimit: 10000, closedAt: null })
  server.use(
    http.post('/auth/refresh', () => HttpResponse.json(authResponse({ role: 'EMPLOYEE' }))),
    http.post('/api/accounts/search', async ({ request }) => {
      const { accountNumber } = (await request.json()) as { accountNumber: string }
      const found = accountNumber === account.accountNumber ? [{ ...account, balance: state.balance }] : []
      return HttpResponse.json({ content: found, page: 0, size: 1, totalElements: found.length, totalPages: found.length })
    }),
    http.post('/api/cash/deposits', cash),
    http.post('/api/cash/withdrawals', cash),
    productsHandler(),
    http.get(`/api/accounts/${account.id}`, () => HttpResponse.json(full())),
    http.get(`/api/accounts/${account.id}/statement`, () =>
      HttpResponse.json({ content: state.lines, page: 0, size: 20, totalElements: state.lines.length, totalPages: state.lines.length ? 1 : 0 }),
    ),
  )
  return { sent, state }
}

const form = () => screen.findByRole('form', { name: 'Cash operation' })

/** Fills the form; Review when asked. Returns the form. */
async function fill(amount: string, { number = SARA, type }: { number?: string; type?: 'Withdrawal (cash out)' } = {}) {
  const f = within(await form())
  if (type) await userEvent.click(f.getByLabelText(type))
  await userEvent.type(f.getByLabelText('Account number'), number)
  await f.findByText('Sara B.') // the page found whose account it is
  await userEvent.type(f.getByLabelText('Amount'), amount)
  return f
}

async function reviewAndConfirm(amount: string, options?: Parameters<typeof fill>[1]) {
  const f = await fill(amount, options)
  await userEvent.click(f.getByRole('button', { name: 'Review' }))
  const review = await screen.findByRole('region', { name: 'Review' })
  await userEvent.click(within(review).getByRole('button', { name: /^Confirm/ }))
}

beforeEach(() => {
  cashRetry.delaysMs = [0, 0] // the same two retries, without the waiting
})

describe('cash desk', () => {
  it('a 1,000 deposit shows on the customer\'s statement', async () => {
    const { sent } = bank()
    const { router } = renderRoute('/back-office/cash')

    await reviewAndConfirm('1 000')

    expect(await screen.findByText(/^Deposit of MAD\s1,000\.00 recorded for Sara B\./)).toBeInTheDocument()
    expect(sent).toHaveLength(1)
    expect(sent[0]).toEqual({ path: '/api/cash/deposits', key: expect.stringMatching(UUID), body: { accountId: 41, amount: '1000' } })

    await userEvent.click(screen.getByRole('link', { name: "Open the account's statement" }))
    expect(router.state.location.pathname).toBe('/accounts/41')
    expect(await screen.findByText('Cash deposit')).toBeInTheDocument()
    expect(await screen.findAllByText(/MAD\s1,250\.00/)).not.toHaveLength(0) // the balance after it
  })

  it('a withdrawal goes to its own address', async () => {
    const { sent } = bank()
    renderRoute('/back-office/cash')

    await reviewAndConfirm('100.50', { type: 'Withdrawal (cash out)' })

    expect(await screen.findByText(/^Withdrawal of MAD\s100\.50 recorded/)).toBeInTheDocument()
    expect(sent[0]).toMatchObject({ path: '/api/cash/withdrawals', body: { accountId: 41, amount: '100.50' } })
  })

  it('50,000 or more: the review says a second person approves, and the answer says nothing moved', async () => {
    bank()
    renderRoute('/back-office/cash')

    const f = await fill('50000')
    await userEvent.click(f.getByRole('button', { name: 'Review' }))
    const review = await screen.findByRole('region', { name: 'Review' })
    expect(review).toHaveTextContent('a second employee or an admin must approve it')
    await userEvent.click(within(review).getByRole('button', { name: 'Confirm deposit' }))

    expect(await screen.findByText(/waiting for a second person's approval\. Nothing has moved yet\./)).toBeInTheDocument()
  })

  it('a refusal shows the server\'s words', async () => {
    bank(saraAccount, () =>
      HttpResponse.json({ code: 'INSUFFICIENT_FUNDS', message: 'Insufficient funds', errors: [] }, { status: 422 }),
    )
    renderRoute('/back-office/cash')

    await reviewAndConfirm('5000', { type: 'Withdrawal (cash out)' })

    expect(await screen.findByText(/^Withdrawal of MAD\s5,000\.00 refused: Insufficient funds$/)).toBeInTheDocument()
  })

  it('no answer: Try again sends the SAME key, so the cash is never counted twice', async () => {
    let down = true
    const { sent } = bank(saraAccount, () =>
      down
        ? HttpResponse.json({ code: 'SERVICE_UNAVAILABLE', message: 'down', errors: [] }, { status: 503 })
        : HttpResponse.json({ ...({} as CashOperation), id: 1, reference: 'r', type: 'DEPOSIT', accountId: 41, amount: 1000, currency: 'MAD', status: 'COMPLETED' }, { status: 201 }),
    )
    renderRoute('/back-office/cash')

    await reviewAndConfirm('1000')

    expect(await screen.findByText(/we don't know whether the deposit of MAD\s1,000\.00 was recorded/)).toBeInTheDocument()
    expect(sent).toHaveLength(3) // the first send and two automatic retries

    down = false
    await userEvent.click(screen.getByRole('button', { name: 'Try again' }))

    expect(await screen.findByText(/^Deposit of MAD\s1,000\.00 recorded/)).toBeInTheDocument()
    expect(sent).toHaveLength(4)
    expect(new Set(sent.map((s) => s.key)).size).toBe(1)
  })

  it('double-clicking Confirm sends one operation', async () => {
    let answer!: () => void
    const answered = new Promise<void>((resolve) => (answer = resolve))
    const { sent } = bank(saraAccount)
    // Like a real server, the answer takes a moment: both clicks land while the first send is out.
    server.use(
      http.post('/api/cash/deposits', async ({ request }) => {
        sent.push({ path: '/api/cash/deposits', key: request.headers.get('Idempotency-Key'), body: await request.json() })
        await answered
        return HttpResponse.json({ id: 1, reference: 'r', type: 'DEPOSIT', accountId: 41, amount: 10, currency: 'MAD', status: 'COMPLETED' }, { status: 201 })
      }),
    )
    renderRoute('/back-office/cash')

    const f = await fill('10')
    await userEvent.click(f.getByRole('button', { name: 'Review' }))
    const confirm = within(await screen.findByRole('region', { name: 'Review' })).getByRole('button', { name: 'Confirm deposit' })
    const user = userEvent.setup({ pointerEventsCheck: PointerEventsCheckLevel.Never })
    await user.dblClick(confirm)
    answer()

    expect(await screen.findByText(/^Deposit of MAD\s10\.00 recorded/)).toBeInTheDocument()
    expect(sent).toHaveLength(1)
  })

  it('a change after Review hides the summary: a new review, a new key', async () => {
    bank()
    renderRoute('/back-office/cash')

    const f = await fill('100')
    await userEvent.click(f.getByRole('button', { name: 'Review' }))
    expect(await screen.findByRole('region', { name: 'Review' })).toBeInTheDocument()

    await userEvent.type(f.getByLabelText('Amount'), '0')
    expect(screen.queryByRole('region', { name: 'Review' })).not.toBeInTheDocument()
  })

  it('a frozen account takes deposits only; a closed one nothing; an unknown number is said', async () => {
    bank({ ...saraAccount, frozen: true })
    const { unmount } = renderRoute('/back-office/cash')

    const f = await fill('100', { type: 'Withdrawal (cash out)' })
    expect(f.getByText('This account is frozen: deposits only.')).toBeInTheDocument()
    expect(f.getByRole('button', { name: 'Review' })).toBeDisabled()
    await userEvent.click(f.getByLabelText('Deposit (cash in)'))
    expect(f.getByRole('button', { name: 'Review' })).toBeEnabled()
    unmount()

    bank({ ...saraAccount, status: 'CLOSED' })
    renderRoute('/back-office/cash')
    const closed = await fill('100')
    expect(closed.getByText('This account is closed: no cash in or out.')).toBeInTheDocument()
    expect(closed.getByRole('button', { name: 'Review' })).toBeDisabled()
  })

  it('an unknown number and a typo are said before anything is sent', async () => {
    const { sent } = bank()
    renderRoute('/back-office/cash')
    const f = within(await form())

    await userEvent.type(f.getByLabelText('Account number'), withKey('1270010000000000000999'))
    expect(await f.findByText('No account has this number.')).toBeInTheDocument()

    await userEvent.clear(f.getByLabelText('Account number'))
    await userEvent.type(f.getByLabelText('Account number'), SARA.slice(0, 23) + (SARA.endsWith('0') ? '1' : '0'))
    expect(f.getByText('This number has a typo: its check key does not match.')).toBeInTheDocument()
    expect(sent).toHaveLength(0)
  })

  it('the customer page\'s link fills the number in', async () => {
    bank()
    renderRoute(`/back-office/cash?account=${SARA}`)

    const f = within(await form())
    expect(f.getByLabelText('Account number')).toHaveValue(SARA)
    expect(await f.findByText('Sara B.')).toBeInTheDocument()
    expect(await f.findByText('· Current account')).toBeInTheDocument() // the product's name, not its code
  })
})

describe('checkCashAmount', () => {
  it('accepts what people type, and keeps it a string', () => {
    expect(checkCashAmount(' 1 000,5 ')).toEqual({ ok: true, amount: '1000.5', cents: 100050n })
    expect(checkCashAmount('1000000.00')).toMatchObject({ ok: true, cents: 100_000_000n })
  })

  it('refuses what the server would refuse (§8.4)', () => {
    expect(checkCashAmount('')).toEqual({ ok: false, message: 'Enter the amount.' })
    expect(checkCashAmount('abc')).toMatchObject({ ok: false })
    expect(checkCashAmount('0')).toEqual({ ok: false, message: 'The amount must be more than 0.' })
    expect(checkCashAmount('10.555')).toEqual({ ok: false, message: 'At most 2 decimals.' })
    expect(checkCashAmount('1000000.01')).toEqual({ ok: false, message: 'At most 1,000,000.00 in one operation.' })
    expect(checkCashAmount('12345678')).toEqual({ ok: false, message: 'At most 1,000,000.00 in one operation.' })
  })

  it('needs a second person from exactly 50,000.00', () => {
    expect(needsApproval(4_999_999n)).toBe(false)
    expect(needsApproval(5_000_000n)).toBe(true)
  })
})
