import Alert from '@mui/material/Alert'
import Box from '@mui/material/Box'
import Chip from '@mui/material/Chip'
import Paper from '@mui/material/Paper'
import Stack from '@mui/material/Stack'
import Typography from '@mui/material/Typography'
import type { ReactNode } from 'react'
import { useGetMyProfileQuery, type KycStatus, type Profile } from '../features/profile/profileApi'
import { formatDate, formatDay } from '../format/format'
import { PageHeader } from '../ui/PageHeader'
import { LoadingState } from '../ui/LoadingState'

const KYC: Record<KycStatus, { label: string; color: 'success' | 'warning' | 'error'; text: string }> = {
  VERIFIED: { label: 'Verified', color: 'success', text: 'The bank has checked your identity. You can open accounts and send money.' },
  PENDING: { label: 'Waiting for the check', color: 'warning', text: 'An employee will check your identity soon. Until then you cannot open an account.' },
  REJECTED: { label: 'Not accepted', color: 'error', text: 'The bank could not confirm your identity. Please contact the bank.' },
}

const LANGUAGES: Record<Profile['language'], string> = { FR: 'Français', EN: 'English' }

// The logged-in user's own data (GET /api/users/me) and where their identity check (KYC) stands.
export function ProfilePage() {
  const { data: profile, isLoading, isError } = useGetMyProfileQuery()
  return (
    <>
      <PageHeader title="My profile" help="Your details as the bank has them, and where your identity check stands." />
      {isLoading && <LoadingState label="Loading your profile" rows={1} rowHeight={240} />}
      {isError && !profile && (
        <Alert severity="info" role="status">
          Your profile could not be loaded.
        </Alert>
      )}
      {profile && <ProfileCard profile={profile} />}
    </>
  )
}

function ProfileCard({ profile }: { profile: Profile }) {
  const kyc = KYC[profile.kycStatus]
  return (
    <Stack spacing={2} sx={{ maxWidth: 640 }}>
      <Paper variant="outlined" component="section" aria-labelledby="kyc-title" sx={{ p: { xs: 2, sm: 3 } }}>
        <Stack direction="row" spacing={2} sx={{ alignItems: 'center', mb: 1, flexWrap: 'wrap' }}>
          <Typography id="kyc-title" component="h2" variant="h6">
            Identity check
          </Typography>
          <Chip label={kyc?.label ?? profile.kycStatus} color={kyc?.color ?? 'default'} aria-label={`Identity check: ${kyc?.label ?? profile.kycStatus}`} />
        </Stack>
        <Typography>{kyc?.text}</Typography>
        {/* The reason the employee wrote, shown only for a rejection: the one review field ProfileResponse includes. */}
        {profile.kycStatus === 'REJECTED' && profile.kycNote && (
          <Alert severity="error" sx={{ mt: 2 }}>
            Reason: {profile.kycNote}
          </Alert>
        )}
      </Paper>

      <Paper variant="outlined" component="section" aria-labelledby="details-title" sx={{ p: { xs: 2, sm: 3 } }}>
        <Typography id="details-title" component="h2" variant="h6" gutterBottom>
          Personal details
        </Typography>
        <Box component="dl" sx={{ display: 'grid', gridTemplateColumns: { sm: 'max-content 1fr' }, columnGap: 3, rowGap: 1, m: 0, '& dd': { m: 0 }, '& dt': { color: 'text.secondary' } }}>
          <Field label="Name">
            {profile.firstName} {profile.lastName}
          </Field>
          <Field label="Email">{profile.email}</Field>
          <Field label="Phone">{profile.phone}</Field>
          <Field label="Date of birth">{formatDay(profile.dateOfBirth)}</Field>
          {/* Masked by the server: only the last digits are shown. */}
          <Field label="National ID">
            <Box component="span" sx={{ fontFamily: 'monospace' }}>
              {profile.nationalId}
            </Box>
          </Field>
          <Field label="Language">{LANGUAGES[profile.language] ?? profile.language}</Field>
          <Field label="Registered on">{formatDate(profile.createdAt)}</Field>
        </Box>
      </Paper>
    </Stack>
  )
}

function Field({ label, children }: { label: string; children: ReactNode }) {
  return (
    <>
      <Typography component="dt" variant="body2">
        {label}
      </Typography>
      <Typography component="dd" variant="body2">
        {children}
      </Typography>
    </>
  )
}
