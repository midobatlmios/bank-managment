import { baseApi } from '../../api/baseApi'
import type { AlertOutcome, Severity } from './alertsApi'

// DESIGN §9, "Rules API and stats details". All ADMIN.
export type RuleType = 'HIGH_AMOUNT' | 'VELOCITY' | 'NEW_DESTINATION' | 'NIGHT_ACTIVITY' | 'REPEATED_FAILURES'

/** A rule's settings as the API sends them: money as strings ("20000.00"), counts as numbers. */
export type RuleParameters = Record<string, string | number>

export interface FraudRule {
  id: number
  code: string
  name: string
  type: RuleType
  parameters: RuleParameters
  /** Points added to the score when the rule fires, 1 to 100. */
  weight: number
  enabled: boolean
  /** Sent back with a change: a 409 then means someone changed the rule since it was read. */
  version: number
  createdAt: string
  updatedAt: string
}

export interface NewRule {
  code: string
  name: string
  type: RuleType
  parameters: RuleParameters
  weight: number
  enabled: boolean
}

export interface FraudStats {
  totalAlerts: number
  alertsBySeverity: Record<Severity, number>
  alertsByStatus: Record<'OPEN' | 'INVESTIGATING' | AlertOutcome, number>
  /** FALSE_POSITIVE ÷ resolved alerts, 4 decimals; null while none is resolved. */
  falsePositiveRate: number | null
  topTriggeredRules: { code: string; count: number }[]
}

// Tag 'FraudRules': a change fetches the list again. Stats are not tagged: they come from
// alerts and checks, which a rule change doesn't alter.
const api = baseApi.enhanceEndpoints({ addTagTypes: ['FraudRules'] })

export const rulesApi = api.injectEndpoints({
  endpoints: (build) => ({
    getRules: build.query<FraudRule[], void>({
      query: () => '/api/fraud/rules',
      providesTags: ['FraudRules'],
    }),
    // 409 DUPLICATE: the code is taken. 400 names the field, e.g. "parameters.minAmount".
    createRule: build.mutation<FraudRule, NewRule>({
      query: (body) => ({ url: '/api/fraud/rules', method: 'POST', body }),
      invalidatesTags: ['FraudRules'],
    }),
    // code and type never change (alerts store codes). 409 CONFLICT: changed since it was read.
    updateRule: build.mutation<FraudRule, { id: number; name: string; parameters: RuleParameters; weight: number; version: number }>({
      query: ({ id, ...body }) => ({ url: `/api/fraud/rules/${id}`, method: 'PUT', body }),
      invalidatesTags: ['FraudRules'],
    }),
    // Idempotent. No delete: old alerts still name the rule, so it is disabled instead.
    setRuleEnabled: build.mutation<FraudRule, { id: number; enabled: boolean }>({
      query: ({ id, enabled }) => ({ url: `/api/fraud/rules/${id}/${enabled ? 'enable' : 'disable'}`, method: 'PUT' }),
      invalidatesTags: ['FraudRules'],
    }),
    getFraudStats: build.query<FraudStats, void>({
      query: () => '/api/fraud/stats',
    }),
  }),
})

export const { useGetRulesQuery, useCreateRuleMutation, useUpdateRuleMutation, useSetRuleEnabledMutation, useGetFraudStatsQuery } = rulesApi
