import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { describe, expect, it } from 'vitest'
import type { StaffUser, UserSearch, UserSearchResult } from '../features/users/usersApi'
import { authResponse } from '../test/data'
import { renderRoute } from '../test/renderRoute'
import { server } from '../test/server'

const ME = 3 // the admin

function person(id: number, more: Partial<UserSearchResult> = {}): UserSearchResult {
  return {
    id,
    email: `user${id}@example.com`,
    firstName: 'Sara',
    lastName: `Person${id}`,
    phone: '+212600000000',
    role: 'CUSTOMER',
    status: 'ACTIVE',
    kycStatus: 'VERIFIED',
    createdAt: '2026-12-10T10:00:00Z',
    ...more,
  }
}

/** auth-service as an admin sees it: search, lock/unlock (never yourself), create staff. */
function authService(people: UserSearchResult[]) {
  const state = { people: [...people] }
  const searches: UserSearch[] = []
  const created: unknown[] = []
  server.use(
    http.post('/auth/refresh', () => HttpResponse.json(authResponse({ id: ME, role: 'ADMIN' }))),
    http.post('/api/users/search', async ({ request }) => {
      const search = (await request.json()) as UserSearch
      searches.push(search)
      const content = state.people.filter((p) => (!search.role || p.role === search.role) && (!search.status || p.status === search.status))
      return HttpResponse.json({ content, page: search.page ?? 0, size: 20, totalElements: content.length, totalPages: content.length ? 1 : 0 })
    }),
    http.put('/api/users/:id/:action', ({ params }) => {
      const id = Number(params.id)
      if (id === ME) return HttpResponse.json({ code: 'FORBIDDEN', message: "You can't lock your own account", errors: [] }, { status: 403 })
      state.people = state.people.map((p) => (p.id === id ? { ...p, status: params.action === 'lock' ? 'LOCKED' : 'ACTIVE' } : p))
      return HttpResponse.json(state.people.find((p) => p.id === id))
    }),
    http.post('/api/staff', async ({ request }) => {
      const body = (await request.json()) as { email: string; firstName: string; lastName: string; role: 'EMPLOYEE' | 'ADMIN' }
      created.push(body)
      if (state.people.some((p) => p.email === body.email)) {
        return HttpResponse.json(
          { code: 'DUPLICATE', message: 'Email is already registered', errors: [{ field: 'email', message: 'Email is already registered' }] },
          { status: 409 },
        )
      }
      const user = { ...person(500), ...body, kycStatus: 'PENDING', mustChangePassword: true } as unknown as StaffUser
      state.people.unshift(person(500, { ...body }))
      return HttpResponse.json({ user, temporaryPassword: 'Tq7#mVx2pL9!sWe4' }, { status: 201 })
    }),
  )
  return { state, searches, created }
}

