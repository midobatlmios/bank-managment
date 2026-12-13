import Alert from '@mui/material/Alert'
import Button from '@mui/material/Button'
import CircularProgress from '@mui/material/CircularProgress'
import Dialog from '@mui/material/Dialog'
import DialogActions from '@mui/material/DialogActions'
import DialogContent from '@mui/material/DialogContent'
import DialogTitle from '@mui/material/DialogTitle'
import FormControl from '@mui/material/FormControl'
import InputLabel from '@mui/material/InputLabel'
import MenuItem from '@mui/material/MenuItem'
import Paper from '@mui/material/Paper'
import Select from '@mui/material/Select'
import Stack from '@mui/material/Stack'
import Switch from '@mui/material/Switch'
import Table from '@mui/material/Table'
import TableBody from '@mui/material/TableBody'
import TableCell from '@mui/material/TableCell'
import TableContainer from '@mui/material/TableContainer'
import TableHead from '@mui/material/TableHead'
import TableRow from '@mui/material/TableRow'
import TextField from '@mui/material/TextField'
import Typography from '@mui/material/Typography'
import { useState, type FormEvent } from 'react'
import { toApiError } from '../api/errors'
import { reportError } from '../api/reportError'
import { useAppDispatch } from '../app/hooks'
import { showSnackbar } from '../app/snackbarSlice'
import { ALERT_STATUSES, ALERT_STATUS_TEXT, SEVERITIES, severityWord } from '../features/fraud/alertText'
import { RULE_PARAMETERS, RULE_TYPE_TEXT, checkParameter, describeParameters, toParameters, toTyped } from '../features/fraud/ruleParameters'
import {
  useCreateRuleMutation,
  useGetFraudStatsQuery,
  useGetRulesQuery,
  useSetRuleEnabledMutation,
  useUpdateRuleMutation,
  type FraudRule,
  type RuleType,
} from '../features/fraud/rulesApi'

const RULE_TYPES = Object.keys(RULE_PARAMETERS) as RuleType[]

// /back-office/fraud-rules (task 7.29), ADMIN only: how the pre-check scores a transfer
// (DESIGN §9). Each rule that fires adds its weight to the score; the score picks ALLOW, REVIEW
// or BLOCK. The stats on top say how the rules do: how many alerts, how many were false alarms.
export function FraudRulesPage() {
  const { data: rules, isLoading, isError } = useGetRulesQuery()
  const [editing, setEditing] = useState<FraudRule | 'new' | null>(null)

  return (
    <>
      <Stack direction="row" sx={{ justifyContent: 'space-between', alignItems: 'center', flexWrap: 'wrap', gap: 1, mb: 2 }}>
        <Typography variant="h1">Fraud rules</Typography>
        <Button variant="contained" onClick={() => setEditing('new')}>
          New rule
        </Button>
      </Stack>
      <Stats />
      <Typography variant="h6" component="h2" sx={{ mt: 3, mb: 1 }}>
        Rules
      </Typography>
      <Typography color="text.secondary" sx={{ mb: 2, maxWidth: 720 }}>
        Each rule that fires adds its weight to the transfer’s score. A change applies to the next transfer. Rules are never deleted, because old alerts still name them: switch one off instead.
      </Typography>
      {isLoading && <CircularProgress aria-label="Loading the rules" />}
      {isError && <Alert severity="info">The rules could not be loaded.</Alert>}
      {rules && (
        <TableContainer component={Paper} variant="outlined">
          <Table size="small" aria-label="Rules">
            <TableHead>
              <TableRow>
                <TableCell>Rule</TableCell>
                <TableCell>Fires when</TableCell>
                <TableCell align="right">Weight</TableCell>
                <TableCell>On</TableCell>
                <TableCell />
              </TableRow>
            </TableHead>
            <TableBody>
              {rules.map((rule) => (
                <RuleRow key={rule.id} rule={rule} onEdit={() => setEditing(rule)} />
              ))}
            </TableBody>
          </Table>
        </TableContainer>
      )}
      {editing && <RuleDialog rule={editing === 'new' ? null : editing} onClose={() => setEditing(null)} />}
    </>
  )
}

