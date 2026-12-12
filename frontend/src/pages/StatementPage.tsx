import Alert from '@mui/material/Alert'
import Box from '@mui/material/Box'
import Button from '@mui/material/Button'
import Chip from '@mui/material/Chip'
import CircularProgress from '@mui/material/CircularProgress'
import Link from '@mui/material/Link'
import Pagination from '@mui/material/Pagination'
import Paper from '@mui/material/Paper'
import Stack from '@mui/material/Stack'
import Table from '@mui/material/Table'
import TableBody from '@mui/material/TableBody'
import TableCell from '@mui/material/TableCell'
import TableContainer from '@mui/material/TableContainer'
import TableHead from '@mui/material/TableHead'
import TableRow from '@mui/material/TableRow'
import TextField from '@mui/material/TextField'
import Typography from '@mui/material/Typography'
import { useEffect, useState, type FormEvent } from 'react'
import { Link as RouterLink, useParams, useSearchParams } from 'react-router'
import FileDownloadOutlined from '@mui/icons-material/FileDownloadOutlined'
import { reportError } from '../api/reportError'
import { useAppDispatch } from '../app/hooks'
import {
  daysIncluded,
  MAX_EXPORT_DAYS,
  useDownloadStatementMutation,
  useGetAccountQuery,
  useGetStatementQuery,
  type StatementLine,
} from '../features/accounts/accountsApi'
import { formatAccountNumber, formatDateTime, formatMoney } from '../format/format'
import { NotFoundPage } from './NotFoundPage'

export const STATEMENT_PAGE_SIZE = 20

const ENTRY_LABELS: Record<string, string> = {
  DEPOSIT: 'Deposit',
  WITHDRAWAL: 'Withdrawal',
  TRANSFER: 'Transfer',
  FEE: 'Fee',
  INTEREST: 'Interest',
  REVERSAL: 'Reversal',
}

// One account's statement, newest first. The page and the date filter live in the address
// (?page=2&from=2026-11-01&to=2026-11-30): a reload, the Back button or a shared link shows
// the same lines.
export function StatementPage() {
  const accountId = Number(useParams().accountId)
  if (!Number.isInteger(accountId) || accountId <= 0) {
    return <NotFoundPage />
  }
  return <Statement accountId={accountId} />
}

function Statement({ accountId }: { accountId: number }) {
  const [params, setParams] = useSearchParams()
  const page = Math.max(1, Math.floor(Number(params.get('page'))) || 1)
  const from = params.get('from') ?? ''
  const to = params.get('to') ?? ''

  const { data: account } = useGetAccountQuery(accountId)
  const { data, isFetching, isError } = useGetStatementQuery({ accountId, page: page - 1, size: STATEMENT_PAGE_SIZE, from, to })

  // A page past the end (an old link, or fewer lines after filtering): go to the last page.
  const lastPage = data?.totalPages ?? 0
  useEffect(() => {
    if (lastPage > 0 && page > lastPage) {
      setParams((p) => (p.set('page', String(lastPage)), p), { replace: true })
    }
  }, [lastPage, page, setParams])

  function goTo(newPage: number) {
    setParams((p) => {
      if (newPage === 1) p.delete('page')
      else p.set('page', String(newPage))
      return p
    })
  }

  return (
    <>
      <Link component={RouterLink} to="/" variant="body2">
        ← My accounts
      </Link>
      <Typography variant="h1" sx={{ mt: 1 }}>
        Statement
      </Typography>
      {account && (
        <Typography color="text.secondary" gutterBottom>
          <Box component="span" sx={{ fontFamily: 'monospace' }}>
            {formatAccountNumber(account.accountNumber)}
          </Box>
          {' · Balance '}
          {formatMoney(account.balance, account.currency)}
        </Typography>
      )}

      <DateFilter key={`${from}|${to}`} from={from} to={to} onApply={(f, t) => setParams(filterParams(f, t))} />
      <DownloadCsv accountId={accountId} from={from} to={to} />

      {isError && (
        <Alert severity="info" role="status">
          The statement could not be loaded.
        </Alert>
      )}
      {!data && isFetching && <CircularProgress aria-label="Loading the statement" />}
      {data && data.totalElements === 0 && <Typography>{from || to ? 'No transactions in this period.' : 'No transactions yet.'}</Typography>}
      {data && data.totalElements > 0 && (
        <>
          <TableContainer component={Paper} variant="outlined" sx={{ opacity: isFetching ? 0.6 : 1 }}>
            <Table size="small" aria-label="Transactions">
              <TableHead>
                <TableRow>
                  <TableCell>Date</TableCell>
                  <TableCell>Description</TableCell>
                  <TableCell align="right">Amount</TableCell>
                  <TableCell align="right">Balance</TableCell>
                </TableRow>
              </TableHead>
              <TableBody>
                {data.content.map((line) => (
                  <Line key={line.postingId} line={line} />
                ))}
              </TableBody>
            </Table>
          </TableContainer>
          <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2} sx={{ mt: 2, alignItems: { sm: 'center' }, justifyContent: 'space-between' }}>
            <Typography variant="body2" color="text.secondary">
              Page {Math.min(page, data.totalPages)} of {data.totalPages} · {data.totalElements} {data.totalElements === 1 ? 'transaction' : 'transactions'}
            </Typography>
            {/* The number of pages is the API's totalPages: never computed here. */}
            {data.totalPages > 1 && (
              <Pagination count={data.totalPages} page={Math.min(page, data.totalPages)} onChange={(_, p) => goTo(p)} aria-label="Statement pages" />
            )}
          </Stack>
        </>
      )}
    </>
  )
}

