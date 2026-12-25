import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { describe, expect, it } from 'vitest'
import type { Product } from '../features/products/productsApi'
import { authResponse } from '../test/data'
import { renderRoute } from '../test/renderRoute'
import { server } from '../test/server'

const CURRENT: Product = {
  id: 1,
  code: 'CURRENT',
  name: 'Current account',
  monthlyFee: 15,
  annualInterestRate: 0,
  defaultOverdraftLimit: 1000,
  defaultDailyTransferLimit: 5000,
  defaultPerTransferLimit: 2000,
  maxAccountsPerUser: 3,
  active: true,
  createdAt: '2026-12-01T10:00:00Z',
  updatedAt: '2026-12-01T10:00:00Z',
}

/** The ledger's products: GET lists active ones only, unless includeInactive=true, like the server. */
function ledger(products: Product[] = [CURRENT]) {
  const state = { products }
  const sent: { method: string; url: string; body?: unknown }[] = []
  server.use(
    http.post('/auth/refresh', () => HttpResponse.json(authResponse({ id: 3, role: 'ADMIN' }))),
    http.get('/api/products', ({ request }) => {
      const all = new URL(request.url).searchParams.get('includeInactive') === 'true'
      return HttpResponse.json(state.products.filter((p) => all || p.active))
    }),
    http.post('/api/products', async ({ request }) => {
      const body = (await request.json()) as Record<string, string>
      sent.push({ method: 'POST', url: '/api/products', body })
      if (state.products.some((p) => p.code === body.code)) {
        return HttpResponse.json({ code: 'CONFLICT', message: 'An account product with this code already exists', errors: [] }, { status: 409 })
      }
      const created = { ...CURRENT, ...body, id: 2, monthlyFee: Number(body.monthlyFee), annualInterestRate: Number(body.annualInterestRate) } as Product
      state.products.push(created)
      return HttpResponse.json(created, { status: 201 })
    }),
    http.put('/api/products/:id', async ({ params, request }) => {
      const body = (await request.json()) as Record<string, string>
      sent.push({ method: 'PUT', url: `/api/products/${params.id}`, body })
      state.products = state.products.map((p) => (p.id === Number(params.id) ? { ...p, name: body.name, monthlyFee: Number(body.monthlyFee) } : p))
      return HttpResponse.json(state.products.find((p) => p.id === Number(params.id)))
    }),
    http.put('/api/products/:id/activate', ({ params }) => {
      sent.push({ method: 'PUT', url: `/api/products/${params.id}/activate` })
      state.products = state.products.map((p) => (p.id === Number(params.id) ? { ...p, active: true } : p))
      return HttpResponse.json(state.products.find((p) => p.id === Number(params.id)))
    }),
    http.put('/api/products/:id/deactivate', ({ params }) => {
      sent.push({ method: 'PUT', url: `/api/products/${params.id}/deactivate` })
      state.products = state.products.map((p) => (p.id === Number(params.id) ? { ...p, active: false } : p))
      return HttpResponse.json(state.products.find((p) => p.id === Number(params.id)))
    }),
  )
  return { state, sent }
}

