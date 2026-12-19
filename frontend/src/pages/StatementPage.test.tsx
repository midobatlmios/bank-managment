import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { describe, expect, it } from 'vitest'
import type { Account, StatementLine } from '../features/accounts/accountsApi'
import { authResponse, productsHandler } from '../test/data'
import { renderRoute } from '../test/renderRoute'
import { server } from '../test/server'

const account: Account = {
  id: 41,
  accountNumber: '007780000000000000004127',
  ownerUserId: 7,
  ownerDisplayName: 'Amina Benali',
  productCode: 'CURRENT',
  currency: 'MAD',
  balance: 4500,
  overdraftLimit: 1000,
  dailyTransferLimit: 20000,
  perTransferLimit: 10000,
  status: 'ACTIVE',
  openedAt: '2026-11-01T09:00:00Z',
  closedAt: null,
  frozen: false,
}

// 45 lines, newest first: line n is a 100.00 deposit, its balance n × 100.00.
const allLines: StatementLine[] = Array.from({ length: 45 }, (_, i) => {
  const n = 45 - i
  return {
    postingId: n,
    createdAt: new Date(Date.UTC(2026, 10, 1, 12) + n * 3_600_000).toISOString(),
    entryType: 'DEPOSIT',
    direction: 'CREDIT',
    amount: 100,
    balanceAfter: n * 100,
    currency: 'MAD',
    description: `Cash deposit ${n}`,
    reference: `ref-${n}`,
  }
})

interface Asked {
  page: string | null
  size: string | null
  from: string | null
  to: string | null
}

// The statement API, with paging done the server's way. Records what each request asked for.
function statementApi(lines = allLines, totalPagesOverride?: number) {
  const asked: Asked[] = []
  server.use(
    http.post('/auth/refresh', () => HttpResponse.json(authResponse())),
    http.get('/api/accounts/41', () => HttpResponse.json(account)),
    http.get('/api/accounts/41/statement', ({ request }) => {
      const q = new URL(request.url).searchParams
      asked.push({ page: q.get('page'), size: q.get('size'), from: q.get('from'), to: q.get('to') })
      const page = Number(q.get('page'))
      const size = Number(q.get('size'))
      return HttpResponse.json({
        content: lines.slice(page * size, page * size + size),
        page,
        size,
        totalElements: lines.length,
        totalPages: totalPagesOverride ?? Math.ceil(lines.length / size),
      })
    }),
    productsHandler(),
  )
  return asked
}

const rows = () => within(screen.getByRole('table', { name: 'Transactions' })).getAllByRole('row').slice(1) // minus the header
const pager = () => screen.getByRole('navigation', { name: 'Statement pages' })

