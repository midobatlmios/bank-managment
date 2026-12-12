import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { describe, expect, it } from 'vitest'
import type { CustomerAlert, CustomerResponse } from '../features/fraud/alertsApi'
import { authResponse, productsHandler } from '../test/data'
import { renderRoute } from '../test/renderRoute'
import { server } from '../test/server'

const open: CustomerAlert = {
  id: 5,
  transferReference: 'b76083cc-efd7-467f-85c8-37fcdbaf7b2a',
  severity: 'MEDIUM',
  status: 'OPEN',
  customerResponse: null,
  // 23:30 UTC on the 11th is 23:30 in Casablanca too (UTC+0 since 2026-09-20): still the 11th.
  createdAt: '2026-12-11T23:30:00Z',
  resolvedAt: null,
}

const page = (alerts: CustomerAlert[]) => ({ content: alerts, page: 0, size: 20, totalElements: alerts.length, totalPages: alerts.length ? 1 : 0 })

/**
 * The fraud API holding one stored answer per alert, like the server: the first answer is kept,
 * any later one is 409. Records every answer sent.
 */
function fraudApi(alerts: CustomerAlert[]) {
  const stored = new Map(alerts.map((a) => [a.id, a]))
  const sent: { id: number; response: CustomerResponse }[] = []
  server.use(
    http.post('/auth/refresh', () => HttpResponse.json(authResponse())),
    http.get('/api/fraud/alerts/my', () => HttpResponse.json(page([...stored.values()]))),
    http.put('/api/fraud/alerts/:id/customer-response', async ({ params, request }) => {
      const id = Number(params.id)
      const { response } = (await request.json()) as { response: CustomerResponse }
      sent.push({ id, response })
      const alert = stored.get(id)!
      if (alert.customerResponse) {
        return HttpResponse.json({ code: 'CONFLICT', message: 'This alert was already answered', errors: [] }, { status: 409 })
      }
      const answered = { ...alert, customerResponse: response, severity: response === 'DENIED_BY_CUSTOMER' ? 'CRITICAL' : alert.severity } as CustomerAlert
      stored.set(id, answered)
      return HttpResponse.json(answered)
    }),
    productsHandler(),
  )
  return { sent, stored }
}

const card = () => screen.findByRole('listitem', { name: /^Alert of/ })

async function answer(button: string, confirm: string) {
  await userEvent.click(within(await card()).getByRole('button', { name: button }))
  await userEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: confirm }))
}

describe('security alerts', () => {
  it('shows an open alert with its date in bank time, its reference, and a link to that bank day', async () => {
    fraudApi([open])
    renderRoute('/alerts')

    const alert = await card()
    expect(alert).toHaveTextContent('Transfer of 11 Dec 2026, 23:30')
    expect(alert).toHaveTextContent('Waiting for the bank')
    expect(alert).toHaveTextContent(open.transferReference)
    expect(within(alert).getByRole('link', { name: 'See my transfers of that day' })).toHaveAttribute('href', '/transfers?from=2026-12-11&to=2026-12-11')
    expect(alert).toHaveTextContent('Was this you?')
  })

  it('"Yes, it was me", once confirmed, is sent once and shows the answer instead of the question', async () => {
    const { sent } = fraudApi([open])
    renderRoute('/alerts')

    await answer('Yes, it was me', 'Yes, it was me')

    await expect.poll(async () => (await card()).textContent).toContain('You said this transfer was yours.')
    const alert = await card()
    expect(alert).not.toHaveTextContent('Was this you?')
    expect(within(alert).queryByRole('button', { name: 'Yes, it was me' })).not.toBeInTheDocument()
    expect(sent).toEqual([{ id: 5, response: 'CONFIRMED_BY_CUSTOMER' }])
  })

  it('"No" warns that the account will be frozen before anything is sent', async () => {
    const { sent } = fraudApi([open])
    renderRoute('/alerts')

    await userEvent.click(within(await card()).getByRole('button', { name: "No, it wasn't me" }))
    const dialog = screen.getByRole('dialog', { name: 'This transfer was not you?' })
    expect(dialog).toHaveTextContent('The bank will freeze your account at once')
    expect(sent).toHaveLength(0)

    await userEvent.click(within(dialog).getByRole('button', { name: 'Freeze my account' }))

    await expect.poll(async () => (await card()).textContent).toContain('You said this transfer was not yours.')
    expect(sent).toEqual([{ id: 5, response: 'DENIED_BY_CUSTOMER' }])
  })

  it('"Back" sends nothing', async () => {
    const { sent } = fraudApi([open])
    renderRoute('/alerts')

    await userEvent.click(within(await card()).getByRole('button', { name: 'Yes, it was me' }))
    await userEvent.click(screen.getByRole('button', { name: 'Back' }))

    await expect.poll(() => screen.queryByRole('dialog')).toBeNull()
    expect(sent).toHaveLength(0)
    expect(await card()).toHaveTextContent('Was this you?')
  })

  it('a second answer (already answered in another tab) is refused with the 409 message', async () => {
    const { sent, stored } = fraudApi([open])
    renderRoute('/alerts')
    await card() // the page shows the question...
    stored.set(5, { ...open, customerResponse: 'CONFIRMED_BY_CUSTOMER' }) // ...but another tab already answered

    await answer("No, it wasn't me", 'Freeze my account')

    const alert = await card()
    expect(await within(alert).findByText('This alert was already answered')).toBeInTheDocument()
    // Fetched again: the answer the bank kept, and no question any more.
    await expect.poll(() => alert.textContent).toContain('You said this transfer was yours.')
    expect(alert).not.toHaveTextContent('Was this you?')
    expect(sent).toHaveLength(1)
  })

  it('an answered or resolved alert has no question', async () => {
    fraudApi([
      { ...open, id: 6, status: 'FALSE_POSITIVE', resolvedAt: '2026-12-12T09:00:00Z' },
      { ...open, id: 7, status: 'INVESTIGATING', customerResponse: 'DENIED_BY_CUSTOMER', severity: 'CRITICAL' },
    ])
    renderRoute('/alerts')

    const [cleared, investigating] = await screen.findAllByRole('listitem', { name: /^Alert of/ })
    expect(cleared).toHaveTextContent('Cleared')
    expect(cleared).toHaveTextContent('Decided on 12 Dec 2026, 09:00.')
    expect(investigating).toHaveTextContent('Being checked')
    expect(investigating).toHaveTextContent('You said this transfer was not yours.')
    expect(screen.queryByText('Was this you?')).not.toBeInTheDocument()
  })

  it('says so when there are no alerts, and is reached from the dashboard', async () => {
    fraudApi([])
    server.use(http.get('/api/accounts/my', () => HttpResponse.json([])))
    const { router } = renderRoute('/')

    await userEvent.click(await screen.findByRole('link', { name: 'Security alerts' }))

    expect(router.state.location.pathname).toBe('/alerts')
    expect(await screen.findByText('No alerts. Nothing needs your attention.')).toBeInTheDocument()
  })
})
