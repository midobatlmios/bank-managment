import type { SerializedError } from '@reduxjs/toolkit'
import type { FetchBaseQueryError } from '@reduxjs/toolkit/query'

// The error body every service and the gateway send (DESIGN §12).
export interface FieldError {
  field: string
  message: string
}

export interface ApiError {
  /** HTTP status, or null when no answer came back at all (network down, gateway off). */
  status: number | null
  code: string
  message: string
  correlationId?: string
  errors: FieldError[]
}

// Turns whatever RTK Query gives us on a failure into one ApiError, so screens never have to
// look at the raw shapes: an HTTP answer with our body, an answer without it (an HTML page
// from a proxy), no answer at all, or a bug in our own code.
export function toApiError(error: FetchBaseQueryError | SerializedError | undefined): ApiError {
  if (!error) {
    return unexpected()
  }
  if (!('status' in error)) {
    // A SerializedError: our own code threw, no request failed.
    return unexpected()
  }
  if (typeof error.status === 'number') {
    return fromBody(error.status, error.data)
  }
  switch (error.status) {
    case 'PARSING_ERROR':
      // An answer that is not JSON, e.g. the dev proxy's page when the gateway is off.
      return fromBody(error.originalStatus, undefined)
    case 'FETCH_ERROR':
    case 'TIMEOUT_ERROR':
      return { status: null, code: 'NETWORK_ERROR', message: 'Cannot reach the bank. Check your connection and try again.', errors: [] }
    default:
      return unexpected()
  }
}

function fromBody(status: number, data: unknown): ApiError {
  if (isErrorBody(data)) {
    return {
      status,
      code: data.code,
      message: data.message,
      correlationId: typeof data.correlationId === 'string' ? data.correlationId : undefined,
      errors: Array.isArray(data.errors) ? data.errors.filter(isFieldError) : [],
    }
  }
  return { status, code: status >= 500 ? 'INTERNAL_ERROR' : 'UNKNOWN', message: `The bank answered with an error (${status}).`, errors: [] }
}

function unexpected(): ApiError {
  return { status: null, code: 'CLIENT_ERROR', message: 'Something went wrong in this page. Please reload it.', errors: [] }
}

// The body comes from the network: check its shape instead of trusting a type cast.
function isErrorBody(data: unknown): data is { code: string; message: string; correlationId?: unknown; errors?: unknown } {
  return typeof data === 'object' && data !== null && typeof (data as { code?: unknown }).code === 'string' && typeof (data as { message?: unknown }).message === 'string'
}

function isFieldError(value: unknown): value is FieldError {
  return typeof value === 'object' && value !== null && typeof (value as FieldError).field === 'string' && typeof (value as FieldError).message === 'string'
}

// 403 codes that say more than "no access": the screen knows what to tell the user
// ("Too many failed logins. Try again in 15 minutes" on the login page).
const SCREEN_403_CODES = new Set(['ACCOUNT_LOCKED', 'KYC_NOT_VERIFIED'])

// The errors that mean the same thing on every screen, so one place (errorMiddleware) shows
// them: no access (403 FORBIDDEN), not found (404), too many requests (429), the bank is
// down or broken (5xx), no answer at all. 401 is not here: task 7.7 refreshes the token.
// Calls whose 404 is an answer, not a problem: the screen shows it in its own words, so the
// central handler stays quiet. lookupAccount: "no active account has this number" (§8.2).
// createTransfer: the same answer when the destination closed between the lookup and Send.
// createCashOperation: the cash desk shows "Customer account not found" in its outcome.
// getTransferByReference, getRun: an unknown one in the address opens the 404 page.
export const SCREEN_404_ENDPOINTS: ReadonlySet<string> = new Set(['lookupAccount', 'createTransfer', 'createCashOperation', 'getTransferByReference', 'getRun'])

// Background calls the user didn't ask for, retried by themselves: no snackbar for them, or
// a bank that is down would show one every few seconds. getStreamTicket: the live badge (7.20).
// The four others: the staff dashboard's tiles (7B.10), which say themselves when they can't count.
export const QUIET_ENDPOINTS: ReadonlySet<string> = new Set([
  'getStreamTicket',
  'countKycWaiting',
  'getApprovalRequesters',
  'countHeldTransfers',
  'countOpenAlerts',
])

// The others (400, 409, 422, the 403 codes above) depend on what the user was doing, so the
// screen handles them.
export function isHandledCentrally(error: ApiError): boolean {
  const { status } = error
  if (status === null) return error.code === 'NETWORK_ERROR'
  if (status === 403) return !SCREEN_403_CODES.has(error.code)
  return status === 404 || status === 429 || status >= 500
}

// The text the central handler shows. Our own words for 5xx: the server's message may be
// technical, and the user can't act on it. The correlation id lets support find the logs.
export function centralMessage(error: ApiError): string {
  const { status } = error
  if (status === 403) return 'You are not allowed to do this.'
  if (status === 404) return 'This was not found. It may have been removed, or the link is wrong.'
  if (status === 429) return 'Too many requests. Please wait a moment and try again.'
  if (status === 503) return 'The bank is not available right now. Please try again in a moment.'
  if (status !== null && status >= 500) {
    return `Something went wrong on our side.${error.correlationId ? ` Reference: ${error.correlationId}` : ''}`
  }
  return error.message
}
