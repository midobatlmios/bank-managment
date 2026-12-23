import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { describe, expect, it } from 'vitest'
import type { CustomerAlert } from '../features/fraud/alertsApi'
import type { Transfer } from '../features/transfers/transfersApi'
import { authResponse } from '../test/data'
import { renderRoute } from '../test/renderRoute'
import { server } from '../test/server'

// Task 7B.12: the addresses the notifications carry (DESIGN §10) open a real page.

const REFERENCE = '3f2c9a1e-7d4b-4c55-9a51-0d6c1b2e8f10'
const SOMEONE_ELSES = '11111111-2222-4333-8444-555555555555'

const transfer: Transfer = {
  id: 77, reference: REFERENCE, status: 'COMPLETED', fromAccountId: 41, amount: 2500, currency: 'MAD', description: 'New laptop',
  holdReason: null, holdExpiresAt: null, failureCode: null, createdAt: '2026-12-12T10:00:00Z', completedAt: '2026-12-12T10:00:00Z',
}

const main = () => within(screen.getByRole('main'))

describe('transfer links', () => {
  function bank() {
    const byId = { calls: 0 }
    server.use(
      http.post('/auth/refresh', () => HttpResponse.json(authResponse())),
      http.get('/api/accounts/my', () => HttpResponse.json([])),
      http.get('/api/transfers/by-reference/:reference', ({ params }) =>
        params.reference === REFERENCE
          ? HttpResponse.json(transfer)
          : HttpResponse.json({ code: 'NOT_FOUND', message: 'Transfer not found', errors: [] }, { status: 404 }),
      ),
      http.get('/api/transfers/77', () => (byId.calls++, HttpResponse.json(transfer))),
    )
    return byId
  }

  it.each([
    ['the link', `/transfers/ref/${REFERENCE}`],
    ['the link of an older notification', `/transfers/${REFERENCE}`],
  ])('%s opens the transfer, asked for once', async (_name, link) => {
    const byId = bank()
    const { router } = renderRoute(link)

    expect(await main().findByText('New laptop')).toBeInTheDocument()
    expect(router.state.location.pathname).toBe('/transfers/77')
    expect(byId.calls).toBe(0) // the answer by reference is the same transfer
  })

  it("someone else's reference is the 404 page, with no extra message", async () => {
    bank()
    const { router } = renderRoute(`/transfers/ref/${SOMEONE_ELSES}`)

    expect(await main().findByRole('heading', { name: /not found/i })).toBeInTheDocument()
    expect(router.state.location.pathname).toBe(`/transfers/ref/${SOMEONE_ELSES}`)
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })
})

describe('alert links', () => {
  // 25 alerts, newest first (ids 25 to 1), one per day: with 20 to a page, alert 3 is on page 2.
  const all: CustomerAlert[] = Array.from({ length: 25 }, (_, i) => ({
    id: 25 - i,
    transferReference: REFERENCE,
    severity: 'MEDIUM',
    status: 'OPEN',
    customerResponse: null,
    createdAt: `2026-11-${String(25 - i).padStart(2, '0')}T10:00:00Z`,
    resolvedAt: null,
  }))
  function fraud() {
    server.use(
      http.post('/auth/refresh', () => HttpResponse.json(authResponse())),
      http.get('/api/fraud/alerts/my', ({ request }) => {
        const params = new URL(request.url).searchParams
        const [page, size] = [Number(params.get('page')), Number(params.get('size'))]
        return HttpResponse.json({ content: all.slice(page * size, (page + 1) * size), page, size, totalElements: 25, totalPages: Math.ceil(25 / size) })
      }),
    )
  }
  const marked = () => screen.queryAllByRole('listitem', { current: true }).map((li) => li.getAttribute('aria-label'))

  it('opens the page of the list that holds the alert, with only that one marked', async () => {
    fraud()
    const { router } = renderRoute('/alerts/3')

    await waitFor(() => expect(marked()).toEqual(['Alert of 3 Nov 2026, 10:00']))
    expect(router.state.location.search).toBe('?page=2&alert=3')
  })

  it('the mark goes when the customer turns the page', async () => {
    fraud()
    renderRoute('/alerts/24')
    await waitFor(() => expect(marked()).toEqual(['Alert of 24 Nov 2026, 10:00']))

    await userEvent.click(screen.getByRole('button', { name: 'Go to page 2' }))

    expect(await screen.findByRole('listitem', { name: 'Alert of 3 Nov 2026, 10:00' })).toBeInTheDocument()
    expect(marked()).toEqual([])
    expect(screen.queryByText(/not in your list/)).not.toBeInTheDocument()
  })

  it("an alert that isn't theirs: the list, and a sentence saying so", async () => {
    fraud()
    renderRoute('/alerts/999')

    expect(await screen.findByText('The alert you opened is not in your list.')).toBeInTheDocument()
    expect(marked()).toEqual([])
  })
})
