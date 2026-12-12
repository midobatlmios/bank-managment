import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it } from 'vitest'
import { productsHandler } from '../test/data'
import { renderRoute, useScreen } from '../test/renderRoute'
import { server } from '../test/server'

describe('app shell', () => {
  // The Products page calls the API; these tests only look at the frame around it.
  beforeEach(() => server.use(productsHandler()))

  // Each route, with the heading its page shows. The 404 row is any unknown address.
  it.each([
    ['/', 'Welcome'],
    ['/products', 'Products'],
    ['/no/such/page', 'Page not found'],
  ])('shows %s inside the shell', async (path, heading) => {
    useScreen('wide')
    renderRoute(path)

    // The shell: the top bar and the menu...
    expect(screen.getByRole('banner')).toHaveTextContent('Bank')
    expect(screen.getByRole('navigation', { name: 'Main menu' })).toBeInTheDocument()
    // ...and the page inside its main area, not somewhere else ("/" waits for the session check).
    expect(await within(screen.getByRole('main')).findByRole('heading', { level: 1, name: heading })).toBeInTheDocument()
  })

  it('moves to a page from the menu and marks it as the current one', async () => {
    useScreen('wide')
    const { router } = renderRoute('/')
    const menu = screen.getByRole('navigation', { name: 'Main menu' })

    await userEvent.click(within(menu).getByRole('link', { name: 'Products' }))

    expect(router.state.location.pathname).toBe('/products')
    expect(within(screen.getByRole('main')).getByRole('heading', { name: 'Products' })).toBeInTheDocument()
    expect(within(menu).getByRole('link', { name: 'Products' })).toHaveAttribute('aria-current', 'page')
    expect(within(menu).getByRole('link', { name: 'Home' })).not.toHaveAttribute('aria-current')
  })

  it('goes back to the start from the 404 page', async () => {
    useScreen('wide')
    const { router } = renderRoute('/missing')

    await userEvent.click(screen.getByRole('link', { name: 'Back to the start' }))

    expect(router.state.location.pathname).toBe('/')
  })

  it('on a phone, hides the menu until the menu button is pressed', async () => {
    useScreen('phone')
    renderRoute('/')

    expect(screen.queryByRole('navigation', { name: 'Main menu' })).not.toBeInTheDocument()

    await userEvent.click(screen.getByRole('button', { name: 'Open menu' }))
    await userEvent.click(screen.getByRole('link', { name: 'Products' }))

    // Choosing a page closes the menu again, so the page is not hidden behind it.
    expect(within(screen.getByRole('main', { hidden: true })).getByRole('heading', { name: 'Products', hidden: true })).toBeInTheDocument()
    await expect.poll(() => screen.queryByRole('navigation', { name: 'Main menu' })).toBeNull()
  })

  it('has no menu button on a wide screen', () => {
    useScreen('wide')
    renderRoute('/')

    expect(screen.queryByRole('button', { name: 'Open menu' })).not.toBeInTheDocument()
  })
})
