import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { delay, http, HttpResponse } from 'msw'
import { describe, expect, it } from 'vitest'
import type { FraudRule, FraudStats } from '../features/fraud/rulesApi'
import { authResponse } from '../test/data'
import { renderRoute } from '../test/renderRoute'
import { server } from '../test/server'

function rule(id: number, more: Partial<FraudRule>): FraudRule {
  return {
    id,
    code: 'HIGH_AMOUNT',
    name: 'High amount',
    type: 'HIGH_AMOUNT',
    parameters: { minAmount: '20000.00' },
    weight: 40,
    enabled: true,
    version: 0,
    createdAt: '2026-12-01T10:00:00Z',
    updatedAt: '2026-12-01T10:00:00Z',
    ...more,
  }
}

const STATS: FraudStats = {
  totalAlerts: 12,
  alertsBySeverity: { LOW: 0, MEDIUM: 5, HIGH: 4, CRITICAL: 3 },
  alertsByStatus: { OPEN: 2, INVESTIGATING: 1, CONFIRMED_FRAUD: 3, FALSE_POSITIVE: 6 },
  falsePositiveRate: 0.6667,
  topTriggeredRules: [
    { code: 'HIGH_AMOUNT', count: 40 },
    { code: 'VELOCITY', count: 9 },
  ],
}

/** fraud-service's rules API: version checked on PUT (409 CONFLICT), codes unique (409 DUPLICATE). */
function fraudService(rules: FraudRule[]) {
  const state = { rules: [...rules] }
  const sent: { method: string; url: string; body?: unknown }[] = []
  server.use(
    http.post('/auth/refresh', () => HttpResponse.json(authResponse({ id: 3, role: 'ADMIN' }))),
    http.get('/api/fraud/stats', () => HttpResponse.json(STATS)),
    http.get('/api/fraud/rules', () => HttpResponse.json(state.rules)),
    http.put('/api/fraud/rules/:id/:action', ({ params, request }) => {
      sent.push({ method: 'PUT', url: new URL(request.url).pathname })
      state.rules = state.rules.map((r) => (r.id === Number(params.id) ? { ...r, enabled: params.action === 'enable', version: r.version + 1 } : r))
      return HttpResponse.json(state.rules.find((r) => r.id === Number(params.id)))
    }),
    http.put('/api/fraud/rules/:id', async ({ params, request }) => {
      const body = (await request.json()) as { name: string; parameters: FraudRule['parameters']; weight: number; version: number }
      sent.push({ method: 'PUT', url: new URL(request.url).pathname, body })
      const current = state.rules.find((r) => r.id === Number(params.id))!
      if (body.version !== current.version) {
        return HttpResponse.json({ code: 'CONFLICT', message: 'The rule was changed by someone else', errors: [] }, { status: 409 })
      }
      state.rules = state.rules.map((r) => (r === current ? { ...r, ...body, version: r.version + 1 } : r))
      return HttpResponse.json(state.rules.find((r) => r.id === current.id))
    }),
    http.post('/api/fraud/rules', async ({ request }) => {
      const body = (await request.json()) as FraudRule
      sent.push({ method: 'POST', url: '/api/fraud/rules', body })
      if (state.rules.some((r) => r.code === body.code)) {
        return HttpResponse.json({ code: 'DUPLICATE', message: 'A rule with this code already exists', errors: [] }, { status: 409 })
      }
      const created = rule(99, { ...body })
      state.rules.push(created)
      return HttpResponse.json(created, { status: 201 })
    }),
  )
  return { state, sent }
}