function Stats() {
  // Counted over every alert and check since the start: a few seconds on a busy bank (3 s for
  // 5,400 alerts in the live check), so the panel says it is counting instead of staying empty.
  const { data: stats, isError } = useGetFraudStatsQuery(undefined, { refetchOnMountOrArgChange: true })
  if (!stats) {
    return (
      <Paper variant="outlined" component="section" aria-labelledby="stats-title" sx={{ p: 2, maxWidth: 900 }}>
        <Typography id="stats-title" variant="h6" component="h2" gutterBottom>
          Since the start
        </Typography>
        {isError ? (
          <Typography color="text.secondary">The stats could not be loaded. The rules below still work.</Typography>
        ) : (
          <Stack direction="row" spacing={1} sx={{ alignItems: 'center' }}>
            <CircularProgress size={18} aria-label="Counting the alerts" />
            <Typography color="text.secondary">Counting the alerts…</Typography>
          </Stack>
        )}
      </Paper>
    )
  }
  const rate = stats.falsePositiveRate === null ? 'none resolved yet' : `${(stats.falsePositiveRate * 100).toFixed(1)} %`
  return (
    <Paper variant="outlined" component="section" aria-labelledby="stats-title" sx={{ p: 2, maxWidth: 900 }}>
      <Typography id="stats-title" variant="h6" component="h2" gutterBottom>
        Since the start
      </Typography>
      <Stack direction={{ xs: 'column', md: 'row' }} spacing={{ xs: 2, md: 4 }}>
        <Figure label="Alerts" value={String(stats.totalAlerts)} />
        <Figure label="False alarms among resolved" value={rate} />
        <div>
          <Typography variant="body2" color="text.secondary">
            By severity
          </Typography>
          <Typography>{SEVERITIES.map((s) => `${severityWord(s)} ${stats.alertsBySeverity[s] ?? 0}`).join(' · ')}</Typography>
          <Typography variant="body2" color="text.secondary" sx={{ mt: 1 }}>
            By status
          </Typography>
          <Typography>
            {ALERT_STATUSES.map((s) => `${ALERT_STATUS_TEXT[s].label} ${stats.alertsByStatus[s] ?? 0}`).join(' · ')}
          </Typography>
        </div>
        <div>
          <Typography variant="body2" color="text.secondary">
            Fired most often
          </Typography>
          {stats.topTriggeredRules.length === 0 ? (
            <Typography>No rule has fired yet.</Typography>
          ) : (
            <Stack component="ol" sx={{ m: 0, pl: 2.5 }}>
              {stats.topTriggeredRules.map((r) => (
                <li key={r.code}>
                  <Typography component="span" sx={{ fontFamily: 'monospace' }}>
                    {r.code}
                  </Typography>{' '}
                  {r.count}
                </li>
              ))}
            </Stack>
          )}
        </div>
      </Stack>
    </Paper>
  )
}

function Figure({ label, value }: { label: string; value: string }) {
  return (
    <div>
      <Typography variant="body2" color="text.secondary">
        {label}
      </Typography>
      <Typography variant="h5" component="p">
        {value}
      </Typography>
    </div>
  )
}

function RuleRow({ rule, onEdit }: { rule: FraudRule; onEdit: () => void }) {
  const dispatch = useAppDispatch()
  const [setEnabled, { isLoading }] = useSetRuleEnabledMutation()

  async function toggle() {
    try {
      await setEnabled({ id: rule.id, enabled: !rule.enabled }).unwrap()
      dispatch(showSnackbar({ message: `${rule.name} is ${rule.enabled ? 'off' : 'on'} from the next transfer.`, severity: 'success' }))
    } catch (thrown) {
      reportError(dispatch, thrown)
    }
  }

  return (
    <TableRow sx={{ opacity: rule.enabled ? 1 : 0.6 }}>
      <TableCell>
        {rule.name}
        <Typography variant="body2" color="text.secondary" sx={{ fontFamily: 'monospace' }}>
          {rule.code}
        </Typography>
      </TableCell>
      <TableCell>
        {RULE_TYPE_TEXT[rule.type]}
        <Typography variant="body2" color="text.secondary">
          {describeParameters(rule.type, rule.parameters)}
        </Typography>
      </TableCell>
      <TableCell align="right">{rule.weight}</TableCell>
      <TableCell>
        <Switch checked={rule.enabled} onChange={toggle} disabled={isLoading} slotProps={{ input: { 'aria-label': `${rule.name} on` } }} />
      </TableCell>
      <TableCell align="right">
        <Button size="small" onClick={onEdit} aria-label={`Edit ${rule.name}`}>
          Edit
        </Button>
      </TableCell>
    </TableRow>
  )
}

