import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { describe, expect, it } from 'vitest'
import type { AppNotification, Preference } from '../features/notifications/notificationsApi'
import { authResponse, productsHandler } from '../test/data'
import { renderRoute } from '../test/renderRoute'
import { server } from '../test/server'

const note = (id: number, read = false, extra: Partial<AppNotification> = {}): AppNotification => ({
  id,
  type: 'TRANSFER_RECEIVED',
  title: `Money received ${id}`,
  message: `You received MAD ${id}.00.`,
  link: '/accounts/41',
  readAt: read ? '2026-12-12T09:00:00Z' : null,
  createdAt: new Date(Date.UTC(2026, 11, 1, 12) + id * 3_600_000).toISOString(),
  ...extra,
})

/** The notification service with real state: read flags change, the count follows them. */
function inbox(notes: AppNotification[]) {
  const stored = new Map(notes.map((n) => [n.id, n]))
  const calls = { reads: [] as number[], readAll: 0 }
  const newestFirst = () => [...stored.values()].sort((a, b) => b.id - a.id)
  server.use(
    http.post('/auth/refresh', () => HttpResponse.json(authResponse())),
    http.get('/api/notifications/my', ({ request }) => {
      const q = new URL(request.url).searchParams
      const page = Number(q.get('page'))
      const size = Number(q.get('size'))
      const found = newestFirst().filter((n) => q.get('unreadOnly') !== 'true' || n.readAt === null)
      return HttpResponse.json({ content: found.slice(page * size, page * size + size), page, size, totalElements: found.length, totalPages: Math.ceil(found.length / size) })
    }),
    http.get('/api/notifications/my/unread-count', () => HttpResponse.json({ count: [...stored.values()].filter((n) => n.readAt === null).length })),
    http.put('/api/notifications/:id/read', ({ params }) => {
      const id = Number(params.id)
      calls.reads.push(id)
      const n = stored.get(id)!
      const read = { ...n, readAt: n.readAt ?? '2026-12-12T10:00:00Z' }
      stored.set(id, read)
      return HttpResponse.json(read)
    }),
    http.put('/api/notifications/read-all', () => {
      calls.readAll++
      let updated = 0
      for (const n of stored.values()) {
        if (n.readAt === null) {
          stored.set(n.id, { ...n, readAt: '2026-12-12T10:00:00Z' })
          updated++
        }
      }
      return HttpResponse.json({ updated })
    }),
    http.get('/api/accounts/41', () => HttpResponse.json({ code: 'NOT_FOUND', message: 'not here', errors: [] }, { status: 404 })),
    http.get('/api/accounts/41/statement', () => HttpResponse.json({ code: 'NOT_FOUND', message: 'not here', errors: [] }, { status: 404 })),
    productsHandler(),
  )
  return calls
}

const count = () => screen.getByRole('status', { name: 'Unread notifications' })
const item = (title: string) => screen.findByRole('listitem', { name: new RegExp(`${title}$`) })

