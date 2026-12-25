import { screen, waitFor, within } from '@testing-library/react'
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

/** auth-service's profile: GET reads it, PUT changes it, with the server's rule about a verified identity. */
function bank(answer: Partial<Profile> = {}) {
  const state = { profile: { ...profile, ...answer }, asked: 0 }
  const sent: Partial<Profile>[] = []
  server.use(
    http.post('/auth/refresh', () => HttpResponse.json(authResponse({ role: state.profile.role }))),
    http.get('/api/users/me', () => {
      state.asked++
      return HttpResponse.json(state.profile)
    }),
    http.put('/api/users/me', async ({ request }) => {
      const body = (await request.json()) as Partial<Profile>
      sent.push(body)
      const { firstName, lastName, dateOfBirth, kycStatus } = state.profile
      if (kycStatus === 'VERIFIED' && (body.firstName !== firstName || body.lastName !== lastName || body.dateOfBirth !== dateOfBirth)) {
        return HttpResponse.json({ code: 'INVALID_STATE', message: "Name and date of birth can't be changed after identity verification", errors: [] }, { status: 409 })
      }
      state.profile = { ...state.profile, ...body }
      return HttpResponse.json(state.profile)
    }),
    http.get('/api/accounts/my', () => HttpResponse.json([])),
    productsHandler(),
  )
  return { state, sent }
}

const details = () => screen.findByRole('region', { name: 'Personal details' })
const kyc = () => screen.findByRole('region', { name: 'Identity check' })

