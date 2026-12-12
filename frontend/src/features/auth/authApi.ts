import { baseApi } from '../../api/baseApi'
import { loggedIn, type AuthResponse } from './authSlice'

// What POST /auth/signup takes (SignupRequest in auth-service).
export interface SignupRequest {
  email: string
  password: string
  firstName: string
  lastName: string
  phone: string
  nationalId: string
  dateOfBirth: string
  language: 'FR' | 'EN'
}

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
    // 201 with a session, like a login: a new customer is logged in at once (KYC PENDING).
    signup: build.mutation<AuthResponse, SignupRequest>({
      query: (body) => ({ url: '/auth/signup', method: 'POST', body }),
      async onQueryStarted(_, { dispatch, queryFulfilled }) {
        try {
          const { data } = await queryFulfilled
          dispatch(loggedIn(data))
        } catch {
          // The page shows why.
        }
      },
    }),
    // Works with a temporary-password token too. Answers with a fresh session for this
    // device (other sessions are ended) whose user no longer has mustChangePassword.
    changePassword: build.mutation<AuthResponse, { currentPassword: string; newPassword: string }>({
      query: (body) => ({ url: '/auth/change-password', method: 'POST', body }),
      async onQueryStarted(_, { dispatch, queryFulfilled }) {
        try {
          const { data } = await queryFulfilled
          dispatch(loggedIn(data))
        } catch {
          // The page shows why.
        }
      },
    }),
    // 202 and always the same message, whether the email has an account or not: the answer
    // must not tell anyone which emails are customers.
    forgotPassword: build.mutation<{ message: string }, { email: string }>({
      query: (body) => ({ url: '/auth/forgot-password', method: 'POST', body }),
    }),
    // 204. The server ends every session of that user, so they log in again.
    resetPassword: build.mutation<void, { token: string; newPassword: string }>({
      query: (body) => ({ url: '/auth/reset-password', method: 'POST', body }),
    }),
    // 204 always, and the server deletes the refresh cookie. The screen clears the local
    // state whatever the answer (see UserArea).
    logout: build.mutation<void, void>({
      query: () => ({ url: '/auth/logout', method: 'POST' }),
    }),
  }),
})

export const {
  useLoginMutation,
  useLogoutMutation,
  useChangePasswordMutation,
  useSignupMutation,
  useForgotPasswordMutation,
  useResetPasswordMutation,
} = authApi
