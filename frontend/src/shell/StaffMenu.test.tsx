import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { describe, expect, it } from 'vitest'
import type { User } from '../features/auth/authSlice'
import { backOfficeItems, menuFor } from '../menu'
import { authResponse } from '../test/data'
import { renderRoute, useScreen } from '../test/renderRoute'
import { server } from '../test/server'

// The startup refresh logs this user in.
const sessionAs = (role: User['role']) =>
  server.use(http.post('/auth/refresh', () => HttpResponse.json(authResponse({ role }))))

const menu = () => screen.getByRole('navigation', { name: 'Main menu' })
const section = (name: string) => within(menu()).queryByRole('list', { name })
const linkNames = (list: HTMLElement | null) => (list ? within(list).getAllByRole('link').map((a) => a.textContent) : [])

const ADMIN_ENTRIES = ['Users and staff', 'Manage products', 'Fraud rules', 'Reconciliation']

describe('staff menu by role', () => {
  it('an employee sees the back office but not the admin entries', async () => {
    useScreen('wide')
    sessionAs('EMPLOYEE')
    renderRoute('/back-office')
    await screen.findByRole('heading', { name: 'Back office', level: 1 })

    expect(linkNames(section('Back office'))).toEqual([
      'Overview',
      'KYC queue',
      'Customers',
      'Cash desk',
      'Approvals',
      'Fraud alerts',
      'Held transfers',
    ])
    expect(section('Administration')).toBeNull()
    for (const name of ADMIN_ENTRIES) {
      expect(screen.queryByRole('link', { name })).not.toBeInTheDocument() // not on the start page either
    }
  })

  it('an admin sees the admin entries, and no cash desk (the API is EMPLOYEE only)', async () => {
    useScreen('wide')
    sessionAs('ADMIN')
    renderRoute('/back-office')
    await screen.findByRole('heading', { name: 'Back office', level: 1 })

    expect(linkNames(section('Administration'))).toEqual(ADMIN_ENTRIES)
    expect(linkNames(section('Back office'))).not.toContain('Cash desk')
  })

  it.each(['CUSTOMER', undefined] as const)('%s: no back-office entries at all', async (role) => {
    useScreen('wide')
    if (role) sessionAs(role)
    renderRoute('/products')
    await screen.findByRole('heading', { name: 'Products', level: 1 })

    expect(section('Back office')).toBeNull()
    expect(section('Administration')).toBeNull()
    expect(linkNames(within(menu()).getByRole('list'))).toEqual(['Home', 'Products'])
  })

  it('an admin opens an admin entry, which is marked as the current page', async () => {
    useScreen('wide')
    sessionAs('ADMIN')
    const { router } = renderRoute('/back-office')
    await screen.findByRole('heading', { name: 'Back office', level: 1 })

    await userEvent.click(within(section('Administration')!).getByRole('link', { name: 'Reconciliation' }))

    expect(router.state.location.pathname).toBe('/back-office/reconciliation')
    expect(within(screen.getByRole('main')).getByRole('heading', { name: 'Reconciliation' })).toBeInTheDocument()
    expect(within(menu()).getByRole('link', { name: 'Reconciliation' })).toHaveAttribute('aria-current', 'page')
    expect(within(menu()).getByRole('link', { name: 'Overview' })).not.toHaveAttribute('aria-current')
  })

  it('an employee typing an admin address gets the 403 page', async () => {
    sessionAs('EMPLOYEE')
    renderRoute('/back-office/fraud-rules')

    expect(await within(screen.getByRole('main')).findByRole('heading', { name: 'No access' })).toBeInTheDocument()
  })

  it('an admin typing the cash desk address gets the 403 page', async () => {
    sessionAs('ADMIN')
    renderRoute('/back-office/cash')

    expect(await within(screen.getByRole('main')).findByRole('heading', { name: 'No access' })).toBeInTheDocument()
  })
})

describe('menuFor', () => {
  // The menu and the page gates come from the same list; this guards the list itself.
  it('gives every back-office entry a role list, so none is open to everyone', () => {
    // A list of the bad entries, so a failure names them (empty when all is well).
    const openToAll = backOfficeItems.filter((item) => !item.roles || item.roles.includes('CUSTOMER')).map((item) => item.path)
    const outside = backOfficeItems.filter((item) => !item.path.startsWith('/back-office')).map((item) => item.path)
    expect(openToAll).toEqual([])
    expect(outside).toEqual([])
  })

  it('leaves out empty sections', () => {
    expect(menuFor('CUSTOMER').map((s) => s.title)).toEqual([undefined])
    expect(menuFor('EMPLOYEE').map((s) => s.title)).toEqual([undefined, 'Back office'])
    expect(menuFor('ADMIN').map((s) => s.title)).toEqual([undefined, 'Back office', 'Administration'])
  })
})
