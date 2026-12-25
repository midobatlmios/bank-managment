import { http, HttpResponse } from 'msw'
import { setupServer } from 'msw/node'

const emptyPage = { content: [], page: 0, size: 20, totalElements: 0, totalPages: 0 }

// The fake API used by every test (DESIGN §15). Its standing answers: the startup refresh
// finds no session (no refresh cookie), like a first visit; and a logged-in page gets a
// ticket for the live stream (7.20), whose stream is the FakeEventSource (setup.ts); and
// charts get an empty history, and the customer's home no transfers and no alerts. Each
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
  // The rest of the customer's home (7B.9): nothing moved, nothing sent, nothing to answer.
  http.get('/api/accounts/:accountId/monthly-summary', ({ params }) =>
    HttpResponse.json({ accountId: Number(params.accountId), currency: 'MAD', months: [] }),
  ),
  http.get('/api/transfers/my', () => HttpResponse.json(emptyPage)),
  http.get('/api/fraud/alerts/my', () => HttpResponse.json(emptyPage)),
  // The back-office home (7B.10, 7B.11, 7B.15): nothing waits, a bank where nothing happened yet,
  // and every service is up.
  http.post('/api/users/search', () => HttpResponse.json(emptyPage)),
  http.get('/api/cash/operations', () => HttpResponse.json([])),
  http.post('/api/transfers/search', () => HttpResponse.json(emptyPage)),
  http.get('/api/fraud/alerts', () => HttpResponse.json(emptyPage)),
  http.get('/api/products', () => HttpResponse.json([])),
  http.get('/api/admin/reconciliation/runs', () => HttpResponse.json(emptyPage)),
  http.get('/api/admin/stats', () =>
    HttpResponse.json({ from: '2026-11-24', to: '2026-12-23', accountsByProductAndStatus: [], transfersByStatus: [], volumePerDay: [] }),
  ),
  http.get('/api/fraud/stats', () =>
    HttpResponse.json({
      totalAlerts: 0,
      alertsBySeverity: { MEDIUM: 0, HIGH: 0, CRITICAL: 0 },
      alertsByStatus: { OPEN: 0, INVESTIGATING: 0, CONFIRMED_FRAUD: 0, FALSE_POSITIVE: 0 },
      falsePositiveRate: null,
      topTriggeredRules: [],
    }),
  ),
  http.get('/api/admin/health/:service', () => HttpResponse.json({ status: 'UP' })),
)
