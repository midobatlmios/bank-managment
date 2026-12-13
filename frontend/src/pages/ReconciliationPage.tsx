import Alert from '@mui/material/Alert'
import Box from '@mui/material/Box'
import Button from '@mui/material/Button'
import Chip from '@mui/material/Chip'
import CircularProgress from '@mui/material/CircularProgress'
import Collapse from '@mui/material/Collapse'
import Pagination from '@mui/material/Pagination'
import Paper from '@mui/material/Paper'
import Stack from '@mui/material/Stack'
import Table from '@mui/material/Table'
import TableBody from '@mui/material/TableBody'
import TableCell from '@mui/material/TableCell'
import TableContainer from '@mui/material/TableContainer'
import TableHead from '@mui/material/TableHead'
import TableRow from '@mui/material/TableRow'
import Typography from '@mui/material/Typography'
import { Fragment, useState } from 'react'
import { useSearchParams } from 'react-router'
import { reportError } from '../api/reportError'
import { useAppDispatch } from '../app/hooks'
import { showSnackbar } from '../app/snackbarSlice'
import { useGetRunsQuery, useStartRunMutation, type ReconciliationRun, type RunStatus } from '../features/reconciliation/reconciliationApi'
import { formatDateTime, formatMoney } from '../format/format'

export const RUNS_PAGE_SIZE = 20
/** How often the list is asked again while a run is going (a run took 21–31 s in tasks 6.5–6.7). */
export const RUN_POLL_MS = 2000

const STATUS: Record<RunStatus, { label: string; color: 'info' | 'success' | 'error' | 'warning' }> = {
  RUNNING: { label: 'Running', color: 'info' },
  OK: { label: 'OK', color: 'success' },
  MISMATCH: { label: 'Mismatch', color: 'error' },
  ERROR: { label: 'Error', color: 'warning' },
}

// /back-office/reconciliation (task 7.29), ADMIN only. The proof that the books add up
// (DESIGN §8.7): every entry balanced, every cached balance equal to its postings, and the
// trial balance even. It runs every night at 03:00 and on demand here.
//
// "Run now" answers at once with a RUNNING row: the checks go on in the background. While any
// run in the list is RUNNING (this one, or the night's), the list is asked again every 2 s, so
// the row turns OK, MISMATCH or ERROR by itself. A press while a run is going gets that run back.
export function ReconciliationPage() {
  const dispatch = useAppDispatch()
  const [params, setParams] = useSearchParams()
  const page = Math.max(1, Math.floor(Number(params.get('page'))) || 1)
  const [running, setRunning] = useState(false)
  const { data, isLoading, isError } = useGetRunsQuery(
    { page: page - 1, size: RUNS_PAGE_SIZE },
    { pollingInterval: running ? RUN_POLL_MS : 0, refetchOnMountOrArgChange: true },
  )
  const anyRunning = data?.content.some((run) => run.status === 'RUNNING') ?? false
  // Polling follows the list: on while it shows a RUNNING row, off once none is left.
  if (anyRunning !== running) setRunning(anyRunning)
  const [startRun, { isLoading: starting }] = useStartRunMutation()
  const [open, setOpen] = useState<number | null>(null)

  async function runNow() {
    try {
      const run = await startRun().unwrap()
      setOpen(run.id)
      if (page !== 1) setParams({})
      dispatch(showSnackbar({ message: `Run #${run.id} started. It takes about half a minute.`, severity: 'info' }))
    } catch (thrown) {
      reportError(dispatch, thrown)
    }
  }

  return (
    <>
      <Stack direction="row" sx={{ justifyContent: 'space-between', alignItems: 'center', flexWrap: 'wrap', gap: 1, mb: 2 }}>
        <Typography variant="h1">Reconciliation</Typography>
        <Button variant="contained" onClick={runNow} disabled={starting || anyRunning}>
          {anyRunning ? 'Running…' : 'Run now'}
        </Button>
      </Stack>
      <Typography color="text.secondary" sx={{ mb: 2, maxWidth: 720 }}>
        Checks that every entry is balanced, that every account’s balance equals its postings, and that the trial balance is even. It runs every night at 03:00. It never changes anything: it only reports.
      </Typography>
      {isLoading && <CircularProgress aria-label="Loading the runs" />}
      {isError && <Alert severity="info">The runs could not be loaded.</Alert>}
      {data && data.totalElements === 0 && <Typography>No run yet.</Typography>}
      {data && data.totalElements > 0 && (
        <>
          <TableContainer component={Paper} variant="outlined">
            <Table size="small" aria-label="Runs">
              <TableHead>
                <TableRow>
                  <TableCell>Run</TableCell>
                  <TableCell>Started</TableCell>
                  <TableCell>Took</TableCell>
                  <TableCell>Result</TableCell>
                  <TableCell />
                </TableRow>
              </TableHead>
              <TableBody>
                {data.content.map((run) => (
                  <Fragment key={run.id}>
                    <TableRow>
                      <TableCell>#{run.id}</TableCell>
                      <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDateTime(run.startedAt)}</TableCell>
                      <TableCell>{run.finishedAt ? took(run.startedAt, run.finishedAt) : '…'}</TableCell>
                      <TableCell>
                        <Chip
                          label={STATUS[run.status].label}
                          color={STATUS[run.status].color}
                          size="small"
                          variant={run.status === 'RUNNING' ? 'outlined' : 'filled'}
                          aria-label={`Run ${run.id}: ${STATUS[run.status].label}`}
                        />
                      </TableCell>
                      <TableCell align="right">
                        {run.status !== 'RUNNING' && (
                          <Button size="small" onClick={() => setOpen(open === run.id ? null : run.id)} aria-expanded={open === run.id} aria-label={`Details of run ${run.id}`}>
                            {open === run.id ? 'Hide' : 'Details'}
                          </Button>
                        )}
                      </TableCell>
                    </TableRow>
                    <TableRow>
                      <TableCell colSpan={5} sx={{ py: 0, borderBottom: open === run.id && run.status !== 'RUNNING' ? undefined : 0 }}>
                        <Collapse in={open === run.id && run.status !== 'RUNNING'} unmountOnExit>
                          <RunDetailsView run={run} />
                        </Collapse>
                      </TableCell>
                    </TableRow>
                  </Fragment>
                ))}
              </TableBody>
            </Table>
          </TableContainer>
          {data.totalPages > 1 && (
            <Pagination
              sx={{ mt: 2 }}
              count={data.totalPages}
              page={Math.min(page, data.totalPages)}
              onChange={(_, p) => setParams(p === 1 ? {} : { page: String(p) })}
              aria-label="Run pages"
            />
          )}
        </>
      )}
    </>
  )
}

