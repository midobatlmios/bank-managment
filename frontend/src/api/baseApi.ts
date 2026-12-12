import { createApi, fetchBaseQuery } from '@reduxjs/toolkit/query/react'

// Every call to the bank goes through this one base query (DESIGN §15): the app only ever
// talks to the gateway, by relative paths like '/api/products'. In development Vite's proxy
// sends them to the gateway (vite.config.ts); later tasks add the token, the 401 → refresh
// → retry rule (7.7) and the shared error handling (7.4) here, once, for every screen.
export const baseQuery = fetchBaseQuery({
  // The page's own address (http://localhost:5173 in development): the same as a relative
  // path in the browser, but also a full URL, which Node needs to build a Request in tests.
  baseUrl: window.location.origin,
  // Send cookies with each call: the refresh token is an httpOnly cookie (§15).
  credentials: 'include',
})

// One API object for the whole app. Each feature adds its own endpoints to it with
// baseApi.injectEndpoints(...), so all calls share one cache and one set of rules.
export const baseApi = createApi({
  reducerPath: 'api',
  baseQuery,
  endpoints: () => ({}),
})
