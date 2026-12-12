import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { describe, expect, it } from 'vitest'
import type { Account } from '../features/accounts/accountsApi'
import { formatAccountNumber } from '../format/format'
import type { User } from '../features/auth/authSlice'
import { authResponse, productsHandler } from '../test/data'
import { renderRoute } from '../test/renderRoute'
import { server } from '../test/server'

/** A 22-digit base plus its check key (§8.2), the way the bank computes it. */
function withKey(base: string) {
  return base + String(97n - (BigInt(base) % 97n)).padStart(2, '0')
}

const MINE = withKey('1270010000000000000041')
const SAVINGS = withKey('1270010000000000000042')
const KARIM = withKey('1270010000000000000777')
const UNKNOWN = withKey('1270010000000000099999')
const OTHER_BANK = withKey('9990010000000000000777')

function account(partial: Partial<Account> = {}): Account {
  return {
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
    ...partial,
  }
}

const savings = account({ id: 42, accountNumber: SAVINGS, productCode: 'SAVINGS', balance: 300, perTransferLimit: 5000, dailyTransferLimit: 5000, overdraftLimit: 0 })

/** Logged in as a customer with these accounts; the lookup knows Karim's account only. Returns the numbers looked up. */
function bank(accounts: Account[] = [account(), savings], user: Partial<User> = {}) {
  const lookedUp: string[] = []
  server.use(
    http.post('/auth/refresh', () => HttpResponse.json(authResponse(user))),
    http.get('/api/accounts/my', () => HttpResponse.json(accounts)),
    http.get('/api/accounts/lookup', ({ request }) => {
      const number = new URL(request.url).searchParams.get('number') ?? ''
      lookedUp.push(number)
      if (number === KARIM) return HttpResponse.json({ accountNumber: KARIM, ownerDisplayName: 'Karim E.', currency: 'MAD' })
      if (number.startsWith('999')) {
        return HttpResponse.json({ code: 'VALIDATION_FAILED', message: 'number must be a valid 24-digit account number of this bank', errors: [] }, { status: 400 })
      }
      return HttpResponse.json({ code: 'NOT_FOUND', message: 'Account not found', errors: [] }, { status: 404 })
    }),
    productsHandler(),
  )
  return lookedUp
}

const form = () => screen.findByRole('form', { name: 'Transfer' })
const toField = () => screen.getByRole('textbox', { name: 'To account number' })

async function fill(to: string, amount = '', description = '') {
  await userEvent.type(toField(), to)
  if (amount) await userEvent.type(screen.getByRole('textbox', { name: 'Amount' }), amount)
  if (description) await userEvent.type(screen.getByRole('textbox', { name: 'Description (optional)' }), description)
}

const review = () => screen.queryByRole('region', { name: 'Review' })

