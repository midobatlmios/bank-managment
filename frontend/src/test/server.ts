import { http, HttpResponse } from 'msw'
import { setupServer } from 'msw/node'

// The fake API used by every test (DESIGN §15). Its standing answers: the startup refresh
// finds no session (no refresh cookie), like a first visit; and a logged-in page gets a
// ticket for the live stream (7.20), whose stream is the FakeEventSource (setup.ts); and
// balance charts get an empty history. Each
// test adds the answers it needs with server.use(...), which win over these, and are removed after it.
export const server = setupServer(
  http.post('/auth/refresh', () =>
    HttpResponse.json({ code: 'UNAUTHORIZED', message: 'Invalid refresh token', errors: [] }, { status: 401 }),
  ),
  http.post('/api/notifications/stream-ticket', () => HttpResponse.json({ ticket: 'test-ticket', expiresAt: '2026-12-12T10:00:30Z' })),
  http.get('/api/notifications/my/unread-count', () => HttpResponse.json({ count: 0 })),
  // Account cards and statements draw a balance chart (7B.8): no history unless a test says so.
  http.get('/api/accounts/:accountId/balance-history', ({ params }) =>
    HttpResponse.json({ accountId: Number(params.accountId), currency: 'MAD', days: [] }),
  ),
)
