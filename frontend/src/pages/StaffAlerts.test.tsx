import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { describe, expect, it } from 'vitest'
import type { Account } from '../features/accounts/accountsApi'
import type { User } from '../features/auth/authSlice'
import type { AlertStatus, StaffAlert } from '../features/fraud/alertsApi'
import type { Transfer } from '../features/transfers/transfersApi'
import type { StaffUser, UserSearchResult } from '../features/users/usersApi'
import { authResponse } from '../test/data'
import { renderRoute } from '../test/renderRoute'
import { server } from '../test/server'

const ALICE = 21
const NADIA = 12 // an employee
const OMAR = 14 // another employee

function alertOf(id: number, more: Partial<StaffAlert> = {}): StaffAlert {
  return {
    id,
    reference: `a1e7${id}`,
    userId: ALICE,
    accountId: 41,
    transferReference: `t-${id}`,
    triggeredRules: ['HIGH_AMOUNT', 'NEW_DESTINATION'],
    riskScore: 70,
    severity: 'HIGH',
    decision: 'REVIEW',
    status: 'OPEN',
    customerResponse: null,
    assignedTo: null,
    resolutionNotes: null,
    resolvedAt: null,
    resolvedBy: null,
    createdAt: '2026-12-13T10:00:00Z',
    updatedAt: '2026-12-13T10:00:00Z',
    ...more,
  }
}

function transferOf(id: number, reference: string, more: Partial<Transfer> = {}): Transfer {
  return {
    id,
    reference,
    status: 'ON_HOLD',
    fromAccountId: 41,
    amount: 20000,
    currency: 'MAD',
    description: 'Car',
    holdReason: 'FRAUD_REVIEW',
    holdExpiresAt: '2026-12-15T10:00:00Z',
    failureCode: null,
    createdAt: '2026-12-13T10:00:00Z',
    completedAt: null,
    ...more,
  }
}

function person(id: number, firstName: string, lastName: string, role: User['role']): StaffUser {
  return {
    id,
    email: `${firstName.toLowerCase()}@bank.local`,
    firstName,
    lastName,
    phone: '+212600000001',
    dateOfBirth: '1990-03-15',
    nationalId: '******56',
    language: 'FR',
    role,
    status: 'ACTIVE',
    kycStatus: 'VERIFIED',
    kycNote: null,
    kycReviewedBy: null,
    kycReviewedAt: null,
    failedLoginAttempts: 0,
    lockedUntil: null,
    lastLoginAt: null,
    mustChangePassword: false,
    createdAt: '2026-12-10T09:00:00Z',
    updatedAt: '2026-12-10T10:00:00Z',
  }
}

const people = [person(ALICE, 'Alice', 'Amrani', 'CUSTOMER'), person(NADIA, 'Nadia', 'Alaoui', 'EMPLOYEE'), person(OMAR, 'Omar', 'Bennani', 'EMPLOYEE')]

/**
 * fraud-service, the ledger and auth as the staff fraud screens use them. Resolving works like
 * the real thing: the alert changes at once, and the ledger applies it to the held transfer only
 * `ledgerDelay` transfer reads later (it reads the event a moment after).
 */
