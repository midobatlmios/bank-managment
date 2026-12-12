import { http, HttpResponse } from 'msw'
import { describe, expect, it } from 'vitest'
import { baseApi } from '../../api/baseApi'
import { makeStore } from '../../app/store'
import { authResponse } from '../../test/data'
import { server } from '../../test/server'
import { loggedIn } from './authSlice'
import { refreshSession } from './session'

// Two different calls (RTK Query would merge two identical ones into one).
const testApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    getA: build.query<string, void>({ query: () => '/api/a' }),
    getB: build.query<string, void>({ query: () => '/api/b' }),
    tryLogin: build.mutation<void, void>({ query: () => ({ url: '/auth/login', method: 'POST', body: {} }) }),
  }),
})

const OLD = 'old-token'
const NEW = 'new-token'

// A logged-in store whose access token has expired.
function storeWithExpiredToken() {
  const store = makeStore()
  store.dispatch(loggedIn({ ...authResponse(), accessToken: OLD }))
  return store
}

// /api/a and /api/b: 401 for the old token, 200 for the new one. Counts what the server saw.
function bankThatExpiredTheOldToken({ refreshWorks = true } = {}) {
  const seen = { refresh: 0, calls: [] as string[] }
  const guarded = (name: string) => ({ request }: { request: Request }) => {
    const auth = request.headers.get('Authorization')
    seen.calls.push(`${name} ${auth}`)
    return auth === `Bearer ${NEW}`
      ? HttpResponse.json(`${name} ok`)
      : HttpResponse.json({ code: 'TOKEN_EXPIRED', message: 'Token expired', errors: [] }, { status: 401 })
  }
  server.use(
    http.get('/api/a', guarded('a')),
    http.get('/api/b', guarded('b')),
    http.post('/auth/refresh', () => {
      seen.refresh += 1
      return refreshWorks
        ? HttpResponse.json({ ...authResponse(), accessToken: NEW })
        : HttpResponse.json({ code: 'TOKEN_EXPIRED', message: 'Session expired, please log in again', errors: [] }, { status: 401 })
    }),
  )
  return seen
}

describe('401 → refresh → retry', () => {
  it('two parallel 401s make one refresh call, then both calls succeed', async () => {
    const seen = bankThatExpiredTheOldToken()
    const store = storeWithExpiredToken()

    const [a, b] = await Promise.all([
      store.dispatch(testApi.endpoints.getA.initiate()),
      store.dispatch(testApi.endpoints.getB.initiate()),
    ])

    expect(seen.refresh).toBe(1)
    expect(a.data).toBe('a ok')
    expect(b.data).toBe('b ok')
    expect(store.getState().auth.accessToken).toBe(NEW)
    // Each call went out twice: first with the expired token, then once with the new one.
    expect(seen.calls.sort()).toEqual([`a Bearer ${NEW}`, `a Bearer ${OLD}`, `b Bearer ${NEW}`, `b Bearer ${OLD}`])
  })

  it('if the refresh fails: logged out, told why, and the call fails', async () => {
    const seen = bankThatExpiredTheOldToken({ refreshWorks: false })
    const store = storeWithExpiredToken()

    const a = await store.dispatch(testApi.endpoints.getA.initiate())

    expect(seen.refresh).toBe(1)
    expect(a.error).toMatchObject({ status: 401 })
    expect(store.getState().auth).toMatchObject({ accessToken: null, user: null })
    expect(store.getState().snackbar.message).toBe('Your session has ended. Please log in again.')
  })

  it('retries only once: a second 401 is the answer, no loop', async () => {
    let calls = 0
    server.use(
      http.get('/api/a', () => {
        calls += 1
        return HttpResponse.json({ code: 'UNAUTHORIZED', message: 'no', errors: [] }, { status: 401 })
      }),
      http.post('/auth/refresh', () => HttpResponse.json({ ...authResponse(), accessToken: NEW })),
    )
    const store = storeWithExpiredToken()

    const a = await store.dispatch(testApi.endpoints.getA.initiate())

    expect(a.error).toMatchObject({ status: 401 })
    expect(calls).toBe(2)
  })

  it('a 401 from the login itself is a wrong password: no refresh', async () => {
    let refreshes = 0
    server.use(
      http.post('/auth/login', () => HttpResponse.json({ code: 'INVALID_CREDENTIALS', message: 'Invalid email or password', errors: [] }, { status: 401 })),
      http.post('/auth/refresh', () => {
        refreshes += 1
        return HttpResponse.json({}, { status: 401 })
      }),
    )
    const store = makeStore()

    await store.dispatch(testApi.endpoints.tryLogin.initiate())

    expect(refreshes).toBe(0)
  })

  it('a call that comes back 401 after someone else refreshed just uses the new token', async () => {
    const seen = bankThatExpiredTheOldToken()
    const store = storeWithExpiredToken()
    await store.dispatch(testApi.endpoints.getA.initiate()) // refresh #1, now NEW is in the store
    seen.refresh = 0

    // The same call sent again carries NEW and succeeds: no refresh at all.
    const b = await store.dispatch(testApi.endpoints.getB.initiate())

    expect(b.data).toBe('b ok')
    expect(seen.refresh).toBe(0)
  })
})

describe('refreshSession', () => {
  it('called twice at once (React runs startup effects twice in development): one request', async () => {
    let refreshes = 0
    server.use(
      http.post('/auth/refresh', async () => {
        refreshes += 1
        return HttpResponse.json(authResponse())
      }),
    )
    const store = makeStore()

    const results = await Promise.all([
      refreshSession(store.dispatch, { wasLoggedIn: false }),
      refreshSession(store.dispatch, { wasLoggedIn: false }),
    ])

    expect(results).toEqual([true, true])
    expect(refreshes).toBe(1)
  })

  it('no session at startup: logged out quietly, no "session ended" message', async () => {
    const store = makeStore() // the standing test answer: refresh → 401

    expect(await refreshSession(store.dispatch, { wasLoggedIn: false })).toBe(false)

    expect(store.getState().auth.sessionChecked).toBe(true)
    expect(store.getState().snackbar.message).toBeNull()
  })

  it('network down: nothing changes (the session may still be fine)', async () => {
    server.use(http.post('/auth/refresh', () => HttpResponse.error()))
    const store = storeWithExpiredToken()

    expect(await refreshSession(store.dispatch, { wasLoggedIn: true })).toBe(false)

    expect(store.getState().auth.accessToken).toBe(OLD)
  })
})
