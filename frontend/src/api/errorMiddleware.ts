import { isRejectedWithValue, type Middleware } from '@reduxjs/toolkit'
import type { FetchBaseQueryError } from '@reduxjs/toolkit/query'
import { showSnackbar } from '../app/snackbarSlice'
import { centralMessage, isHandledCentrally, QUIET_ENDPOINTS, SCREEN_404_ENDPOINTS, toApiError } from './errors'

// The one place for 403, 404, 429, 5xx and "no answer" (§7.4). Every failed RTK Query call
// passes through Redux as a "rejected" action; this middleware sees all of them, so no
// screen has to remember these cases, and none can forget them.
export const errorMiddleware: Middleware = (store) => (next) => (action) => {
  if (isRejectedWithValue(action)) {
    const error = toApiError(action.payload as FetchBaseQueryError)
    const endpoint = (action.meta as { arg?: { endpointName?: string } }).arg?.endpointName
    const screenOwns404 = error.status === 404 && endpoint !== undefined && SCREEN_404_ENDPOINTS.has(endpoint)
    const quiet = endpoint !== undefined && QUIET_ENDPOINTS.has(endpoint)
    if (isHandledCentrally(error) && !screenOwns404 && !quiet) {
      store.dispatch(showSnackbar({ message: centralMessage(error), severity: 'error' }))
    }
  }
  return next(action)
}