describe('statement', () => {
  it('shows the lines with signed amounts and the balance after each', async () => {
    statementApi([
      { ...allLines[0], postingId: 2, direction: 'DEBIT', amount: 250.5, balanceAfter: 4249.5, entryType: 'TRANSFER', description: 'Transfer to Karim' },
      { ...allLines[1], postingId: 1, amount: 4500, balanceAfter: 4500, description: 'Cash deposit' },
    ])
    renderRoute('/accounts/41')

    expect(await screen.findByRole('table', { name: 'Transactions' })).toBeInTheDocument()
    const [transfer, deposit] = rows()
    expect(within(transfer).getByText('Transfer to Karim')).toBeInTheDocument()
    expect(within(transfer).getByText('Transfer')).toBeInTheDocument()
    expect(within(transfer).getAllByRole('cell')[2]).toHaveTextContent(/^-MAD\s250\.50$/)
    expect(within(transfer).getAllByRole('cell')[3]).toHaveTextContent(/^MAD\s4,249\.50$/)
    expect(within(deposit).getAllByRole('cell')[2]).toHaveTextContent(/^\+MAD\s4,500\.00$/)
    expect(await screen.findByText(/0077 8000 0000 0000 0000 4127/)).toBeInTheDocument()
    expect(screen.queryByRole('navigation', { name: 'Statement pages' })).not.toBeInTheDocument() // one page: no pager
  })

  it("shows the account's balance over 90 days above the lines, like its dashboard card", async () => {
    statementApi()
    server.use(
      http.get('/api/accounts/41/balance-history', () =>
        HttpResponse.json({ accountId: 41, currency: 'MAD', days: [{ date: '2026-11-01', balance: 0 }, { date: '2026-12-02', balance: 4500 }] }),
      ),
    )
    renderRoute('/accounts/41')

    const chart = await screen.findByRole('region', { name: 'Balance over 90 days' })
    expect(await within(chart).findByText(/^Today MAD\s4,500\.00; on 1 November 2026 MAD\s0\.00\./)).toBeInTheDocument()
  })

  it("has as many pages as the API's totalPages, and asks for the one clicked", async () => {
    const asked = statementApi()
    const { router } = renderRoute('/accounts/41')

    await screen.findByRole('table', { name: 'Transactions' })
    expect(within(pager()).getAllByRole('button', { name: /page \d+$/i }).map((b) => b.textContent)).toEqual(['1', '2', '3'])
    expect(screen.getByText('Page 1 of 3 · 45 transactions')).toBeInTheDocument()
    expect(asked[0]).toEqual({ page: '0', size: '20', from: null, to: null })

    await userEvent.click(within(pager()).getByRole('button', { name: 'Go to page 3' }))

    await expect.poll(() => screen.queryByText('Cash deposit 5')).toBeInTheDocument() // 45 − 40
    expect(rows()).toHaveLength(5)
    expect(asked.at(-1)?.page).toBe('2') // the API counts from 0
    expect(router.state.location.search).toBe('?page=3')
    expect(screen.getByText('Page 3 of 3 · 45 transactions')).toBeInTheDocument()
  })

  it('trusts the API, not its own sum: totalPages 4 gives 4 pages', async () => {
    statementApi(allLines, 4)
    renderRoute('/accounts/41')

    await screen.findByRole('table', { name: 'Transactions' })
    expect(within(pager()).getByRole('button', { name: 'Go to page 4' })).toBeInTheDocument()
  })

  it('opens on the page in the address, and a page past the end goes to the last one', async () => {
    const asked = statementApi()
    const { router } = renderRoute('/accounts/41?page=9')

    await expect.poll(() => router.state.location.search).toBe('?page=3')
    await expect.poll(() => screen.queryByText('Cash deposit 1')).toBeInTheDocument()
    expect(asked.map((a) => a.page)).toEqual(['8', '2'])
  })

  it('filters by date and starts again at page 1', async () => {
    const asked = statementApi()
    const { router } = renderRoute('/accounts/41?page=2')
    await screen.findByRole('table', { name: 'Transactions' })
    const filter = screen.getByRole('form', { name: 'Filter by date' })

    await userEvent.type(within(filter).getByLabelText('From'), '2026-11-01')
    await userEvent.type(within(filter).getByLabelText('To'), '2026-11-30')
    await userEvent.click(within(filter).getByRole('button', { name: 'Show' }))

    await expect.poll(() => asked.at(-1)).toEqual({ page: '0', size: '20', from: '2026-11-01', to: '2026-11-30' })
    expect(router.state.location.search).toBe('?from=2026-11-01&to=2026-11-30')

    // The filter starts afresh from the new address, so look it up again.
    const newFilter = screen.getByRole('form', { name: 'Filter by date' })
    expect(within(newFilter).getByLabelText('From')).toHaveValue('2026-11-01')
    await userEvent.click(within(newFilter).getByRole('button', { name: 'Clear the dates' }))
    await expect.poll(() => asked.at(-1)).toEqual({ page: '0', size: '20', from: null, to: null })
  })

  it('"To" before "From" is refused before asking', async () => {
    const asked = statementApi()
    renderRoute('/accounts/41')
    await screen.findByRole('table', { name: 'Transactions' })
    const filter = screen.getByRole('form', { name: 'Filter by date' })

    await userEvent.type(within(filter).getByLabelText('From'), '2026-12-10')
    await userEvent.type(within(filter).getByLabelText('To'), '2026-12-01')

    expect(within(filter).getByText('Must be on or after "From".')).toBeInTheDocument()
    expect(within(filter).getByRole('button', { name: 'Show' })).toBeDisabled()
    expect(asked).toHaveLength(1)
  })

  it('says so when there is nothing to show', async () => {
    statementApi([])
    renderRoute('/accounts/41?from=2026-01-01&to=2026-01-31')

    expect(await screen.findByText('No transactions in this period.')).toBeInTheDocument()
  })

  it('a strange account id is the 404 page, with no request', async () => {
    const asked = statementApi()
    renderRoute('/accounts/abc')

    expect(await screen.findByRole('heading', { name: 'Page not found' })).toBeInTheDocument()
    expect(asked).toHaveLength(0)
  })

  it('is reached from the dashboard', async () => {
    statementApi()
    server.use(http.get('/api/accounts/my', () => HttpResponse.json([account])))
    const { router } = renderRoute('/')

    // Three answers in a row (refresh, accounts, products): more than the default 1 s on a cold run.
    await userEvent.click(await screen.findByRole('link', { name: /^Statement of/ }, { timeout: 3000 }))

    expect(router.state.location.pathname).toBe('/accounts/41')
  })
})
