import type { StaffUser } from './usersApi'

// A user's KYC and login status in plain words, shared by the staff screens.
export const KYC_TEXT: Record<StaffUser['kycStatus'], string> = {
  PENDING: 'Waiting for review',
  VERIFIED: 'Verified',
  REJECTED: 'Rejected',
}

export const STATUS_TEXT: Record<StaffUser['status'], string> = {
  ACTIVE: 'Active',
  LOCKED: 'Locked by the bank',
  DISABLED: 'Disabled',
}
