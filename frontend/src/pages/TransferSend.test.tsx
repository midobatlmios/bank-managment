import { screen, within } from '@testing-library/react'
import userEvent, { PointerEventsCheckLevel } from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { beforeEach, describe, expect, it } from 'vitest'
import type { Account } from '../features/accounts/accountsApi'
import { transferRetry, type Transfer } from '../features/transfers/transfersApi'
import { authResponse, productsHandler } from '../test/data'
import { renderRoute } from '../test/renderRoute'
import { server } from '../test/server'

const withKey = (base: string) => base + String(97n - (BigInt(base) % 97n)).padStart(2, '0')
const MINE = withKey('1270010000000000000041')
const KARIM = withKey('1270010000000000000777')

const account: Account = {
  id: 41,
  accountNumber: MINE,
  ownerUserId: 7,
  ownerDisplayName: 'Amina Benali',
  productCode: 'CURRENT',
  currency: 'MAD',
  balance: 1234.5,
  overdraftLimit: 1000,
  dailyTransferLimit: 20000,
  perTransferLimit: 10000,
  status: 'ACTIVE',
  openedAt: '2026-11-30T09:15:00Z',
  closedAt: null,
  frozen: false,
}

const completed: Transfer = {
  id: 900,
  reference: '3f2c9a1e-7d4b-4c55-9a51-0d6c1b2e8f10',
  status: 'COMPLETED',
  fromAccountId: 41,
  amount: 250.5,
  currency: 'MAD',
  description: 'Rent December',
  holdReason: null,
  holdExpiresAt: null,
  failureCode: null,
  createdAt: '2026-12-12T10:00:00Z',
  completedAt: '2026-12-12T10:00:00Z',
}

interface Sent {
  key: string | null
  body: unknown
}

type Answer = () => Response | Promise<Response>

/** The bank, with POST /api/transfers answering from a list (the last answer repeats). */
function bank(...answers: Answer[]) {
  const sent: Sent[] = []
  server.use(
    http.post('/auth/refresh', () => HttpResponse.json(authResponse())),
    http.get('/api/accounts/my', () => HttpResponse.json([account])),
    http.get('/api/accounts/lookup', () => HttpResponse.json({ accountNumber: KARIM, ownerDisplayName: 'Karim E.', currency: 'MAD' })),
    http.post('/api/transfers', async ({ request }) => {
      sent.push({ key: request.headers.get('Idempotency-Key'), body: await request.json() })
      return answers[Math.min(sent.length, answers.length) - 1]()
    }),
    productsHandler(),
  )
  return sent
}

const ok = (t: Partial<Transfer> = {}, status = 201) => () => HttpResponse.json({ ...completed, ...t }, { status })
const refused = (code: string, status = 422) => () => HttpResponse.json({ code, message: `server says ${code}`, errors: [] }, { status })

async function review(amount = '250.50') {
  renderRoute('/transfer')
  await userEvent.type(await screen.findByRole('textbox', { name: 'To account number' }), KARIM)
  await userEvent.type(screen.getByRole('textbox', { name: 'Amount' }), amount)
  await userEvent.type(screen.getByRole('textbox', { name: 'Description (optional)' }), 'Rent December')
  await screen.findByText('Karim E.')
  await userEvent.click(screen.getByRole('button', { name: 'Review the transfer' }))
  return screen.findByRole('button', { name: 'Send' })
}

const result = () => screen.findByRole('region', { name: 'Result' })

beforeEach(() => {
  transferRetry.delaysMs = [0, 0] // the same two retries, without the waiting
})

