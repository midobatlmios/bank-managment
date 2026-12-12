import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { describe, expect, it } from 'vitest'
import type { Account } from '../features/accounts/accountsApi'
import type { Transfer } from '../features/transfers/transfersApi'
import type { User } from '../features/auth/authSlice'
import { authResponse, productsHandler } from '../test/data'
import { renderRoute } from '../test/renderRoute'
import { server } from '../test/server'

const account: Account = {
  id: 41,
  accountNumber: '007780000000000000004127',
  ownerUserId: 7,
  ownerDisplayName: 'Amina Benali',
  productCode: 'CURRENT',
  currency: 'MAD',
  balance: 4500,
  overdraftLimit: 1000,
  dailyTransferLimit: 20000,
  perTransferLimit: 10000,
  status: 'ACTIVE',
  openedAt: '2026-11-01T09:00:00Z',
  closedAt: null,
  frozen: false,
}

const held: Transfer = {
  id: 77,
  reference: '3f2c9a1e-7d4b-4c55-9a51-0d6c1b2e8f10',
  status: 'ON_HOLD',
  fromAccountId: 41,
  amount: 2500,
  currency: 'MAD',
  description: 'New laptop',
  holdReason: 'FRAUD_REVIEW',
  holdExpiresAt: '2026-12-14T10:00:00Z',
  failureCode: null,
  createdAt: '2026-12-12T10:00:00Z',
  completedAt: null,
}

const cancelled: Transfer = { ...held, status: 'CANCELLED', failureCode: 'CANCELLED' }

/** The bank: GET answers from `states` in turn (the last one repeats); POST cancel with `cancel`. */
function bank(states: Transfer[], cancel: () => Response = () => HttpResponse.json(cancelled), user: Partial<User> = {}) {
  const calls = { gets: 0, cancels: 0 }
  server.use(
    http.post('/auth/refresh', () => HttpResponse.json(authResponse(user))),
    http.get('/api/accounts/my', () => HttpResponse.json([account])),
    http.get('/api/transfers/77', () => HttpResponse.json(states[Math.min(calls.gets++, states.length - 1)])),
    http.post('/api/transfers/77/cancel', () => {
      calls.cancels++
      return cancel()
    }),
    productsHandler(),
  )
  return calls
}

const details = () => screen.findByRole('region', { name: 'Transfer details' })

describe('transfer details', () => {
  it('a hold shows why, until when, and from which account', async () => {
    bank([held])
    renderRoute('/transfers/77')

    const card = await details()
    expect(within(card).getByLabelText('Status: On hold')).toBeInTheDocument()
    expect(card).toHaveTextContent(/MAD\s2,500\.00/)
    expect(card).toHaveTextContent('The bank checks this transfer before sending it.')
    expect(card).toHaveTextContent('A decision comes by 14 Dec 2026, 10:00.')
    expect(await within(card).findByText('0077 8000 0000 0000 0000 4127')).toBeInTheDocument()
    expect(card).toHaveTextContent(held.reference)
  })

  it('cancelling a hold, once confirmed, shows it CANCELLED with code CANCELLED', async () => {
    const calls = bank([held])
    renderRoute('/transfers/77')

    await userEvent.click(within(await details()).getByRole('button', { name: 'Cancel this transfer' }))
    const dialog = screen.getByRole('dialog', { name: 'Cancel this transfer?' })
    expect(dialog).toHaveTextContent('The money stays in your account')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Cancel the transfer' }))

    const card = await details()
    expect(await within(card).findByLabelText('Status: Cancelled')).toBeInTheDocument()
    expect(within(card).getByText('CANCELLED')).toBeInTheDocument() // the code
    expect(card).toHaveTextContent('You cancelled this transfer while it was on hold. No money left your account.')
    expect(card).not.toHaveTextContent('A decision comes by') // no longer a hold
    expect(within(card).queryByRole('button', { name: 'Cancel this transfer' })).not.toBeInTheDocument()
    expect(calls.cancels).toBe(1)
    expect(calls.gets).toBe(1) // the cancel's answer is shown as it is: no second GET
  })

  it('"Keep it" closes the question and cancels nothing', async () => {
    const calls = bank([held])
    renderRoute('/transfers/77')

    await userEvent.click(within(await details()).getByRole('button', { name: 'Cancel this transfer' }))
    await userEvent.click(screen.getByRole('button', { name: 'Keep it' }))

    await expect.poll(() => screen.queryByRole('dialog')).toBeNull()
    expect(within(await details()).getByLabelText('Status: On hold')).toBeInTheDocument()
    expect(calls.cancels).toBe(0)
  })

  it('a hold that ended meanwhile (409): says why, and shows how it ended', async () => {
    const sent: Transfer = { ...held, status: 'COMPLETED', completedAt: '2026-12-12T11:00:00Z' }
    bank([held, sent], () => HttpResponse.json({ code: 'INVALID_STATE', message: 'server says INVALID_STATE', errors: [] }, { status: 409 }))
    renderRoute('/transfers/77')

    await userEvent.click(within(await details()).getByRole('button', { name: 'Cancel this transfer' }))
    await userEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Cancel the transfer' }))

    const card = await details()
    expect(await within(card).findByLabelText('Status: Sent')).toBeInTheDocument() // fetched again
    expect(card).toHaveTextContent('This transfer is no longer on hold, so it could not be cancelled.')
    expect(screen.queryByText('server says INVALID_STATE')).not.toBeInTheDocument() // the page's words, not a snackbar
  })

  it('a failed transfer says why in plain words, with its code, and has no Cancel button', async () => {
    bank([{ ...held, status: 'FAILED', holdReason: null, holdExpiresAt: null, failureCode: 'INSUFFICIENT_FUNDS' }])
    renderRoute('/transfers/77')

    const card = await details()
    expect(within(card).getByLabelText('Status: Not sent')).toBeInTheDocument()
    expect(card).toHaveTextContent('There is not enough money on the account, even with its overdraft. No money left your account.')
    expect(within(card).getByText('INSUFFICIENT_FUNDS')).toBeInTheDocument()
    expect(within(card).queryByRole('button', { name: 'Cancel this transfer' })).not.toBeInTheDocument()
  })

  it('staff see a hold without the Cancel button (only the owner may cancel)', async () => {
    // No /api/accounts/my for staff: the test server fails on any request it doesn't answer.
    server.use(
      http.post('/auth/refresh', () => HttpResponse.json(authResponse({ role: 'EMPLOYEE' }))),
      http.get('/api/transfers/77', () => HttpResponse.json(held)),
      productsHandler(),
    )
    renderRoute('/transfers/77')

    const card = await details()
    expect(within(card).getByLabelText('Status: On hold')).toBeInTheDocument()
    expect(within(card).getByText('#41')).toBeInTheDocument()
    expect(within(card).queryByRole('button', { name: 'Cancel this transfer' })).not.toBeInTheDocument()
  })
})
