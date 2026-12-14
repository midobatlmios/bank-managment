import Alert from '@mui/material/Alert'
import Box from '@mui/material/Box'
import Button from '@mui/material/Button'
import Chip from '@mui/material/Chip'
import Link from '@mui/material/Link'
import MenuItem from '@mui/material/MenuItem'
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
import { useEffect } from 'react'
import { Link as RouterLink, useSearchParams } from 'react-router'
import { useGetMyAccountsQuery } from '../features/accounts/accountsApi'
import { STATUS_COLORS, STATUS_LABELS } from '../features/transfers/transferText'
import { useGetMyTransfersQuery, type Transfer, type TransferStatus } from '../features/transfers/transfersApi'
import { formatAccountNumber, formatDateTime, formatMoney } from '../format/format'
import { DateFilter } from './DateFilter'
import { PageHeader } from '../ui/PageHeader'
import { LoadingState } from '../ui/LoadingState'
import { EmptyState } from '../ui/EmptyState'

export const TRANSFERS_PAGE_SIZE = 20

const STATUSES = Object.keys(STATUS_LABELS) as TransferStatus[]
const isStatus = (value: string | null): value is TransferStatus => value !== null && (STATUSES as string[]).includes(value)

// The customer's transfers, newest first, from all their accounts. As on the statement, the
// page and the filters live in the address (?status=ON_HOLD&from=…&page=2): a reload, the Back
// button or a shared link shows the same list.
export function TransfersPage() {
  const [params, setParams] = useSearchParams()
  const page = Math.max(1, Math.floor(Number(params.get('page'))) || 1)
  const rawStatus = params.get('status')
  const status = isStatus(rawStatus) ? rawStatus : undefined // an unknown value is ignored, not sent
  const from = params.get('from') ?? ''
  const to = params.get('to') ?? ''

  const { data: accounts } = useGetMyAccountsQuery()
  const { data, isFetching, isError } = useGetMyTransfersQuery({ page: page - 1, size: TRANSFERS_PAGE_SIZE, status, from, to })
  const accountNumber = (id: number) => accounts?.find((a) => a.id === id)?.accountNumber

  // A page past the end (an old link, or fewer transfers after filtering): go to the last page.
  const lastPage = data?.totalPages ?? 0
  useEffect(() => {
    if (lastPage > 0 && page > lastPage) {
      setParams((p) => (p.set('page', String(lastPage)), p), { replace: true })
    }
  }, [lastPage, page, setParams])

  // A new filter starts again at page 1; the other filters are kept.
  function setFilter(changes: Record<string, string>) {
    setParams((p) => {
      for (const [name, value] of Object.entries(changes)) {
        if (value) p.set(name, value)
        else p.delete(name)
      }
      p.delete('page')
      return p
    })
  }

  function goTo(newPage: number) {
    setParams((p) => {
      if (newPage === 1) p.delete('page')
      else p.set('page', String(newPage))
      return p
    })
  }

  const filtered = Boolean(status || from || to)

  return (
    <>
      <PageHeader title="My transfers" back={{ to: '/', label: 'My accounts' }} help="Every transfer you sent, newest first." />

      <Stack direction={{ xs: 'column', md: 'row' }} spacing={{ md: 2 }} sx={{ alignItems: { md: 'flex-start' } }}>
        <TextField
          select
          label="Status"
          value={status ?? ''}
          onChange={(e) => setFilter({ status: e.target.value })}
          size="small"
          sx={{ mt: 2, minWidth: 160 }}
        >
          <MenuItem value="">All</MenuItem>
          {STATUSES.map((s) => (
            <MenuItem key={s} value={s}>
              {STATUS_LABELS[s]}
            </MenuItem>
          ))}
        </TextField>
        <DateFilter key={`${from}|${to}`} from={from} to={to} onApply={(f, t) => setFilter({ from: f, to: t })} />
      </Stack>

      {isError && (
        <Alert severity="info" role="status">
          Your transfers could not be loaded.
        </Alert>
      )}
      {!data && isFetching && <LoadingState label="Loading your transfers" rows={5} rowHeight={40} />}
      {data && data.totalElements === 0 && (
        <EmptyState
          text={filtered ? 'No transfers match these filters.' : 'No transfers yet.'}
          action={
            filtered ? undefined : (
              <Button component={RouterLink} to="/transfer" variant="contained">
                Send money
              </Button>
            )
          }
        />
      )}
      {data && data.totalElements > 0 && (
        <>
          <TableContainer component={Paper} variant="outlined" sx={{ opacity: isFetching ? 0.6 : 1 }}>
            <Table size="small" aria-label="Transfers">
              <TableHead>
                <TableRow>
                  <TableCell>Date</TableCell>
                  <TableCell>Description</TableCell>
                  <TableCell>From account</TableCell>
                  <TableCell align="right">Amount</TableCell>
                  <TableCell>Status</TableCell>
                </TableRow>
              </TableHead>
              <TableBody>
                {data.content.map((transfer) => (
                  <Row key={transfer.id} transfer={transfer} accountNumber={accountNumber(transfer.fromAccountId)} />
                ))}
              </TableBody>
            </Table>
          </TableContainer>
          <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2} sx={{ mt: 2, alignItems: { sm: 'center' }, justifyContent: 'space-between' }}>
            <Typography variant="body2" color="text.secondary">
              Page {Math.min(page, data.totalPages)} of {data.totalPages} · {data.totalElements} {data.totalElements === 1 ? 'transfer' : 'transfers'}
            </Typography>
            {/* The number of pages is the API's totalPages: never computed here. */}
            {data.totalPages > 1 && (
              <Pagination count={data.totalPages} page={Math.min(page, data.totalPages)} onChange={(_, p) => goTo(p)} aria-label="Transfer pages" />
            )}
          </Stack>
        </>
      )}
    </>
  )
}

function Row({ transfer, accountNumber }: { transfer: Transfer; accountNumber: string | undefined }) {
  return (
    <TableRow>
      <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDateTime(transfer.createdAt)}</TableCell>
      <TableCell>
        {/* The link to the details: a real link, so it opens in a new tab and works with the keyboard. */}
        <Link component={RouterLink} to={`/transfers/${transfer.id}`}>
          {transfer.description || 'Transfer'}
        </Link>
      </TableCell>
      <TableCell sx={{ whiteSpace: 'nowrap' }}>
        <Box component="span" sx={{ fontFamily: 'monospace' }}>
          {accountNumber ? formatAccountNumber(accountNumber) : `#${transfer.fromAccountId}`}
        </Box>
      </TableCell>
      <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
        {formatMoney(transfer.amount, transfer.currency)}
      </TableCell>
      <TableCell>
        <Chip label={STATUS_LABELS[transfer.status] ?? transfer.status} color={STATUS_COLORS[transfer.status] ?? 'default'} size="small" variant="outlined" />
      </TableCell>
    </TableRow>
  )
}
