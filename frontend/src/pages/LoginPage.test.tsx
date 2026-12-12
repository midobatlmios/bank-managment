import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { describe, expect, it, vi } from 'vitest'
import { authResponse, loginHandler, sampleToken } from '../test/data'
import { renderRoute } from '../test/renderRoute'
import { server } from '../test/server'

async function logIn(email = 'amina.benali@example.com', password = 'Correct-Horse-7') {
  await userEvent.type(screen.getByLabelText('Email'), email)
  await userEvent.type(screen.getByLabelText('Password'), password)
  await userEvent.click(screen.getByRole('button', { name: 'Log in' }))
}

function errorAnswer(status: number, code: string, message: string) {
  server.use(http.post('/auth/login', () => HttpResponse.json({ code, message, errors: [] }, { status })))
}

describe('login page', () => {
  it("after login the user's name shows in the top bar", async () => {
    server.use(loginHandler())
    const { router } = renderRoute('/login')

    await logIn()

    const banner = screen.getByRole('banner')
    expect(await within(banner).findByText(/Amina Benali/)).toBeInTheDocument()
    expect(within(banner).getByText('Logged in as', { exact: false })).toBeInTheDocument()
    expect(within(banner).queryByRole('link', { name: 'Log in' })).not.toBeInTheDocument()
    expect(router.state.location.pathname).toBe('/')
  })

  it('sends the email and password as typed', async () => {
    let body: unknown
    server.use(
      http.post('/auth/login', async ({ request }) => {
        body = await request.json()
        return HttpResponse.json(authResponse())
      }),
    )
    renderRoute('/login')

    await logIn()

    await screen.findByText(/Amina Benali/)
    expect(body).toEqual({ email: 'amina.benali@example.com', password: 'Correct-Horse-7' })
  })

  it('the token is never written to localStorage or sessionStorage', async () => {
    server.use(loginHandler())
    // Watch every write, so even a token written and removed at once would be seen.
    const setItem = vi.spyOn(Storage.prototype, 'setItem')
    renderRoute('/login')

    await logIn()
    await screen.findByText(/Amina Benali/)

    const written = setItem.mock.calls.map(([key, value]) => `${key}=${value}`)
    expect(written.filter((entry) => entry.includes(sampleToken))).toEqual([])
    for (const storage of [localStorage, sessionStorage]) {
      for (let i = 0; i < storage.length; i++) {
        expect(storage.getItem(storage.key(i)!)).not.toContain(sampleToken)
      }
    }
    // Nor in a cookie scripts can read (the refresh cookie is httpOnly, set by the server).
    expect(document.cookie).not.toContain(sampleToken)
  })

  it('later calls carry the token', async () => {
    server.use(loginHandler())
    let authorization: string | null = null
    server.use(
      http.get('/api/products', ({ request }) => {
        authorization = request.headers.get('Authorization')
        return HttpResponse.json([])
      }),
    )
    renderRoute('/login')
    await logIn()
    await screen.findByText(/Amina Benali/)

    await userEvent.click(screen.getByRole('link', { name: 'Products' }))

    await screen.findByText('No products are offered right now.')
    expect(authorization).toBe(`Bearer ${sampleToken}`)
  })

  it('a wrong password: one clear message, the same as for an unknown email', async () => {
    errorAnswer(401, 'INVALID_CREDENTIALS', 'Invalid email or password')
    const { router } = renderRoute('/login')

    await logIn()

    const form = screen.getByRole('form', { name: 'Log in' })
    expect(await within(form).findByRole('alert')).toHaveTextContent('Wrong email or password.')
    expect(screen.getAllByRole('alert')).toHaveLength(1) // no snackbar on top
    expect(router.state.location.pathname).toBe('/login')
    expect(within(screen.getByRole('banner')).getByRole('link', { name: 'Log in' })).toBeInTheDocument()
  })

  it("a locked account shows the server's reason, not the general 'not allowed'", async () => {
    errorAnswer(403, 'ACCOUNT_LOCKED', 'Too many failed logins. Try again in 15 minutes')

    renderRoute('/login')
    await logIn()

    const alert = await within(screen.getByRole('form', { name: 'Log in' })).findByRole('alert')
    expect(alert).toHaveTextContent('Too many failed logins. Try again in 15 minutes')
    expect(screen.queryByText('You are not allowed to do this.')).not.toBeInTheDocument()
  })

  it('a temporary password sends to the change-password page', async () => {
    server.use(loginHandler({ role: 'EMPLOYEE', mustChangePassword: true }))
    const { router } = renderRoute('/login')

    await logIn()

    await screen.findByRole('heading', { name: 'Change your password' })
    expect(router.state.location.pathname).toBe('/change-password')
  })

  it('goes back to the page that asked for the login', async () => {
    server.use(loginHandler())
    const { router } = renderRoute({ pathname: '/login', state: { from: '/products' } })
    server.use(http.get('/api/products', () => HttpResponse.json([])))

    await logIn()

    await screen.findByRole('heading', { name: 'Products' })
    expect(router.state.location.pathname).toBe('/products')
  })

  it('empty fields: says what is missing and sends nothing', async () => {
    const sent = vi.fn<(url: string) => void>()
    server.events.on('request:start', ({ request }) => {
      if (request.url.includes('/auth/login')) sent(request.url) // not the startup refresh
    })
    renderRoute('/login')

    await userEvent.click(screen.getByRole('button', { name: 'Log in' }))

    expect(await screen.findByText('Enter your email.')).toBeInTheDocument()
    expect(screen.getByText('Enter your password.')).toBeInTheDocument()
    expect(sent).not.toHaveBeenCalled()
    server.events.removeAllListeners()
  })

  it('the password field hides what is typed', () => {
    renderRoute('/login')

    expect(screen.getByLabelText('Password')).toHaveAttribute('type', 'password')
    expect(screen.getByLabelText('Password')).toHaveAttribute('autocomplete', 'current-password')
  })
})
