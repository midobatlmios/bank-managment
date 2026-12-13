import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { describe, expect, it } from 'vitest'
import type { User } from '../features/auth/authSlice'
import type { AccountSearchResult } from '../features/accounts/accountsApi'
import type { StaffUser, UserSearch } from '../features/users/usersApi'
import { authResponse, productsHandler } from '../test/data'
import { renderRoute } from '../test/renderRoute'
import { server } from '../test/server'

function person(id: number, firstName: string, more: Partial<StaffUser> = {}): StaffUser {
  return {
    id,
    email: `${firstName.toLowerCase()}.benali@example.com`,
    firstName,
    lastName: 'Benali',
    phone: '+212600000001',
    dateOfBirth: '1990-03-15',
    nationalId: '******56',
    language: 'FR',
    role: 'CUSTOMER',
    status: 'ACTIVE',
    kycStatus: 'VERIFIED',
    kycNote: null,
    kycReviewedBy: 15,
    kycReviewedAt: '2026-12-10T10:00:00Z',
    failedLoginAttempts: 0,
    lockedUntil: null,
    lastLoginAt: null,
    mustChangePassword: false,
    createdAt: '2026-12-10T09:00:00Z',
    updatedAt: '2026-12-10T10:00:00Z',
    ...more,
  }
}

const sara = person(41, 'Sara')
const omar = person(42, 'Omar', { kycStatus: 'PENDING', kycReviewedBy: null, kycReviewedAt: null })

function account(id: number, ownerUserId: number, productCode: string): AccountSearchResult {
  return {
    id,
    accountNumber: `12700100000000000000${id}`.slice(-24).padStart(24, '1'),
    ownerUserId,
    ownerDisplayName: 'Sara B.',
    productCode,
    currency: 'MAD',
    balance: 0,
    status: 'ACTIVE',
    frozen: false,
    openedAt: '2026-12-11T10:00:00Z',
  }
}

/**
 * auth-service (users) and the ledger (accounts) as the staff screens use them. The user search
 * looks for the text inside email, names and phone, like the server; opening an account adds
 * it to the owner's list; a second account of a product is 409, like the product's limit.
 */
function bankApi(role: User['role'], users: StaffUser[], accounts: AccountSearchResult[] = []) {
  const stored = [...accounts]
  const searches: UserSearch[] = []
  const accountSearches: unknown[] = []
  const opened: { userId: number; body: unknown }[] = []
  server.use(
    http.post('/auth/refresh', () => HttpResponse.json(authResponse({ role }))),
    http.post('/api/users/search', async ({ request }) => {
      const search = (await request.json()) as UserSearch
      searches.push(search)
      const text = search.query?.toLowerCase()
      const found = users.filter(
        (u) => u.role === search.role && (!text || [u.email, u.firstName, u.lastName, u.phone].some((f) => f.toLowerCase().includes(text))),
      )
      return HttpResponse.json({ content: found, page: 0, size: 20, totalElements: found.length, totalPages: found.length ? 1 : 0 })
    }),
    http.get('/api/users/:id', ({ params }) => {
      const user = users.find((u) => u.id === Number(params.id))
      return user ? HttpResponse.json(user) : HttpResponse.json({ code: 'NOT_FOUND', message: 'User not found', errors: [] }, { status: 404 })
    }),
    http.post('/api/accounts/search', async ({ request }) => {
      const body = (await request.json()) as { ownerUserId: number }
      accountSearches.push(body)
      const found = stored.filter((a) => a.ownerUserId === body.ownerUserId)
      return HttpResponse.json({ content: found, page: 0, size: 100, totalElements: found.length, totalPages: found.length ? 1 : 0 })
    }),
    http.post('/api/accounts/for-user/:userId', async ({ params, request }) => {
      const userId = Number(params.userId)
      const body = (await request.json()) as { productCode: string }
      opened.push({ userId, body })
      if (stored.some((a) => a.ownerUserId === userId && a.productCode === body.productCode)) {
        return HttpResponse.json({ code: 'CONFLICT', message: 'User has reached the account limit for this product', errors: [] }, { status: 409 })
      }
      const created = account(900 + stored.length, userId, body.productCode)
      stored.push(created)
      return HttpResponse.json({ ...created, overdraftLimit: 0, dailyTransferLimit: 5000, perTransferLimit: 2000, closedAt: null }, { status: 201 })
    }),
    productsHandler(),
  )
  return { searches, accountSearches, opened, stored }
}

const main = () => within(screen.getByRole('main'))
const accountRows = async (name: string) => within(await screen.findByRole('table', { name: `Accounts of ${name}` })).getAllByRole('row').slice(1)