describe('sending a transfer', () => {
  it('double-clicking Send creates one transfer', async () => {
    // Like a real server, the answer takes a moment: both clicks land while the first send is
    // still out. (Answering at once would hide the bug: the Send button would be gone already.)
    let answer!: () => void
    const answered = new Promise<void>((resolve) => (answer = resolve))
    const sent = bank(async () => {
      await answered
      return ok()()
    })
    const send = await review()

    // Clicks even on the disabled button: the test must not be stopped by the very thing it checks.
    const user = userEvent.setup({ pointerEventsCheck: PointerEventsCheckLevel.Never })
    await user.dblClick(send)
    await user.click(send) // and a third, for good measure
    answer()

    expect(await result()).toHaveTextContent('Sent')
    expect(sent).toHaveLength(1)
  })

  it('sends the amount as typed, with a fresh UUID key, and shows the result', async () => {
    const sent = bank(ok())
    await userEvent.click(await review('250.50'))

    const page = await result()
    expect(page).toHaveTextContent(/MAD\s250\.50 to Karim E\./)
    expect(page).toHaveTextContent('Reference: 3f2c9a1e-7d4b-4c55-9a51-0d6c1b2e8f10')
    expect(sent[0].body).toEqual({ fromAccountId: 41, toAccountNumber: KARIM, amount: '250.50', description: 'Rent December' })
    expect(sent[0].key).toMatch(/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/)
  })

  it('202 ON_HOLD: waiting for a check, with the deadline in bank time', async () => {
    bank(ok({ status: 'ON_HOLD', holdReason: 'FRAUD_REVIEW', holdExpiresAt: '2026-12-13T10:00:00Z', completedAt: null }, 202))
    await userEvent.click(await review())

    const page = await result()
    expect(page).toHaveTextContent('Waiting for a check')
    expect(page).toHaveTextContent('The money has not left your account yet.')
    expect(page).toHaveTextContent('A decision comes by 13 Dec 2026, 10:00.')
    // Its page, where it can be cancelled while it is on hold (7.16).
    expect(within(page).getByRole('link', { name: 'See the transfer' })).toHaveAttribute('href', '/transfers/900')
  })

  it.each([
    ['TRANSFER_REJECTED', 'The bank did not send this transfer.'],
    ['INSUFFICIENT_FUNDS', 'not enough money on the account'],
    ['DAILY_LIMIT_EXCEEDED', "daily transfer limit"],
    ['ACCOUNT_FROZEN', 'This account is frozen'],
  ])('422 %s: not sent, in plain words', async (code, words) => {
    bank(refused(code))
    await userEvent.click(await review())

    const page = await result()
    expect(page).toHaveTextContent('Not sent')
    expect(page).toHaveTextContent(words)
    expect(page).toHaveTextContent('No money left your account.')
    expect(page).not.toHaveTextContent(`server says ${code}`)
  })

  it('no answer, then an answer: retried by itself with the same key', async () => {
    const sent = bank(() => HttpResponse.error(), () => new HttpResponse(null, { status: 503 }), ok())
    await userEvent.click(await review())

    expect(await result()).toHaveTextContent('Sent')
    expect(sent).toHaveLength(3)
    expect(new Set(sent.map((s) => s.key)).size).toBe(1)
  })

  it('still no answer after the retries: says the outcome is unknown and to check first', async () => {
    const sent = bank(() => new HttpResponse(null, { status: 500 }))
    await userEvent.click(await review())

    const page = await result()
    expect(page).toHaveTextContent('No answer from the bank')
    expect(page).toHaveTextContent('Check the statement before sending it again')
    expect(within(page).getByRole('link', { name: 'See the statement' })).toHaveAttribute('href', '/accounts/41')
    expect(sent).toHaveLength(3) // 1 + the 2 automatic retries
    expect(new Set(sent.map((s) => s.key)).size).toBe(1)
  })

  it('a 4xx is final: not retried, and the next Send gets a new key', async () => {
    const sent = bank(refused('INSUFFICIENT_FUNDS'), ok())
    await userEvent.click(await review())
    await userEvent.click(within(await result()).getByRole('button', { name: 'Change the transfer' }))

    // Back on the form, values kept: review and send again.
    await userEvent.click(screen.getByRole('button', { name: 'Review the transfer' }))
    await userEvent.click(await screen.findByRole('button', { name: 'Send' }))

    expect(await result()).toHaveTextContent('Sent')
    expect(sent).toHaveLength(2)
    expect(sent[0].key).not.toBe(sent[1].key)
  })

  it('409 ACCOUNT_BUSY: nothing sent, "Try again"', async () => {
    bank(refused('ACCOUNT_BUSY', 409))
    await userEvent.click(await review())

    const page = await result()
    expect(page).toHaveTextContent('The account was busy with another payment')
    expect(within(page).getByRole('button', { name: 'Try again' })).toBeInTheDocument()
  })

  it('a destination closed since the lookup: the "not found" message under the field, no snackbar', async () => {
    bank(refused('NOT_FOUND', 404))
    await userEvent.click(await review())

    expect(await screen.findByRole('textbox', { name: 'To account number' })).toHaveAccessibleDescription(/No active account has this number/)
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it("a server field error shows under its field", async () => {
    bank(() => HttpResponse.json({ code: 'VALIDATION_FAILED', message: 'Validation failed', errors: [{ field: 'amount', message: 'must have at most 2 decimal places' }] }, { status: 400 }))
    await userEvent.click(await review())

    expect(await screen.findByText('must have at most 2 decimal places')).toBeInTheDocument()
  })

  it('"Send another" starts an empty form', async () => {
    bank(ok())
    await userEvent.click(await review())

    await userEvent.click(within(await result()).getByRole('button', { name: 'Send another' }))

    expect(await screen.findByRole('textbox', { name: 'Amount' })).toHaveValue('')
  })
})
