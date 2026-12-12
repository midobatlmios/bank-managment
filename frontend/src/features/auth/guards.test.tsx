import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { describe, expect, it } from 'vitest'
import type { User } from './authSlice'
import { authResponse, loginHandler, productsHandler } from '../../test/data'
import { renderRoute } from '../../test/renderRoute'
import { server } from '../../test/server'

// The browser still has a refresh cookie for this user: the startup refresh logs them in.
const sessionAs = (user: Partial<User>) => server.use(http.post('/auth/refresh', () => HttpResponse.json(authResponse(user))))

const main = () => within(screen.getByRole('main'))

async function logIn() {
  await userEvent.type(screen.getByLabelText('Email'), 'new.employee@bank.local')
  await userEvent.type(screen.getByLabelText('Password'), 'Temp-Password-1')
  await userEvent.click(screen.getByRole('button', { name: 'Log in' }))
}

describe('pages by role', () => {
  it('a customer opening a back-office URL gets the 403 page', async () => {
    sessionAs({ role: 'CUSTOMER' })
    const { router } = renderRoute('/back-office')

    expect(await main().findByRole('heading', { name: 'No access' })).toBeInTheDocument()
    expect(main().queryByRole('heading', { name: 'Back office', level: 1 })).not.toBeInTheDocument()
    expect(router.state.location.pathname).toBe('/back-office') // the address stays
  })

  it.each([
    ['EMPLOYEE', '/back-office', 'Back office'],
    ['ADMIN', '/back-office', 'Back office'],
    ['ADMIN', '/back-office/users', 'Users and staff'],
  ] as const)('%s may open %s', async (role, path, heading) => {
    sessionAs({ role })
    renderRoute(path)

    expect(await main().findByRole('heading', { name: heading, level: 1 })).toBeInTheDocument()
  })

  it('an employee may not open the admin pages', async () => {
    sessionAs({ role: 'EMPLOYEE' })
    renderRoute('/back-office/users')

    expect(await main().findByRole('heading', { name: 'No access' })).toBeInTheDocument()
  })

  it('not logged in: sent to the login page, then back to the page asked for', async () => {
    server.use(loginHandler({ role: 'EMPLOYEE' }))
    const { router } = renderRoute('/back-office')

    await main().findByRole('heading', { name: 'Log in' })
    expect(router.state.location.pathname).toBe('/login')

    await logIn()

    expect(await main().findByRole('heading', { name: 'Back office', level: 1 })).toBeInTheDocument()
    expect(router.state.location.pathname).toBe('/back-office')
  })

  it('a reload on a protected page waits for the session instead of going to the login page', async () => {
    sessionAs({ role: 'EMPLOYEE' })
    const { router } = renderRoute('/back-office')

    expect(screen.getByRole('progressbar', { name: 'Checking your session' })).toBeInTheDocument()
    expect(await main().findByRole('heading', { name: 'Back office', level: 1 })).toBeInTheDocument()
    expect(router.state.location.pathname).toBe('/back-office')
  })
})