describe('customer search', () => {
  it('an employee finds a customer by email and opens an account for them', async () => {
    const { searches, opened } = bankApi('EMPLOYEE', [sara, omar])
    const { router } = renderRoute('/back-office/customers')

    await userEvent.type(await screen.findByLabelText('Email, name or phone'), '  sara.benali@example  ')
    await userEvent.click(screen.getByRole('button', { name: 'Search' }))

    expect(router.state.location.search).toBe('?q=sara.benali%40example')
    await expect.poll(() => searches.at(-1)).toEqual({ query: 'sara.benali@example', role: 'CUSTOMER', sortBy: 'createdAt', direction: 'DESC', page: 0, size: 20 })
    const results = await screen.findByRole('table', { name: 'Customers found' })
    expect(within(results).getAllByRole('row')).toHaveLength(2) // the header and Sara
    expect(screen.getByText('1 customer matching "sara.benali@example"')).toBeInTheDocument()

    await userEvent.click(within(results).getByRole('link', { name: 'Sara Benali' }))
    expect(router.state.location.pathname).toBe('/back-office/customers/41')
    expect(await main().findByRole('heading', { level: 1, name: 'Sara Benali' })).toBeInTheDocument()
    expect(await main().findByText('No account yet.')).toBeInTheDocument()

    const form = screen.getByRole('form', { name: 'Open an account for this customer' })
    await userEvent.click(within(form).getByRole('button', { name: 'Open the account' }))

    expect(opened).toEqual([{ userId: 41, body: { productCode: 'CURRENT' } }])
    // The list is fetched again by itself (cache tag): the new account shows at 0.00.
    const rows = await accountRows('Sara Benali')
    expect(rows).toHaveLength(1)
    expect(rows[0]).toHaveTextContent('Current account')
    expect(rows[0]).toHaveTextContent(/MAD\s0\.00/)
    expect(await screen.findByText(/^Account .* opened for Sara Benali\.$/)).toBeInTheDocument()
    // The cash desk (7.24) is one click away, with the number filled in.
    const number = within(rows[0]).getAllByRole('link')[0].textContent!.replace(/\s/g, '')
    expect(within(rows[0]).getByRole('link', { name: 'Cash desk' })).toHaveAttribute('href', `/back-office/cash?account=${number}`)
  })

  it('without text, lists every customer; one letter is refused before asking', async () => {
    const { searches } = bankApi('EMPLOYEE', [sara, omar])
    renderRoute('/back-office/customers')

    expect(await screen.findByText('2 customers')).toBeInTheDocument()
    expect(searches[0]).toEqual({ role: 'CUSTOMER', sortBy: 'createdAt', direction: 'DESC', page: 0, size: 20 })

    await userEvent.type(screen.getByLabelText('Email, name or phone'), 's')
    await userEvent.click(screen.getByRole('button', { name: 'Search' }))

    expect(screen.getByText(/Type at least 2 characters/)).toBeInTheDocument()
    expect(searches).toHaveLength(1)
  })

  it('says when nothing matches', async () => {
    bankApi('EMPLOYEE', [sara])
    renderRoute('/back-office/customers?q=nobody')

    expect(await screen.findByText('No customer matches "nobody".')).toBeInTheDocument()
    expect(screen.getByLabelText('Email, name or phone')).toHaveValue('nobody') // the box shows the search in the address
  })
})

describe('customer page', () => {
  it("lists the customer's accounts, asked by owner, with links to their statements", async () => {
    const { accountSearches } = bankApi('EMPLOYEE', [sara], [{ ...account(810, 41, 'SAVINGS'), balance: 1234.5, frozen: true }])
    renderRoute('/back-office/customers/41')

    const [row] = await accountRows('Sara Benali')
    expect(row).toHaveTextContent('Savings account')
    expect(row).toHaveTextContent(/MAD\s1,234\.50/)
    expect(row).toHaveTextContent('Frozen')
    expect(within(row!).getAllByRole('link')[0]).toHaveAttribute('href', '/accounts/810')
    expect(within(row!).getByRole('link', { name: 'Cash desk' })).toHaveAttribute('href', '/back-office/cash?account=112700100000000000000810')
    expect(accountSearches).toEqual([{ ownerUserId: 41, sortBy: 'openedAt', direction: 'ASC', size: 100 }])
  })

  it("a refusal from the ledger shows the server's words next to the button", async () => {
    bankApi('EMPLOYEE', [sara], [account(810, 41, 'CURRENT')])
    renderRoute('/back-office/customers/41')

    const form = await screen.findByRole('form', { name: 'Open an account for this customer' })
    await userEvent.click(within(form).getByRole('button', { name: 'Open the account' }))

    expect(await within(form).findByText('User has reached the account limit for this product')).toBeInTheDocument()
  })

  it('an admin sees the accounts but cannot open one (the API is EMPLOYEE only)', async () => {
    bankApi('ADMIN', [sara], [account(810, 41, 'CURRENT')])
    renderRoute('/back-office/customers/41')

    expect(await accountRows('Sara Benali')).toHaveLength(1)
    expect(screen.queryByRole('form', { name: 'Open an account for this customer' })).not.toBeInTheDocument()
  })

  it('KYC not verified: no account form, and the KYC review opens from here', async () => {
    bankApi('EMPLOYEE', [omar])
    renderRoute('/back-office/customers/42')

    expect(await screen.findByText("An account can be opened once the customer's KYC is verified.")).toBeInTheDocument()
    expect(screen.queryByRole('form', { name: 'Open an account for this customer' })).not.toBeInTheDocument()

    await userEvent.click(screen.getByRole('button', { name: 'Review KYC' }))
    expect(await screen.findByRole('dialog', { name: 'KYC review: Omar Benali' })).toBeInTheDocument()
  })

  it('an unknown user: "Customer not found"', async () => {
    bankApi('EMPLOYEE', [sara])
    renderRoute('/back-office/customers/999')

    expect(await main().findByRole('heading', { name: 'Customer not found' })).toBeInTheDocument()
  })

  it('from a statement, staff go back to the customer, not to "/"', async () => {
    bankApi('EMPLOYEE', [sara])
    server.use(
      http.get('/api/accounts/810', () =>
        HttpResponse.json({ ...account(810, 41, 'CURRENT'), overdraftLimit: 0, dailyTransferLimit: 5000, perTransferLimit: 2000, closedAt: null }),
      ),
      http.get('/api/accounts/810/statement', () => HttpResponse.json({ content: [], page: 0, size: 20, totalElements: 0, totalPages: 0 })),
    )
    renderRoute('/accounts/810')

    await expect.poll(() => screen.queryByRole('link', { name: '← Customer' })?.getAttribute('href')).toBe('/back-office/customers/41')
    expect(screen.queryByRole('link', { name: '← My accounts' })).not.toBeInTheDocument()
  })
})