function bank(role: User['role'], { alerts = [alertOf(7)], transfers = [transferOf(300, 't-7')], ledgerDelay = 2 } = {}) {
  const state = { alerts: [...alerts], transfers: [...transfers] }
  const alertSearches: URLSearchParams[] = []
  const transferSearches: unknown[] = []
  const resolves: { id: number; body: unknown }[] = []
  const assigns: { id: number; body: unknown }[] = []
  let pending: { reference: string; status: Transfer['status']; reads: number } | null = null
  const me = role === 'ADMIN' ? 3 : NADIA
  server.use(
    http.post('/auth/refresh', () => HttpResponse.json(authResponse({ id: me, role }))),
    http.get('/api/fraud/alerts', ({ request }) => {
      const params = new URL(request.url).searchParams
      alertSearches.push(params)
      const found = state.alerts.filter((a) => (!params.get('status') || a.status === params.get('status')) && (!params.get('severity') || a.severity === params.get('severity')))
      return HttpResponse.json({ content: found, page: Number(params.get('page')), size: Number(params.get('size')), totalElements: found.length, totalPages: found.length ? 1 : 0 })
    }),
    http.get('/api/fraud/alerts/:id', ({ params }) => {
      const alert = state.alerts.find((a) => a.id === Number(params.id))
      return alert ? HttpResponse.json(alert) : HttpResponse.json({ code: 'NOT_FOUND', message: 'Alert not found', errors: [] }, { status: 404 })
    }),
    http.put('/api/fraud/alerts/:id/resolve', async ({ params, request }) => {
      const id = Number(params.id)
      const body = (await request.json()) as { status: AlertStatus; notes: string }
      resolves.push({ id, body })
      const alert = state.alerts.find((a) => a.id === id)!
      if (alert.status === 'CONFIRMED_FRAUD' || alert.status === 'FALSE_POSITIVE') {
        return HttpResponse.json({ code: 'CONFLICT', message: 'The alert is already resolved', errors: [] }, { status: 409 })
      }
      Object.assign(alert, { status: body.status, resolutionNotes: body.notes, resolvedBy: me, resolvedAt: '2026-12-13T10:05:00Z' })
      pending = { reference: alert.transferReference, status: body.status === 'FALSE_POSITIVE' ? 'COMPLETED' : 'REJECTED', reads: 0 }
      return HttpResponse.json(alert)
    }),
    http.put('/api/fraud/alerts/:id/assign', async ({ params, request }) => {
      const id = Number(params.id)
      const body = (await request.json()) as { assigneeId: number }
      assigns.push({ id, body })
      const alert = state.alerts.find((a) => a.id === id)!
      Object.assign(alert, { status: 'INVESTIGATING', assignedTo: body.assigneeId })
      return HttpResponse.json(alert)
    }),
    http.post('/api/transfers/search', async ({ request }) => {
      const body = (await request.json()) as { accountId?: number; status?: string }
      transferSearches.push(body)
      if (pending && ++pending.reads > ledgerDelay) {
        const { reference, status } = pending
        state.transfers = state.transfers.map((t) => (t.reference === reference ? { ...t, status, completedAt: status === 'COMPLETED' ? '2026-12-13T10:05:01Z' : null } : t))
        pending = null
      }
      const found = state.transfers.filter((t) => (!body.accountId || t.fromAccountId === body.accountId) && (!body.status || t.status === body.status))
      return HttpResponse.json({ content: found, page: 0, size: 20, totalElements: found.length, totalPages: found.length ? 1 : 0 })
    }),
    http.get('/api/users/:id', ({ params }) => {
      const user = people.find((u) => u.id === Number(params.id))
      return user ? HttpResponse.json(user) : HttpResponse.json({ code: 'NOT_FOUND', message: 'User not found', errors: [] }, { status: 404 })
    }),
    http.post('/api/users/search', () => {
      const staff: UserSearchResult[] = people.filter((u) => u.role === 'EMPLOYEE')
      return HttpResponse.json({ content: staff, page: 0, size: 100, totalElements: staff.length, totalPages: 1 })
    }),
    http.get('/api/accounts/41', () =>
      HttpResponse.json({
        id: 41,
        accountNumber: '127001000000000000004170',
        ownerUserId: ALICE,
        ownerDisplayName: 'Alice A.',
        productCode: 'CURRENT',
        currency: 'MAD',
        balance: 25000,
        overdraftLimit: 0,
        dailyTransferLimit: 50000,
        perTransferLimit: 30000,
        status: 'ACTIVE',
        openedAt: '2026-12-11T10:00:00Z',
        closedAt: null,
        frozen: false,
      } satisfies Account),
    ),
  )
  return { state, alertSearches, transferSearches, resolves, assigns }
}

const main = () => within(screen.getByRole('main'))
const transferPanel = () => screen.findByRole('region', { name: 'Transfer' })

