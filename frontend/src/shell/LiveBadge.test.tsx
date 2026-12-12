import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { beforeEach, describe, expect, it } from 'vitest'
import { streamRetry } from '../features/notifications/liveUnread'
import { authResponse, productsHandler } from '../test/data'
import { FakeEventSource } from '../test/fakeEventSource'
import { renderRoute } from '../test/renderRoute'
import { server } from '../test/server'

/** Logged in; each ticket is new ("t1", "t2"...), as the server makes them. Records them. */
function loggedIn(ticketAnswer?: (n: number) => Response) {
  const tickets: string[] = []
  server.use(
    http.post('/auth/refresh', () => HttpResponse.json(authResponse())),
    http.post('/api/notifications/stream-ticket', () => {
      const n = tickets.length + 1
      tickets.push(`t${n}`)
      return ticketAnswer?.(n) ?? HttpResponse.json({ ticket: `t${n}`, expiresAt: '2026-12-12T10:00:30Z' })
    }),
    http.post('/auth/logout', () => new HttpResponse(null, { status: 204 })),
    productsHandler(),
  )
  return tickets
}

const bell = () => within(screen.getByRole('banner')).getByRole('link', { name: /^Notifications/ })
const stream = async () => {
  await expect.poll(() => FakeEventSource.last).toBeDefined()
  return FakeEventSource.last!
}

describe('live unread badge', () => {
  beforeEach(() => {
    streamRetry.delaysMs = [0]
  })

  it('opens the stream with a ticket, and the badge follows each count without a reload', async () => {
    loggedIn()
    renderRoute('/products')

    const source = await stream()
    expect(source.url).toBe('/api/notifications/stream?ticket=t1')

    source.emit('unread-count', { count: 3 })
    await expect.poll(() => bell().getAttribute('aria-label')).toBe('Notifications, 3 unread')
    expect(within(bell()).getByText('3')).toBeInTheDocument()

    source.emit('unread-count', { count: 4 }) // a transfer arrived
    await expect.poll(() => bell().getAttribute('aria-label')).toBe('Notifications, 4 unread')

    source.emit('unread-count', { count: 0 }) // all read, in another tab
    await expect.poll(() => bell().getAttribute('aria-label')).toBe('Notifications')
  })

  it('after a drop, reconnects with a NEW ticket (the used one would get 401) and keeps counting', async () => {
    const tickets = loggedIn()
    renderRoute('/products')
    const first = await stream()
    first.emit('unread-count', { count: 1 })

    first.drop()

    expect(first.closed).toBe(true) // closed, so the browser doesn't retry with the used ticket
    await expect.poll(() => FakeEventSource.instances.length).toBe(2)
    const second = FakeEventSource.last!
    expect(second.url).toBe('/api/notifications/stream?ticket=t2')
    expect(tickets).toEqual(['t1', 't2'])

    second.emit('unread-count', { count: 2 })
    await expect.poll(() => bell().getAttribute('aria-label')).toBe('Notifications, 2 unread')
  })

  it('a ticket refused while the bank is down: tried again later, with no snackbar', async () => {
    const tickets = loggedIn((n) =>
      n === 1 ? HttpResponse.json({ code: 'SERVICE_UNAVAILABLE', message: 'down', errors: [] }, { status: 503 }) : HttpResponse.json({ ticket: `t${n}`, expiresAt: '2026-12-12T10:00:30Z' }),
    )
    renderRoute('/products')

    expect((await stream()).url).toBe('/api/notifications/stream?ticket=t2')
    expect(tickets).toHaveLength(2)
    expect(screen.queryByText(/not available/)).not.toBeInTheDocument()
  })

  it('waits longer after each failed try', async () => {
    streamRetry.delaysMs = [0, 60_000] // the second wait is long: only one retry happens in the test
    const tickets = loggedIn(() => HttpResponse.json({ code: 'SERVICE_UNAVAILABLE', message: 'down', errors: [] }, { status: 503 }))
    renderRoute('/products')

    await expect.poll(() => tickets.length).toBe(2)
    await new Promise((resolve) => setTimeout(resolve, 300))
    expect(tickets).toHaveLength(2) // the third try waits 60 s
  })

  it('logging out closes the stream', async () => {
    loggedIn()
    renderRoute('/products')
    const source = await stream()

    await userEvent.click(within(screen.getByRole('banner')).getByRole('button', { name: 'Log out' }))

    await expect.poll(() => source.closed).toBe(true)
    expect(FakeEventSource.instances).toHaveLength(1) // and no new one
  })

  it('no stream for a visitor', async () => {
    renderRoute('/products')

    await screen.findByRole('link', { name: 'Log in' })
    expect(FakeEventSource.instances).toHaveLength(0)
  })
})
