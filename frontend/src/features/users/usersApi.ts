import type { Page } from '../../api/page'
import { baseApi } from '../../api/baseApi'
import type { User } from '../auth/authSlice'

export type KycStatus = User['kycStatus']
export type UserStatus = 'ACTIVE' | 'LOCKED' | 'DISABLED'

// One line of POST /api/users/search (UserSearchResult in auth-service): enough to pick the
// right person. No national ID in lists.
export interface UserSearchResult {
  id: number
  email: string
  firstName: string
  lastName: string
  phone: string
  role: User['role']
  status: UserStatus
  kycStatus: KycStatus
  createdAt: string
}

// The search filters (UserSearchRequest). All optional; they combine with AND. sortBy accepts
// only known fields on the server (createdAt, email, lastName).
export interface UserSearch {
  query?: string
  role?: User['role']
  status?: UserStatus
  kycStatus?: KycStatus
  page?: number
  size?: number
  sortBy?: 'createdAt' | 'email' | 'lastName'
  direction?: 'ASC' | 'DESC'
}

// GET /api/users/{id} (StaffUserView): what staff see about one user. The national ID comes
// masked: staff compare it with a document, they don't need to copy it.
export interface StaffUser {
  id: number
  email: string
  firstName: string
  lastName: string
  phone: string
  /** A calendar day, "YYYY-MM-DD". */
  dateOfBirth: string
  nationalId: string
  language: 'FR' | 'EN'
  role: User['role']
  status: UserStatus
  kycStatus: KycStatus
  kycNote: string | null
  kycReviewedBy: number | null
  kycReviewedAt: string | null
  failedLoginAttempts: number
  lockedUntil: string | null
  lastLoginAt: string | null
  mustChangePassword: boolean
  createdAt: string
  updatedAt: string
}

export type KycDecision = 'VERIFIED' | 'REJECTED'

// POST /api/staff (CreateStaffRequest). Only EMPLOYEE or ADMIN: customers sign up themselves.
export interface NewStaff {
  email: string
  firstName: string
  lastName: string
  role: 'EMPLOYEE' | 'ADMIN'
  language: 'FR' | 'EN'
}

// The answer: the new user and a temporary password made by the server. It is in this answer
// only (the database keeps its hash), so the screen shows it once. The new employee must
// change it at their first login (§6.1, the pwdChange claim).
export interface CreatedStaff {
  user: StaffUser
  temporaryPassword: string
}

// Tag 'Users': any change to a user fetches the lists and the open user details again.
const api = baseApi.enhanceEndpoints({ addTagTypes: ['Users'] })

export const usersApi = api.injectEndpoints({
  endpoints: (build) => ({
    // A POST, but it only reads: a query (cached, refetched), not a mutation.
    searchUsers: build.query<Page<UserSearchResult>, UserSearch>({
      query: (search) => ({ url: '/api/users/search', method: 'POST', body: search }),
      providesTags: ['Users'],
    }),
    getUser: build.query<StaffUser, number>({
      query: (id) => `/api/users/${id}`,
      providesTags: ['Users'],
    }),
    // DESIGN §7: VERIFIED is final (a second decision is 409 INVALID_STATE); a REJECTED customer
    // can still be verified later, after fixing their documents. The note is required on a
    // rejection (400 with a field error on "note"), so the customer is told what to fix.
    // Whatever the answer (even a 409: a colleague decided first), the lists and the user are
    // fetched again, so the screen shows what the bank really has.
    decideKyc: build.mutation<StaffUser, { id: number; decision: KycDecision; note?: string }>({
      query: ({ id, decision, note }) => ({ url: `/api/users/${id}/kyc`, method: 'PUT', body: { decision, note } }),
      invalidatesTags: ['Users'],
    }),
    // ADMIN only, never on yourself (403). Lock also signs the user out everywhere: their
    // refresh tokens are revoked, so they are out within 10 minutes (one access token's life).
    // Unlock also ends a lockout after too many wrong passwords.
    setUserLocked: build.mutation<StaffUser, { id: number; locked: boolean }>({
      query: ({ id, locked }) => ({ url: `/api/users/${id}/${locked ? 'lock' : 'unlock'}`, method: 'PUT' }),
      invalidatesTags: ['Users'],
    }),
    // ADMIN only. 409 with a field error on "email" when the address is already registered.
    createStaff: build.mutation<CreatedStaff, NewStaff>({
      query: (body) => ({ url: '/api/staff', method: 'POST', body }),
      invalidatesTags: ['Users'],
    }),
  }),
})

export const { useSearchUsersQuery, useGetUserQuery, useDecideKycMutation, useSetUserLockedMutation, useCreateStaffMutation } = usersApi
