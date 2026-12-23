import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { describe, expect, it } from 'vitest'
import type { Account } from '../features/accounts/accountsApi'
import type { User } from '../features/auth/authSlice'
import type { CustomerAlert } from '../features/fraud/alertsApi'
import type { Transfer } from '../features/transfers/transfersApi'
import { authResponse, productsHandler } from '../test/data'
import { renderRoute } from '../test/renderRoute'
import { server } from '../test/server'

function account(partial: Partial<Account> = {}): Account {
  return {
    id: 41,
    accountNumber: '007780000000000000004127',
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

// Logged in (the startup refresh answers with a session) as a customer by default.
function loggedInAs(user: Partial<User> = {}, accounts: Account[] = []) {
  server.use(
    http.post('/auth/refresh', () => HttpResponse.json(authResponse(user))),
    http.get('/api/accounts/my', () => HttpResponse.json(accounts)),
    productsHandler(),
  )
}

const cards = () => within(screen.getByRole('list', { name: 'My accounts' })).getAllByRole('listitem')

describe('dashboard', () => {
  it("shows the customer's accounts with their balances", async () => {
    loggedInAs({}, [account(), account({ id: 42, productCode: 'SAVINGS', balance: 0, status: 'CLOSED', closedAt: '2026-12-01T10:00:00Z' })])
    renderRoute('/')

    expect(await screen.findByRole('heading', { level: 1, name: 'My accounts' })).toBeInTheDocument()
    await expect.poll(() => screen.queryByText('Savings account')).toBeInTheDocument() // names come from /api/products
    const [current, savings] = cards()
    expect(within(current).getByText('Current account')).toBeInTheDocument()
    expect(within(current).getByLabelText('Account number')).toHaveTextContent('0077 8000 0000 0000 0000 4127')
    expect(within(current).getByLabelText('Balance')).toHaveTextContent(/^MAD\s1,234\.50$/)
    expect(within(current).getByText('Opened on 30 Nov 2026')).toBeInTheDocument()
    expect(within(savings).getByText('Closed')).toBeInTheDocument()
    expect(within(savings).getByText('Closed on 1 Dec 2026')).toBeInTheDocument()
  })

  it('shows the total of all accounts at the top, added up exactly', async () => {
    loggedInAs({}, [account({ balance: 0.1 }), account({ id: 42, productCode: 'SAVINGS', balance: 0.2 }), account({ id: 43, balance: 0, status: 'CLOSED' })])
    renderRoute('/')

    const total = await screen.findByRole('region', { name: 'Total balance' })
    expect(within(total).getByLabelText('Total in MAD')).toHaveTextContent(/^MAD\s0\.30$/)
    expect(within(total).getByText('2 open accounts')).toBeInTheDocument()
  })

  it("each open account card draws its balance over 90 days, ending on the card's balance", async () => {
    const asked: string[] = []
    loggedInAs({}, [account(), account({ id: 42, productCode: 'SAVINGS', balance: 0, status: 'CLOSED', closedAt: '2026-12-01T10:00:00Z' })])
    server.use(
      http.get('/api/accounts/:accountId/balance-history', ({ params, request }) => {
        asked.push(`${params.accountId}?${new URL(request.url).searchParams}`)
        return HttpResponse.json({
          accountId: 41,
          currency: 'MAD',
          days: [
            { date: '2026-11-30', balance: 500 },
            { date: '2026-12-01', balance: 2000 },
            { date: '2026-12-02', balance: 1234.5 },
          ],
        })
      }),
    )
    renderRoute('/')

    await expect.poll(() => cards().length).toBe(2)
    const [current, closed] = cards()
    const chart = await within(current).findByRole('region', { name: 'Balance over 90 days' })
    // The summary says what the line shows: its last point is the balance written on the card.
    expect(await within(chart).findByText(/^Today MAD\s1,234\.50; on 30 November 2026 MAD\s500\.00\./)).toBeInTheDocument()
    expect(within(chart).getByText(/Lowest MAD\s500\.00 \(30 November 2026\), highest MAD\s2,000\.00 \(1 December 2026\)\./)).toBeInTheDocument()
    expect(within(current).getByLabelText('Balance')).toHaveTextContent(/^MAD\s1,234\.50$/)
    // A closed account gets no chart, and its history is never asked for.
    expect(within(closed).queryByRole('region')).not.toBeInTheDocument()
    expect(asked).toEqual(['41?days=90'])
  })

  it('a chart that fails to load says so, and the card still shows its balance', async () => {
    loggedInAs({}, [account()])
    server.use(http.get('/api/accounts/41/balance-history', () => HttpResponse.json({ code: 'INTERNAL_ERROR', message: 'Boom', errors: [] }, { status: 500 })))
    renderRoute('/')

    await expect.poll(() => screen.queryByText('This chart could not be loaded. Try again later.')).toBeInTheDocument()
    expect(within(cards()[0]).getByLabelText('Balance')).toHaveTextContent(/^MAD\s1,234\.50$/)
  })

  it('a new verified customer opens an account and sees 0.00', async () => {
    let accounts: Account[] = []
    let body: unknown
    loggedInAs()
    server.use(
      http.get('/api/accounts/my', () => HttpResponse.json(accounts)),
      http.post('/api/accounts', async ({ request }) => {
        body = await request.json()
        const opened = account({ id: 50, accountNumber: '007780000000000000005019', productCode: 'SAVINGS', balance: 0 })
        accounts = [opened]
        return HttpResponse.json(opened, { status: 201 })
      }),
    )
    renderRoute('/')
    expect(await screen.findByText('You have no accounts yet.')).toBeInTheDocument()

    const form = await screen.findByRole('form', { name: 'Open an account' })
    await userEvent.click(within(form).getByRole('combobox', { name: 'Account type' }))
    await userEvent.click(screen.getByRole('option', { name: 'Savings account' }))
    await userEvent.click(within(form).getByRole('button', { name: 'Open the account' }))

    // The list is fetched again by itself (the mutation invalidates it): nothing else reloads it.
    await expect.poll(() => screen.queryByRole('list', { name: 'My accounts' })).toBeInTheDocument()
    expect(within(cards()[0]).getByLabelText('Balance')).toHaveTextContent(/^MAD\s0\.00$/)
    expect(body).toEqual({ productCode: 'SAVINGS' })
    expect(screen.getByRole('alert')).toHaveTextContent('Account 0077 8000 0000 0000 0000 5019 opened.')
  })

  it('the first offered product is chosen to start with', async () => {
    let body: unknown
    loggedInAs()
    server.use(
      http.post('/api/accounts', async ({ request }) => {
        body = await request.json()
        return HttpResponse.json(account({ balance: 0 }), { status: 201 })
      }),
    )
    renderRoute('/')

    const form = await screen.findByRole('form', { name: 'Open an account' })
    await userEvent.click(within(form).getByRole('button', { name: 'Open the account' }))

    await expect.poll(() => body).toEqual({ productCode: 'CURRENT' })
  })

  it("the bank's refusal (limit reached) shows next to the button", async () => {
    loggedInAs()
    server.use(
      http.post('/api/accounts', () =>
        HttpResponse.json({ code: 'CONFLICT', message: 'User has reached the account limit for this product', errors: [] }, { status: 409 }),
      ),
    )
    renderRoute('/')

    const form = await screen.findByRole('form', { name: 'Open an account' })
    await userEvent.click(within(form).getByRole('button', { name: 'Open the account' }))

    expect(await within(form).findByText(/You cannot open another account of this kind/)).toBeInTheDocument()
    expect(screen.queryByText('User has reached the account limit for this product')).not.toBeInTheDocument()
  })

  it('a customer whose identity is not confirmed gets no form, and is told why', async () => {
    loggedInAs({ kycStatus: 'PENDING' })
    renderRoute('/')

    expect(await screen.findByText(/once a bank employee has confirmed your identity/)).toBeInTheDocument()
    expect(screen.queryByRole('form', { name: 'Open an account' })).not.toBeInTheDocument()
  })

  it('says so when the accounts cannot be loaded', async () => {
    loggedInAs()
    server.use(http.get('/api/accounts/my', () => HttpResponse.json({ code: 'INTERNAL_ERROR', message: 'Boom', errors: [] }, { status: 500 })))
    renderRoute('/')

    expect(await screen.findByRole('status')).toHaveTextContent('Your accounts could not be loaded.')
  })
})

const page = <T,>(content: T[], totalElements = content.length) => ({ content, page: 0, size: 20, totalElements, totalPages: Math.ceil(totalElements / 20) })

describe('dashboard: money in and out per month (7B.9)', () => {
  // Each account answers with its own amounts, so bars under the wrong account would show.
  function summaries() {
    const asked: number[] = []
    server.use(
      http.get('/api/accounts/:accountId/monthly-summary', ({ params }) => {
        const id = Number(params.accountId)
        asked.push(id)
        return HttpResponse.json({ accountId: id, currency: 'MAD', months: [{ month: '2026-12', moneyIn: id * 100, moneyOut: id, postings: 2 }] })
      }),
    )
    return asked
  }
  const chart = () => screen.findByRole('region', { name: 'Money in and out per month' })

  it('shows the only account, with nothing to choose', async () => {
    loggedInAs({}, [account()])
    const asked = summaries()
    renderRoute('/')

    expect(await within(await chart()).findByText(/^December 2026 so far: MAD\s4,100\.00 in, MAD\s41\.00 out\.$/)).toBeInTheDocument()
    expect(within(await chart()).queryByRole('combobox')).not.toBeInTheDocument()
    expect(asked).toEqual([41])
  })

  it('starts with the first open account, and another one can be chosen', async () => {
    loggedInAs({}, [
      account({ id: 40, accountNumber: '007780000000000000004030', status: 'CLOSED', closedAt: '2026-12-01T10:00:00Z' }),
      account(),
      account({ id: 42, accountNumber: '007780000000000000004224', productCode: 'SAVINGS' }),
    ])
    const asked = summaries()
    renderRoute('/')

    const region = await chart()
    expect(await within(region).findByText(/so far: MAD\s4,100\.00 in/)).toBeInTheDocument()
    expect(asked).toEqual([41]) // one account at a time, not all of them added up

    await userEvent.click(within(region).getByRole('combobox', { name: 'Account' }))
    expect(screen.getAllByRole('option').map((o) => o.textContent)).toEqual(['Current account …4030 (closed)', 'Current account …4127', 'Savings account …4224'])
    await userEvent.click(screen.getByRole('option', { name: 'Savings account …4224' }))

    // The first account's amounts must not stand under the second one's name while it loads.
    expect(within(region).queryByText(/MAD\s4,100\.00/)).not.toBeInTheDocument()
    expect(await within(region).findByText(/so far: MAD\s4,200\.00 in, MAD\s42\.00 out/)).toBeInTheDocument()
    expect(asked).toEqual([41, 42])
  })
})

describe('dashboard: latest transfers (7B.9)', () => {
  const transfer = (id: number, partial: Partial<Transfer> = {}): Transfer => ({
    id,
    reference: `ref-${id}`,
    status: 'COMPLETED',
    fromAccountId: 41,
    amount: 250.5,
    currency: 'MAD',
    description: `Payment ${id}`,
    holdReason: null,
    holdExpiresAt: null,
    failureCode: null,
    createdAt: '2026-12-12T10:00:00Z',
    completedAt: null,
    ...partial,
  })

  it('lists the newest five with their status, each linked to its details, and a way to the rest', async () => {
    loggedInAs({}, [account()])
    let asked = ''
    server.use(
      http.get('/api/transfers/my', ({ request }) => {
        asked = new URL(request.url).search
        return HttpResponse.json(page([transfer(9, { status: 'ON_HOLD' }), transfer(8), transfer(7, { status: 'FAILED' }), transfer(6), transfer(5)], 9))
      }),
    )
    renderRoute('/')

    const table = await screen.findByRole('table', { name: 'Latest transfers' })
    const rows = within(table).getAllByRole('row').slice(1) // without the header
    expect(rows).toHaveLength(5)
    expect(within(rows[0]).getByRole('link', { name: 'Payment 9' })).toHaveAttribute('href', '/transfers/9')
    expect(within(rows[0]).getByText('On hold')).toBeInTheDocument()
    expect(within(rows[1]).getByText('Sent')).toBeInTheDocument()
    expect(within(rows[2]).getByText('Not sent')).toBeInTheDocument()
    expect(asked).toBe('?page=0&size=5')
    expect(screen.getByRole('link', { name: 'See all 9' })).toHaveAttribute('href', '/transfers')
  })

  it('says so when none was sent yet', async () => {
    loggedInAs({}, [account()])
    renderRoute('/')

    expect(await screen.findByText('You have not sent any transfer yet.')).toBeInTheDocument()
    expect(screen.queryByRole('link', { name: /^See all/ })).not.toBeInTheDocument()
  })

  it('a customer without an account sees neither the chart nor the list', async () => {
    loggedInAs()
    renderRoute('/')

    expect(await screen.findByText('You have no accounts yet.')).toBeInTheDocument()
    expect(screen.queryByRole('heading', { name: 'Latest transfers' })).not.toBeInTheDocument()
    expect(screen.queryByRole('region', { name: 'Money in and out per month' })).not.toBeInTheDocument()
  })
})

describe('dashboard: "Was this you?" banner (7B.9)', () => {
  const alert = (id: number, partial: Partial<CustomerAlert> = {}): CustomerAlert => ({
    id,
    transferReference: `ref-${id}`,
    severity: 'MEDIUM',
    status: 'OPEN',
    customerResponse: null,
    createdAt: '2026-12-12T10:00:00Z',
    resolvedAt: null,
    ...partial,
  })

  it('counts only the alerts that still wait for the customer', async () => {
    loggedInAs({}, [account()])
    server.use(
      http.get('/api/fraud/alerts/my', () =>
        HttpResponse.json(
          page([
            alert(1),
            alert(2, { status: 'INVESTIGATING' }),
            alert(3, { customerResponse: 'CONFIRMED_BY_CUSTOMER' }), // answered, the bank still checks
            alert(4, { status: 'FALSE_POSITIVE', resolvedAt: '2026-12-13T10:00:00Z' }), // decided without an answer
          ]),
        ),
      ),
    )
    renderRoute('/')

    expect(await screen.findByRole('alert')).toHaveTextContent('2 of your transfers looked unusual. Were they you?')
  })

  it('leads to the question, and is gone once it is answered', async () => {
    loggedInAs({}, [account()])
    let current = alert(1)
    server.use(
      http.get('/api/fraud/alerts/my', () => HttpResponse.json(page([current]))),
      http.put('/api/fraud/alerts/1/customer-response', () => {
        current = { ...current, customerResponse: 'CONFIRMED_BY_CUSTOMER' }
        return HttpResponse.json(current)
      }),
    )
    renderRoute('/')

    const banner = await screen.findByRole('alert')
    expect(banner).toHaveTextContent('One of your transfers looked unusual. Was this you?')
    await userEvent.click(within(banner).getByRole('link', { name: 'Answer' }))

    await userEvent.click(await screen.findByRole('button', { name: 'Yes, it was me' }))
    await userEvent.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Yes, it was me' }))
    expect(await screen.findByText('You said this transfer was yours.')).toBeInTheDocument()

    await expect.poll(() => screen.queryByRole('dialog')).toBeNull() // it fades out, and hides the page meanwhile
    await userEvent.click(screen.getByRole('link', { name: /My accounts/ }))
    expect(await screen.findByRole('heading', { level: 1, name: 'My accounts' })).toBeInTheDocument()
    // Wait for the rest of the page, so "no banner" isn't only "not yet".
    expect(await screen.findByText('You have not sent any transfer yet.')).toBeInTheDocument()
    expect(screen.queryByText(/looked unusual/)).not.toBeInTheDocument()
  })

  it('an alert raised since the last visit shows when the home page opens again', async () => {
    loggedInAs({}, [account()])
    let alerts: CustomerAlert[] = []
    server.use(http.get('/api/fraud/alerts/my', () => HttpResponse.json(page(alerts))))
    renderRoute('/')
    expect(await screen.findByText('You have not sent any transfer yet.')).toBeInTheDocument()
    expect(screen.queryByText(/looked unusual/)).not.toBeInTheDocument()

    await userEvent.click(screen.getByRole('link', { name: 'My transfers' }))
    expect(await screen.findByRole('heading', { level: 1, name: 'My transfers' })).toBeInTheDocument()
    alerts = [alert(1)]
    await userEvent.click(screen.getByRole('link', { name: /My accounts/ }))

    expect(await screen.findByText('One of your transfers looked unusual. Was this you?')).toBeInTheDocument()
  })
})

describe('home page for others', () => {
  it('staff get a way to the back office', async () => {
    server.use(http.post('/auth/refresh', () => HttpResponse.json(authResponse({ role: 'EMPLOYEE' }))))
    renderRoute('/')

    expect(await screen.findByRole('link', { name: 'Go to the back office' })).toHaveAttribute('href', '/back-office')
  })

  it('a visitor is offered to log in or open an account', async () => {
    renderRoute('/')

    const main = screen.getByRole('main')
    expect(await within(main).findByRole('link', { name: 'Log in' })).toHaveAttribute('href', '/login')
    expect(within(main).getByRole('link', { name: 'Open an account' })).toHaveAttribute('href', '/signup')
  })
})