function plural(n: number, one: string, many: string): string {
  return `${n} ${n === 1 ? one : many}`
}

function took(start: string, end: string): string {
  const seconds = Math.max(0, Math.round((Date.parse(end) - Date.parse(start)) / 1000))
  return seconds < 60 ? `${seconds} s` : `${Math.floor(seconds / 60)} min ${seconds % 60} s`
}

function RunDetailsView({ run }: { run: ReconciliationRun }) {
  const d = run.details ?? {}
  if (run.status === 'ERROR') {
    return (
      <Alert severity="warning" sx={{ my: 1 }}>
        The run could not finish, so it proves nothing either way: {d.error ?? 'no reason was saved'}. Start another one.
      </Alert>
    )
  }
  return (
    <Box sx={{ py: 1.5 }} aria-label={`Run ${run.id} details`} role="region">
      <Stack component="ul" spacing={0.5} sx={{ m: 0, pl: 2.5 }}>
        <li>
          {d.unbalancedEntryCount ? `${plural(d.unbalancedEntryCount, 'entry', 'entries')} where debits ≠ credits: ${(d.unbalancedEntryIds ?? []).map((id) => `#${id}`).join(', ')}` : 'Every entry is balanced.'}
        </li>
        <li>{d.balanceMismatchCount ? `${plural(d.balanceMismatchCount, 'account', 'accounts')} whose balance differs from its postings:` : 'Every account’s balance equals its postings.'}</li>
        {(d.trialBalance ?? []).map((t) => (
          <li key={t.currency}>
            Trial balance {t.currency}: {formatMoney(t.debitNormalTotal, t.currency)} on each side
            {t.balanced ? ', even.' : ` vs ${formatMoney(t.creditNormalTotal, t.currency)}: NOT even.`}
          </li>
        ))}
      </Stack>
      {!!d.balanceMismatches?.length && (
        <Table size="small" aria-label={`Accounts that differ in run ${run.id}`} sx={{ mt: 1, maxWidth: 720 }}>
          <TableHead>
            <TableRow>
              <TableCell>Account</TableCell>
              <TableCell align="right">Balance</TableCell>
              <TableCell align="right">From postings</TableCell>
              <TableCell align="right">Last balance after</TableCell>
            </TableRow>
          </TableHead>
          <TableBody>
            {d.balanceMismatches.map((m) => (
              <TableRow key={m.accountId}>
                <TableCell>#{m.accountId}</TableCell>
                <TableCell align="right">{m.cachedBalance}</TableCell>
                <TableCell align="right">{m.balanceFromPostings}</TableCell>
                <TableCell align="right">{m.lastBalanceAfter ?? '—'}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      )}
    </Box>
  )
}
