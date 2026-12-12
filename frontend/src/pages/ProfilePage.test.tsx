import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { describe, expect, it } from 'vitest'
import type { Profile } from '../features/profile/profileApi'
import { authResponse, productsHandler } from '../test/data'
import { renderRoute } from '../test/renderRoute'
import { server } from '../test/server'

const profile: Profile = {
  id: 7,
  email: 'amina.benali@example.com',
  firstName: 'Amina',
  lastName: 'Benali',
  phone: '+212612345678',
  dateOfBirth: '1990-05-14',
  nationalId: '******56',
  language: 'FR',
  role: 'CUSTOMER',
  status: 'ACTIVE',
  kycStatus: 'VERIFIED',
  kycNote: null,
  mustChangePassword: false,
  createdAt: '2026-11-30T09:15:00Z',
}

function bank(answer: Partial<Profile> = {}) {
  let asked = 0
  server.use(
    http.post('/auth/refresh', () => HttpResponse.json(authResponse())),
    http.get('/api/users/me', () => {
      asked++
      return HttpResponse.json({ ...profile, ...answer })
    }),
    http.get('/api/accounts/my', () => HttpResponse.json([])),
    productsHandler(),
  )
  return () => asked
}

const details = () => screen.findByRole('region', { name: 'Personal details' })
const kyc = () => screen.findByRole('region', { name: 'Identity check' })

describe('profile', () => {
  it("shows the customer's data from the server, the national ID masked as it came", async () => {
    const asked = bank()
    renderRoute('/profile')

    const card = await details()
    expect(card).toHaveTextContent('NameAmina Benali')
    expect(card).toHaveTextContent('Emailamina.benali@example.com')
    expect(card).toHaveTextContent('Phone+212612345678')
    expect(card).toHaveTextContent('Date of birth14 May 1990') // the same day, at UTC+14 too
    expect(card).toHaveTextContent('National ID******56')
    expect(card).toHaveTextContent('LanguageFrançais')
    expect(card).toHaveTextContent('Registered on30 Nov 2026')
    expect(asked()).toBe(1)
  })

  it.each([
    ['VERIFIED', 'Verified', 'You can open accounts and send money.'],
    ['PENDING', 'Waiting for the check', 'Until then you cannot open an account.'],
  ] as const)('KYC %s: shows where the identity check stands', async (status, label, text) => {
    bank({ kycStatus: status })
    renderRoute('/profile')

    const card = await kyc()
    expect(within(card).getByLabelText(`Identity check: ${label}`)).toBeInTheDocument()
    expect(card).toHaveTextContent(text)
    expect(card).not.toHaveTextContent('Reason:')
  })

  it('KYC REJECTED: shows the reason the employee gave', async () => {
    bank({ kycStatus: 'REJECTED', kycNote: 'The ID photo is not readable.' })
    renderRoute('/profile')

    const card = await kyc()
    expect(within(card).getByLabelText('Identity check: Not accepted')).toBeInTheDocument()
    expect(card).toHaveTextContent('Reason: The ID photo is not readable.')
  })

  it("reads KYC from the server, not from the login answer (it may have been decided since)", async () => {
    // Logged in while VERIFIED (authResponse's user); the server now says REJECTED.
    bank({ kycStatus: 'REJECTED', kycNote: 'Documents expired.' })
    renderRoute('/profile')

    expect(within(await kyc()).getByLabelText('Identity check: Not accepted')).toBeInTheDocument()
  })

  it("is opened from the name in the top bar", async () => {
    bank()
    const { router } = renderRoute('/')

    await userEvent.click(await within(screen.getByRole('banner')).findByRole('link', { name: 'Logged in as Amina Benali' }))

    expect(router.state.location.pathname).toBe('/profile')
    expect(await details()).toBeInTheDocument()
  })

  it('needs a login', async () => {
    server.use(http.post('/auth/refresh', () => HttpResponse.json({ code: 'UNAUTHORIZED', message: 'no session', errors: [] }, { status: 401 })), productsHandler())
    const { router } = renderRoute('/profile')

    await expect.poll(() => router.state.location.pathname).toBe('/login')
  })
})
