import type { FetchBaseQueryError } from '@reduxjs/toolkit/query'
import { baseApi } from '../../api/baseApi'
import type { Page } from '../../api/page'
import type { Severity } from '../fraud/alertsApi'
import { SEVERITIES } from '../fraud/alertText'
import type { CashOperation } from '../cash/cashApi'

// The numbers on the staff dashboard's tiles (task 7B.10). No new server endpoint: each one asks
// the search its page uses, with the same filters, for a single row, and reads `totalElements`.
//
// Why endpoints of their own, and not the pages' hooks with size 1: a failed call normally shows
// a snackbar (errorMiddleware). These are asked again every 30 s by themselves, so with the bank
// down the message would come back twice a minute. They are in QUIET_ENDPOINTS instead, and the
// tile itself says that it could not count.
//
// They carry the same tags as the lists, so a decision taken in this browser counts again at once.
const api = baseApi.enhanceEndpoints({ addTagTypes: ['Users', 'CashOperations', 'Transfers', 'Alerts'] })

// How the tiles ask. An object, so a test can make the wait short.
export const tilesFresh = { pollingInterval: 30_000, refetchOnMountOrArgChange: true }

const ONE_ROW = { page: 0, size: 1 }

export type OpenAlertCounts = Record<Severity, number>

export const waitingApi = api.injectEndpoints({
  endpoints: (build) => ({
    countKycWaiting: build.query<number, void>({
      query: () => ({ url: '/api/users/search', method: 'POST', body: { role: 'CUSTOMER', kycStatus: 'PENDING', ...ONE_ROW } }),
      transformResponse: (page: Page<unknown>) => page.totalElements,
      providesTags: ['Users'],
    }),
    // Who asked for each waiting operation: the tile needs to leave out the reader's own. (The
    // server has no pages here, the list is short: operations expire after 24 h.)
    getApprovalRequesters: build.query<number[], void>({
      query: () => ({ url: '/api/cash/operations', params: { status: 'PENDING_APPROVAL' } }),
      transformResponse: (operations: CashOperation[]) => operations.map((o) => o.requestedBy),
      providesTags: ['CashOperations'],
    }),
    countHeldTransfers: build.query<number, void>({
      query: () => ({ url: '/api/transfers/search', method: 'POST', body: { status: 'ON_HOLD', ...ONE_ROW } }),
      transformResponse: (page: Page<unknown>) => page.totalElements,
      providesTags: [{ type: 'Transfers', id: 'LIST' }],
    }),
    // One small call per severity: the search filters by severity but doesn't group by it, and
    // /api/fraud/stats (which does) is for admins only. All of them or nothing: a total with one
    // severity missing would look right and be wrong.
    countOpenAlerts: build.query<OpenAlertCounts, void>({
      async queryFn(_arg, _api, _extra, baseQuery) {
        const answers = await Promise.all(
          SEVERITIES.map((severity) => baseQuery({ url: '/api/fraud/alerts', params: { status: 'OPEN', severity, ...ONE_ROW } })),
        )
        const failed = answers.find((a) => a.error)
        if (failed) return { error: failed.error as FetchBaseQueryError }
        return { data: Object.fromEntries(SEVERITIES.map((s, i) => [s, (answers[i].data as Page<unknown>).totalElements])) as OpenAlertCounts }
      },
      providesTags: ['Alerts'],
    }),
  }),
})

export const { useCountKycWaitingQuery, useGetApprovalRequestersQuery, useCountHeldTransfersQuery, useCountOpenAlertsQuery } = waitingApi
