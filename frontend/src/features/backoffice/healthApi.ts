import { baseApi } from '../../api/baseApi'

// The five parts of the bank that answer requests (DESIGN §3), by their names in the logs.
export type ServiceName = 'api-gateway' | 'auth-service' | 'ledger-service' | 'fraud-service' | 'notification-service'

/** UNKNOWN: every question goes through the gateway, so without it nobody can say. */
export type Health = 'UP' | 'DOWN' | 'UNKNOWN'

// GET /api/admin/health/{service} (task 7B.15): the gateway passes the question on to that
// service's /actuator/health.
export const healthApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    // "It doesn't answer" is an answer here, not an error, so this call never fails (and never
    // shows a snackbar). DOWN takes a 503: the gateway's, for a service that doesn't answer it,
    // or the service's own, when it lost its database. Any other failure (the gateway is off)
    // says nothing about the service.
    getServiceHealth: build.query<Health, ServiceName>({
      async queryFn(service, _api, _extra, baseQuery) {
        const ask = async (name: ServiceName): Promise<Health> => {
          const { data, error } = await baseQuery(`/api/admin/health/${name}`)
          if ((data as { status?: string } | undefined)?.status === 'UP') return 'UP'
          return error?.status === 503 ? 'DOWN' : 'UNKNOWN'
        }
        const health = await ask(service)
        // Whatever the reason, a gateway that can't say UP lets nobody through.
        if (service === 'api-gateway') return { data: health === 'UP' ? 'UP' : 'DOWN' }
        // A gateway that can't check our token (it was started without auth-service) says 503 to
        // every question. So a DOWN is believed only from a gateway that is UP itself.
        if (health === 'DOWN' && (await ask('api-gateway')) !== 'UP') return { data: 'UNKNOWN' }
        return { data: health }
      },
    }),
  }),
})

export const { useGetServiceHealthQuery } = healthApi
