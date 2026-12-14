import Alert from '@mui/material/Alert'
import Box from '@mui/material/Box'
import Button from '@mui/material/Button'
import Dialog from '@mui/material/Dialog'
import DialogActions from '@mui/material/DialogActions'
import DialogContent from '@mui/material/DialogContent'
import DialogTitle from '@mui/material/DialogTitle'
import TextField from '@mui/material/TextField'
import { useState } from 'react'
import { useForm } from 'react-hook-form'
import { toApiError } from '../../api/errors'
import { reportError } from '../../api/reportError'
import { useAppDispatch } from '../../app/hooks'
import { showSnackbar } from '../../app/snackbarSlice'
import { UserDetails } from './UserDetails'
import { useDecideKycMutation, useGetUserQuery } from './usersApi'
import { LoadingState } from '../../ui/LoadingState'

export const KYC_NOTE_MAX = 500 // KycDecisionRequest: @Size(max = 500)

interface Props {
  userId: number
  onClose: () => void
}

type Step = 'look' | 'verify' | 'reject'

interface NoteForm {
  note: string
}

// The KYC review of one customer (DESIGN §7): the details staff compare with the customer's
// documents, then Verify or Reject. Each decision has its own second step:
// - Verify asks for a confirmation, because VERIFIED is final (the server refuses any later
//   decision with 409), and it lets the customer open accounts and move money;
// - Reject asks for the reason, which the customer reads on their profile. A rejected customer
//   can be verified later, so no extra confirmation.
// Used by the KYC queue (7.22); the customer page (7.23) can open it too.
export function KycReviewDialog({ userId, onClose }: Props) {
  const dispatch = useAppDispatch()
  const { data: user, isError } = useGetUserQuery(userId)
  const [decideKyc, { isLoading: sending }] = useDecideKycMutation()
  const [step, setStep] = useState<Step>('look')
  const [refusal, setRefusal] = useState<string | null>(null)
  const { register, handleSubmit, setError, formState } = useForm<NoteForm>({ defaultValues: { note: '' } })
  const name = user ? `${user.firstName} ${user.lastName}` : ''
  // Only a pending (or earlier rejected) customer can be decided; the server says the same.
  const decidable = user?.role === 'CUSTOMER' && user.kycStatus !== 'VERIFIED' && !refusal

  async function decide(decision: 'VERIFIED' | 'REJECTED', note?: string) {
    try {
      await decideKyc({ id: userId, decision, note }).unwrap()
      dispatch(showSnackbar({ message: decision === 'VERIFIED' ? `${name} is verified.` : `${name} was rejected.`, severity: 'success' }))
      onClose()
    } catch (thrown) {
      const error = toApiError(thrown as Parameters<typeof toApiError>[0])
      if (error.status === 409) {
        // A colleague decided first (or the customer was verified meanwhile): the server's
        // words here; the details and the queue are fetched again and show the real state.
        setRefusal(error.message)
        setStep('look')
      } else {
        reportError(dispatch, thrown, { setError, fields: ['note'] })
      }
    }
  }

  return (
    <Dialog open onClose={sending ? undefined : onClose} aria-labelledby="kyc-review-title" fullWidth maxWidth="sm">
      <DialogTitle id="kyc-review-title">{user ? `KYC review: ${name}` : 'KYC review'}</DialogTitle>
      <DialogContent>
        {isError && <Alert severity="info">This customer could not be loaded.</Alert>}
        {!user && !isError && <LoadingState label="Loading the customer" rows={4} rowHeight={24} />}
        {user && <UserDetails user={user} />}

        {refusal && (
          <Alert severity="warning" sx={{ mt: 2 }}>
            {refusal}
          </Alert>
        )}
        {user && user.kycStatus === 'VERIFIED' && !refusal && (
          <Alert severity="success" sx={{ mt: 2 }}>
            This customer is already verified.
          </Alert>
        )}

        {step === 'verify' && (
          <Alert severity="info" sx={{ mt: 2 }} role="status">
            Verify {name}? They will be able to open accounts and move money. A verification is final: it cannot be undone.
          </Alert>
        )}
        {step === 'reject' && (
          <Box
            component="form"
            id="kyc-reject-form"
            noValidate
            sx={{ mt: 2 }}
            onSubmit={handleSubmit(({ note }) => decide('REJECTED', note.trim()))}
          >
            <TextField
              label="Reason for the customer"
              multiline
              minRows={3}
              fullWidth
              autoFocus
              {...register('note', {
                validate: (v) => v.trim().length > 0 || 'Say what the customer must fix.',
                maxLength: { value: KYC_NOTE_MAX, message: `At most ${KYC_NOTE_MAX} characters.` },
              })}
              error={!!formState.errors.note}
              helperText={formState.errors.note?.message ?? 'The customer reads this on their profile.'}
            />
          </Box>
        )}
      </DialogContent>

      <DialogActions>
        {step === 'look' && (
          <>
            <Button onClick={onClose}>Close</Button>
            {decidable && (
              <>
                <Button color="error" variant="outlined" onClick={() => setStep('reject')}>
                  Reject
                </Button>
                <Button variant="contained" onClick={() => setStep('verify')}>
                  Verify
                </Button>
              </>
            )}
          </>
        )}
        {step === 'verify' && (
          <>
            <Button onClick={() => setStep('look')} disabled={sending}>
              Back
            </Button>
            <Button variant="contained" onClick={() => decide('VERIFIED')} disabled={sending}>
              Yes, verify
            </Button>
          </>
        )}
        {step === 'reject' && (
          <>
            <Button onClick={() => setStep('look')} disabled={sending}>
              Back
            </Button>
            <Button type="submit" form="kyc-reject-form" color="error" variant="contained" disabled={sending}>
              Reject with this reason
            </Button>
          </>
        )}
      </DialogActions>
    </Dialog>
  )
}
