import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { delay, http, HttpResponse } from 'msw'
import { afterEach, describe, expect, it } from 'vitest'
import type { User } from '../features/auth/authSlice'
import { tilesFresh } from '../features/backoffice/waitingApi'
import type { Severity } from '../features/fraud/alertsApi'
import { authResponse } from '../test/data'
import { renderRoute } from '../test/renderRoute'
import { server } from '../test/server'

const ME = 9
const COLLEAGUE = 12

// A page of a search that found `totalElements` rows, with the one row the tiles ask for.
const found = (totalElements: number) => HttpResponse.json({ content: totalElements ? [{}] : [], page: 0, size: 1, totalElements, totalPages: totalElements })

const operation = (id: number, requestedBy: number) => ({
  id, reference: `CASH-${id}`, type: 'DEPOSIT', accountId: 41, amount: 60000, currency: 'MAD', status: 'PENDING_APPROVAL',
  requestedBy, approvedBy: null, failureCode: null, journalEntryId: null, createdAt: '2026-12-23T09:00:00Z', updatedAt: '2026-12-23T09:00:00Z',
})

// The bank's state behind the tiles. The test changes it, like a customer signing up would.
function bank(role: User['role'] = 'EMPLOYEE') {
  const state = {
    kyc: 3,
    held: 2,
    requesters: [COLLEAGUE, ME, COLLEAGUE],
    alerts: { MEDIUM: 4, HIGH: 1, CRITICAL: 0 } as Record<Severity, number>,
    down: false,
  }
  const asked: Record<string, unknown>[] = []
  const down = () => HttpResponse.json({ code: 'SERVICE_UNAVAILABLE', message: 'down', errors: [] }, { status: 503 })
  server.use(
    http.post('/auth/refresh', () => HttpResponse.json(authResponse({ id: ME, role }))),
    http.post('/api/users/search', async ({ request }) => {
      asked.push((await request.json()) as Record<string, unknown>)
      return state.down ? down() : found(state.kyc)
    }),
    http.post('/api/transfers/search', async ({ request }) => {
      asked.push((await request.json()) as Record<string, unknown>)
      return found(state.held)
    }),
    http.get('/api/cash/operations', () => HttpResponse.json(state.requesters.map((by, i) => operation(i + 1, by)))),
    http.get('/api/fraud/alerts', ({ request }) => {
      const params = new URL(request.url).searchParams
      if (params.get('status') !== 'OPEN') return found(999) // only open alerts wait
      const severity = params.get('severity') as Severity | null
      if (severity === null) return found(5)
      // Like the server: a severity it doesn't know is a 400, not an empty list. (The app once asked
      // for LOW, which doesn't exist; a kinder fake API hid it.)
      if (!(severity in state.alerts)) return HttpResponse.json({ code: 'VALIDATION_FAILED', message: 'severity', errors: [] }, { status: 400 })
      return found(state.alerts[severity])
    }),
  )
  return { state, asked }
}

const tile = (name: string) => screen.findByRole('article', { name })

