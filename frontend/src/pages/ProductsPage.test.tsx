import { screen, within } from '@testing-library/react'
import { http, HttpResponse } from 'msw'
import { describe, expect, it, vi } from 'vitest'
import { productsHandler } from '../test/data'
import { renderRoute } from '../test/renderRoute'
import { server } from '../test/server'

describe('products page', () => {
  it('lists the products from the API', async () => {
    server.use(productsHandler())
    renderRoute('/products')

    // findBy... waits: the list appears only once the (fake) API has answered.
    const list = await screen.findByRole('list', { name: 'Products' })
    const items = within(list).getAllByRole('listitem')
    expect(items).toHaveLength(2)

    const current = items[0]
    expect(within(current).getByRole('heading', { name: 'Current account' })).toBeInTheDocument()
    // toHaveTextContent treats the no-break space as a space.
    expect(current).toHaveTextContent('Monthly feeMAD 10.00')
    expect(current).toHaveTextContent('OverdraftMAD 1,000.00')
    expect(items[1]).toHaveTextContent('Interest1.5 % a year')
  })

  it('shows a spinner while waiting for the API', async () => {
    server.use(productsHandler())
    renderRoute('/products')

    expect(screen.getByRole('progressbar', { name: 'Loading products' })).toBeInTheDocument()
    await screen.findByRole('list', { name: 'Products' })
    expect(screen.queryByRole('progressbar')).not.toBeInTheDocument()
  })

  it('shows a message when the API fails', async () => {
    server.use(
      http.get('/api/products', () =>
        HttpResponse.json({ code: 'SERVICE_UNAVAILABLE', message: 'Service unavailable' }, { status: 503 }),
      ),
    )
    renderRoute('/products')

    // The snackbar (from the one central place) says why; the page says it is empty.
    expect(await screen.findByRole('alert')).toHaveTextContent('The bank is not available right now')
    expect(screen.getByRole('status')).toHaveTextContent('The products could not be loaded.')
    expect(screen.queryByRole('list', { name: 'Products' })).not.toBeInTheDocument()
  })

  it('says so when no product is offered', async () => {
    server.use(productsHandler([]))
    renderRoute('/products')

    expect(await screen.findByText('No products are offered right now.')).toBeInTheDocument()
  })

  it('sends the call with cookies, for the refresh token later', async () => {
    server.use(productsHandler([]))
    // Look at the request the app hands to fetch (MSW rebuilds requests in Node, which
    // loses this setting, so its copy can't tell us).
    const fetchSpy = vi.spyOn(globalThis, 'fetch')
    renderRoute('/products')

    await screen.findByText('No products are offered right now.')
    // The startup refresh is a call too; pick the products call.
    const requests = fetchSpy.mock.calls.map(([input]) => input).filter((input): input is Request => input instanceof Request)
    const request = requests.find((r) => r.url.endsWith('/api/products'))!
    expect(request.url).toBe(`${window.location.origin}/api/products`)
    expect(request.credentials).toBe('include')
  })
})
