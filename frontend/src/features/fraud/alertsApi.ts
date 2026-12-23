import type { Page } from '../../api/page'
import { baseApi } from '../../api/baseApi'

export type AlertStatus = 'OPEN' | 'INVESTIGATING' | 'CONFIRMED_FRAUD' | 'FALSE_POSITIVE'
export type CustomerResponse = 'CONFIRMED_BY_CUSTOMER' | 'DENIED_BY_CUSTOMER'
// No LOW: a score too small for MEDIUM raises no alert (the database refuses the word, and the
// API answers 400 to it as a filter).
export type Severity = 'MEDIUM' | 'HIGH' | 'CRITICAL'
export type AlertOutcome = 'CONFIRMED_FRAUD' | 'FALSE_POSITIVE'

// Everything about an alert, for staff (StaffView, DESIGN §9): with the score and the rules
// that fired, which the customer never sees.
export interface StaffAlert {
  id: number
  reference: string
  userId: number
  accountId: number
  transferReference: string
  triggeredRules: string[]
  riskScore: number
  severity: Severity
  decision: 'REVIEW' | 'BLOCK'
  status: AlertStatus
  customerResponse: CustomerResponse | null
  assignedTo: number | null
  resolutionNotes: string | null
  resolvedAt: string | null
  resolvedBy: number | null
  createdAt: string
  updatedAt: string
}

export interface AlertSearch {
  status?: AlertStatus
  severity?: Severity
  /** From 0, as the API counts. */
  page: number
  size: number
}

// The customer's view of a fraud alert (CustomerView, DESIGN §9). No score, no rules that
// fired, no staff notes, on purpose: someone misusing the account would learn what to avoid.
// No amount either: only the transfer's reference.
export interface CustomerAlert {
  id: number
  transferReference: string
  severity: Severity
  status: AlertStatus
  customerResponse: CustomerResponse | null
  createdAt: string
  resolvedAt: string | null
}

/**
 * The bank still wants the customer's "Was this you?" for this alert: not answered yet (one
 * answer only, §9) and not decided by staff. The alerts page shows the buttons for exactly
 * these, and the home page its banner (task 7B.9).
 */
export function waitsForCustomer(alert: Pick<CustomerAlert, 'status' | 'customerResponse'>): boolean {
  return alert.customerResponse === null && (alert.status === 'OPEN' || alert.status === 'INVESTIGATING')
}

const api = baseApi.enhanceEndpoints({ addTagTypes: ['Alerts'] })

export const alertsApi = api.injectEndpoints({
  endpoints: (build) => ({
    getMyAlerts: build.query<Page<CustomerAlert>, { page: number; size: number }>({
      query: ({ page, size }) => ({ url: '/api/fraud/alerts/my', params: { page, size } }),
      providesTags: ['Alerts'],
    }),
    // Once per alert (§9): a second answer is 409 CONFLICT, even the same one. Either way the
    // list is fetched again, so the page shows the answer the bank really has.
    answerAlert: build.mutation<CustomerAlert, { id: number; response: CustomerResponse }>({
      query: ({ id, response }) => ({ url: `/api/fraud/alerts/${id}/customer-response`, method: 'PUT', body: { response } }),
      invalidatesTags: ['Alerts'],
    }),
    // Staff (7.26): newest first. Empty filters are left out, so the server sees "any".
    searchAlerts: build.query<Page<StaffAlert>, AlertSearch>({
      query: ({ status, severity, page, size }) => ({
        url: '/api/fraud/alerts',
        params: { page, size, ...(status ? { status } : {}), ...(severity ? { severity } : {}) },
      }),
      providesTags: ['Alerts'],
    }),
    getAlert: build.query<StaffAlert, number>({
      query: (id) => `/api/fraud/alerts/${id}`,
      providesTags: ['Alerts'],
    }),
    // ADMIN only: OPEN → INVESTIGATING, and the employee is told (fraud.alert.assigned, §10).
    assignAlert: build.mutation<StaffAlert, { id: number; assigneeId: number }>({
      query: ({ id, assigneeId }) => ({ url: `/api/fraud/alerts/${id}/assign`, method: 'PUT', body: { assigneeId } }),
      invalidatesTags: ['Alerts'],
    }),
    // Final (§9): a resolved alert can't change again (409). FALSE_POSITIVE lets the ledger run the
    // held transfer, CONFIRMED_FRAUD rejects it; both come a moment later, through an event.
    resolveAlert: build.mutation<StaffAlert, { id: number; status: AlertOutcome; notes: string }>({
      query: ({ id, status, notes }) => ({ url: `/api/fraud/alerts/${id}/resolve`, method: 'PUT', body: { status, notes } }),
      invalidatesTags: ['Alerts'],
    }),
  }),
})

export const {
  useGetMyAlertsQuery,
  useAnswerAlertMutation,
  useSearchAlertsQuery,
  useGetAlertQuery,
  useAssignAlertMutation,
  useResolveAlertMutation,
} = alertsApi
