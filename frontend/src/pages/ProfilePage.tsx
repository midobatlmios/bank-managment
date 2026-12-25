import { zodResolver } from '@hookform/resolvers/zod'
import LockOutlined from '@mui/icons-material/LockOutlined'
import Alert from '@mui/material/Alert'
import Box from '@mui/material/Box'
import Button from '@mui/material/Button'
import Chip from '@mui/material/Chip'
import MenuItem from '@mui/material/MenuItem'
import Paper from '@mui/material/Paper'
import Stack from '@mui/material/Stack'
import TextField, { type TextFieldProps } from '@mui/material/TextField'
import Typography from '@mui/material/Typography'
import { useState, type ReactNode } from 'react'
import { Controller, useForm } from 'react-hook-form'
import { toApiError } from '../api/errors'
import { reportError } from '../api/reportError'
import { useAppDispatch } from '../app/hooks'
import { showSnackbar } from '../app/snackbarSlice'
import { personalDetailsFields, personalDetailsSchema, type PersonalDetailsForm } from '../features/auth/signupSchema'
import { useGetMyProfileQuery, useUpdateMyProfileMutation, type KycStatus, type Profile } from '../features/profile/profileApi'
import { bankToday, formatDate, formatDay } from '../format/format'
import { PageHeader } from '../ui/PageHeader'
import { LoadingState } from '../ui/LoadingState'

const KYC: Record<KycStatus, { label: string; color: 'success' | 'warning' | 'error'; text: string }> = {
  VERIFIED: { label: 'Verified', color: 'success', text: 'The bank has checked your identity. You can open accounts and send money.' },
  PENDING: { label: 'Waiting for the check', color: 'warning', text: 'An employee will check your identity soon. Until then you cannot open an account.' },
  REJECTED: { label: 'Not accepted', color: 'error', text: 'The bank could not confirm your identity. Please contact the bank.' },
}

const LANGUAGES: Record<Profile['language'], string> = { FR: 'Français', EN: 'English' }

// The logged-in user's own data (GET /api/users/me), with Edit (task 7B.14), and where their
// identity check (KYC) stands. Staff have this page too, but no identity check.
export function ProfilePage() {
  const { data: profile, isLoading, isError } = useGetMyProfileQuery()
  return (
    <>
      <PageHeader title="My profile" help="Your details, as the bank has them." />
      {isLoading && <LoadingState label="Loading your profile" rows={1} rowHeight={240} />}
      {isError && !profile && (
        <Alert severity="info" role="status">
          Your profile could not be loaded.
        </Alert>
      )}
      {profile && (
        <Stack spacing={2} sx={{ maxWidth: 640 }}>
          {/* Only customers have their identity checked (the server refuses a review of staff). */}
          {profile.role === 'CUSTOMER' && <IdentityCheck profile={profile} />}
          <PersonalDetails profile={profile} />
        </Stack>
      )}
    </>
  )
}

function IdentityCheck({ profile }: { profile: Profile }) {
  const kyc = KYC[profile.kycStatus]
  return (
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
  )
}

function PersonalDetails({ profile }: { profile: Profile }) {
  const [editing, setEditing] = useState(false)
  return (
    <Paper variant="outlined" component="section" aria-labelledby="details-title" sx={{ p: { xs: 2, sm: 3 } }}>
      <Stack direction="row" sx={{ justifyContent: 'space-between', alignItems: 'center', mb: 1 }}>
        <Typography id="details-title" component="h2" variant="h6">
          Personal details
        </Typography>
        {!editing && (
          <Button variant="outlined" size="small" onClick={() => setEditing(true)}>
            Edit
          </Button>
        )}
      </Stack>
      {editing ? <EditForm profile={profile} onDone={() => setEditing(false)} /> : <DetailsList profile={profile} />}
    </Paper>
  )
}

function DetailsList({ profile }: { profile: Profile }) {
  return (
    <Box component="dl" sx={{ display: 'grid', gridTemplateColumns: { sm: 'max-content 1fr' }, columnGap: 3, rowGap: 1, m: 0, '& dd': { m: 0 }, '& dt': { color: 'text.secondary' } }}>
      <Field label="Name">
        {profile.firstName} {profile.lastName}
      </Field>
      <Field label="Email">{profile.email}</Field>
      {/* Staff may have none of these three: no line, instead of an empty one. */}
      {profile.phone && <Field label="Phone">{profile.phone}</Field>}
      {profile.dateOfBirth && <Field label="Date of birth">{formatDay(profile.dateOfBirth)}</Field>}
      {profile.nationalId && (
        // Masked by the server: only the last digits are shown.
        <Field label="National ID">
          <Box component="span" sx={{ fontFamily: 'monospace' }}>
            {profile.nationalId}
          </Box>
        </Field>
      )}
      <Field label="Language">{LANGUAGES[profile.language] ?? profile.language}</Field>
      <Field label="Registered on">{formatDate(profile.createdAt)}</Field>
    </Box>
  )
}

