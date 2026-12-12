import type { Dispatch } from '@reduxjs/toolkit'
import { showSnackbar } from '../../app/snackbarSlice'
import { loggedIn, loggedOut, type AuthResponse } from './authSlice'

// The one refresh call in flight, or null. Everybody who needs a new token while it runs
// waits for this same promise instead of starting their own call.
//
// Why it matters here more than "saving a call": each refresh uses up the refresh cookie
// (rotation, DESIGN §6.1). A second call sent with the same, now used-up cookie looks like a
// stolen token to the server, which then revokes the whole session. Two parallel refreshes
// would log the user out.
let refreshing: Promise<boolean> | null = null

/**
 * Gets a new access token from the refresh cookie. Resolves true when it worked.
 * When the server says no, the user is logged out; when the network fails, nothing changes
 * (the session may still be fine, we just couldn't ask).
 */
export function refreshSession(dispatch: Dispatch, { wasLoggedIn }: { wasLoggedIn: boolean }): Promise<boolean> {
  refreshing ??= callRefresh(dispatch, wasLoggedIn).finally(() => {
    refreshing = null
  })
  return refreshing
}

async function callRefresh(dispatch: Dispatch, wasLoggedIn: boolean): Promise<boolean> {
  let response: Response
  try {
    // Plain fetch, not RTK Query: this call must not go through the 401 → refresh rule
    // itself. The cookie is sent because of credentials: 'include' (its Path is /auth).
    response = await fetch(`${window.location.origin}/auth/refresh`, { method: 'POST', credentials: 'include' })
  } catch {
    return false
  }
  if (response.ok) {
    dispatch(loggedIn((await response.json()) as AuthResponse))
    return true
  }
  dispatch(loggedOut())
  if (wasLoggedIn) {
    // Only tell someone who was logged in: a visitor without a session has lost nothing.
    dispatch(showSnackbar({ message: 'Your session has ended. Please log in again.', severity: 'info' }))
  }
  return false
}
