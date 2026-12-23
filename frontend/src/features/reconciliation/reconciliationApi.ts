import type { Page } from '../../api/page'
import { baseApi } from '../../api/baseApi'

// DESIGN §8.7: the three checks that prove the books add up. It never fixes anything; it reports.
export type RunStatus = 'RUNNING' | 'OK' | 'MISMATCH' | 'ERROR'

// What `details` holds (ReconciliationReport). Amounts are strings: the JSON column would
// rewrite numbers (300.00 → 300.0). Up to 100 problems are listed per check; the counts are exact.
export interface RunDetails {
  unbalancedEntryCount?: number
  unbalancedEntryIds?: number[]
  balanceMismatchCount?: number
  balanceMismatches?: { accountId: number; cachedBalance: string; balanceFromPostings: string; lastBalanceAfter: string | null }[]
  trialBalance?: { currency: string; debitNormalTotal: string; creditNormalTotal: string; balanced: boolean }[]
  /** ERROR only: what went wrong. */
  error?: string
}

export interface ReconciliationRun {
  id: number
  startedAt: string
  finishedAt: string | null
  status: RunStatus
  details: RunDetails | null
}

const api = baseApi.enhanceEndpoints({ addTagTypes: ['ReconciliationRuns'] })

export const reconciliationApi = api.injectEndpoints({
  endpoints: (build) => ({
    getRuns: build.query<Page<ReconciliationRun>, { page: number; size: number }>({
      query: ({ page, size }) => `/api/admin/reconciliation/runs?page=${page}&size=${size}`,
      providesTags: ['ReconciliationRuns'],
    }),
    // One run: the "reconciliation failed" notification links to it (§10).
    getRun: build.query<ReconciliationRun, number>({
      query: (id) => `/api/admin/reconciliation/runs/${id}`,
      providesTags: ['ReconciliationRuns'],
    }),
    // 202 at once with a RUNNING row: the checks read every posting and can take longer than
    // the gateway's 10 s. One run at a time: while one runs, this answers with that run.
    startRun: build.mutation<ReconciliationRun, void>({
      query: () => ({ url: '/api/admin/reconciliation/run', method: 'POST' }),
      invalidatesTags: ['ReconciliationRuns'],
    }),
  }),
})

export const { useGetRunsQuery, useGetRunQuery, useStartRunMutation } = reconciliationApi
