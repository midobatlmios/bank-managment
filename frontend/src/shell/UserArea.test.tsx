import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { describe, expect, it, vi } from 'vitest'
import { authResponse, productsHandler } from '../test/data'
import { renderRoute } from '../test/renderRoute'
import { server } from '../test/server'

// A browser that still has a refresh cookie: the startup refresh gives a session.
const cookieStillThere = () => server.use(http.post('/auth/refresh', () => HttpResponse.json(authResponse())))

const banner = () => within(screen.getByRole('banner'))

describe('session in the top bar', () => {
  it('a page reload keeps you logged in, through the refresh cookie', async () => {
    cookieStillThere()
    renderRoute('/')

    expect(await banner().findByText(/Amina Benali/)).toBeInTheDocument()
  })

  it('shows neither name nor "Log in" until the startup check answers', async () => {
    let answer: (() => void) | undefined
    server.use(
      http.post('/auth/refresh', async () => {
        await new Promise<void>((resolve) => (answer = resolve))
        return HttpResponse.json(authResponse())
      }),
    )
    renderRoute('/')

    // The refresh has reached the (fake) server and is waiting for its answer.
    await vi.waitFor(() => expect(answer).toBeDefined())
    expect(banner().queryByRole('link', { name: 'Log in' })).not.toBeInTheDocument()
    expect(banner().queryByText(/Amina Benali/)).not.toBeInTheDocument()

    answer!()
    expect(await banner().findByText(/Amina Benali/)).toBeInTheDocument()
  })

  it('without a session: the "Log in" link, and no message', async () => {
    renderRoute('/')

    expect(await banner().findByRole('link', { name: 'Log in' })).toBeInTheDocument()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('logout: tells the server, forgets the user and the cached data, goes to the login page', async () => {
    cookieStillThere()
    let loggedOutOnServer = false
    server.use(
      productsHandler(),
      http.post('/auth/logout', () => {
        loggedOutOnServer = true
        return new HttpResponse(null, { status: 204 })
      }),
    )
    const { router, store } = renderRoute('/products')
    await screen.findByRole('list', { name: 'Products' })
    expect(Object.keys(store.getState().api.queries)).not.toHaveLength(0)

    await userEvent.click(await banner().findByRole('button', { name: 'Log out' }))

    expect(await banner().findByRole('link', { name: 'Log in' })).toBeInTheDocument()
    expect(loggedOutOnServer).toBe(true)
    expect(router.state.location.pathname).toBe('/login')
    expect(store.getState().auth.accessToken).toBeNull()
    // The cache is empty and stays empty: the products page was left before it was cleared,
    // so nothing fetched its data again.
    expect(store.getState().api.queries).toEqual({})
    expect(screen.queryByRole('alert')).not.toBeInTheDocument() // no "session ended"
  })

  it('logout still forgets the user when the server cannot be reached', async () => {
    cookieStillThere()
    server.use(http.post('/auth/logout', () => HttpResponse.error()))
    const { store } = renderRoute('/')

    await userEvent.click(await banner().findByRole('button', { name: 'Log out' }))

    expect(await banner().findByRole('link', { name: 'Log in' })).toBeInTheDocument()
    expect(store.getState().auth.user).toBeNull()
  })
})