describe('profile', () => {
  it("shows the customer's data from the server, the national ID masked as it came", async () => {
    const { state } = bank()
    renderRoute('/profile')

    const card = await details()
    expect(card).toHaveTextContent('NameAmina Benali')
    expect(card).toHaveTextContent('Emailamina.benali@example.com')
    expect(card).toHaveTextContent('Phone+212612345678')
    expect(card).toHaveTextContent('Date of birth14 May 1990') // the same day, at UTC+14 too
    expect(card).toHaveTextContent('National ID******56')
    expect(card).toHaveTextContent('LanguageFrançais')
    expect(card).toHaveTextContent('Registered on30 Nov 2026')
    expect(state.asked).toBe(1)
  })

  it('staff: opens without a phone, birth date or national ID, and shows no identity check', async () => {
    bank({ role: 'EMPLOYEE', kycStatus: 'PENDING', phone: null, dateOfBirth: null, nationalId: null })
    renderRoute('/profile')

    const card = await details()
    expect(card).toHaveTextContent('NameAmina Benali')
    for (const absent of ['Phone', 'Date of birth', 'National ID']) {
      expect(within(card).queryByText(absent)).not.toBeInTheDocument()
    }
    expect(screen.queryByRole('region', { name: 'Identity check' })).not.toBeInTheDocument()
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

describe('edit my profile', () => {
  const NEW_PHONE = '+212699999999'

  async function openForm() {
    await userEvent.click(within(await details()).getByRole('button', { name: 'Edit' }))
    return within(screen.getByRole('form', { name: 'Edit my details' }))
  }
  type Form = Awaited<ReturnType<typeof openForm>>
  async function retype(form: Form, label: string, text: string) {
    await userEvent.clear(form.getByLabelText(label))
    await userEvent.type(form.getByLabelText(label), text)
  }
  const save = (form: Form) => userEvent.click(form.getByRole('button', { name: 'Save' }))
  /** The details, once the form has closed. Read at once: the old ones must not show even for a moment. */
  async function savedDetails() {
    await waitFor(() => expect(screen.queryByRole('form', { name: 'Edit my details' })).not.toBeInTheDocument())
    return screen.getByRole('region', { name: 'Personal details' })
  }

  it('saves the changes: they show at once, in the top bar too, without reading the profile again', async () => {
    const { state, sent } = bank({ kycStatus: 'PENDING' })
    renderRoute('/profile')

    const form = await openForm()
    expect(form.getByLabelText('First name')).toHaveFocus()
    await retype(form, 'First name', '  Yasmine ')
    await retype(form, 'Date of birth', '1991-01-31')
    await retype(form, 'Phone', NEW_PHONE)
    await userEvent.click(form.getByRole('combobox', { name: 'Language for emails' }))
    await userEvent.click(screen.getByRole('option', { name: 'English' }))
    await save(form)

    const card = await savedDetails()
    expect(card).toHaveTextContent('NameYasmine Benali')
    expect(card).toHaveTextContent('Date of birth31 January 1991')
    expect(card).toHaveTextContent(`Phone${NEW_PHONE}`)
    expect(card).toHaveTextContent('LanguageEnglish')
    expect(screen.getByText('Your details were saved.')).toBeInTheDocument()
    expect(within(screen.getByRole('banner')).getByRole('link', { name: 'Logged in as Yasmine Benali' })).toBeInTheDocument()
    // A PUT carries the whole form, trimmed.
    expect(sent).toEqual([{ firstName: 'Yasmine', lastName: 'Benali', dateOfBirth: '1991-01-31', phone: NEW_PHONE, language: 'EN' }])
    expect(state.asked).toBe(1)
  })

  it("a verified customer can't change their name or date of birth, and the form says why; the phone they can", async () => {
    const { sent } = bank({ kycStatus: 'VERIFIED' })
    renderRoute('/profile')

    const form = await openForm()
    for (const [label, value] of [['First name', 'Amina'], ['Last name', 'Benali'], ['Date of birth', '1990-05-14']]) {
      const box = form.getByLabelText(label)
      await userEvent.type(box, '1')
      expect(box).toHaveValue(value)
      expect(box).toHaveAttribute('readonly')
      expect(box).toHaveAccessibleDescription(/can’t be changed here: the bank has checked them against your ID/)
    }
    await retype(form, 'Phone', NEW_PHONE)
    await save(form)

    expect(await savedDetails()).toHaveTextContent(`Phone${NEW_PHONE}`)
    expect(sent).toEqual([{ firstName: 'Amina', lastName: 'Benali', dateOfBirth: '1990-05-14', phone: NEW_PHONE, language: 'FR' }])
  })

  it.each([
    [409, 'DUPLICATE', 'phone', 'Phone', 'Phone number is already registered'],
    [400, 'VALIDATION_FAILED', 'dateOfBirth', 'Date of birth', 'must be at least 18 years old'],
  ])('a server error (%i %s) on %s shows under that field, and the form keeps what was typed', async (status, code, field, label, message) => {
    bank({ kycStatus: 'PENDING' })
    server.use(http.put('/api/users/me', () => HttpResponse.json({ code, message, errors: [{ field, message }] }, { status })))
    renderRoute('/profile')

    const form = await openForm()
    await retype(form, 'First name', 'Yasmine')
    await retype(form, 'Phone', NEW_PHONE)
    await save(form)

    expect(await form.findByText(message)).toBeInTheDocument()
    expect(form.getByLabelText(label)).toHaveAccessibleDescription(message)
    expect(form.getByLabelText(label)).toHaveAttribute('aria-invalid', 'true')
    expect(form.getByLabelText('Phone')).toHaveValue(NEW_PHONE)
    expect(screen.queryByRole('alert')).not.toBeInTheDocument() // on the field, not in a snackbar
    // Nothing was saved, so the top bar keeps the old name.
    expect(within(screen.getByRole('banner')).getByText(/Amina Benali/)).toBeInTheDocument()
  })

  it.each([
    ['First name', 'A', 'At least 2 characters.'],
    ['Phone', '0612345678', 'Use the international format, e.g. +212612345678.'],
    ['Date of birth', '2015-01-01', 'You must be at least 18 years old.'],
  ])('refuses a bad %s before sending anything', async (label, value, message) => {
    const { sent } = bank({ kycStatus: 'PENDING' })
    renderRoute('/profile')

    const form = await openForm()
    await retype(form, label, value)
    await save(form)

    expect(await form.findByText(message)).toBeInTheDocument()
    expect(form.getByLabelText(label)).toHaveAttribute('aria-invalid', 'true')
    expect(sent).toEqual([])
  })

  it('Cancel sends nothing and forgets what was typed', async () => {
    const { sent } = bank()
    renderRoute('/profile')

    const form = await openForm()
    await retype(form, 'Phone', NEW_PHONE)
    await userEvent.click(form.getByRole('button', { name: 'Cancel' }))

    expect(await details()).toHaveTextContent('Phone+212612345678')
    expect((await openForm()).getByLabelText('Phone')).toHaveValue('+212612345678')
    expect(sent).toEqual([])
  })

  it('verified while the form was open: the checked name comes back, read-only; the typed phone stays and can be saved', async () => {
    const { state, sent } = bank({ kycStatus: 'PENDING' })
    renderRoute('/profile')

    const form = await openForm()
    await retype(form, 'First name', 'Yasmine')
    await retype(form, 'Phone', NEW_PHONE)
    state.profile.kycStatus = 'VERIFIED' // an employee decides now
    await save(form)

    expect(await screen.findByText("Name and date of birth can't be changed after identity verification")).toBeInTheDocument()
    // The value and the lock arrive a moment apart: wait for both.
    await waitFor(() => {
      expect(form.getByLabelText('First name')).toHaveValue('Amina')
      expect(form.getByLabelText('First name')).toHaveAttribute('readonly')
    })
    expect(form.getByLabelText('Phone')).toHaveValue(NEW_PHONE)

    await save(form)
    const card = await savedDetails()
    expect(card).toHaveTextContent('NameAmina Benali')
    expect(card).toHaveTextContent(`Phone${NEW_PHONE}`)
    expect(sent.at(-1)).toMatchObject({ firstName: 'Amina', phone: NEW_PHONE })
  })

  it('staff must give a phone and a birth date to save: the server requires them', async () => {
    const { sent } = bank({ role: 'ADMIN', kycStatus: 'PENDING', phone: null, dateOfBirth: null, nationalId: null })
    renderRoute('/profile')

    const form = await openForm()
    await save(form)
    expect(await form.findByText('Enter your date of birth.')).toBeInTheDocument()
    expect(form.getByLabelText('Phone')).toHaveAttribute('aria-invalid', 'true')
    expect(sent).toEqual([])

    await userEvent.type(form.getByLabelText('Date of birth'), '1988-03-02')
    await userEvent.type(form.getByLabelText('Phone'), NEW_PHONE)
    await save(form)
    expect(await savedDetails()).toHaveTextContent('Date of birth2 March 1988')
  })
})
