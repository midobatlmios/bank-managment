import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { describe, expect, it } from 'vitest'
import { authResponse } from '../test/data'
import { renderRoute } from '../test/renderRoute'
import { server } from '../test/server'

const valid = {
  'First name': 'Amina',
  'Last name': 'Benali',
  Email: 'amina.benali@example.com',
  Phone: '+212612345678',
  'National ID': 'AB123456',
  'Date of birth': '1995-04-12',
  Password: 'Correct-Horse-7',
  'Repeat the password': 'Correct-Horse-7',
}

async function fillAndSend(changes: Partial<Record<keyof typeof valid, string>> = {}) {
  const values = { ...valid, ...changes }
  for (const [label, value] of Object.entries(values)) {
    const input = screen.getByLabelText(label)
    await userEvent.clear(input)
    if (value) await userEvent.type(input, value)
  }
  await userEvent.click(screen.getByRole('button', { name: 'Sign up' }))
}

// The server answers the signup with an error body naming one field.
function serverRefuses(status: number, code: string, field: string, message: string) {
  server.use(http.post('/auth/signup', () => HttpResponse.json({ code, message, errors: [{ field, message }] }, { status })))
}

function recordSignups() {
  const bodies: unknown[] = []
  server.use(
    http.post('/auth/signup', async ({ request }) => {
      bodies.push(await request.json())
      return HttpResponse.json(authResponse({ kycStatus: 'PENDING' }), { status: 201 })
    }),
  )
  return bodies
}

describe('signup page', () => {
  it('an email already registered (409 from the server) shows under the email field', async () => {
    serverRefuses(409, 'DUPLICATE', 'email', 'Email is already registered')
    renderRoute('/signup')

    await fillAndSend()

    expect(await screen.findByText('Email is already registered')).toBeInTheDocument()
    expect(screen.getByLabelText('Email')).toHaveAccessibleDescription('Email is already registered')
    expect(screen.getByLabelText('Email')).toHaveAttribute('aria-invalid', 'true')
    expect(screen.queryByRole('alert')).not.toBeInTheDocument() // on the field, not in a snackbar
  })

  it('a 400 field error from the server shows under its field too', async () => {
    serverRefuses(400, 'VALIDATION_FAILED', 'nationalId', 'National ID is already registered')
    renderRoute('/signup')

    await fillAndSend()

    expect(await screen.findByText('National ID is already registered')).toBeInTheDocument()
    expect(screen.getByLabelText('National ID')).toHaveAttribute('aria-invalid', 'true')
  })

  it('signs up, logs in at once and shows the KYC pending page', async () => {
    const bodies = recordSignups()
    const { router } = renderRoute('/signup')

    await fillAndSend({ 'First name': '  Amina  ' })

    expect(await screen.findByRole('heading', { name: 'Welcome, Amina' })).toBeInTheDocument()
    expect(screen.getByText('Your identity check is pending.')).toBeInTheDocument()
    expect(router.state.location.pathname).toBe('/kyc-pending')
    expect(within(screen.getByRole('banner')).getByText(/Amina Benali/)).toBeInTheDocument()
    // What was sent: trimmed, no "repeat" field, French by default.
    expect(bodies).toEqual([
      {
        firstName: 'Amina',
        lastName: 'Benali',
        email: 'amina.benali@example.com',
        phone: '+212612345678',
        nationalId: 'AB123456',
        dateOfBirth: '1995-04-12',
        language: 'FR',
        password: 'Correct-Horse-7',
      },
    ])
  })

  it('sends the chosen language', async () => {
    const bodies = recordSignups()
    renderRoute('/signup')

    await userEvent.click(screen.getByRole('combobox', { name: 'Language for emails' }))
    await userEvent.click(screen.getByRole('option', { name: 'English' }))
    await fillAndSend()

    await screen.findByRole('heading', { name: 'Welcome, Amina' })
    expect(bodies[0]).toMatchObject({ language: 'EN' })
  })

  it.each([
    ['Phone', '0612345678', 'Use the international format, e.g. +212612345678.'],
    ['National ID', 'AB-12', '6 to 12 letters or digits.'],
    ['Email', 'not-an-email', 'Enter a valid email.'],
    ['First name', 'A', 'At least 2 characters.'],
    ['Password', 'short', 'At least 10 characters.'],
  ] as const)('refuses a bad %s before sending anything', async (label, value, message) => {
    const bodies = recordSignups()
    renderRoute('/signup')

    await fillAndSend({ [label]: value })

    expect(await screen.findByText(message)).toBeInTheDocument()
    expect(screen.getByLabelText(label)).toHaveAttribute('aria-invalid', 'true')
    expect(bodies).toEqual([])
  })

  it('refuses someone under 18 and passwords that differ', async () => {
    const bodies = recordSignups()
    renderRoute('/signup')

    await fillAndSend({ 'Date of birth': '2015-01-01', 'Repeat the password': 'Other-Horse-7' })

    expect(await screen.findByText('You must be at least 18 years old.')).toBeInTheDocument()
    expect(screen.getByText('The two passwords are not the same.')).toBeInTheDocument()
    expect(bodies).toEqual([])
  })

  it('the login page links to signup, and back', async () => {
    const { router } = renderRoute('/login')

    await userEvent.click(screen.getByRole('link', { name: 'Open an account' }))
    expect(router.state.location.pathname).toBe('/signup')

    await userEvent.click(within(screen.getByRole('form', { name: 'Sign up' })).getByRole('link', { name: 'Log in' }))
    expect(router.state.location.pathname).toBe('/login')
  })
})