describe('staff dashboard tiles (7B.10)', () => {
  const everyMs = tilesFresh.pollingInterval
  afterEach(() => {
    tilesFresh.pollingInterval = everyMs
  })

  it('counts what waits, asking for one row with the same filters as each page', async () => {
    const { asked } = bank()
    renderRoute('/back-office')

    expect(await within(await tile('KYC to review')).findByText('3')).toBeInTheDocument()
    expect(await within(await tile('Held transfers')).findByText('2')).toBeInTheDocument()
    expect(asked).toEqual(
      expect.arrayContaining([
        { role: 'CUSTOMER', kycStatus: 'PENDING', page: 0, size: 1 },
        { status: 'ON_HOLD', page: 0, size: 1 },
      ]),
    )
  })

  it('leaves out my own cash requests, and says so, on the tile and on its page', async () => {
    bank()
    renderRoute('/back-office')

    const approvals = await tile('Cash approvals')
    expect(await within(approvals).findByText('2')).toBeInTheDocument()
    expect(within(approvals).getByText('Plus 1 you asked for: a colleague decides.')).toBeInTheDocument()

    await userEvent.click(within(approvals).getByRole('link', { name: 'Cash approvals' }))
    expect(await screen.findByText('3 operations waiting, 2 for you to decide')).toBeInTheDocument()
  })

  it('open alerts: the total, and one link per severity that has any, worst first', async () => {
    bank()
    renderRoute('/back-office')

    const alerts = await tile('Open fraud alerts')
    expect(await within(alerts).findByText('5')).toBeInTheDocument()
    const links = within(alerts).getAllByRole('link')
    expect(links.map((a) => [a.textContent, a.getAttribute('href')])).toEqual([
      ['Open fraud alerts', '/back-office/alerts?status=OPEN'],
      ['High 1', '/back-office/alerts?status=OPEN&severity=HIGH'],
      ['Medium 4', '/back-office/alerts?status=OPEN&severity=MEDIUM'],
    ])
  })

  it('every tile leads to a page of the menu', async () => {
    bank()
    renderRoute('/back-office')

    const tiles = within(await screen.findByRole('region', { name: 'Waiting for you' })).getAllByRole('article')
    expect(tiles.map((t) => within(t).getAllByRole('link')[0].getAttribute('href'))).toEqual([
      '/back-office/kyc',
      '/back-office/approvals',
      '/back-office/alerts?status=OPEN',
      '/back-office/held-transfers',
    ])
  })

  it('is asked every 30 s: a new signup shows by itself', async () => {
    expect(everyMs).toBe(30_000)
    tilesFresh.pollingInterval = 50
    const { state } = bank()
    renderRoute('/back-office')
    const kyc = await tile('KYC to review')
    expect(await within(kyc).findByText('3')).toBeInTheDocument()

    state.kyc = 4

    expect(await within(kyc).findByText('4')).toBeInTheDocument()
  })

  it('a count that fails says so in its tile, with no old number and no snackbar, and comes back', async () => {
    tilesFresh.pollingInterval = 50
    const { state } = bank()
    renderRoute('/back-office')
    const kyc = await tile('KYC to review')
    expect(await within(kyc).findByText('3')).toBeInTheDocument()

    state.down = true
    expect(await within(kyc).findByText(/Could not be counted/)).toBeInTheDocument()
    expect(within(kyc).queryByText('3')).not.toBeInTheDocument()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()

    state.down = false
    expect(await within(kyc).findByText('3')).toBeInTheDocument()
  })
})