describe('staff fraud alerts', () => {
  it('resolving FALSE_POSITIVE completes the held transfer (fraud.http scenario 1)', async () => {
    const { resolves } = bank('EMPLOYEE')
    const { router } = renderRoute('/back-office/alerts')

    const table = await screen.findByRole('table', { name: 'Fraud alerts' })
    const [row] = within(table).getAllByRole('row').slice(1)
    expect(row).toHaveTextContent('High')
    expect(row).toHaveTextContent('70')
    expect(row).toHaveTextContent('High amount, First payment to this account')
    await userEvent.click(within(row).getByRole('link', { name: 'Open alert 7' }))
    expect(router.state.location.pathname).toBe('/back-office/alerts/7')

    // The details: score, rules, whose; the held transfer.
    expect(await main().findByRole('heading', { level: 1, name: 'Alert #7' })).toBeInTheDocument()
    expect(screen.getByRole('region', { name: 'Why it was raised' })).toHaveTextContent('70 / 100')
    expect(await screen.findByRole('link', { name: 'Alice Amrani' })).toHaveAttribute('href', `/back-office/customers/${ALICE}`)
    expect(await within(await transferPanel()).findByText('On hold')).toBeInTheDocument()
    expect(await transferPanel()).toHaveTextContent(/MAD\s20,000\.00/)

    const form = screen.getByRole('form', { name: 'Resolve the alert' })
    await userEvent.click(within(form).getByLabelText('False positive: the customer is fine'))
    await userEvent.type(within(form).getByLabelText('Notes'), "  Called Alice: she is buying Bob's car.  ")
    await userEvent.click(within(form).getByRole('button', { name: 'Resolve' }))
    const dialog = await screen.findByRole('dialog', { name: 'Resolve as false positive?' })
    expect(dialog).toHaveTextContent('A held transfer is sent')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Resolve' }))

    expect(resolves).toEqual([{ id: 7, body: { status: 'FALSE_POSITIVE', notes: "Called Alice: she is buying Bob's car." } }])
    expect(await screen.findByRole('region', { name: 'Decision' })).toHaveTextContent("Called Alice: she is buying Bob's car.")
    expect(screen.queryByRole('form', { name: 'Resolve the alert' })).not.toBeInTheDocument()
    // The ledger applies it a moment later: the panel keeps asking until the transfer is sent.
    expect(await within(await transferPanel()).findByText('Sent', undefined, { timeout: 6000 })).toBeInTheDocument()
    expect(within(await transferPanel()).queryByText('The ledger applies the decision…')).not.toBeInTheDocument()
  })

  it('notes are required before anything is sent', async () => {
    const { resolves } = bank('EMPLOYEE')
    renderRoute('/back-office/alerts/7')

    const form = await screen.findByRole('form', { name: 'Resolve the alert' })
    await userEvent.click(within(form).getByLabelText('Confirmed fraud'))
    await userEvent.type(within(form).getByLabelText('Notes'), '   ')
    await userEvent.click(within(form).getByRole('button', { name: 'Resolve' }))

    expect(within(form).getByText('Write why: the next reader must understand the decision.')).toBeInTheDocument()
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(resolves).toEqual([])
  })

  it("someone else's earlier decision (409): the page shows theirs instead of the form", async () => {
    const { state } = bank('EMPLOYEE')
    renderRoute('/back-office/alerts/7')

    const form = await screen.findByRole('form', { name: 'Resolve the alert' })
    // A colleague resolves it while this page is open.
    Object.assign(state.alerts[0], { status: 'CONFIRMED_FRAUD', resolutionNotes: 'Stolen phone', resolvedBy: OMAR })
    await userEvent.click(within(form).getByLabelText('False positive: the customer is fine'))
    await userEvent.type(within(form).getByLabelText('Notes'), 'ok')
    await userEvent.click(within(form).getByRole('button', { name: 'Resolve' }))
    await userEvent.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Resolve' }))

    // The answer refetches the alert: it is resolved, so the form gives way to the colleague's decision.
    const decision = await screen.findByRole('region', { name: 'Decision' })
    expect(decision).toHaveTextContent('Confirmed fraud')
    expect(decision).toHaveTextContent('Stolen phone')
    expect(await within(decision).findByText('Omar Bennani')).toBeInTheDocument()
    expect(screen.queryByRole('form', { name: 'Resolve the alert' })).not.toBeInTheDocument()
  })

  it('an admin assigns an employee; an employee sees no assign form', async () => {
    const { assigns } = bank('ADMIN')
    const { unmount } = renderRoute('/back-office/alerts/7')

    const form = await screen.findByRole('form', { name: 'Assign the alert' })
    await userEvent.click(within(form).getByLabelText('Employee'))
    await userEvent.click(await screen.findByRole('option', { name: /Omar Bennani/ }))
    await userEvent.click(within(form).getByRole('button', { name: 'Assign' }))

    expect(assigns).toEqual([{ id: 7, body: { assigneeId: OMAR } }])
    expect(await within(await screen.findByRole('region', { name: 'Assigned to' })).findByText('Omar Bennani')).toBeInTheDocument()
    expect(await screen.findByText('Investigating')).toBeInTheDocument()
    unmount()

    bank('EMPLOYEE')
    renderRoute('/back-office/alerts/7')
    expect(await screen.findByRole('form', { name: 'Resolve the alert' })).toBeInTheDocument()
    expect(screen.queryByRole('form', { name: 'Assign the alert' })).not.toBeInTheDocument()
  })

  it('a resolved alert shows its decision, without forms', async () => {
    bank('EMPLOYEE', {
      alerts: [alertOf(7, { status: 'CONFIRMED_FRAUD', resolvedBy: OMAR, resolvedAt: '2026-12-13T11:00:00Z', resolutionNotes: 'Stolen phone' })],
      transfers: [transferOf(300, 't-7', { status: 'REJECTED' })],
    })
    renderRoute('/back-office/alerts/7')

    const decision = await screen.findByRole('region', { name: 'Decision' })
    expect(decision).toHaveTextContent('Confirmed fraud')
    expect(await within(decision).findByText('Omar Bennani')).toBeInTheDocument()
    expect(decision).toHaveTextContent('Stolen phone')
    expect(screen.queryByRole('form')).not.toBeInTheDocument()
    expect(await within(await transferPanel()).findByText('Refused')).toBeInTheDocument()
  })

  it('filters are in the address and sent to the server; a new filter starts at page 1', async () => {
    const { alertSearches } = bank('EMPLOYEE', { alerts: [alertOf(7), alertOf(8, { severity: 'CRITICAL', decision: 'BLOCK', riskScore: 90 })] })
    const { router } = renderRoute('/back-office/alerts?status=OPEN&page=3')
    await screen.findByLabelText('Status')

    await userEvent.click(screen.getByLabelText('Severity'))
    await userEvent.click(await screen.findByRole('option', { name: 'Critical' }))

    expect(router.state.location.search).toBe('?status=OPEN&severity=CRITICAL')
    await expect.poll(() => Object.fromEntries(alertSearches.at(-1)!)).toEqual({ page: '0', size: '20', status: 'OPEN', severity: 'CRITICAL' })
    // The old answer stays on screen (faded) while the new one comes.
    const rows = () => within(screen.getByRole('table', { name: 'Fraud alerts' })).getAllByRole('row').slice(1)
    await waitFor(() => expect(rows()).toHaveLength(1))
    expect(rows()[0]).toHaveTextContent('Critical')
  })

  it('an unknown alert number says so', async () => {
    bank('EMPLOYEE')
    renderRoute('/back-office/alerts/999')

    expect(await main().findByRole('heading', { name: 'Alert not found' })).toBeInTheDocument()
  })
})

