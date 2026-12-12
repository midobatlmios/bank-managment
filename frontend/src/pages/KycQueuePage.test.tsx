import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { describe, expect, it } from 'vitest'
import type { StaffUser, UserSearch } from '../features/users/usersApi'
import { authResponse, productsHandler } from '../test/data'
import { renderRoute } from '../test/renderRoute'
import { server } from '../test/server'

function customer(id: number, firstName: string, createdAt: string): StaffUser {
  return {
    id,
    email: `${firstName.toLowerCase()}@example.com`,
    firstName,
    lastName: 'Benali',
    phone: '+212600000001',
    dateOfBirth: '1990-03-15',
    nationalId: '******56',
    language: 'FR',
    role: 'CUSTOMER',
    status: 'ACTIVE',
    kycStatus: 'PENDING',
    kycNote: null,
    kycReviewedBy: null,
    kycReviewedAt: null,
    failedLoginAttempts: 0,
    lockedUntil: null,
    lastLoginAt: null,
    mustChangePassword: false,
    createdAt,
    updatedAt: createdAt,
  }
}

// 23:30 UTC on the 11th is 23:30 in Casablanca (UTC+0 since 2026-09-20).
const sara = customer(41, 'Sara', '2026-12-11T23:30:00Z')
const omar = customer(42, 'Omar', '2026-12-12T09:00:00Z')

/**
 * auth-service's staff user API, holding the users like the server: the search filters by
 * role and KYC and sorts by signup; a decision on a VERIFIED customer is 409; a rejection
 * without a note is 400 on "note". Records every search and every decision.
 */
function authApi(users: StaffUser[], { total }: { total?: number } = {}) {
  const stored = new Map(users.map((u) => [u.id, u]))
  const searches: UserSearch[] = []
  const decisions: { id: number; body: unknown }[] = []
  server.use(
    http.post('/auth/refresh', () => HttpResponse.json(authResponse({ role: 'EMPLOYEE' }))),
    http.post('/api/users/search', async ({ request }) => {
      const search = (await request.json()) as UserSearch
      searches.push(search)
      const found = [...stored.values()]
        .filter((u) => u.role === search.role && u.kycStatus === search.kycStatus)
        .sort((a, b) => a.createdAt.localeCompare(b.createdAt) * (search.direction === 'DESC' ? -1 : 1))
      const totalElements = total ?? found.length
      const size = search.size ?? 20
      return HttpResponse.json({ content: found, page: search.page ?? 0, size, totalElements, totalPages: Math.ceil(totalElements / size) })
    }),
    http.get('/api/users/:id', ({ params }) => HttpResponse.json(stored.get(Number(params.id)))),
    http.put('/api/users/:id/kyc', async ({ params, request }) => {
      const id = Number(params.id)
      const body = (await request.json()) as { decision: 'VERIFIED' | 'REJECTED'; note?: string }
      decisions.push({ id, body })
      const user = stored.get(id)!
      if (user.kycStatus === 'VERIFIED') {
        return HttpResponse.json({ code: 'INVALID_STATE', message: 'This customer is already verified', errors: [] }, { status: 409 })
      }
      if (body.decision === 'REJECTED' && !body.note?.trim()) {
        return HttpResponse.json(
          { code: 'VALIDATION_FAILED', message: 'Validation failed', errors: [{ field: 'note', message: 'is required when the decision is REJECTED' }] },
          { status: 400 },
        )
      }
      const decided = { ...user, kycStatus: body.decision, kycNote: body.note ?? null, kycReviewedBy: 15, kycReviewedAt: '2026-12-12T21:00:00Z' }
      stored.set(id, decided)
      return HttpResponse.json(decided)
    }),
    productsHandler(),
  )
  return { stored, searches, decisions }
}

const table = () => screen.findByRole('table', { name: 'Customers waiting for KYC' })
const rowNames = async () => within(await table()).getAllByRole('row').slice(1).map((r) => within(r).getAllByRole('cell')[1]!.textContent)

async function openReview(name: string) {
  await userEvent.click(await screen.findByRole('button', { name: `Review ${name}` }))
  const dialog = await screen.findByRole('dialog', { name: `KYC review: ${name}` })
  return dialog
}

