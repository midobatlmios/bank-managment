import { createSlice, type PayloadAction } from '@reduxjs/toolkit'

// The user as auth-service returns it (AuthResponse.UserResponse).
export interface User {
  id: number
  email: string
  firstName: string
  lastName: string
  role: 'CUSTOMER' | 'EMPLOYEE' | 'ADMIN'
  kycStatus: 'PENDING' | 'VERIFIED' | 'REJECTED'
  language: 'FR' | 'EN'
  mustChangePassword: boolean
}

// What /auth/login, /auth/signup and /auth/refresh return.
export interface AuthResponse {
  accessToken: string
  tokenType: 'Bearer'
  expiresAt: string
  user: User
}

interface AuthState {
  accessToken: string | null
  user: User | null
  /**
   * False until the startup refresh has answered (7.7). Until then we don't know yet whether
   * the user is logged in, so the top bar (and later the protected pages) wait instead of
   * flashing "Log in" for a moment.
   */
  sessionChecked: boolean
}

const initialState: AuthState = { accessToken: null, user: null, sessionChecked: false }

// The access token lives here, in memory only (DESIGN §15): never in localStorage or
// sessionStorage, where any script on the page (an XSS) could read it and keep it.
// A page reload forgets it; the startup refresh gets a new one from the refresh cookie,
// which is httpOnly, so scripts can't read that either.
export const authSlice = createSlice({
  name: 'auth',
  initialState,
  reducers: {
    loggedIn(state, action: PayloadAction<AuthResponse>) {
      state.accessToken = action.payload.accessToken
      state.user = action.payload.user
      state.sessionChecked = true
    },
    loggedOut() {
      return { ...initialState, sessionChecked: true }
    },
    /**
     * The user edited their profile (7B.14): the top bar and the greetings show the new name at
     * once, not after the next login. Only what that form can change: never the role, for
     * example, because the access token in memory still carries the old one.
     */
    profileEdited(state, action: PayloadAction<Pick<User, 'firstName' | 'lastName' | 'language'>>) {
      if (state.user) {
        state.user.firstName = action.payload.firstName
        state.user.lastName = action.payload.lastName
        state.user.language = action.payload.language
      }
    },
    /** The startup check ended without an answer (network down): stay logged out for now. */
    sessionChecked(state) {
      state.sessionChecked = true
    },
  },
})

export const { loggedIn, loggedOut, profileEdited, sessionChecked } = authSlice.actions
