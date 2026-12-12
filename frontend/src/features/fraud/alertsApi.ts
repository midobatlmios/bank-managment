import type { Page } from '../../api/page'
import { baseApi } from '../../api/baseApi'

export type AlertStatus = 'OPEN' | 'INVESTIGATING' | 'CONFIRMED_FRAUD' | 'FALSE_POSITIVE'
export type CustomerResponse = 'CONFIRMED_BY_CUSTOMER' | 'DENIED_BY_CUSTOMER'

// The customer's view of a fraud alert (CustomerView, DESIGN §9). No score, no rules that
// fired, no staff notes, on purpose: someone misusing the account would learn what to avoid.
// No amount either: only the transfer's reference.
export interface CustomerAlert {
  id: number
  transferReference: string
  severity: 'LOW' | 'MEDIUM' | 'HIGH' | 'CRITICAL'
  status: AlertStatus
  customerResponse: CustomerResponse | null
  createdAt: string
  resolvedAt: string | null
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
  }),
})

export const { useGetMyAlertsQuery, useAnswerAlertMutation } = alertsApi
