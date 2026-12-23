import Alert from '@mui/material/Alert'
import Box from '@mui/material/Box'
import Button from '@mui/material/Button'
import Chip from '@mui/material/Chip'
import Collapse from '@mui/material/Collapse'
import Pagination from '@mui/material/Pagination'
import Stack from '@mui/material/Stack'
import TableCell from '@mui/material/TableCell'
import TableRow from '@mui/material/TableRow'
import Typography from '@mui/material/Typography'
import { Fragment, useState } from 'react'
import { useParams, useSearchParams } from 'react-router'
import { toApiError } from '../api/errors'
import { reportError } from '../api/reportError'
import { useAppDispatch } from '../app/hooks'
import { showSnackbar } from '../app/snackbarSlice'
import { useGetRunQuery, useGetRunsQuery, useStartRunMutation, type ReconciliationRun } from '../features/reconciliation/reconciliationApi'
import { RUN_STATUS_TEXT } from '../features/reconciliation/runText'
import { formatDateTime, formatMoney } from '../format/format'
import { PageHeader } from '../ui/PageHeader'
import { ResponsiveTable } from '../ui/ResponsiveTable'
import { LoadingState } from '../ui/LoadingState'
import { EmptyState } from '../ui/EmptyState'
import { NotFoundPage } from './NotFoundPage'

export const RUNS_PAGE_SIZE = 20
/** How often the list is asked again while a run is going (a run took 21–31 s in tasks 6.5–6.7). */
export const RUN_POLL_MS = 2000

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
      <PageHeader
        title="Reconciliation"
        help="Checks that every entry is balanced, that every account’s balance equals its postings, and that the trial balance is even. It runs every night at 03:00. It never changes anything: it only reports."
        action={
          <Button variant="contained" onClick={runNow} disabled={starting || anyRunning}>
            {anyRunning ? 'Running…' : 'Run now'}
          </Button>
        }
      />
      {isLoading && <LoadingState label="Loading the runs" />}
      {isError && <Alert severity="info">The runs could not be loaded.</Alert>}
      {data && data.totalElements === 0 && <EmptyState text="No run yet." hint="Run now checks the books at once; otherwise the first run is tonight at 03:00." />}
      {data && data.totalElements > 0 && (
        <>
          <ResponsiveTable label="Runs" columns={[{ label: 'Run' }, { label: 'Started' }, { label: 'Took' }, { label: 'Result' }, { label: '' }]}>
                {data.content.map((run) => (
                  <Fragment key={run.id}>
                    <TableRow>
                      <TableCell>#{run.id}</TableCell>
                      <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDateTime(run.startedAt)}</TableCell>
                      <TableCell>{run.finishedAt ? took(run.startedAt, run.finishedAt) : '…'}</TableCell>
                      <TableCell>
                        <Chip
                          label={RUN_STATUS_TEXT[run.status].label}
                          color={RUN_STATUS_TEXT[run.status].color}
                          size="small"
                          variant={run.status === 'RUNNING' ? 'outlined' : 'filled'}
                          aria-label={`Run ${run.id}: ${RUN_STATUS_TEXT[run.status].label}`}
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
              </ResponsiveTable>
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

// /back-office/reconciliation/:runId: one run, with its details open. The notification
// RECONCILIATION_FAILED links here (DESIGN §10). A page of its own and not a marked line in the
// list: the run may be months old, and the API gives one run by its id.
export function ReconciliationRunPage() {
  const runId = Number(useParams().runId)
  if (!Number.isInteger(runId) || runId <= 0) {
    return <NotFoundPage />
  }
  return <SingleRun runId={runId} />
}

function SingleRun({ runId }: { runId: number }) {
  const [running, setRunning] = useState(false)
  // currentData, not data: `data` would show the previous run while (or if) this one is not found.
  const { currentData: run, error } = useGetRunQuery(runId, { pollingInterval: running ? RUN_POLL_MS : 0, refetchOnMountOrArgChange: true })
  // Like the list: asked again only while the run is going.
  const isRunning = run?.status === 'RUNNING'
  if (isRunning !== running) setRunning(isRunning)

  if (!run && error && toApiError(error as Parameters<typeof toApiError>[0]).status === 404) {
    return <NotFoundPage />
  }
  return (
    <>
      <PageHeader title={`Reconciliation run #${runId}`} back={{ to: '/back-office/reconciliation', label: 'All runs' }} />
      {!run && !error && <LoadingState label="Loading the run" rows={1} rowHeight={160} />}
      {!run && error && <Alert severity="info">The run could not be loaded.</Alert>}
      {run && (
        <>
          <Stack direction="row" spacing={1} sx={{ alignItems: 'center' }}>
            <Chip label={RUN_STATUS_TEXT[run.status].label} color={RUN_STATUS_TEXT[run.status].color} size="small" aria-label={`Run ${run.id}: ${RUN_STATUS_TEXT[run.status].label}`} />
            <Typography variant="body2">
              Started {formatDateTime(run.startedAt)}
              {run.finishedAt && `, took ${took(run.startedAt, run.finishedAt)}`}
            </Typography>
          </Stack>
          {!isRunning && <RunDetailsView run={run} />}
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
        <ResponsiveTable label={`Accounts that differ in run ${run.id}`} columns={[{ label: 'Account' }, { label: 'Balance', align: 'right' }, { label: 'From postings', align: 'right' }, { label: 'Last balance after', align: 'right' }]} sx={{ mt: 1, maxWidth: 720 }}>
            {d.balanceMismatches.map((m) => (
              <TableRow key={m.accountId}>
                <TableCell>#{m.accountId}</TableCell>
                <TableCell align="right">{m.cachedBalance}</TableCell>
                <TableCell align="right">{m.balanceFromPostings}</TableCell>
                <TableCell align="right">{m.lastBalanceAfter ?? '—'}</TableCell>
              </TableRow>
            ))}
          </ResponsiveTable>
      )}
    </Box>
  )
}