describe('users and staff (admin)', () => {
  it('an admin creates an employee and sees the temporary password once', async () => {
    const { created } = authService([person(3, { role: 'ADMIN', firstName: 'Amina', lastName: 'Admin' })])
    renderRoute('/back-office/users')

    await userEvent.click(await screen.findByRole('button', { name: 'New staff member' }))
    const form = await screen.findByRole('form', { name: 'New staff member' })
    await userEvent.click(within(form).getByRole('button', { name: 'Create' }))
    expect(within(form).getAllByText('Required.')).toHaveLength(3)
    expect(created).toEqual([])

    await userEvent.type(within(form).getByLabelText('First name'), 'Youssef')
    await userEvent.type(within(form).getByLabelText('Last name'), 'Tazi')
    await userEvent.type(within(form).getByLabelText('Work email'), ' youssef.tazi@bank.local ')
    await userEvent.click(within(form).getByRole('button', { name: 'Create' }))

    expect(created).toEqual([{ firstName: 'Youssef', lastName: 'Tazi', email: 'youssef.tazi@bank.local', role: 'EMPLOYEE', language: 'FR' }])
    const shown = await screen.findByRole('dialog', { name: 'Youssef Tazi is created' })
    expect(within(shown).getByLabelText('Temporary password')).toHaveTextContent('Tq7#mVx2pL9!sWe4')
    expect(shown).toHaveTextContent('shown only now')

    // Escape does not close it by accident: only the button.
    await userEvent.keyboard('{Escape}')
    expect(screen.getByRole('dialog', { name: 'Youssef Tazi is created' })).toBeInTheDocument()
    await userEvent.click(within(shown).getByRole('button', { name: 'I have noted it' }))

    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
    expect(screen.queryByText('Tq7#mVx2pL9!sWe4')).not.toBeInTheDocument()
    // The list is fetched again: the new employee is in it.
    expect(await within(screen.getByRole('table', { name: 'Users' })).findByText('Youssef Tazi')).toBeInTheDocument()
    // Opening the dialog again starts empty: the password is gone for good.
    await userEvent.click(screen.getByRole('button', { name: 'New staff member' }))
    expect(await screen.findByRole('form', { name: 'New staff member' })).toBeInTheDocument()
    expect(screen.queryByText('Tq7#mVx2pL9!sWe4')).not.toBeInTheDocument()
  })

  it('an email already registered shows under the email box', async () => {
    authService([person(7, { email: 'taken@bank.local' })])
    renderRoute('/back-office/users')

    await userEvent.click(await screen.findByRole('button', { name: 'New staff member' }))
    const form = await screen.findByRole('form', { name: 'New staff member' })
    await userEvent.type(within(form).getByLabelText('First name'), 'Nora')
    await userEvent.type(within(form).getByLabelText('Last name'), 'Bennani')
    await userEvent.type(within(form).getByLabelText('Work email'), 'taken@bank.local')
    await userEvent.click(within(form).getByLabelText('Admin'))
    await userEvent.click(within(form).getByRole('button', { name: 'Create' }))

    expect(await within(form).findByText('Email is already registered')).toBeInTheDocument()
    expect(screen.queryByRole('dialog', { name: /is created/ })).not.toBeInTheDocument()
  })

  it('an admin locks a user after confirming, and unlocks them; never themselves', async () => {
    authService([person(3, { role: 'ADMIN', firstName: 'Amina', lastName: 'Admin' }), person(8, { firstName: 'Omar', lastName: 'Fassi' })])
    renderRoute('/back-office/users')

    const table = await screen.findByRole('table', { name: 'Users' })
    const meRow = within(table).getByText('Amina Admin').closest('tr')!
    expect(meRow).toHaveTextContent('You')
    expect(within(meRow).queryByRole('button')).not.toBeInTheDocument()
    expect(within(table).getByRole('link', { name: 'Omar Fassi' })).toHaveAttribute('href', '/back-office/customers/8')

    await userEvent.click(within(table).getByRole('button', { name: 'Lock Omar Fassi' }))
    const dialog = await screen.findByRole('dialog', { name: 'Lock Omar Fassi?' })
    expect(dialog).toHaveTextContent('signed out everywhere')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Lock' }))

    expect(await within(table).findByRole('button', { name: 'Unlock Omar Fassi' })).toBeInTheDocument()
    expect(within(table).getByText('Omar Fassi').closest('tr')).toHaveTextContent('Locked')

    await userEvent.click(within(table).getByRole('button', { name: 'Unlock Omar Fassi' }))
    expect(await within(table).findByRole('button', { name: 'Lock Omar Fassi' })).toBeInTheDocument()
    expect(await screen.findByText('Omar Fassi can log in again.')).toBeInTheDocument()
  })

  it('role and status filters are in the address and sent to the search', async () => {
    const { searches } = authService([person(8), person(9, { role: 'EMPLOYEE', status: 'LOCKED', firstName: 'Hind', lastName: 'Rami' })])
    const { router } = renderRoute('/back-office/users?role=EMPLOYEE&status=LOCKED&page=3')

    expect(await within(await screen.findByRole('table', { name: 'Users' })).findByText('Hind Rami')).toBeInTheDocument()
    expect(searches.some((s) => s.role === 'EMPLOYEE' && s.status === 'LOCKED')).toBe(true)

    await userEvent.click(screen.getByRole('combobox', { name: 'Role' }))
    await userEvent.click(await screen.findByRole('option', { name: 'All' }))
    await waitFor(() => expect(router.state.location.search).toBe('?status=LOCKED'))
  })
})
