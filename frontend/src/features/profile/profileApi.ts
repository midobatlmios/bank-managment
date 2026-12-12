import { baseApi } from '../../api/baseApi'

export type KycStatus = 'PENDING' | 'VERIFIED' | 'REJECTED'

// GET /api/users/me (ProfileResponse in auth-service). The national ID arrives already masked
// ("******56"): the full number never reaches the browser. kycNote is the reason given when
// KYC was rejected, and null otherwise.
export interface Profile {
  id: number
  email: string
  firstName: string
  lastName: string
  phone: string
  /** A calendar day, "YYYY-MM-DD". */
  dateOfBirth: string
  nationalId: string
  language: 'FR' | 'EN'
  role: 'CUSTOMER' | 'EMPLOYEE' | 'ADMIN'
  status: 'ACTIVE' | 'LOCKED' | 'DISABLED'
  kycStatus: KycStatus
  kycNote: string | null
  mustChangePassword: boolean
  createdAt: string
}

export const profileApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    // Read fresh from the server, not from the login answer: KYC may have been decided since.
    getMyProfile: build.query<Profile, void>({
      query: () => '/api/users/me',
    }),
  }),
})

export const { useGetMyProfileQuery } = profileApi
