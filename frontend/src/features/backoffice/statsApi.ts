import { baseApi } from '../../api/baseApi'
import type { TransferStatus } from '../transfers/transfersApi'

// GET /api/admin/stats (AdminStats in the ledger, DESIGN §8.3). Days are bank days (Casablanca).
export interface AdminStats {
  from: string
  to: string
  /** Only the pairs that exist: a product without closed accounts has no CLOSED line. */
  accountsByProductAndStatus: { productCode: string; status: 'ACTIVE' | 'CLOSED'; count: number }[]
  /** All transfers ever; only the statuses that exist. */
  transfersByStatus: { status: TransferStatus; count: number; amount: number }[]
  /** COMPLETED transfers by the day the money moved; days with none are there, with 0. */
  volumePerDay: { date: string; transfers: number; amount: number }[]
}

export const VOLUME_DAYS = 30

export const statsApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    getAdminStats: build.query<AdminStats, void>({
      query: () => ({ url: '/api/admin/stats', params: { days: VOLUME_DAYS } }),
    }),
  }),
})

export const { useGetAdminStatsQuery } = statsApi