describe('products (admin)', () => {
  it('creates a product: amounts as typed strings; per transfer above a day is refused first; a taken code shows under the box', async () => {
    const { sent } = ledger()
    renderRoute('/back-office/products')

    expect(await within(await screen.findByRole('table', { name: 'Products' })).findByText('Current account')).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'New product' }))
    const form = await screen.findByRole('form', { name: 'New product' })
    const type = (label: string, text: string) => userEvent.type(within(form).getByLabelText(label), text)
    await type('Code', 'CURRENT')
    await type('Name', 'Premium account')
    await userEvent.clear(within(form).getByLabelText('Monthly fee'))
    await type('Monthly fee', '49,9')
    await type('Per transfer limit', '30000')
    await type('Daily limit', '20000')
    await userEvent.clear(within(form).getByLabelText('Yearly interest'))
    await type('Yearly interest', '1.5')
    await userEvent.click(within(form).getByRole('button', { name: 'Create' }))
    expect(await within(form).findByText('Can’t be more than the daily limit.')).toBeInTheDocument()
    expect(sent).toEqual([])

    await userEvent.clear(within(form).getByLabelText('Per transfer limit'))
    await type('Per transfer limit', '10000')
    await userEvent.click(within(form).getByRole('button', { name: 'Create' }))
    expect(await within(form).findByText('Another product already has this code.')).toBeInTheDocument()

    await userEvent.clear(within(form).getByLabelText('Code'))
    await type('Code', 'PREMIUM')
    await userEvent.click(within(form).getByRole('button', { name: 'Create' }))
    expect(sent.at(-1)).toEqual({
      method: 'POST',
      url: '/api/products',
      body: {
        code: 'PREMIUM',
        name: 'Premium account',
        monthlyFee: '49.9',
        annualInterestRate: '1.5',
        defaultOverdraftLimit: '0.00',
        defaultDailyTransferLimit: '20000',
        defaultPerTransferLimit: '10000',
        maxAccountsPerUser: 1,
        active: true,
      },
    })
    expect(await within(screen.getByRole('table', { name: 'Products' })).findByText('Premium account')).toBeInTheDocument()
  })

  it('edits a product, starting from its values', async () => {
    const { sent } = ledger()
    renderRoute('/back-office/products')

    await userEvent.click(await screen.findByRole('button', { name: 'Edit Current account' }))
    const form = await screen.findByRole('form', { name: 'Edit the product' })
    expect(within(form).getByLabelText('Monthly fee')).toHaveValue('15.00')
    await userEvent.clear(within(form).getByLabelText('Monthly fee'))
    await userEvent.type(within(form).getByLabelText('Monthly fee'), '20')
    await userEvent.click(within(form).getByRole('button', { name: 'Save' }))

    expect(sent).toEqual([
      {
        method: 'PUT',
        url: '/api/products/1',
        body: expect.objectContaining({ code: 'CURRENT', monthlyFee: '20', defaultPerTransferLimit: '2000.00', maxAccountsPerUser: 3, active: true }),
      },
    ])
    expect(await within(screen.getByRole('table', { name: 'Products' })).findByText('MAD 20.00')).toBeInTheDocument()
  })

  it('deactivates a product after a confirmation; it stays in the list, marked Inactive', async () => {
    const { sent } = ledger()
    renderRoute('/back-office/products')

    await userEvent.click(await screen.findByRole('button', { name: 'Deactivate Current account' }))
    const dialog = await screen.findByRole('dialog', { name: 'Deactivate Current account?' })
    expect(dialog).toHaveTextContent('You can reactivate it later')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Deactivate' }))

    expect(sent).toEqual([{ method: 'PUT', url: '/api/products/1/deactivate' }])
    expect(await screen.findByText('Inactive')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Reactivate Current account', hidden: true })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Deactivate Current account', hidden: true })).not.toBeInTheDocument()
  })

  it('reactivates an inactive product', async () => {
    const { sent } = ledger([{ ...CURRENT, active: false }])
    renderRoute('/back-office/products')

    await userEvent.click(await screen.findByRole('button', { name: 'Reactivate Current account' }))

    expect(await screen.findByText('Current account is offered again.')).toBeInTheDocument()
    expect(await screen.findByRole('button', { name: 'Deactivate Current account' })).toBeInTheDocument()
    expect(screen.queryByText('Inactive')).not.toBeInTheDocument()
    expect(sent).toEqual([{ method: 'PUT', url: '/api/products/1/activate' }])
  })

  it('editing an inactive product does not reactivate it', async () => {
    const { sent } = ledger([{ ...CURRENT, active: false }])
    renderRoute('/back-office/products')

    await userEvent.click(await screen.findByRole('button', { name: 'Edit Current account' }))
    await userEvent.click(within(await screen.findByRole('form', { name: 'Edit the product' })).getByRole('button', { name: 'Save' }))

    await waitFor(() => expect(sent).toEqual([{ method: 'PUT', url: '/api/products/1', body: expect.objectContaining({ active: false }) }]))
  })
})
