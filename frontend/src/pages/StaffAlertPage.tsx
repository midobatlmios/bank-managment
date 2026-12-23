import Alert from '@mui/material/Alert'
import Box from '@mui/material/Box'
import Button from '@mui/material/Button'
import Chip from '@mui/material/Chip'
import Dialog from '@mui/material/Dialog'
import DialogActions from '@mui/material/DialogActions'
import DialogContent from '@mui/material/DialogContent'
import DialogTitle from '@mui/material/DialogTitle'
import FormControlLabel from '@mui/material/FormControlLabel'
import FormLabel from '@mui/material/FormLabel'
import Link from '@mui/material/Link'
import MenuItem from '@mui/material/MenuItem'
import Paper from '@mui/material/Paper'
import Radio from '@mui/material/Radio'
import RadioGroup from '@mui/material/RadioGroup'
import Stack from '@mui/material/Stack'
import TextField from '@mui/material/TextField'
import Typography from '@mui/material/Typography'
import { useState, type FormEvent, type ReactNode } from 'react'
import { Link as RouterLink, useParams } from 'react-router'
import { toApiError } from '../api/errors'
import { reportError } from '../api/reportError'
import { useAppDispatch, useAppSelector } from '../app/hooks'
import { showSnackbar } from '../app/snackbarSlice'
import { useAssignAlertMutation, useGetAlertQuery, useResolveAlertMutation, type AlertOutcome, type StaffAlert } from '../features/fraud/alertsApi'
import { ALERT_STATUS_TEXT, DECISION_TEXT, isResolved, ruleName, SEVERITY_COLORS, severityWord } from '../features/fraud/alertText'
import { STATUS_COLORS, STATUS_LABELS } from '../features/transfers/transferText'
import { transfersApi, useSearchTransfersQuery } from '../features/transfers/transfersApi'
import { useGetUserQuery, useSearchUsersQuery } from '../features/users/usersApi'
import { formatDateTime, formatMoney } from '../format/format'
import { PageHeader } from '../ui/PageHeader'
import { LoadingState } from '../ui/LoadingState'

/** Notes are required and kept (§9): the next reader, or an auditor, must see why. */
const MAX_NOTES = 1000

// /back-office/alerts/:alertId (task 7.26): one fraud alert for staff (DESIGN §9). The staff
// notifications FRAUD_ALERT_* link here (§10). What fired and how strongly; whose account;
// the transfer it is about; then the actions: Assign (ADMIN, OPEN → INVESTIGATING) and
// Resolve (staff, final).
//
// Resolving doesn't touch the transfer itself: fraud-service publishes fraud.alert.resolved,
// and the ledger runs (FALSE_POSITIVE) or rejects (CONFIRMED_FRAUD) the held transfer when it
// reads the event, a moment later. So after a decision, the transfer panel asks again every
// second while the transfer is still on hold, and shows the outcome when it comes.
export function StaffAlertPage() {
  const alertId = Number(useParams().alertId)
  // The key: another id starts the page again, so neither the previous alert's data nor what
  // was typed for it stays on screen (SwitchingRecords.test.tsx).
  return <AlertDetails key={alertId} alertId={alertId} />
}

