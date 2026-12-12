import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { describe, expect, it } from 'vitest'
import { authResponse } from '../test/data'
import { renderRoute } from '../test/renderRoute'
import { server } from '../test/server'

const FORGOT_ANSWER = 'If an account exists for this email, a reset link has been sent.'
const TOKEN = 'S_6XQZYWnKDBsLbWjqzkcFDaFoFXR-Hrvod7U19BWbU'

describe('forgot password', () => {
  it('sends the email and shows the same answer whatever the email', async () => {
    let body: unknown
    server.use(
      http.post('/auth/forgot-password', async ({ request }) => {
        body = await request.json()
        return HttpResponse.json({ message: FORGOT_ANSWER }, { status: 202 })
      }),
    )
    renderRoute('/forgot-password')

    await userEvent.type(screen.getByLabelText('Email'), ' amina.benali@example.com ')
    await userEvent.click(screen.getByRole('button', { name: 'Send the link' }))

    expect(await screen.findByText(FORGOT_ANSWER)).toBeInTheDocument()
    expect(body).toEqual({ email: 'amina.benali@example.com' })
  })

  it('a bad email is refused before sending', async () => {
    renderRoute('/forgot-password')

    await userEvent.type(screen.getByLabelText('Email'), 'nope')
    await userEvent.click(screen.getByRole('button', { name: 'Send the link' }))

    expect(await screen.findByText('Enter a valid email.')).toBeInTheDocument()
  })

  it('the login page links to it', async () => {
    const { router } = renderRoute('/login')

    await userEvent.click(screen.getByRole('link', { name: 'Forgot your password?' }))

    expect(router.state.location.pathname).toBe('/forgot-password')
  })
})

describe('reset password (the link from the email)', () => {
  async function choose(password: string, repeat = password) {
    await userEvent.type(screen.getByLabelText('New password'), password)
    await userEvent.type(screen.getByLabelText('Repeat the new password'), repeat)
    await userEvent.click(screen.getByRole('button', { name: 'Save the new password' }))
  }

  it('sends the token from the link with the new password, then goes to the login page', async () => {
    let body: unknown
    server.use(
      http.post('/auth/reset-password', async ({ request }) => {
        body = await request.json()
        return new HttpResponse(null, { status: 204 })
      }),
    )
    const { router } = renderRoute(`/reset-password?token=${TOKEN}`)

    await choose('New-Horse-Battery-8')

    expect(await screen.findByRole('alert')).toHaveTextContent('Your password was changed. Log in with the new one.')
    expect(router.state.location.pathname).toBe('/login')
    expect(body).toEqual({ token: TOKEN, newPassword: 'New-Horse-Battery-8' })
  })

  it('takes the token out of the address bar, but keeps using it', async () => {
    let sentToken: unknown
    server.use(
      http.post('/auth/reset-password', async ({ request }) => {
        sentToken = ((await request.json()) as { token: string }).token
        return new HttpResponse(null, { status: 204 })
      }),
    )
    const { router } = renderRoute(`/reset-password?token=${TOKEN}`)

    await expect.poll(() => router.state.location.search).toBe('')
    expect(router.state.location.pathname).toBe('/reset-password')

    await choose('New-Horse-Battery-8')
    await expect.poll(() => sentToken).toBe(TOKEN)
  })

  it('an expired or used link: says so and offers a new one', async () => {
    server.use(
      http.post('/auth/reset-password', () =>
        HttpResponse.json(
          { code: 'VALIDATION_FAILED', message: 'Validation failed', errors: [{ field: 'token', message: 'is invalid or has expired' }] },
          { status: 400 },
        ),
      ),
    )
    renderRoute(`/reset-password?token=${TOKEN}`)

    await choose('New-Horse-Battery-8')

    expect(await screen.findByText(/This link is invalid or has expired/)).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Ask for a new link' })).toHaveAttribute('href', '/forgot-password')
    expect(screen.queryByText(/token:/)).not.toBeInTheDocument() // not the raw field name in a snackbar
  })

  it('a link without a token is broken from the start', () => {
    renderRoute('/reset-password')

    expect(screen.getByText(/This link is invalid or has expired/)).toBeInTheDocument()
    expect(screen.queryByLabelText('New password')).not.toBeInTheDocument()
  })

  it('the same password as before (the server says so) shows under the field', async () => {
    server.use(
      http.post('/auth/reset-password', () =>
        HttpResponse.json(
          {
            code: 'VALIDATION_FAILED',
            message: 'Validation failed',
            errors: [{ field: 'newPassword', message: 'must be different from the current password' }],
          },
          { status: 400 },
        ),
      ),
    )
    renderRoute(`/reset-password?token=${TOKEN}`)

    await choose('Old-Horse-Battery-8')

    expect(await screen.findByText('must be different from the current password')).toBeInTheDocument()
  })

  it('weak or different passwords are refused before sending', async () => {
    let sent = false
    server.use(http.post('/auth/reset-password', () => ((sent = true), new HttpResponse(null, { status: 204 }))))
    renderRoute(`/reset-password?token=${TOKEN}`)

    await choose('weak', 'other')

    expect(await screen.findByText('At least 10 characters.')).toBeInTheDocument()
    expect(screen.getByText('The two passwords are not the same.')).toBeInTheDocument()
    expect(sent).toBe(false)
  })

  it('someone logged in on this computer is logged out too (the server ended every session)', async () => {
    server.use(
      http.post('/auth/refresh', () => HttpResponse.json(authResponse())),
      http.post('/auth/reset-password', () => new HttpResponse(null, { status: 204 })),
    )
    const { store } = renderRoute(`/reset-password?token=${TOKEN}`)
    await within(screen.getByRole('banner')).findByText(/Amina Benali/)

    await choose('New-Horse-Battery-8')

    expect(await within(screen.getByRole('banner')).findByRole('link', { name: 'Log in' })).toBeInTheDocument()
    expect(store.getState().auth.accessToken).toBeNull()
  })
})
