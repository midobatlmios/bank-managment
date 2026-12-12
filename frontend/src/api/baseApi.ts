import type { BaseQueryFn, FetchArgs, FetchBaseQueryError } from '@reduxjs/toolkit/query'
import { createApi, fetchBaseQuery } from '@reduxjs/toolkit/query/react'
import { refreshSession } from '../features/auth/session'

interface StateWithToken {
  auth: { accessToken: string | null }
}

// Every call to the bank goes through here (DESIGN §15): the app only ever talks to the
// gateway, by paths like '/api/products'. In development Vite's proxy sends them on to the
// gateway (vite.config.ts).
const plainQuery = fetchBaseQuery({
  // The page's own address (http://localhost:5173 in development): the same as a relative
  // path in the browser, but also a full URL, which Node needs to build a Request in tests.
  baseUrl: window.location.origin,
  // Send cookies with each call: the refresh token is an httpOnly cookie (§15).
  credentials: 'include',
  // Once logged in, every call carries the access token. It is read from the store at the
  // moment of the call, so a new token (after a refresh) is used at once.
  prepareHeaders: (headers, { getState }) => {
    const token = (getState() as StateWithToken).auth.accessToken
    if (token) {
      headers.set('Authorization', `Bearer ${token}`)
    }
    return headers
  },
})

// Calls where a 401 means "wrong password" or "no session", not "your token expired":
// refreshing and trying again would make no sense (or loop, for /auth/refresh itself).
const NO_REFRESH = new Set(['/auth/login', '/auth/signup', '/auth/refresh', '/auth/logout', '/auth/forgot-password', '/auth/reset-password'])

const urlOf = (args: string | FetchArgs) => (typeof args === 'string' ? args : args.url)

// The 401 rule (§15): on a 401, get a new token once (shared by every call that fails at the
// same time), then send the call again, once. If the refresh fails, the user is logged out.
export const baseQuery: BaseQueryFn<string | FetchArgs, unknown, FetchBaseQueryError> = async (args, api, extraOptions) => {
  const tokenSent = (api.getState() as StateWithToken).auth.accessToken
  let result = await plainQuery(args, api, extraOptions)

  if (result.error?.status === 401 && !NO_REFRESH.has(urlOf(args))) {
    const tokenNow = (api.getState() as StateWithToken).auth.accessToken
    // Someone else already got a new token while this call was out: just use it.
    const fresh = tokenNow !== null && tokenNow !== tokenSent
    if (fresh || (await refreshSession(api.dispatch, { wasLoggedIn: tokenSent !== null }))) {
      result = await plainQuery(args, api, extraOptions) // once: a second 401 is the answer
    }
  }
  return result
}

// One API object for the whole app. Each feature adds its own endpoints to it with
// baseApi.injectEndpoints(...), so all calls share one cache and one set of rules.
export const baseApi = createApi({
  reducerPath: 'api',
  baseQuery,
  endpoints: () => ({}),
})