function AlertDetails({ alertId }: { alertId: number }) {
  const valid = Number.isInteger(alertId) && alertId > 0
  const { data: alert, isError, isFetching } = useGetAlertQuery(alertId, { skip: !valid })

  const back = { to: '/back-office/alerts', label: 'Fraud alerts' }
  if (!valid || isError) {
    return <PageHeader title="Alert not found" back={back} help="No fraud alert has this number." />
  }
  if (!alert) {
    return (
      <>
        <PageHeader title="Alert" back={back} />
        {isFetching && <LoadingState label="Loading the alert" rows={2} rowHeight={160} />}
      </>
    )
  }

  const status = ALERT_STATUS_TEXT[alert.status]
  return (
    <>
      <PageHeader
        title={`Alert #${alert.id}`}
        back={back}
        help={
          <Stack direction="row" spacing={1} sx={{ flexWrap: 'wrap' }}>
            <Chip label={severityWord(alert.severity)} color={SEVERITY_COLORS[alert.severity]} />
            <Chip label={status.label} color={status.color} variant="outlined" />
          </Stack>
        }
      />

      <Stack direction={{ xs: 'column', md: 'row' }} spacing={3} sx={{ alignItems: 'flex-start' }}>
        <Stack spacing={3} sx={{ flex: 1, width: '100%', maxWidth: 640 }}>
          <Paper variant="outlined" component="section" aria-labelledby="why-title" sx={{ p: 2 }}>
            <Typography id="why-title" variant="h6" component="h2" gutterBottom>
              Why it was raised
            </Typography>
            <Facts>
              <Fact label="Risk score">{alert.riskScore} / 100</Fact>
              <Fact label="Rules that fired">
                <Box component="ul" sx={{ m: 0, pl: 2.5 }}>
                  {alert.triggeredRules.map((code) => (
                    <li key={code}>{ruleName(code)}</li>
                  ))}
                </Box>
              </Fact>
              <Fact label="Decision">{DECISION_TEXT[alert.decision]}</Fact>
              <Fact label="Raised">{formatDateTime(alert.createdAt)}</Fact>
            </Facts>
          </Paper>

          <Paper variant="outlined" component="section" aria-labelledby="who-title" sx={{ p: 2 }}>
            <Typography id="who-title" variant="h6" component="h2" gutterBottom>
              Customer
            </Typography>
            <Facts>
              <Fact label="Customer">
                <Link component={RouterLink} to={`/back-office/customers/${alert.userId}`}>
                  <PersonName id={alert.userId} />
                </Link>
              </Fact>
              <Fact label="Account">
                <Link component={RouterLink} to={`/accounts/${alert.accountId}`}>
                  Statement of account #{alert.accountId}
                </Link>
              </Fact>
              <Fact label="Customer's answer">
                {alert.customerResponse === 'CONFIRMED_BY_CUSTOMER'
                  ? 'Says the transfer is theirs'
                  : alert.customerResponse === 'DENIED_BY_CUSTOMER'
                    ? 'Says the transfer is NOT theirs (account frozen)'
                    : 'No answer yet'}
              </Fact>
            </Facts>
          </Paper>

          <HeldTransfer alert={alert} />
        </Stack>

        <Stack spacing={3} sx={{ width: { xs: '100%', md: 360 } }}>
          <Handling alert={alert} />
        </Stack>
      </Stack>
    </>
  )
}

function Facts({ children }: { children: ReactNode }) {
  return (
    <Box component="dl" sx={{ m: 0, display: 'grid', gridTemplateColumns: { xs: '1fr', sm: '160px 1fr' }, rowGap: 1, columnGap: 2 }}>
      {children}
    </Box>
  )
}

function Fact({ label, children }: { label: string; children: ReactNode }) {
  return (
    <>
      <Box component="dt" sx={{ color: 'text.secondary' }}>
        {label}
      </Box>
      <Box component="dd" sx={{ m: 0 }}>
        {children}
      </Box>
    </>
  )
}

/** A user's name from auth-service (staff may read any user); their number until it loads. */
function PersonName({ id }: { id: number }) {
  const { data } = useGetUserQuery(id)
  return <>{data ? `${data.firstName} ${data.lastName}` : `User #${id}`}</>
}