describe('held transfers', () => {
  it('lists ON_HOLD transfers, each linked to its alert (or its own page without one)', async () => {
    const { transferSearches } = bank('EMPLOYEE', {
      alerts: [alertOf(7), alertOf(9, { status: 'INVESTIGATING', transferReference: 't-9' })],
      transfers: [transferOf(300, 't-7'), transferOf(301, 't-9', { amount: 30000 }), transferOf(302, 't-x', { holdReason: 'FRAUD_UNAVAILABLE', amount: 5000 })],
    })
    renderRoute('/back-office/held-transfers')

    const rows = within(await screen.findByRole('table', { name: 'Transfers on hold' })).getAllByRole('row').slice(1)
    expect(transferSearches[0]).toEqual({ status: 'ON_HOLD', page: 0, size: 20 })
    expect(rows).toHaveLength(3)
    expect(await within(rows[0]).findByRole('link', { name: 'Alert #7' })).toHaveAttribute('href', '/back-office/alerts/7')
    expect(await within(rows[1]).findByRole('link', { name: 'Alert #9' })).toHaveAttribute('href', '/back-office/alerts/9')
    expect(within(rows[2]).getByRole('link', { name: 'Transfer #302' })).toHaveAttribute('href', '/transfers/302')
    expect(rows[2]).toHaveTextContent('Fraud check unavailable')
    expect(await within(rows[0]).findByText('Alice A.')).toBeInTheDocument()
  })
})
