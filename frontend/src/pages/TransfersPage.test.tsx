import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { describe, expect, it } from 'vitest'
import type { Account } from '../features/accounts/accountsApi'
import type { Transfer } from '../features/transfers/transfersApi'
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

const base: Transfer = {
  id: 1,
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

// 45 transfers, newest first: transfer n is "Payment n".
const many: Transfer[] = Array.from({ length: 45 }, (_, i) => {
  const n = 45 - i
  return { ...base, id: n, description: `Payment ${n}`, createdAt: new Date(Date.UTC(2026, 11, 1, 12) + n * 3_600_000).toISOString() }
})

type Asked = Record<'page' | 'size' | 'status' | 'from' | 'to', string | null>

// GET /api/transfers/my, paged the server's way. Records what each request asked for.
function transfersApi(transfers = many) {
  const asked: Asked[] = []
  server.use(
    http.post('/auth/refresh', () => HttpResponse.json(authResponse())),
    http.get('/api/accounts/my', () => HttpResponse.json([account])),
    http.get('/api/transfers/my', ({ request }) => {
      const q = new URL(request.url).searchParams
      asked.push({ page: q.get('page'), size: q.get('size'), status: q.get('status'), from: q.get('from'), to: q.get('to') })
      const page = Number(q.get('page'))
      const size = Number(q.get('size'))
      const status = q.get('status')
      const found = status ? transfers.filter((t) => t.status === status) : transfers
      return HttpResponse.json({
        content: found.slice(page * size, page * size + size),
        page,
        size,
        totalElements: found.length,
        totalPages: Math.ceil(found.length / size),
      })
    }),
    productsHandler(),
  )
  return asked
}

const table = () => screen.findByRole('table', { name: 'Transfers' })
const rows = () => within(screen.getByRole('table', { name: 'Transfers' })).getAllByRole('row').slice(1) // minus the header

describe('transfer list', () => {
  it('shows each transfer with its account, amount and status in words, and links to its details', async () => {
    transfersApi([
      { ...base, id: 3, status: 'ON_HOLD', holdReason: 'FRAUD_REVIEW', completedAt: null, description: 'New laptop' },
      { ...base, id: 2, status: 'CANCELLED', failureCode: 'CANCELLED', completedAt: null, description: null },
      { ...base, id: 1 },
    ])
    renderRoute('/transfers')

    await table()
    const [held, cancelled, sent] = rows()
    expect(within(held).getByText('On hold')).toBeInTheDocument()
    expect(within(held).getByText('0077 8000 0000 0000 0000 4127')).toBeInTheDocument()
    expect(within(held).getAllByRole('cell')[3]).toHaveTextContent(/^MAD\s250\.50$/)
    expect(within(held).getByRole('link', { name: 'New laptop' })).toHaveAttribute('href', '/transfers/3')
    expect(within(cancelled).getByText('Cancelled')).toBeInTheDocument()
    expect(within(cancelled).getByRole('link', { name: 'Transfer' })).toHaveAttribute('href', '/transfers/2') // no description
    expect(within(sent).getByText('Sent')).toBeInTheDocument()
  })

  it('is reached from the dashboard', async () => {
    transfersApi()
    const { router } = renderRoute('/')

    await userEvent.click(await screen.findByRole('link', { name: 'My transfers' }))

    expect(router.state.location.pathname).toBe('/transfers')
    expect(await table()).toBeInTheDocument()
  })

  it("has as many pages as the API's totalPages, and asks for the one clicked", async () => {
    const asked = transfersApi()
    const { router } = renderRoute('/transfers')

    await table()
    expect(screen.getByText('Page 1 of 3 · 45 transfers')).toBeInTheDocument()
    expect(asked[0]).toEqual({ page: '0', size: '20', status: null, from: null, to: null })

    await userEvent.click(within(screen.getByRole('navigation', { name: 'Transfer pages' })).getByRole('button', { name: 'Go to page 3' }))

    await expect.poll(() => screen.queryByText('Payment 5')).toBeInTheDocument() // 45 − 40
    expect(rows()).toHaveLength(5)
    expect(asked.at(-1)?.page).toBe('2') // the API counts from 0
    expect(router.state.location.search).toBe('?page=3')
  })

  it('filters by status: the server is asked, the address keeps it, and the list starts at page 1', async () => {
    const asked = transfersApi([...many.slice(0, 44), { ...many[44], status: 'ON_HOLD', description: 'The held one' }])
    const { router } = renderRoute('/transfers?page=2')

    await table()
    await userEvent.click(screen.getByRole('combobox', { name: 'Status' }))
    await userEvent.click(screen.getByRole('option', { name: 'On hold' }))

    await expect.poll(() => screen.queryByText('The held one')).toBeInTheDocument()
    expect(rows()).toHaveLength(1)
    expect(asked.at(-1)).toMatchObject({ page: '0', status: 'ON_HOLD' })
    expect(router.state.location.search).toBe('?status=ON_HOLD')

    // "All" removes the filter again.
    await userEvent.click(screen.getByRole('combobox', { name: 'Status' }))
    await userEvent.click(screen.getByRole('option', { name: 'All' }))
    await expect.poll(() => router.state.location.search).toBe('')
    expect(asked.at(-1)?.status).toBeNull()
  })

  it('keeps the status when dates are applied, and says when nothing matches', async () => {
    const asked = transfersApi([])
    renderRoute('/transfers?status=EXPIRED')

    expect(await screen.findByText('No transfers match these filters.')).toBeInTheDocument()
    await userEvent.type(screen.getByLabelText('From'), '2026-12-01')
    await userEvent.click(screen.getByRole('button', { name: 'Show' }))

    await expect.poll(() => asked.at(-1)).toMatchObject({ status: 'EXPIRED', from: '2026-12-01', to: null })
  })

  it('ignores a status in the address that the bank does not have', async () => {
    const asked = transfersApi()
    renderRoute('/transfers?status=PAID')

    await table()
    expect(asked[0].status).toBeNull()
  })
})
