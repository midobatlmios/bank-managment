import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { describe, expect, it } from 'vitest'
import type { Account } from '../features/accounts/accountsApi'
import type { User } from '../features/auth/authSlice'
import { authResponse } from '../test/data'
import { renderRoute } from '../test/renderRoute'
import { server } from '../test/server'

/** The ledger for one account: limits (ADMIN) and close (EMPLOYEE), like the server. */
function ledger(role: User['role'], more: Partial<Account> = {}, closeRefusal?: string) {
  const state: { account: Account } = {
    account: {
      id: 41,
      accountNumber: '127001000000000000004170',
      ownerUserId: 21,
      ownerDisplayName: 'Bob B.',
      productCode: 'CURRENT',
      currency: 'MAD',
      balance: 0,
      overdraftLimit: 1000,
      dailyTransferLimit: 20000,
      perTransferLimit: 10000,
      status: 'ACTIVE',
      openedAt: '2026-12-11T10:00:00Z',
      closedAt: null,
      frozen: false,
      activeFreezes: [],
      ...more,
    },
  }
  const sent: unknown[] = []
  server.use(
    http.post('/auth/refresh', () => HttpResponse.json(authResponse({ id: role === 'ADMIN' ? 3 : 12, role }))),
    http.get('/api/accounts/41', () => HttpResponse.json(state.account)),
    http.get('/api/accounts/41/statement', () => HttpResponse.json({ content: [], page: 0, size: 20, totalElements: 0, totalPages: 0 })),
    http.put('/api/accounts/41/limits', async ({ request }) => {
      const body = (await request.json()) as Record<'dailyTransferLimit' | 'perTransferLimit' | 'overdraftLimit', string>
      sent.push(body)
      state.account = {
        ...state.account,
        dailyTransferLimit: Number(body.dailyTransferLimit),
        perTransferLimit: Number(body.perTransferLimit),
        overdraftLimit: Number(body.overdraftLimit),
      }
      return HttpResponse.json(state.account)
    }),
    http.post('/api/accounts/41/close', () => {
      sent.push('close')
      if (closeRefusal) return HttpResponse.json({ code: 'INVALID_STATE', message: closeRefusal, errors: [] }, { status: 409 })
      state.account = { ...state.account, status: 'CLOSED', closedAt: '2026-12-13T12:00:00Z' }
      return HttpResponse.json(state.account)
    }),
  )
  return { state, sent }
}

const limits = () => screen.findByRole('region', { name: 'Limits' })

describe('account limits and closing (staff)', () => {
  it('an admin changes the limits; one transfer above a day is refused in the browser', async () => {
    const { sent } = ledger('ADMIN')
    renderRoute('/accounts/41')

    const panel = await limits()
    expect(await within(panel).findByText('MAD 10,000.00')).toBeInTheDocument()
    expect(within(panel).queryByRole('button', { name: 'Close account' })).not.toBeInTheDocument()
    await userEvent.click(within(panel).getByRole('button', { name: 'Change limits' }))

    const form = within(panel).getByRole('form', { name: 'Change the limits' })
    const perTransfer = within(form).getByLabelText('Per transfer')
    expect(perTransfer).toHaveValue('10000.00')
    await userEvent.clear(perTransfer)
    await userEvent.type(perTransfer, '25000')
    await userEvent.click(within(form).getByRole('button', { name: 'Save limits' }))
    expect(within(form).getByText('One transfer can’t be more than the limit for a whole day.')).toBeInTheDocument()
    expect(sent).toEqual([])

    await userEvent.clear(perTransfer)
    await userEvent.type(perTransfer, '15 000,5')
    await userEvent.clear(within(form).getByLabelText('Overdraft'))
    await userEvent.type(within(form).getByLabelText('Overdraft'), '0')
    await userEvent.click(within(form).getByRole('button', { name: 'Save limits' }))

    // Sent as typed strings, never through a JS number.
    expect(sent).toEqual([{ perTransferLimit: '15000.5', dailyTransferLimit: '20000.00', overdraftLimit: '0' }])
    expect(await within(panel).findByText('MAD 15,000.50')).toBeInTheDocument()
    expect(await screen.findByText('Limits changed. They apply to the next transfer.')).toBeInTheDocument()
  })

  it('an overdraft below a negative balance is allowed, with a word about what it means', async () => {
    ledger('ADMIN', { balance: -800 })
    renderRoute('/accounts/41')

    const panel = await limits()
    await userEvent.click(await within(panel).findByRole('button', { name: 'Change limits' }))
    const overdraft = within(panel).getByLabelText('Overdraft')
    await userEvent.clear(overdraft)
    await userEvent.type(overdraft, '500')
    expect(within(panel).getByText(/no money can go out until it recovers/)).toBeInTheDocument()
  })

  it('an employee closes an account at 0 after confirming; no limits button', async () => {
    const { sent } = ledger('EMPLOYEE')
    renderRoute('/accounts/41')

    const panel = await limits()
    expect(within(panel).queryByRole('button', { name: 'Change limits' })).not.toBeInTheDocument()
    await userEvent.click(await within(panel).findByRole('button', { name: 'Close account' }))
    const dialog = await screen.findByRole('dialog', { name: 'Close this account?' })
    await userEvent.click(within(dialog).getByRole('button', { name: 'Close account' }))

    expect(sent).toEqual(['close'])
    expect(await screen.findByText('Account closed.')).toBeInTheDocument()
    // A closed account: nothing left to do on it. The account is fetched again after the
    // close, so wait for its new answer (the date) before checking the button is gone.
    expect(await screen.findByText(/Closed on 13 Dec 2026/)).toBeInTheDocument()
    expect(within(await limits()).queryByRole('button', { name: 'Close account' })).not.toBeInTheDocument()
    expect(within(await screen.findByRole('region', { name: 'Freezes' })).getByText('Not frozen, but closed: no money can go in or out.')).toBeInTheDocument()
  })

  it('a balance not at 0 can’t be closed; a 409 shows the server’s reason', async () => {
    ledger('EMPLOYEE', { balance: 150 })
    const first = renderRoute('/accounts/41')

    await userEvent.click(await within(await limits()).findByRole('button', { name: 'Close account' }))
    const dialog = await screen.findByRole('dialog')
    expect(dialog).toHaveTextContent('Only an account at exactly 0 can be closed')
    expect(within(dialog).getByRole('button', { name: 'Close account' })).toBeDisabled()
    first.unmount()

    ledger('EMPLOYEE', {}, 'The account has a transfer on hold')
    renderRoute('/accounts/41')
    await userEvent.click(await within(await limits()).findByRole('button', { name: 'Close account' }))
    const second = await screen.findByRole('dialog')
    await userEvent.click(within(second).getByRole('button', { name: 'Close account' }))
    expect(await within(second).findByText('The account has a transfer on hold')).toBeInTheDocument()
  })
})