function RuleDialog({ rule, onClose }: { rule: FraudRule | null; onClose: () => void }) {
  const dispatch = useAppDispatch()
  const [create, created] = useCreateRuleMutation()
  const [update, updated] = useUpdateRuleMutation()
  const busy = created.isLoading || updated.isLoading
  const [code, setCode] = useState('')
  const [type, setType] = useState<RuleType>(rule?.type ?? 'HIGH_AMOUNT')
  const [name, setName] = useState(rule?.name ?? '')
  const [weight, setWeight] = useState(rule ? String(rule.weight) : '')
  const [typed, setTyped] = useState<Record<string, string>>(rule ? toTyped(rule.parameters) : {})
  const [problems, setProblems] = useState<Record<string, string>>({})
  const [refusal, setRefusal] = useState<string | null>(null)

  function check(): boolean {
    const found: Record<string, string> = {}
    if (!rule && !/^[A-Z][A-Z0-9_]{0,49}$/.test(code.trim())) found.code = 'Capitals, digits and _, like LARGE_CASH.'
    if (!name.trim()) found.name = 'Required.'
    else if (name.trim().length > 100) found.name = 'At most 100 characters.'
    if (!/^\d+$/.test(weight.trim()) || Number(weight) < 1 || Number(weight) > 100) found.weight = 'A whole number from 1 to 100.'
    for (const field of RULE_PARAMETERS[type]) {
      const problem = checkParameter(field, typed[field.name] ?? '')
      if (problem) found[`parameters.${field.name}`] = problem
    }
    if (type === 'NIGHT_ACTIVITY' && !found['parameters.endHour'] && typed.startHour?.trim() === typed.endHour?.trim()) {
      found['parameters.endHour'] = 'Must differ from the start hour.'
    }
    setProblems(found)
    return Object.keys(found).length === 0
  }

  async function onSubmit(event: FormEvent) {
    event.preventDefault()
    setRefusal(null)
    if (!check()) return
    const parameters = toParameters(type, typed)
    try {
      if (rule) await update({ id: rule.id, name: name.trim(), parameters, weight: Number(weight), version: rule.version }).unwrap()
      else await create({ code: code.trim(), name: name.trim(), type, parameters, weight: Number(weight), enabled: true }).unwrap()
      dispatch(showSnackbar({ message: rule ? 'Rule saved. It applies from the next transfer.' : 'Rule created and switched on.', severity: 'success' }))
      onClose()
    } catch (thrown) {
      const error = toApiError(thrown as Parameters<typeof toApiError>[0])
      if (error.status === 400 && error.errors.length > 0) {
        // The server names the box: "parameters.minAmount", "weight", "code"…
        setProblems(Object.fromEntries(error.errors.map((e) => [e.field, e.message])))
      } else if (error.status === 409) {
        // DUPLICATE: the code is taken. CONFLICT: another admin changed the rule since.
        if (error.code === 'DUPLICATE') setProblems({ code: 'Another rule already has this code.' })
        else setRefusal('Someone changed this rule since you opened it. Close, look at it again, and redo your change.')
      } else {
        reportError(dispatch, thrown)
      }
    }
  }

  const box = (key: string, label: string, value: string, onChange: (v: string) => void, hint?: string) => (
    <TextField
      label={label}
      value={value}
      onChange={(e) => {
        onChange(e.target.value)
        setProblems((p) => {
          const rest = { ...p }
          delete rest[key]
          return rest
        })
      }}
      error={!!problems[key]}
      helperText={problems[key] ?? hint}
      fullWidth
    />
  )

  return (
    <Dialog open onClose={busy ? undefined : onClose} aria-labelledby="rule-title" fullWidth maxWidth="sm">
      <DialogTitle id="rule-title">{rule ? `Edit ${rule.name}` : 'New rule'}</DialogTitle>
      <form onSubmit={onSubmit} noValidate aria-label={rule ? 'Edit the rule' : 'New rule'}>
        <DialogContent sx={{ pt: 0 }}>
          <Stack spacing={2} sx={{ pt: 1 }}>
            {rule ? (
              // code and type never change: alerts store the code, and it must keep its meaning.
              <Typography color="text.secondary">
                <span style={{ fontFamily: 'monospace' }}>{rule.code}</span> · {RULE_TYPE_TEXT[rule.type]}
              </Typography>
            ) : (
              <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
                {box('code', 'Code', code, setCode, 'Can’t be changed later.')}
                <FormControl fullWidth>
                  <InputLabel id="rule-type">Type</InputLabel>
                  <Select
                    labelId="rule-type"
                    label="Type"
                    value={type}
                    onChange={(e) => {
                      setType(e.target.value as RuleType)
                      setTyped({})
                      setProblems({})
                    }}
                  >
                    {RULE_TYPES.map((t) => (
                      <MenuItem key={t} value={t}>
                        {RULE_TYPE_TEXT[t]}
                      </MenuItem>
                    ))}
                  </Select>
                </FormControl>
              </Stack>
            )}
            <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
              {box('name', 'Name', name, setName, 'What staff read on an alert.')}
              {box('weight', 'Weight', weight, setWeight, 'Points added to the score, 1 to 100.')}
            </Stack>
            <Typography variant="subtitle2">Fires when</Typography>
            <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2} useFlexGap sx={{ flexWrap: 'wrap' }}>
              {RULE_PARAMETERS[type].map((field) =>
                box(`parameters.${field.name}`, field.label, typed[field.name] ?? '', (v) => setTyped((t) => ({ ...t, [field.name]: v })), field.hint),
              )}
            </Stack>
            {refusal && <Alert severity="error">{refusal}</Alert>}
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button onClick={onClose} disabled={busy}>
            Cancel
          </Button>
          <Button type="submit" variant="contained" disabled={busy}>
            {busy ? 'Saving…' : rule ? 'Save' : 'Create'}
          </Button>
        </DialogActions>
      </form>
    </Dialog>
  )
}