describe('admin dashboard (7B.11)', () => {
  function numbers() {
    let calls = 0
    server.use(
      http.get('/api/admin/stats', ({ request }) => {
        calls++
        expect(new URL(request.url).searchParams.get('days')).toBe('30')
        return HttpResponse.json({
          from: '2026-12-21',
          to: '2026-12-23',
          accountsByProductAndStatus: [
            { productCode: 'CURRENT', status: 'ACTIVE', count: 1200 },
            { productCode: 'CURRENT', status: 'CLOSED', count: 3 },
            { productCode: 'OLD', status: 'ACTIVE', count: 1 },
          ],
          transfersByStatus: [
            { status: 'COMPLETED', count: 1500, amount: 98765.5 },
            { status: 'ON_HOLD', count: 2, amount: 300 },
          ],
          volumePerDay: [
            { date: '2026-12-21', transfers: 40, amount: 9000 },
            { date: '2026-12-22', transfers: 1, amount: 20.5 },
            { date: '2026-12-23', transfers: 0, amount: 0 },
          ],
        })
      }),
      http.get('/api/products', () => HttpResponse.json([{ code: 'CURRENT', name: 'Current account' }])),
      http.get('/api/fraud/stats', () =>
        HttpResponse.json({
          totalAlerts: 12,
          alertsBySeverity: { MEDIUM: 8, HIGH: 3, CRITICAL: 1 },
          alertsByStatus: { OPEN: 4, INVESTIGATING: 0, CONFIRMED_FRAUD: 3, FALSE_POSITIVE: 5 },
          falsePositiveRate: 0.625,
          topTriggeredRules: [{ code: 'HIGH_AMOUNT', count: 70 }],
        }),
      ),
      http.get('/api/admin/reconciliation/runs', () =>
        HttpResponse.json({
          content: [{ id: 31, startedAt: '2026-12-23T02:00:00Z', finishedAt: '2026-12-23T02:00:25Z', status: 'OK', details: null }],
          page: 0, size: 1, totalElements: 31, totalPages: 31,
        }),
      ),
    )
    return () => calls
  }
  const card = (name: string) => screen.findByRole('region', { name })

  it('says the exact amounts beside the volume chart, and names today, yesterday and the busiest day', async () => {
    bank('ADMIN')
    numbers()
    renderRoute('/back-office')

    const volume = await card('Money sent per day')
    expect(await within(volume).findByText(/^Today so far: MAD\s0\.00 in 0 transfers\.$/)).toBeInTheDocument()
    expect(within(volume).getByText(/^Yesterday: MAD\s20\.50 in 1 transfer\.$/)).toBeInTheDocument()
    expect(within(volume).getByText(/^Busiest day, 21 December 2026: MAD\s9,000\.00 in 40 transfers\.$/)).toBeInTheDocument()
  })

  it('shows money per status, closed accounts, the false-positive rate and the last run', async () => {
    bank('ADMIN')
    numbers()
    renderRoute('/back-office')

    expect(await within(await card('Transfers by status')).findByText(/Sent MAD\s98,765\.50; On hold MAD\s300\.00\./)).toBeInTheDocument()
    // A deactivated product is not in the public list: its code is shown.
    expect(await within(await card('Open accounts per product')).findByText('Closed accounts, not in the bars: Current account 3; OLD 0.')).toBeInTheDocument()
    expect(await within(await card('Fraud alerts by severity')).findByText('12 alerts in all, resolved ones included.')).toBeInTheDocument()
    expect(await within(await card('Fraud alerts by status')).findByText(/^False-positive rate: 62\.5% of the resolved alerts/)).toBeInTheDocument()

    const last = await card('Last reconciliation')
    expect(await within(last).findByText('OK')).toBeInTheDocument()
    expect(within(last).getByText(/^Run #31, started 23 Dec 2026/)).toBeInTheDocument()
    expect(within(last).getByRole('link', { name: 'All runs' })).toHaveAttribute('href', '/back-office/reconciliation')
  })

  it('an employee gets the tiles only, and the admin numbers are never asked for', async () => {
    bank('EMPLOYEE')
    const calls = numbers()
    const { asked } = services()
    renderRoute('/back-office')

    expect(await within(await tile('KYC to review')).findByText('3')).toBeInTheDocument()
    await waitFor(() => expect(screen.queryByRole('region', { name: 'The bank in numbers' })).not.toBeInTheDocument())
    expect(screen.queryByRole('region', { name: 'Services' })).not.toBeInTheDocument()
    expect(calls()).toBe(0)
    expect(asked.size).toBe(0)
  })
})

// The gateway's health routes: every service is UP until the test gives one another answer.
function services() {
  const answers: Record<string, () => Response | Promise<Response>> = {}
  const asked = new Set<string>()
  server.use(
    http.get('/api/admin/health/:service', ({ params }) => {
      const service = String(params.service)
      asked.add(service)
      return answers[service]?.() ?? HttpResponse.json({ groups: ['liveness', 'readiness'], status: 'UP' })
    }),
  )
  return { answers, asked }
}

describe('service health (7B.15)', () => {
  const everyMs = tilesFresh.pollingInterval
  afterEach(() => {
    tilesFresh.pollingInterval = everyMs
  })

  // Looked up once per test: searching the whole page again on every retry is slow.
  const openPanel = () => {
    renderRoute('/back-office')
    return screen.findByRole('region', { name: 'Services' })
  }
  // Every line as "fraud-service: UP"; "…" while a line still waits for its first answer.
  const lines = (panel: HTMLElement) =>
    within(panel)
      .getAllByRole('listitem')
      .map((li) => `${within(li).getByText(/^[a-z]+-(service|gateway)$/).textContent}: ${within(li).queryByText(/^(UP|DOWN|Unknown)$/)?.textContent ?? '…'}`)

  it('shows all five UP, each asked by its own name', async () => {
    bank('ADMIN')
    const { asked } = services()
    const panel = await openPanel()

    expect(await within(panel).findByText('All services are up.')).toBeInTheDocument()
    expect(lines(panel)).toEqual(['api-gateway: UP', 'auth-service: UP', 'ledger-service: UP', 'fraud-service: UP', 'notification-service: UP'])
    expect([...asked].sort()).toEqual(['api-gateway', 'auth-service', 'fraud-service', 'ledger-service', 'notification-service'])
  })

  it.each([
    ['is stopped (the gateway answers for it)', { code: 'SERVICE_UNAVAILABLE', message: 'The service is temporarily unavailable', errors: [] }],
    ['lost its database (it says so itself)', { groups: ['liveness', 'readiness'], status: 'DOWN' }],
  ])('a service that %s turns DOWN by itself, the others stay UP, and it comes back', async (_, body) => {
    tilesFresh.pollingInterval = 50
    bank('ADMIN')
    const { answers } = services()
    const panel = await openPanel()
    expect(await within(panel).findByText('All services are up.')).toBeInTheDocument()

    answers['notification-service'] = () => HttpResponse.json(body, { status: 503 })
    expect(await within(panel).findByText('Down: Notifications and emails.')).toBeInTheDocument()
    expect(lines(panel)).toEqual(['api-gateway: UP', 'auth-service: UP', 'ledger-service: UP', 'fraud-service: UP', 'notification-service: DOWN'])
    expect(screen.queryByRole('alert')).not.toBeInTheDocument() // no snackbar every 30 s

    delete answers['notification-service']
    expect(await within(panel).findByText('All services are up.')).toBeInTheDocument()
  })

  const OTHERS = ['auth-service', 'ledger-service', 'fraud-service', 'notification-service']
  const gatewayOff = () => new HttpResponse('', { status: 502 }) // what Vite answers then
  const cannotCheckTokens = () => HttpResponse.json({ code: 'SERVICE_UNAVAILABLE', message: 'The service is temporarily unavailable', errors: [] }, { status: 503 })

  // The questions go through the gateway: without it nobody knows how the others are, so the
  // panel doesn't call them DOWN.
  it.each([
    ['is off', gatewayOff],
    ["can't check tokens (started without auth-service)", cannotCheckTokens],
  ])('when the gateway %s, only the gateway is DOWN and the others are unknown', async (_, answer) => {
    bank('ADMIN')
    const { answers } = services()
    for (const name of ['api-gateway', ...OTHERS]) answers[name] = answer
    const panel = await openPanel()

    expect(await within(panel).findByText(/^The gateway is down/)).toBeInTheDocument()
    await waitFor(() => expect(lines(panel)).toEqual(['api-gateway: DOWN', ...OTHERS.map((name) => `${name}: Unknown`)]))
  })

  // Found live: the gateway's answer came first, and until the others had answered too, the panel
  // called them DOWN because of what it had noted while the gateway was off.
  it('when the gateway comes back, the others stay unknown until they have answered', async () => {
    tilesFresh.pollingInterval = 50
    bank('ADMIN')
    const { answers } = services()
    for (const name of ['api-gateway', ...OTHERS]) answers[name] = gatewayOff
    const panel = await openPanel()
    await waitFor(() => expect(lines(panel)).toEqual(['api-gateway: DOWN', ...OTHERS.map((name) => `${name}: Unknown`)]))

    for (const name of OTHERS) {
      answers[name] = async () => {
        await delay('infinite')
        return HttpResponse.json({})
      }
    }
    delete answers['api-gateway']

    await waitFor(() => expect(lines(panel)[0]).toBe('api-gateway: UP'))
    expect(lines(panel)).toEqual(['api-gateway: UP', ...OTHERS.map((name) => `${name}: Unknown`)])
    expect(within(panel).getByText('Not every service has answered yet.')).toBeInTheDocument()
  })

  it('a question that got lost on the way says nothing about the service', async () => {
    bank('ADMIN')
    const { answers } = services()
    answers['fraud-service'] = () => HttpResponse.error()
    const panel = await openPanel()

    await waitFor(() =>
      expect(lines(panel)).toEqual(['api-gateway: UP', 'auth-service: UP', 'ledger-service: UP', 'fraud-service: Unknown', 'notification-service: UP']),
    )
  })

  it('a service that hangs keeps only its own line waiting', async () => {
    bank('ADMIN')
    const { answers } = services()
    answers['fraud-service'] = async () => {
      await delay('infinite')
      return HttpResponse.json({})
    }
    const panel = await openPanel()

    await waitFor(() =>
      expect(lines(panel)).toEqual(['api-gateway: UP', 'auth-service: UP', 'ledger-service: UP', 'fraud-service: …', 'notification-service: UP']),
    )
    expect(within(panel).getByText('Not every service has answered yet.')).toBeInTheDocument()
  })
})
