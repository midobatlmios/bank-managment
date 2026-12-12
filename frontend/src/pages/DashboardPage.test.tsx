import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { describe, expect, it } from 'vitest'
import type { Account } from '../features/accounts/accountsApi'
import type { User } from '../features/auth/authSlice'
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