function filterParams(from: string, to: string) {
  const p = new URLSearchParams()
  if (from) p.set('from', from)
  if (to) p.set('to', to)
  return p // a new filter starts again at page 1
}

function Line({ line }: { line: StatementLine }) {
  const moneyIn = line.direction === 'CREDIT'
  return (
    <TableRow>
      <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDateTime(line.createdAt)}</TableCell>
      <TableCell>
        {line.description}{' '}
        <Chip label={ENTRY_LABELS[line.entryType] ?? line.entryType} size="small" variant="outlined" sx={{ ml: 0.5 }} />
      </TableCell>
      <TableCell align="right" sx={{ whiteSpace: 'nowrap', color: moneyIn ? 'success.dark' : 'text.primary' }}>
        {moneyIn ? `+${formatMoney(line.amount, line.currency)}` : formatMoney(-line.amount, line.currency)}
      </TableCell>
      <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
        {formatMoney(line.balanceAfter, line.currency)}
      </TableCell>
    </TableRow>
  )
}

// The dates being typed stay here until "Show" is pressed, so the list isn't fetched again
// at every keystroke. key={from|to} above starts it afresh when the address changes.
function DateFilter({ from, to, onApply }: { from: string; to: string; onApply: (from: string, to: string) => void }) {
  const [draftFrom, setDraftFrom] = useState(from)
  const [draftTo, setDraftTo] = useState(to)
  const wrongOrder = draftFrom !== '' && draftTo !== '' && draftFrom > draftTo // YYYY-MM-DD sorts like dates

  function onSubmit(event: FormEvent) {
    event.preventDefault()
    if (!wrongOrder) onApply(draftFrom, draftTo)
  }

  return (
    <Stack component="form" aria-label="Filter by date" onSubmit={onSubmit} direction={{ xs: 'column', sm: 'row' }} spacing={2} sx={{ my: 2, alignItems: { sm: 'flex-start' } }}>
      <TextField type="date" label="From" value={draftFrom} onChange={(e) => setDraftFrom(e.target.value)} size="small" slotProps={{ inputLabel: { shrink: true } }} />
      <TextField
        type="date"
        label="To"
        value={draftTo}
        onChange={(e) => setDraftTo(e.target.value)}
        size="small"
        error={wrongOrder}
        helperText={wrongOrder ? 'Must be on or after "From".' : undefined}
        slotProps={{ inputLabel: { shrink: true } }}
      />
      <Button type="submit" variant="contained" disabled={wrongOrder}>
        Show
      </Button>
      {(from || to) && <Button onClick={() => onApply('', '')}>Clear the dates</Button>}
    </Stack>
  )
}

// The CSV of the dates shown (the applied filter, not dates still being typed). The server
// needs both dates, at most 366 days apart: say so here instead of letting it refuse.
function DownloadCsv({ accountId, from, to }: { accountId: number; from: string; to: string }) {
  const dispatch = useAppDispatch()
  const [download, { isLoading }] = useDownloadStatementMutation()
  const problem = !from || !to
    ? 'Choose "From" and "To" and press Show to download those dates.'
    : daysIncluded(from, to) > MAX_EXPORT_DAYS
      ? `A download covers at most ${MAX_EXPORT_DAYS} days.`
      : null

  async function onClick() {
    try {
      await download({ accountId, from, to }).unwrap()
    } catch (thrown) {
      reportError(dispatch, thrown)
    }
  }

  return (
    <Stack direction="row" spacing={2} sx={{ mb: 2, alignItems: 'center' }}>
      <Button variant="outlined" startIcon={<FileDownloadOutlined />} onClick={onClick} disabled={problem !== null || isLoading}>
        {isLoading ? 'Preparing the file…' : 'Download CSV'}
      </Button>
      {problem && (
        <Typography variant="body2" color="text.secondary">
          {problem}
        </Typography>
      )}
    </Stack>
  )
}