describe('notifications', () => {
  it('lists them newest first, unread ones marked, with the unread count', async () => {
    inbox([note(1, true), note(2), note(3)])
    renderRoute('/notifications')

    const items = within(await screen.findByRole('list', { name: 'Notifications' })).getAllByRole('listitem')
    expect(items.map((i) => i.getAttribute('aria-label'))).toEqual(['Unread: Money received 3', 'Unread: Money received 2', 'Money received 1'])
    expect(items[0]).toHaveTextContent('You received MAD 3.00.')
    expect(items[0]).toHaveTextContent('1 Dec 2026, 15:00')
    await expect.poll(() => count().textContent).toBe('2 unread')
  })

  it('marking one read lowers the unread count', async () => {
    const calls = inbox([note(1), note(2), note(3)])
    renderRoute('/notifications')
    await expect.poll(() => count().textContent).toBe('3 unread')

    await userEvent.click(within(await item('Money received 2')).getByRole('button', { name: 'Mark as read' }))

    await expect.poll(() => count().textContent).toBe('2 unread')
    expect(await item('Money received 2')).toHaveAttribute('aria-label', 'Money received 2') // no longer "Unread:"
    expect(within(await item('Money received 2')).queryByRole('button', { name: 'Mark as read' })).not.toBeInTheDocument()
    expect(calls.reads).toEqual([2])
  })

  it('"Mark all as read" marks every one, and is off when nothing is unread', async () => {
    const calls = inbox([note(1), note(2)])
    renderRoute('/notifications')
    await expect.poll(() => count().textContent).toBe('2 unread')

    await userEvent.click(screen.getByRole('button', { name: 'Mark all as read' }))

    await expect.poll(() => count().textContent).toBe('Nothing unread.')
    expect(screen.getByRole('button', { name: 'Mark all as read' })).toBeDisabled()
    expect(screen.queryByRole('button', { name: 'Mark as read' })).not.toBeInTheDocument()
    expect(calls.readAll).toBe(1)
  })

  it('"Unread only" asks the server for unread ones, and the address keeps it', async () => {
    inbox([note(1, true), note(2)])
    const { router } = renderRoute('/notifications')
    await item('Money received 1')

    await userEvent.click(screen.getByRole('switch', { name: 'Unread only' }))

    await expect.poll(() => screen.queryByRole('listitem', { name: 'Money received 1' })).toBeNull()
    expect(await item('Money received 2')).toBeInTheDocument()
    expect(router.state.location.search).toBe('?unread=1')
  })

  it('opening one goes to its link and marks it read', async () => {
    const calls = inbox([note(1)])
    const { router } = renderRoute('/notifications')

    await userEvent.click(within(await item('Money received 1')).getByRole('link', { name: 'Open' }))

    expect(router.state.location.pathname).toBe('/accounts/41')
    await expect.poll(() => calls.reads).toEqual([1])
  })

  it('is reached from the bell in the top bar', async () => {
    inbox([])
    const { router } = renderRoute('/products')

    await userEvent.click(await within(screen.getByRole('banner')).findByRole('link', { name: 'Notifications' }))

    expect(router.state.location.pathname).toBe('/notifications')
    expect(await screen.findByText('No notifications yet.')).toBeInTheDocument()
  })
})

// ---------------------------------------------------------------- settings

const prefs: Preference[] = [
  { type: 'TRANSFER_RECEIVED', inApp: true, email: true, security: false },
  { type: 'FRAUD_ALERT', inApp: true, email: false, security: true },
  { type: 'PASSWORD_CHANGED', inApp: true, email: true, security: true },
]

function settingsApi() {
  let stored = prefs
  const puts: unknown[] = []
  server.use(
    http.post('/auth/refresh', () => HttpResponse.json(authResponse())),
    http.get('/api/notifications/preferences', () => HttpResponse.json({ preferences: stored })),
    http.put('/api/notifications/preferences', async ({ request }) => {
      const body = (await request.json()) as { preferences: Omit<Preference, 'security'>[] }
      puts.push(body)
      stored = stored.map((p) => {
        const change = body.preferences.find((c) => c.type === p.type)
        return change ? { ...p, inApp: change.inApp, email: change.email } : p
      })
      return HttpResponse.json({ preferences: stored })
    }),
    productsHandler(),
  )
  return puts
}

const box = (name: string) => screen.findByRole('checkbox', { name })

describe('notification settings', () => {
  it('sends only the types that changed, then shows what the server saved', async () => {
    const puts = settingsApi()
    renderRoute('/notifications/settings')

    await userEvent.click(await box('Money received by email'))
    await userEvent.click(screen.getByRole('button', { name: 'Save' }))

    expect(await screen.findByText('Saved.')).toBeInTheDocument()
    expect(puts).toEqual([{ preferences: [{ type: 'TRANSFER_RECEIVED', inApp: true, email: false }] }])
    expect(await box('Money received by email')).not.toBeChecked()
    expect(screen.getByRole('button', { name: 'Save' })).toBeDisabled() // nothing left to save
  })

  it('a security message keeps one way on: the last one cannot be unticked', async () => {
    settingsApi()
    renderRoute('/notifications/settings')

    // Security alert: only "in the app" is on, so it is locked.
    expect(await box('Security alert in the app')).toBeDisabled()
    expect(await box('Security alert by email')).toBeEnabled()

    // Password changed: both on; turning one off locks the other.
    await userEvent.click(await box('Password changed by email'))
    expect(await box('Password changed in the app')).toBeDisabled()
    // An ordinary type can have both off.
    await userEvent.click(await box('Money received in the app'))
    await userEvent.click(await box('Money received by email'))
    expect(await box('Money received in the app')).toBeEnabled()
  })
})