describe('KYC queue', () => {
  it('asks for pending customers, oldest first, and lists them with the signup time in bank time', async () => {
    const { searches } = authApi([omar, sara, { ...customer(43, 'Done', '2026-12-01T10:00:00Z'), kycStatus: 'VERIFIED' }])
    renderRoute('/back-office/kyc')

    expect(await rowNames()).toEqual(['Sara Benali', 'Omar Benali'])
    expect(searches[0]).toEqual({ role: 'CUSTOMER', kycStatus: 'PENDING', sortBy: 'createdAt', direction: 'ASC', page: 0, size: 20 })
    expect(screen.getByText('2 customers waiting')).toBeInTheDocument()
    expect(within(await table()).getAllByRole('row')[1]).toHaveTextContent('11 Dec 2026, 23:30')
  })

  it('an employee verifies a new customer: confirmed first, sent once, and the customer leaves the queue', async () => {
    const { decisions, stored } = authApi([sara, omar])
    renderRoute('/back-office/kyc')

    const dialog = await openReview('Sara Benali')
    // The details staff compare with the documents; the national ID only as the server masked it.
    expect(await within(dialog).findByText('******56')).toBeInTheDocument()
    expect(dialog).toHaveTextContent('15 March 1990')
    expect(dialog).toHaveTextContent('Waiting for review')

    await userEvent.click(within(dialog).getByRole('button', { name: 'Verify' }))
    expect(dialog).toHaveTextContent('A verification is final')
    expect(decisions).toEqual([]) // nothing sent before the confirmation
    await userEvent.click(within(dialog).getByRole('button', { name: 'Yes, verify' }))

    await expect.poll(() => screen.queryByRole('dialog')).toBeNull()
    expect(decisions).toEqual([{ id: 41, body: { decision: 'VERIFIED' } }])
    expect(stored.get(41)!.kycStatus).toBe('VERIFIED')
    expect(await screen.findByText('Sara Benali is verified.')).toBeInTheDocument()
    await expect.poll(rowNames).toEqual(['Omar Benali'])
    expect(screen.getByText('1 customer waiting')).toBeInTheDocument()
  })

  it('a rejection needs a reason, checked before anything is sent', async () => {
    const { decisions } = authApi([sara])
    renderRoute('/back-office/kyc')

    const dialog = await openReview('Sara Benali')
    await userEvent.click(await within(dialog).findByRole('button', { name: 'Reject' }))
    await userEvent.click(within(dialog).getByRole('button', { name: 'Reject with this reason' }))

    expect(await within(dialog).findByText('Say what the customer must fix.')).toBeInTheDocument()
    expect(decisions).toEqual([])

    await userEvent.type(within(dialog).getByLabelText('Reason for the customer'), '  The ID photo is blurry  ')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Reject with this reason' }))

    await expect.poll(() => screen.queryByRole('dialog')).toBeNull()
    expect(decisions).toEqual([{ id: 41, body: { decision: 'REJECTED', note: 'The ID photo is blurry' } }])
    expect(await screen.findByText('No customer is waiting. The queue is empty.')).toBeInTheDocument()
  })

  it("puts the server's field error under the reason", async () => {
    authApi([sara])
    // The browser's check let it through (e.g. different rules); the server's 400 still lands on the field.
    server.use(
      http.put('/api/users/:id/kyc', () =>
        HttpResponse.json({ code: 'VALIDATION_FAILED', message: 'Validation failed', errors: [{ field: 'note', message: 'size must be between 0 and 500' }] }, { status: 400 }),
      ),
    )
    renderRoute('/back-office/kyc')

    const dialog = await openReview('Sara Benali')
    await userEvent.click(await within(dialog).findByRole('button', { name: 'Reject' }))
    await userEvent.type(within(dialog).getByLabelText('Reason for the customer'), 'Blurry')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Reject with this reason' }))

    expect(await within(dialog).findByText('size must be between 0 and 500')).toBeInTheDocument()
    expect(screen.getByRole('dialog')).toBeInTheDocument() // still open, the reason kept
  })

  it('a colleague verified first: the 409 message shows, no more buttons, and the queue is fetched again', async () => {
    const { stored, searches } = authApi([sara])
    renderRoute('/back-office/kyc')

    const dialog = await openReview('Sara Benali')
    await userEvent.click(await within(dialog).findByRole('button', { name: 'Verify' }))
    stored.set(41, { ...sara, kycStatus: 'VERIFIED' }) // meanwhile, in another browser
    await userEvent.click(within(dialog).getByRole('button', { name: 'Yes, verify' }))

    expect(await within(dialog).findByText('This customer is already verified')).toBeInTheDocument()
    expect(within(dialog).queryByRole('button', { name: 'Verify' })).not.toBeInTheDocument()
    expect(within(dialog).queryByRole('button', { name: 'Reject' })).not.toBeInTheDocument()
    await expect.poll(() => searches.length).toBe(2)

    await userEvent.click(within(dialog).getByRole('button', { name: 'Close' }))
    expect(await screen.findByText('No customer is waiting. The queue is empty.')).toBeInTheDocument()
  })

  it("pages with the API's totalPages, the page in the address", async () => {
    const { searches } = authApi([sara], { total: 45 })
    const { router } = renderRoute('/back-office/kyc')

    const pager = await screen.findByRole('navigation', { name: 'Queue pages' })
    expect(within(pager).getByRole('button', { name: 'Go to page 3' })).toBeInTheDocument()
    expect(within(pager).queryByRole('button', { name: 'Go to page 4' })).not.toBeInTheDocument()

    await userEvent.click(within(pager).getByRole('button', { name: 'Go to page 2' }))

    expect(router.state.location.search).toBe('?page=2')
    await expect.poll(() => searches.at(-1)?.page).toBe(1)
  })
})