describe('first login with a temporary password', () => {
  it('an employee must change the password before anything else', async () => {
    server.use(loginHandler({ role: 'EMPLOYEE', mustChangePassword: true }), productsHandler())
    let sent: unknown
    server.use(
      http.post('/auth/change-password', async ({ request }) => {
        sent = await request.json()
        return HttpResponse.json(authResponse({ role: 'EMPLOYEE', mustChangePassword: false }))
      }),
    )
    const { router } = renderRoute('/login')

    await logIn()
    await main().findByRole('heading', { name: 'Change your password' })
    expect(main().getByText(/temporary password/)).toBeInTheDocument()

    // Every other page sends them back here: the menu, a typed address...
    await userEvent.click(screen.getByRole('link', { name: 'Products' }))
    expect(router.state.location.pathname).toBe('/change-password')
    await router.navigate('/back-office')
    // The gate redirects while React draws the page, a moment after navigate() returns.
    await expect.poll(() => router.state.location.pathname).toBe('/change-password')

    // The address changes a moment before the page is drawn: wait for the field itself.
    await userEvent.type(await screen.findByLabelText('Current password'), 'Temp-Password-1')
    await userEvent.type(screen.getByLabelText('New password'), 'My-Own-Password-2')
    await userEvent.type(screen.getByLabelText('Repeat the new password'), 'My-Own-Password-2')
    await userEvent.click(screen.getByRole('button', { name: 'Change password' }))

    expect(await screen.findByRole('alert')).toHaveTextContent('Your password was changed')
    expect(sent).toEqual({ currentPassword: 'Temp-Password-1', newPassword: 'My-Own-Password-2' })
    // Now the rest of the bank opens.
    await router.navigate('/back-office')
    expect(await main().findByRole('heading', { name: 'Back office', level: 1 })).toBeInTheDocument()
  })

  it('also after a reload: the session from the cookie still says "change it first"', async () => {
    sessionAs({ role: 'EMPLOYEE', mustChangePassword: true })
    const { router } = renderRoute('/products')

    await main().findByRole('heading', { name: 'Change your password' })
    expect(router.state.location.pathname).toBe('/change-password')
  })
})

describe('change-password form', () => {
  async function fill(current: string, next: string, repeat = next) {
    if (current) await userEvent.type(screen.getByLabelText('Current password'), current)
    await userEvent.type(screen.getByLabelText('New password'), next)
    await userEvent.type(screen.getByLabelText('Repeat the new password'), repeat)
    await userEvent.click(screen.getByRole('button', { name: 'Change password' }))
  }

  it.each([
    ['Short-1a', 'At least 10 characters.'],
    ['alllowercase-1', 'Add an upper-case letter.'],
    ['ALLUPPERCASE-1', 'Add a lower-case letter.'],
    ['No-Digits-Here', 'Add a digit.'],
    [`Aa1${'é'.repeat(35)}`, 'Too long'], // 38 characters but 73 bytes
  ])('refuses %s before sending anything', async (password, message) => {
    sessionAs({})
    let sent = false
    server.use(http.post('/auth/change-password', () => ((sent = true), HttpResponse.json(authResponse()))))
    renderRoute('/change-password')
    await main().findByRole('heading', { name: 'Change your password' })

    await fill('Old-Password-1', password)

    expect(await screen.findByLabelText('New password')).toHaveAccessibleDescription(expect.stringContaining(message))
    expect(sent).toBe(false)
  })

  it('the two new passwords must match, and differ from the current one', async () => {
    sessionAs({})
    renderRoute('/change-password')
    await main().findByRole('heading', { name: 'Change your password' })

    await fill('Same-Password-1', 'Same-Password-1', 'Other-Password-2')

    expect(await screen.findByText('Choose a password different from the current one.')).toBeInTheDocument()
    expect(screen.getByText('The two new passwords are not the same.')).toBeInTheDocument()
  })

  it('a wrong current password (the server says so) shows under that field', async () => {
    sessionAs({})
    server.use(
      http.post('/auth/change-password', () =>
        HttpResponse.json(
          { code: 'VALIDATION_FAILED', message: 'Validation failed', errors: [{ field: 'currentPassword', message: 'is wrong' }] },
          { status: 400 },
        ),
      ),
    )
    renderRoute('/change-password')
    await main().findByRole('heading', { name: 'Change your password' })

    await fill('Not-My-Password-1', 'My-Own-Password-2')

    expect(await screen.findByText('is wrong')).toBeInTheDocument()
    expect(screen.getByLabelText('Current password')).toHaveAccessibleDescription('is wrong')
  })

  it('not logged in: the change-password page asks for a login first', async () => {
    const { router } = renderRoute('/change-password')

    await main().findByRole('heading', { name: 'Log in' })
    expect(router.state.location.pathname).toBe('/login')
  })
})
