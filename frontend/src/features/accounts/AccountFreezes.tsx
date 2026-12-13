import Alert from '@mui/material/Alert'
import Button from '@mui/material/Button'
import Dialog from '@mui/material/Dialog'
import DialogActions from '@mui/material/DialogActions'
import DialogContent from '@mui/material/DialogContent'
import DialogTitle from '@mui/material/DialogTitle'
import Link from '@mui/material/Link'
import Paper from '@mui/material/Paper'
import Stack from '@mui/material/Stack'
import TextField from '@mui/material/TextField'
import Typography from '@mui/material/Typography'
import { useState, type FormEvent } from 'react'
import { Link as RouterLink } from 'react-router'
import { toApiError } from '../../api/errors'
import { reportError } from '../../api/reportError'
import { useAppDispatch, useAppSelector } from '../../app/hooks'
import { showSnackbar } from '../../app/snackbarSlice'
import { formatDateTime } from '../../format/format'
import { useGetUserQuery } from '../users/usersApi'
import { useFreezeAccountMutation, useReleaseFreezeMutation, type Account, type AccountFreeze } from './accountsApi'

/** The server's limit for a reason or a note (CreateFreezeRequest, ReleaseFreezeRequest). */
const MAX_TEXT = 500

const TYPE_TEXT: Record<AccountFreeze['type'], string> = {
  MANUAL: 'Manual',
  FRAUD: 'Fraud',
  NEGATIVE_BALANCE: 'Negative balance',
}

// The freezes of one account, for staff (task 7.27, DESIGN §5.3). Shown on the account's page
// (the statement), where staff arrive from the customer's page: the API has no list of all
// freezes, only an account's own.
//
// A freeze blocks money going OUT; money still comes in. The account is frozen while at least
// one freeze is active, and each is released on its own. Who may release what comes from the
// API: an employee releases MANUAL freezes; an admin any. A FRAUD freeze normally goes by
// itself when its alert is resolved as a false positive, and NEGATIVE_BALANCE when the balance
// recovers, so for those the page points there first.
export function AccountFreezes({ account }: { account: Account }) {
  const role = useAppSelector((state) => state.auth.user?.role)
  const freezes = account.activeFreezes ?? []
  const [releasing, setReleasing] = useState<AccountFreeze | null>(null)
  const canRelease = (freeze: AccountFreeze) => role === 'ADMIN' || (role === 'EMPLOYEE' && freeze.type === 'MANUAL')

  return (
    <Paper variant="outlined" component="section" aria-labelledby="freezes-title" sx={{ p: 2, my: 2, maxWidth: 720 }}>
      <Typography id="freezes-title" variant="h6" component="h2" gutterBottom>
        Freezes
      </Typography>
      {freezes.length === 0 ? (
        <Typography sx={{ mb: role === 'EMPLOYEE' && account.status === 'ACTIVE' ? 2 : 0 }}>
          {account.status === 'CLOSED' ? 'Not frozen, but closed: no money can go in or out.' : 'Not frozen: money can go in and out.'}
        </Typography>
      ) : (
        <>
          <Typography sx={{ mb: 1 }}>
            Frozen: money can come in, but not go out{freezes.length > 1 ? `, until all ${freezes.length} freezes are released` : ''}.
          </Typography>
          <Stack component="ul" spacing={1} sx={{ listStyle: 'none', p: 0, m: 0, mb: role === 'EMPLOYEE' ? 2 : 0 }}>
            {freezes.map((freeze) => (
              <Paper key={freeze.id} component="li" variant="outlined" aria-label={`${TYPE_TEXT[freeze.type]} freeze`} sx={{ p: 1.5 }}>
                <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1} sx={{ justifyContent: 'space-between', alignItems: { sm: 'center' } }}>
                  <div>
                    <Typography sx={{ fontWeight: 600 }}>{TYPE_TEXT[freeze.type]}</Typography>
                    <Typography variant="body2">{freeze.reason}</Typography>
                    <Typography variant="body2" color="text.secondary">
                      Since {formatDateTime(freeze.createdAt)}, {freeze.createdBy === null ? 'by the bank’s checks' : <>by <PersonName id={freeze.createdBy} /></>}
                      {freeze.type === 'FRAUD' && freeze.externalRef && (
                        <>
                          {' · '}
                          <Link component={RouterLink} to={`/back-office/alerts/${freeze.externalRef}`}>
                            Alert #{freeze.externalRef}
                          </Link>
                        </>
                      )}
                    </Typography>
                  </div>
                  {canRelease(freeze) && (
                    <Button size="small" variant="outlined" onClick={() => setReleasing(freeze)} aria-label={`Release the ${TYPE_TEXT[freeze.type].toLowerCase()} freeze`}>
                      Release
                    </Button>
                  )}
                </Stack>
              </Paper>
            ))}
          </Stack>
        </>
      )}
      {role === 'EMPLOYEE' && account.status === 'ACTIVE' && <FreezeForm accountId={account.id} />}
      {releasing && <ReleaseDialog freeze={releasing} lastOne={freezes.length === 1} onClose={() => setReleasing(null)} />}
    </Paper>
  )
}

