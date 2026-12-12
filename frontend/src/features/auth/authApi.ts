import { baseApi } from '../../api/baseApi'
import { loggedIn, type AuthResponse } from './authSlice'

export const authApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    login: build.mutation<AuthResponse, { email: string; password: string }>({
      query: (body) => ({ url: '/auth/login', method: 'POST', body }),
      // When the answer is a success, keep the token and the user in the auth slice.
      // The refresh token is not in the body: the server set it as an httpOnly cookie.
      async onQueryStarted(_, { dispatch, queryFulfilled }) {
        try {
          const { data } = await queryFulfilled
          dispatch(loggedIn(data))
        } catch {
          // A failed login changes nothing here; the login page shows why.
        }
      },
    }),
    // 204 always, and the server deletes the refresh cookie. The screen clears the local
    // state whatever the answer (see UserArea).
    logout: build.mutation<void, void>({
      query: () => ({ url: '/auth/logout', method: 'POST' }),
    }),
  }),
})

export const { useLoginMutation, useLogoutMutation } = authApi