// The ledger has no "transfer by reference" for staff, so the panel asks for the account's latest
// transfers and picks this one. An alert is about a recent transfer, so it is nearly always there.
function HeldTransfer({ alert }: { alert: StaffAlert }) {
  const search = { accountId: alert.accountId, page: 0, size: 100 }
  // What the cache holds now: the transfer's last known status decides whether to keep asking.
  const known = transfersApi.endpoints.searchTransfers.useQueryState(search).data?.content.find((t) => t.reference === alert.transferReference)
  const { data, isError } = useSearchTransfersQuery(search, {
    // Decided, transfer still on hold: the ledger hasn't read the event yet. Ask again each second.
    pollingInterval: isResolved(alert) && known?.status === 'ON_HOLD' ? 1000 : 0,
  })
  const transfer = data?.content.find((t) => t.reference === alert.transferReference)

  return (
    <Paper variant="outlined" component="section" aria-labelledby="transfer-title" sx={{ p: 2 }}>
      <Typography id="transfer-title" variant="h6" component="h2" gutterBottom>
        Transfer
      </Typography>
      {isError && <Typography>The transfer could not be loaded.</Typography>}
      {!data && !isError && <LoadingState label="Loading the transfer" rows={3} rowHeight={20} />}
      {data && !transfer && <Typography color="text.secondary">Reference {alert.transferReference}: not among this account's latest transfers.</Typography>}
      {transfer && (
        <Facts>
          <Fact label="Amount">{formatMoney(transfer.amount, transfer.currency)}</Fact>
          <Fact label="Status">
            <Chip label={STATUS_LABELS[transfer.status]} size="small" color={STATUS_COLORS[transfer.status]} />
            {transfer.status === 'ON_HOLD' && isResolved(alert) && (
              <Typography component="span" variant="body2" color="text.secondary" role="status" sx={{ ml: 1 }}>
                The ledger applies the decision…
              </Typography>
            )}
          </Fact>
          {transfer.status === 'ON_HOLD' && transfer.holdExpiresAt && <Fact label="Decide by">{formatDateTime(transfer.holdExpiresAt)} (then it expires)</Fact>}
          {transfer.description && <Fact label="Description">{transfer.description}</Fact>}
          <Fact label="Details">
            <Link component={RouterLink} to={`/transfers/${transfer.id}`}>
              Transfer #{transfer.id}
            </Link>
          </Fact>
        </Facts>
      )}
    </Paper>
  )
}

function Handling({ alert }: { alert: StaffAlert }) {
  const role = useAppSelector((state) => state.auth.user?.role)
  if (isResolved(alert)) {
    return (
      <Paper variant="outlined" component="section" aria-labelledby="decision-title" sx={{ p: 2 }}>
        <Typography id="decision-title" variant="h6" component="h2" gutterBottom>
          Decision
        </Typography>
        <Facts>
          <Fact label="Outcome">{ALERT_STATUS_TEXT[alert.status].label}</Fact>
          {alert.resolvedBy !== null && (
            <Fact label="By">
              <PersonName id={alert.resolvedBy} />
            </Fact>
          )}
          {alert.resolvedAt && <Fact label="When">{formatDateTime(alert.resolvedAt)}</Fact>}
          <Fact label="Notes">
            <Box sx={{ whiteSpace: 'pre-wrap' }}>{alert.resolutionNotes}</Box>
          </Fact>
        </Facts>
      </Paper>
    )
  }
  return (
    <>
      <Paper variant="outlined" component="section" aria-labelledby="assigned-title" sx={{ p: 2 }}>
        <Typography id="assigned-title" variant="h6" component="h2" gutterBottom>
          Assigned to
        </Typography>
        <Typography sx={{ mb: role === 'ADMIN' ? 2 : 0 }}>{alert.assignedTo === null ? 'Nobody yet' : <PersonName id={alert.assignedTo} />}</Typography>
        {role === 'ADMIN' && <AssignForm alert={alert} />}
      </Paper>
      <ResolveForm alert={alert} />
    </>
  )
}

// ADMIN only (§9). The list is the active employees: they do this work (an admin resolves
// without being assigned).
function AssignForm({ alert }: { alert: StaffAlert }) {
  const dispatch = useAppDispatch()
  const { data } = useSearchUsersQuery({ role: 'EMPLOYEE', status: 'ACTIVE', sortBy: 'lastName', direction: 'ASC', page: 0, size: 100 })
  const [assign, { isLoading }] = useAssignAlertMutation()
  const [chosen, setChosen] = useState('')
  const [refusal, setRefusal] = useState<string | null>(null)

  async function onSubmit(event: FormEvent) {
    event.preventDefault()
    if (!chosen) return
    setRefusal(null)
    try {
      await assign({ id: alert.id, assigneeId: Number(chosen) }).unwrap()
      dispatch(showSnackbar({ message: 'Alert assigned. The employee is told.', severity: 'success' }))
      setChosen('')
    } catch (thrown) {
      const error = toApiError(thrown as Parameters<typeof toApiError>[0])
      if (error.status === 409) setRefusal(error.message)
      else reportError(dispatch, thrown)
    }
  }

  return (
    <Stack component="form" aria-label="Assign the alert" spacing={2} onSubmit={onSubmit}>
      <TextField select label="Employee" value={chosen} onChange={(e) => setChosen(e.target.value)} disabled={!data}>
        {(data?.content ?? []).map((u) => (
          <MenuItem key={u.id} value={String(u.id)} disabled={u.id === alert.assignedTo}>
            {u.firstName} {u.lastName} · {u.email}
          </MenuItem>
        ))}
      </TextField>
      {refusal && <Alert severity="warning">{refusal}</Alert>}
      <Button type="submit" variant="outlined" disabled={!chosen || isLoading}>
        {alert.assignedTo === null ? 'Assign' : 'Assign to someone else'}
      </Button>
    </Stack>
  )
}

const OUTCOME_TEXT: Record<AlertOutcome, { label: string; effect: string }> = {
  FALSE_POSITIVE: {
    label: 'False positive: the customer is fine',
    effect: 'A held transfer is sent, and a fraud freeze on the account is lifted.',
  },
  CONFIRMED_FRAUD: {
    label: 'Confirmed fraud',
    effect: 'A held transfer is refused, and the account stays frozen.',
  },
}

function ResolveForm({ alert }: { alert: StaffAlert }) {
  const dispatch = useAppDispatch()
  const [resolve, { isLoading }] = useResolveAlertMutation()
  const [outcome, setOutcome] = useState<AlertOutcome | ''>('')
  const [notes, setNotes] = useState('')
  const [notesError, setNotesError] = useState<string | null>(null)
  const [confirming, setConfirming] = useState(false)
  const [refusal, setRefusal] = useState<string | null>(null)

  function onSubmit(event: FormEvent) {
    event.preventDefault()
    const trimmed = notes.trim()
    const problem = trimmed === '' ? 'Write why: the next reader must understand the decision.' : trimmed.length > MAX_NOTES ? `At most ${MAX_NOTES} characters.` : null
    setNotesError(problem)
    if (!problem && outcome) setConfirming(true)
  }

  async function onConfirm() {
    if (!outcome) return
    setRefusal(null)
    try {
      await resolve({ id: alert.id, status: outcome, notes: notes.trim() }).unwrap()
      setConfirming(false)
      dispatch(showSnackbar({ message: `Alert resolved: ${ALERT_STATUS_TEXT[outcome].label.toLowerCase()}.`, severity: 'success' }))
    } catch (thrown) {
      const error = toApiError(thrown as Parameters<typeof toApiError>[0])
      setConfirming(false)
      // 409: someone resolved it first (it's final). The alert is fetched again by its tag.
      if (error.status === 409) setRefusal(error.message)
      else reportError(dispatch, thrown)
    }
  }

  return (
    <Paper variant="outlined" component="form" aria-label="Resolve the alert" noValidate onSubmit={onSubmit} sx={{ p: 2 }}>
      <Typography variant="h6" component="h2" gutterBottom>
        Resolve
      </Typography>
      <Stack spacing={2}>
        <Box>
          <FormLabel id="outcome-label">Outcome</FormLabel>
          <RadioGroup aria-labelledby="outcome-label" value={outcome} onChange={(e) => setOutcome(e.target.value as AlertOutcome)}>
            {(Object.keys(OUTCOME_TEXT) as AlertOutcome[]).map((o) => (
              <FormControlLabel key={o} value={o} control={<Radio />} label={OUTCOME_TEXT[o].label} />
            ))}
          </RadioGroup>
          {outcome && (
            <Typography variant="body2" color="text.secondary">
              {OUTCOME_TEXT[outcome].effect}
            </Typography>
          )}
        </Box>
        <TextField
          label="Notes"
          value={notes}
          onChange={(e) => {
            setNotes(e.target.value)
            setNotesError(null)
          }}
          multiline
          minRows={3}
          error={!!notesError}
          helperText={notesError ?? 'Why you decided this way (who you called, what you checked).'}
        />
        {refusal && <Alert severity="warning">{refusal}</Alert>}
        <Button type="submit" variant="contained" disabled={!outcome}>
          Resolve
        </Button>
      </Stack>

      {confirming && outcome && (
        <Dialog open onClose={isLoading ? undefined : () => setConfirming(false)} aria-labelledby="confirm-resolve-title" fullWidth maxWidth="xs">
          <DialogTitle id="confirm-resolve-title">Resolve as {ALERT_STATUS_TEXT[outcome].label.toLowerCase()}?</DialogTitle>
          <DialogContent>
            <Typography gutterBottom>{OUTCOME_TEXT[outcome].effect}</Typography>
            <Typography color="text.secondary">This is final: the alert can't be changed afterwards.</Typography>
          </DialogContent>
          <DialogActions>
            <Button onClick={() => setConfirming(false)} disabled={isLoading}>
              Cancel
            </Button>
            <Button variant="contained" color={outcome === 'CONFIRMED_FRAUD' ? 'error' : 'primary'} onClick={onConfirm} disabled={isLoading}>
              {isLoading ? 'Sending…' : 'Resolve'}
            </Button>
          </DialogActions>
        </Dialog>
      )}
    </Paper>
  )
}