function PersonName({ id }: { id: number }) {
  const { data } = useGetUserQuery(id)
  return <>{data ? `${data.firstName} ${data.lastName}` : `user #${id}`}</>
}

/** EMPLOYEE only (POST …/freezes is EMPLOYEE): a MANUAL freeze, with the reason staff will read. */
function FreezeForm({ accountId }: { accountId: number }) {
  const dispatch = useAppDispatch()
  const [freeze, { isLoading }] = useFreezeAccountMutation()
  const [reason, setReason] = useState('')
  const [error, setError] = useState<string | null>(null)

  async function onSubmit(event: FormEvent) {
    event.preventDefault()
    const trimmed = reason.trim()
    const problem = trimmed === '' ? 'Write why: whoever releases it must know.' : trimmed.length > MAX_TEXT ? `At most ${MAX_TEXT} characters.` : null
    setError(problem)
    if (problem) return
    try {
      await freeze({ accountId, reason: trimmed }).unwrap()
      setReason('')
      dispatch(showSnackbar({ message: 'Account frozen: no money can go out until the freeze is released.', severity: 'success' }))
    } catch (thrown) {
      reportError(dispatch, thrown)
    }
  }

  return (
    <Stack component="form" aria-label="Freeze the account" direction={{ xs: 'column', sm: 'row' }} spacing={1} noValidate onSubmit={onSubmit} sx={{ alignItems: 'flex-start' }}>
      <TextField
        label="Reason for a new freeze"
        value={reason}
        onChange={(e) => {
          setReason(e.target.value)
          setError(null)
        }}
        size="small"
        sx={{ flex: 1, width: '100%' }}
        error={!!error}
        helperText={error ?? 'E.g. the customer reported a stolen card.'}
      />
      <Button type="submit" variant="outlined" color="warning" disabled={isLoading}>
        Freeze
      </Button>
    </Stack>
  )
}

function ReleaseDialog({ freeze, lastOne, onClose }: { freeze: AccountFreeze; lastOne: boolean; onClose: () => void }) {
  const dispatch = useAppDispatch()
  const [release, { isLoading }] = useReleaseFreezeMutation()
  const [note, setNote] = useState('')
  const [refusal, setRefusal] = useState<string | null>(null)
  const tooLong = note.trim().length > MAX_TEXT

  async function onConfirm() {
    if (tooLong) return
    setRefusal(null)
    try {
      await release({ accountId: freeze.accountId, freezeId: freeze.id, note: note.trim() }).unwrap()
      dispatch(showSnackbar({ message: lastOne ? 'Freeze released: the account can send money again.' : 'Freeze released. The account stays frozen by its other freezes.', severity: 'success' }))
      onClose()
    } catch (thrown) {
      const error = toApiError(thrown as Parameters<typeof toApiError>[0])
      // 409: someone released it first (the list is fetched again). 403: not allowed for this type.
      if (error.status === 409 || error.code === 'FORBIDDEN') setRefusal(error.message)
      else reportError(dispatch, thrown)
    }
  }

  return (
    <Dialog open onClose={isLoading ? undefined : onClose} aria-labelledby="release-title" fullWidth maxWidth="xs">
      <DialogTitle id="release-title">Release this {TYPE_TEXT[freeze.type].toLowerCase()} freeze?</DialogTitle>
      <DialogContent>
        {freeze.type === 'FRAUD' && (
          <Alert severity="warning" sx={{ mb: 2 }}>
            This freeze normally goes by itself when its alert is resolved as a false positive. Release it by hand only if the alert was confirmed as fraud and the customer is safe again.
          </Alert>
        )}
        {freeze.type === 'NEGATIVE_BALANCE' && (
          <Alert severity="warning" sx={{ mb: 2 }}>
            This freeze goes by itself when the balance is back within the overdraft.
          </Alert>
        )}
        <Typography gutterBottom>{lastOne ? 'The account can send money again after this.' : 'The account stays frozen by its other freezes.'}</Typography>
        <TextField
          label="Note (optional)"
          value={note}
          onChange={(e) => setNote(e.target.value)}
          fullWidth
          multiline
          minRows={2}
          sx={{ mt: 1 }}
          error={tooLong}
          helperText={tooLong ? `At most ${MAX_TEXT} characters.` : 'Why it can be released.'}
        />
        {refusal && (
          <Alert severity="error" sx={{ mt: 2 }}>
            {refusal}
          </Alert>
        )}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose} disabled={isLoading}>
          Cancel
        </Button>
        <Button variant="contained" onClick={onConfirm} disabled={isLoading || tooLong}>
          {isLoading ? 'Sending…' : 'Release'}
        </Button>
      </DialogActions>
    </Dialog>
  )
}
