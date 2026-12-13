import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { describe, expect, it } from 'vitest'
import type { Account, AccountFreeze } from '../features/accounts/accountsApi'
import type { User } from '../features/auth/authSlice'
import { authResponse } from '../test/data'
import { renderRoute } from '../test/renderRoute'
import { server } from '../test/server'

const NADIA = 12 // an employee

function freezeOf(id: number, type: AccountFreeze['type'], more: Partial<AccountFreeze> = {}): AccountFreeze {
  return {
    id,
    accountId: 41,
    type,
    reason: type === 'FRAUD' ? 'Fraud alert 5420 (CRITICAL)' : 'Customer reported a stolen card',
    externalRef: type === 'FRAUD' ? '5420' : null,
    createdBy: type === 'FRAUD' ? null : NADIA,
    createdAt: '2026-12-13T10:00:00Z',
    releasedAt: null,
    releasedBy: null,
    releaseNote: null,
    ...more,
  }
}

/**
 * The ledger's account and freeze endpoints, like the server: active freezes only for staff;
 * an employee may create MANUAL freezes and release MANUAL ones (else 403); an admin any.
 */
function ledger(role: User['role'], freezes: AccountFreeze[] = []) {
  const state = { freezes: [...freezes] }
  const created: unknown[] = []
  const released: { freezeId: number; body: unknown }[] = []
  const account = (): Account => ({
    id: 41,
    accountNumber: '127001000000000000004170',
    ownerUserId: 21,
    ownerDisplayName: 'Bob B.',
    productCode: 'CURRENT',
    currency: 'MAD',
    balance: 24500,
    overdraftLimit: 1000,
    dailyTransferLimit: 100000,
    perTransferLimit: 50000,
    status: 'ACTIVE',
    openedAt: '2026-12-11T10:00:00Z',
    closedAt: null,
    frozen: state.freezes.length > 0,
    ...(role === 'CUSTOMER' ? {} : { activeFreezes: state.freezes }),
  })
  server.use(
    http.post('/auth/refresh', () => HttpResponse.json(authResponse({ id: role === 'ADMIN' ? 3 : role === 'EMPLOYEE' ? NADIA : 21, role }))),
    http.get('/api/accounts/41', () => HttpResponse.json(account())),
    http.get('/api/fraud/alerts', () => HttpResponse.json({ content: [], page: 0, size: 20, totalElements: 0, totalPages: 0 })),
    http.get('/api/accounts/41/statement', () => HttpResponse.json({ content: [], page: 0, size: 20, totalElements: 0, totalPages: 0 })),
    http.get('/api/users/:id', ({ params }) =>
      HttpResponse.json({ id: Number(params.id), firstName: 'Nadia', lastName: 'Alaoui', role: 'EMPLOYEE' }),
    ),
    http.post('/api/accounts/41/freezes', async ({ request }) => {
      const body = (await request.json()) as { reason: string }
      created.push(body)
      const freeze = freezeOf(100 + state.freezes.length, 'MANUAL', { reason: body.reason })
      state.freezes.push(freeze)
      return HttpResponse.json(freeze, { status: 201 })
    }),
    http.post('/api/accounts/41/freezes/:freezeId/release', async ({ params, request }) => {
      const freezeId = Number(params.freezeId)
      released.push({ freezeId, body: await request.json() })
      const freeze = state.freezes.find((f) => f.id === freezeId)
      if (!freeze) return HttpResponse.json({ code: 'INVALID_STATE', message: 'Account freeze has already been released', errors: [] }, { status: 409 })
      if (role !== 'ADMIN' && freeze.type !== 'MANUAL') {
        return HttpResponse.json({ code: 'FORBIDDEN', message: 'Employees may release manual freezes only', errors: [] }, { status: 403 })
      }
      state.freezes = state.freezes.filter((f) => f.id !== freezeId)
      return HttpResponse.json({ ...freeze, releasedAt: '2026-12-13T11:00:00Z' })
    }),
  )
  return { state, created, released }
}

const panel = () => screen.findByRole('region', { name: 'Freezes' })