describe('fraud rules (admin)', () => {
  it('says the stats are being counted, and says so if they fail; the rules still show', async () => {
    fraudService([rule(1, {})])
    server.use(http.get('/api/fraud/stats', async () => (await delay(300), HttpResponse.json({ code: 'INTERNAL', message: 'x', errors: [] }, { status: 500 }))))
    renderRoute('/back-office/fraud-rules')

    expect(await screen.findByText('Counting the alerts…')).toBeInTheDocument()
    expect(await screen.findByText('The stats could not be loaded. The rules below still work.')).toBeInTheDocument()
    expect(within(await screen.findByRole('table', { name: 'Rules' })).getByText('HIGH_AMOUNT')).toBeInTheDocument()
  })

  it('shows the stats and each rule in words', async () => {
    fraudService([rule(1, {}), rule(2, { code: 'VELOCITY', name: 'Velocity', type: 'VELOCITY', parameters: { maxChecks: 5, windowMinutes: 10 }, weight: 50, enabled: false })])
    renderRoute('/back-office/fraud-rules')

    const stats = await screen.findByRole('region', { name: 'Since the start' })
    expect(await within(stats).findByText('66.7 %')).toBeInTheDocument()
    expect(stats).toHaveTextContent('Alerts12')
    expect(stats).toHaveTextContent('66.7 %')
    expect(stats).toHaveTextContent('Critical 3')
    expect(stats).toHaveTextContent('False positive 6')
    expect(within(stats).getByRole('list')).toHaveTextContent('HIGH_AMOUNT 40')

    const table = await screen.findByRole('table', { name: 'Rules' })
    expect(within(table).getByText('from 20000.00 MAD')).toBeInTheDocument()
    expect(within(table).getByText('more than 5 in 10 min')).toBeInTheDocument()
    expect(within(table).getByRole('switch', { name: 'Velocity on' })).not.toBeChecked()
  })

  it('switches a rule off and on', async () => {
    const { sent } = fraudService([rule(1, {})])
    renderRoute('/back-office/fraud-rules')

    const toggle = await screen.findByRole('switch', { name: 'High amount on' })
    await userEvent.click(toggle)
    expect(await screen.findByText('High amount is off from the next transfer.')).toBeInTheDocument()
    // The list is fetched again after the change (tag): the switch follows the server.
    await waitFor(() => expect(screen.getByRole('switch', { name: 'High amount on' })).not.toBeChecked())
    await userEvent.click(screen.getByRole('switch', { name: 'High amount on' }))
    expect(sent.map((s) => s.url)).toEqual(['/api/fraud/rules/1/disable', '/api/fraud/rules/1/enable'])
  })

  it('edits a rule: the amount is sent as a string, with the version read', async () => {
    const { sent } = fraudService([rule(1, { version: 4 })])
    renderRoute('/back-office/fraud-rules')

    await userEvent.click(await screen.findByRole('button', { name: 'Edit High amount' }))
    const form = await screen.findByRole('form', { name: 'Edit the rule' })
    const amount = within(form).getByLabelText('From an amount of')
    expect(amount).toHaveValue('20000.00')
    await userEvent.clear(amount)
    await userEvent.type(amount, '0')
    await userEvent.click(within(form).getByRole('button', { name: 'Save' }))
    expect(within(form).getByText('An amount above 0, with at most 2 decimals.')).toBeInTheDocument()

    await userEvent.clear(amount)
    await userEvent.type(amount, '25 000')
    await userEvent.clear(within(form).getByLabelText('Weight'))
    await userEvent.type(within(form).getByLabelText('Weight'), '45')
    await userEvent.click(within(form).getByRole('button', { name: 'Save' }))

    expect(sent).toEqual([{ method: 'PUT', url: '/api/fraud/rules/1', body: { name: 'High amount', parameters: { minAmount: '25000.00' }, weight: 45, version: 4 } }])
    expect(await within(await screen.findByRole('table', { name: 'Rules' })).findByText('from 25000.00 MAD')).toBeInTheDocument()
  })

  it("another admin's change first (409) asks to look again", async () => {
    const { state } = fraudService([rule(1, {})])
    renderRoute('/back-office/fraud-rules')

    await userEvent.click(await screen.findByRole('button', { name: 'Edit High amount' }))
    state.rules = state.rules.map((r) => ({ ...r, version: 1 })) // someone saved meanwhile
    const form = await screen.findByRole('form', { name: 'Edit the rule' })
    await userEvent.click(within(form).getByRole('button', { name: 'Save' }))

    expect(await within(form).findByText(/Someone changed this rule since you opened it/)).toBeInTheDocument()
  })

  it('creates a rule of a chosen type, with its own settings; a taken code shows under the box', async () => {
    const { sent } = fraudService([rule(1, {})])
    renderRoute('/back-office/fraud-rules')

    await userEvent.click(await screen.findByRole('button', { name: 'New rule' }))
    const form = await screen.findByRole('form', { name: 'New rule' })
    await userEvent.click(within(form).getByRole('combobox', { name: 'Type' }))
    await userEvent.click(await screen.findByRole('option', { name: 'Several refused transfers' }))
    await userEvent.type(within(form).getByLabelText('Code'), 'HIGH_AMOUNT')
    await userEvent.type(within(form).getByLabelText('Name'), 'Refusals')
    await userEvent.type(within(form).getByLabelText('Weight'), '25')
    await userEvent.type(within(form).getByLabelText('At least (refused transfers)'), '4')
    await userEvent.type(within(form).getByLabelText('Within (minutes)'), '2000')
    await userEvent.click(within(form).getByRole('button', { name: 'Create' }))
    expect(within(form).getByText('A whole number from 1 to 1440.')).toBeInTheDocument()

    await userEvent.clear(within(form).getByLabelText('Within (minutes)'))
    await userEvent.type(within(form).getByLabelText('Within (minutes)'), '30')
    await userEvent.click(within(form).getByRole('button', { name: 'Create' }))
    expect(await within(form).findByText('Another rule already has this code.')).toBeInTheDocument()

    await userEvent.clear(within(form).getByLabelText('Code'))
    await userEvent.type(within(form).getByLabelText('Code'), 'MANY_REFUSALS')
    await userEvent.click(within(form).getByRole('button', { name: 'Create' }))
    expect(sent.at(-1)).toEqual({
      method: 'POST',
      url: '/api/fraud/rules',
      body: { code: 'MANY_REFUSALS', name: 'Refusals', type: 'REPEATED_FAILURES', parameters: { minFailures: 4, windowMinutes: 30 }, weight: 25, enabled: true },
    })
    expect(await within(await screen.findByRole('table', { name: 'Rules' })).findByText('4 refused in 30 min')).toBeInTheDocument()
  })
})