// PUT /api/users/me. Once the identity is verified, the name and the date of birth are what the
// bank compared with the ID document: changing them would make the check worthless, so the server
// refuses it (DESIGN §7) and here they are read-only. They are still sent, unchanged: a PUT
// carries the whole form.
function EditForm({ profile, onDone }: { profile: Profile; onDone: () => void }) {
  const dispatch = useAppDispatch()
  const [save, { isLoading }] = useUpdateMyProfileMutation()
  const { refetch } = useGetMyProfileQuery()
  const verified = profile.kycStatus === 'VERIFIED'
  const { register, control, handleSubmit, setError, setValue, formState } = useForm<PersonalDetailsForm>({
    resolver: zodResolver(personalDetailsSchema),
    defaultValues: {
      firstName: profile.firstName,
      lastName: profile.lastName,
      dateOfBirth: profile.dateOfBirth ?? '',
      phone: profile.phone ?? '',
      language: profile.language,
    },
  })
  const { errors } = formState

  const onSubmit = handleSubmit(async (values) => {
    try {
      await save(values).unwrap()
      dispatch(showSnackbar({ message: 'Your details were saved.', severity: 'success' }))
      onDone()
    } catch (thrown) {
      // A phone number someone else has is a 409 on "phone": it shows under that field.
      reportError(dispatch, thrown, { setError, fields: personalDetailsFields })
      if (toApiError(thrown as Parameters<typeof toApiError>[0]).code === 'INVALID_STATE') {
        // An employee verified the identity while this form was open. Ask for the profile again:
        // the fields turn read-only, with the values that were checked. The phone and the
        // language stay as typed, so the next Save works.
        const { data } = await refetch()
        if (data) {
          setValue('firstName', data.firstName)
          setValue('lastName', data.lastName)
          setValue('dateOfBirth', data.dateOfBirth ?? '')
        }
      }
    }
  })

  // One text field, wired to the form: its error shows under it, or else the hint.
  const field = (name: keyof PersonalDetailsForm, label: string, props: TextFieldProps = {}, hint?: string) => (
    <TextField label={label} {...register(name)} error={!!errors[name]} helperText={errors[name]?.message ?? hint} {...props} />
  )
  // The three fields that freeze. readOnly, not disabled: a keyboard or screen reader user can
  // still reach the value, and aria-describedby reads them the reason.
  const frozen = verified
    ? { input: { readOnly: true, endAdornment: <LockOutlined fontSize="small" color="disabled" /> }, htmlInput: { 'aria-describedby': 'frozen-reason' } }
    : {}

  return (
    <form onSubmit={onSubmit} noValidate aria-label="Edit my details">
      <Stack spacing={2} sx={{ mt: 2 }}>
        {verified && (
          <Alert severity="info" role="note" id="frozen-reason">
            Your name and date of birth can’t be changed here: the bank has checked them against your ID. If one of them is wrong, contact the bank.
          </Alert>
        )}
        <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
          {field('firstName', 'First name', { autoComplete: 'given-name', fullWidth: true, autoFocus: !verified, slotProps: frozen })}
          {field('lastName', 'Last name', { autoComplete: 'family-name', fullWidth: true, slotProps: frozen })}
        </Stack>
        {field('dateOfBirth', 'Date of birth', {
          type: 'date',
          autoComplete: 'bday',
          slotProps: { ...frozen, inputLabel: { shrink: true }, htmlInput: { ...frozen.htmlInput, max: bankToday() } },
        })}
        {field('phone', 'Phone', { type: 'tel', autoComplete: 'tel', autoFocus: verified }, 'International format, e.g. +212612345678')}
        {/* MUI's select is not a real <select>: a Controller passes its value (as at signup). */}
        <Controller
          name="language"
          control={control}
          render={({ field: { ref, ...rest } }) => (
            <TextField select label="Language for emails" inputRef={ref} error={!!errors.language} helperText={errors.language?.message} {...rest}>
              <MenuItem value="FR">Français</MenuItem>
              <MenuItem value="EN">English</MenuItem>
            </TextField>
          )}
        />
        <Stack direction="row" spacing={1}>
          <Button type="submit" variant="contained" loading={isLoading}>
            Save
          </Button>
          <Button onClick={onDone} disabled={isLoading}>
            Cancel
          </Button>
        </Stack>
      </Stack>
    </form>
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