describe('account freezes', () => {
  it('a FRAUD freeze shows, and is gone after its alert is resolved (fraud.http scenario 2)', async () => {
    const { state } = ledger('EMPLOYEE', [freezeOf(9, 'FRAUD')])
    const first = renderRoute('/accounts/41')

    const fraud = await within(await panel()).findByRole('listitem', { name: 'Fraud freeze' })
    expect(await panel()).toHaveTextContent('Frozen: money can come in, but not go out.')
    expect(fraud).toHaveTextContent('Fraud alert 5420 (CRITICAL)')
    expect(fraud).toHaveTextContent('by the bank’s checks')
    expect(within(fraud).getByRole('link', { name: 'Alert #5420' })).toHaveAttribute('href', '/back-office/alerts/5420')
    // An employee can't release a FRAUD freeze (the API says ADMIN): no button that can only fail.
    expect(within(fraud).queryByRole('button')).not.toBeInTheDocument()

    // The alert is resolved FALSE_POSITIVE elsewhere: the ledger releases the freeze. Coming back
    // to the account asks again (a cached copy would still show the freeze).
    await first.router.navigate('/back-office/alerts')
    expect(await screen.findByRole('heading', { level: 1, name: 'Fraud alerts' })).toBeInTheDocument()
    state.freezes = []
    await first.router.navigate('/accounts/41')
    expect(await within(await panel()).findByText('Not frozen: money can go in and out.')).toBeInTheDocument()
  })

  it('an employee freezes the account by hand, with a reason, and releases that freeze', async () => {
    const { created, released } = ledger('EMPLOYEE')
    renderRoute('/accounts/41')

    const form = await screen.findByRole('form', { name: 'Freeze the account' })
    await userEvent.click(within(form).getByRole('button', { name: 'Freeze' }))
    expect(within(form).getByText('Write why: whoever releases it must know.')).toBeInTheDocument()
    expect(created).toEqual([])

    await userEvent.type(within(form).getByLabelText('Reason for a new freeze'), ' Customer reported a stolen card ')
    await userEvent.click(within(form).getByRole('button', { name: 'Freeze' }))
    expect(created).toEqual([{ reason: 'Customer reported a stolen card' }])
    const manual = await within(await panel()).findByRole('listitem', { name: 'Manual freeze' })
    expect(await within(manual).findByText(/by Nadia Alaoui/)).toBeInTheDocument()

    await userEvent.click(within(manual).getByRole('button', { name: 'Release the manual freeze' }))
    const dialog = await screen.findByRole('dialog', { name: 'Release this manual freeze?' })
    expect(dialog).toHaveTextContent('The account can send money again after this.')
    await userEvent.type(within(dialog).getByLabelText('Note (optional)'), 'Card found')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Release' }))

    expect(released).toEqual([{ freezeId: 100, body: { note: 'Card found' } }])
    expect(await within(await panel()).findByText('Not frozen: money can go in and out.')).toBeInTheDocument()
    expect(await screen.findByText('Freeze released: the account can send money again.')).toBeInTheDocument()
  })

  it('an admin may release any freeze (a FRAUD one with a warning), but not create one', async () => {
    const { released } = ledger('ADMIN', [freezeOf(9, 'FRAUD'), freezeOf(10, 'MANUAL')])
    renderRoute('/accounts/41')

    expect(await panel()).toHaveTextContent('until all 2 freezes are released')
    expect(screen.queryByRole('form', { name: 'Freeze the account' })).not.toBeInTheDocument()
    const fraud = within(await panel()).getByRole('listitem', { name: 'Fraud freeze' })
    await userEvent.click(within(fraud).getByRole('button', { name: 'Release the fraud freeze' }))

    const dialog = await screen.findByRole('dialog', { name: 'Release this fraud freeze?' })
    expect(dialog).toHaveTextContent('normally goes by itself when its alert is resolved as a false positive')
    expect(dialog).toHaveTextContent('The account stays frozen by its other freezes.')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Release' }))

    expect(released).toEqual([{ freezeId: 9, body: { note: '' } }])
    expect(await screen.findByText('Freeze released. The account stays frozen by its other freezes.')).toBeInTheDocument()
    // The account is fetched again after the release (cache tag): the FRAUD freeze leaves the list.
    await waitFor(() => expect(screen.queryByRole('listitem', { name: 'Fraud freeze' })).not.toBeInTheDocument())
    expect(within(await panel()).getByRole('listitem', { name: 'Manual freeze' })).toBeInTheDocument()
  })

  it("someone else's release first (409) shows the server's words", async () => {
    const { state } = ledger('EMPLOYEE', [freezeOf(10, 'MANUAL')])
    renderRoute('/accounts/41')

    await userEvent.click(await within(await panel()).findByRole('button', { name: 'Release the manual freeze' }))
    state.freezes = [] // a colleague released it a moment ago
    const dialog = await screen.findByRole('dialog')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Release' }))

    expect(await within(dialog).findByText('Account freeze has already been released')).toBeInTheDocument()
  })

  it('a customer sees no freezes panel on their own statement', async () => {
    ledger('CUSTOMER')
    renderRoute('/accounts/41')

    expect(await screen.findByText('No transactions yet.')).toBeInTheDocument()
    expect(screen.queryByRole('region', { name: 'Freezes' })).not.toBeInTheDocument()
  })
})
