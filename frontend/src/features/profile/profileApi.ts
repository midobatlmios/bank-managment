import { baseApi } from '../../api/baseApi'
import { profileEdited } from '../auth/authSlice'

export type KycStatus = 'PENDING' | 'VERIFIED' | 'REJECTED'

// GET /api/users/me (ProfileResponse in auth-service). The national ID arrives already masked
// ("******56"): the full number never reaches the browser. kycNote is the reason given when
// KYC was rejected, and null otherwise. Staff have no phone, date of birth or national ID until
// they add the first two themselves: those belong to a customer's identity check.
export interface Profile {
  id: number
  email: string
  firstName: string
  lastName: string
  phone: string | null
  /** A calendar day, "YYYY-MM-DD". */
  dateOfBirth: string | null
  nationalId: string | null
  language: 'FR' | 'EN'
  role: 'CUSTOMER' | 'EMPLOYEE' | 'ADMIN'
  status: 'ACTIVE' | 'LOCKED' | 'DISABLED'
  kycStatus: KycStatus
  kycNote: string | null
  mustChangePassword: boolean
  createdAt: string
}

// What PUT /api/users/me takes (UpdateProfileRequest). A PUT replaces the whole editable part,
// so all five are always sent. The email (it is the login) and the national ID (part of the
// identity check) are not in it: the server doesn't let the user change them here.
export interface UpdateProfileRequest {
  firstName: string
  lastName: string
  phone: string
  dateOfBirth: string
  language: Profile['language']
}

export const profileApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    // Read fresh from the server, not from the login answer: KYC may have been decided since.
    getMyProfile: build.query<Profile, void>({
      query: () => '/api/users/me',
    }),
    // 409 on "phone" when someone else has the number. 409 INVALID_STATE for a changed name or
    // date of birth once the identity is verified.
    updateMyProfile: build.mutation<Profile, UpdateProfileRequest>({
      query: (body) => ({ url: '/api/users/me', method: 'PUT', body }),
      // The answer is the profile as it was saved: straight into the page's cache, so it is not
      // asked for again, and the name into the top bar. updateQueryData writes at once;
      // upsertQueryData writes a moment later, and the form closed on the old details first.
      async onQueryStarted(_, { dispatch, queryFulfilled }) {
        try {
          const { data } = await queryFulfilled
          dispatch(profileApi.util.updateQueryData('getMyProfile', undefined, () => data))
          dispatch(profileEdited(data))
        } catch {
          // A refusal: the form shows why.
        }
      },
    }),
  }),
})

export const { useGetMyProfileQuery, useUpdateMyProfileMutation } = profileApi