describe('transfer form', () => {
  it('an unknown account number shows the lookup\'s "not found" message, and no general error', async () => {
    const lookedUp = bank()
    renderRoute('/transfer')
    await form()

    await fill(UNKNOWN)

    expect(await screen.findByText('No active account has this number. Check it with the person you are paying.')).toBeInTheDocument()
    expect(lookedUp).toEqual([UNKNOWN])
    expect(screen.queryByText(/This was not found/)).not.toBeInTheDocument() // the central 404 snackbar stays quiet
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it("shows whose account it is (masked name), then a summary to check", async () => {
    bank()
    renderRoute('/transfer')
    await form()

    await fill('1270 0100 0000 0000 0007 77' + KARIM.slice(22), '250,5', 'Rent December')
    expect(await screen.findByText('Karim E.')).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Review the transfer' }))

    const summary = await screen.findByRole('region', { name: 'Review' })
    expect(summary).toHaveTextContent(/MAD\s250\.50 to Karim E\./)
    expect(summary).toHaveTextContent('“Rent December”')
  })

  it('a typo in the number is caught here: no lookup is sent', async () => {
    const lookedUp = bank()
    renderRoute('/transfer')
    await form()

    await fill(KARIM.slice(0, 22) + (KARIM.endsWith('9') ? '8' : '9') + KARIM[23])
    await userEvent.click(screen.getByRole('button', { name: 'Review the transfer' }))

    expect(await screen.findByText(/This number has a typo/)).toBeInTheDocument()
    expect(lookedUp).toEqual([])
  })

  it("a number of another bank: the lookup's 400, in plain words", async () => {
    bank()
    renderRoute('/transfer')
    await form()

    await fill(OTHER_BANK)

    expect(await screen.findByText('This is not an account number of this bank.')).toBeInTheDocument()
  })

  it("Review with an unknown number marks the field too", async () => {
    bank()
    renderRoute('/transfer')
    await form()

    await fill(UNKNOWN, '100')
    await screen.findByText(/No active account has this number/)
    await userEvent.click(screen.getByRole('button', { name: 'Review the transfer' }))

    expect(toField()).toHaveAccessibleDescription(/No active account has this number/)
    expect(review()).not.toBeInTheDocument()
  })

  it("shows the chosen account's limits, and refuses more than its per-transfer limit", async () => {
    bank()
    renderRoute('/transfer?from=42')
    await form()

    const limits = screen.getByRole('region', { name: 'Limits of this account' })
    expect(limits).toHaveTextContent(/Per transfer\s*MAD\s5,000\.00/)
    expect(limits).toHaveTextContent(/Per day\s*MAD\s5,000\.00/)
    expect(limits).toHaveTextContent(/Balance\s*MAD\s300\.00/)

    await fill(KARIM, '5000.01')
    await screen.findByText('Karim E.')
    await userEvent.click(screen.getByRole('button', { name: 'Review the transfer' }))

    expect(await screen.findByText(/More than this account allows in one transfer/)).toBeInTheDocument()
    expect(review()).not.toBeInTheDocument()
  })

  it('more than the balance is left to the server (a sum of money: balance + overdraft)', async () => {
    bank()
    renderRoute('/transfer?from=42')
    await form()

    await fill(KARIM, '4000') // balance 300, no overdraft, but under the 5,000 limit
    await screen.findByText('Karim E.')
    await userEvent.click(screen.getByRole('button', { name: 'Review the transfer' }))

    expect(await screen.findByRole('region', { name: 'Review' })).toBeInTheDocument()
  })

  it('refuses bad amounts and paying the same account', async () => {
    bank()
    renderRoute('/transfer')
    await form()

    await fill(MINE, '12.345')
    await userEvent.click(screen.getByRole('button', { name: 'Review the transfer' }))

    expect(await screen.findByText(/at most 2 decimals/)).toBeInTheDocument()
    expect(screen.getByText(/This is the account you are paying from/)).toBeInTheDocument()
  })

  it('a changed field hides the summary', async () => {
    bank()
    renderRoute('/transfer')
    await form()
    await fill(KARIM, '100')
    await screen.findByText('Karim E.')
    await userEvent.click(screen.getByRole('button', { name: 'Review the transfer' }))
    await screen.findByRole('region', { name: 'Review' })

    await userEvent.type(screen.getByRole('textbox', { name: 'Amount' }), '0')

    expect(review()).not.toBeInTheDocument()
  })

  it('frozen and closed accounts cannot pay; with none left, it says so', async () => {
    bank([account({ frozen: true }), account({ id: 43, status: 'CLOSED' })])
    renderRoute('/transfer')

    expect(await screen.findByText('You have no account that can send money right now.')).toBeInTheDocument()
  })

  it('is reached from a dashboard card, with that account chosen', async () => {
    bank()
    const { router } = renderRoute('/')

    await userEvent.click(await screen.findByRole('link', { name: new RegExp(`^Send money from Savings account ${SAVINGS}`) }, { timeout: 3000 }))

    expect(router.state.location.pathname + router.state.location.search).toBe('/transfer?from=42')
    expect(within(await form()).getByRole('combobox', { name: 'From' })).toHaveTextContent(formatAccountNumber(SAVINGS))
  })

  it('is for customers only', async () => {
    bank([], { role: 'EMPLOYEE' })
    renderRoute('/transfer')

    expect(await screen.findByRole('heading', { name: 'No access' })).toBeInTheDocument()
  })
})
