import Alert from '@mui/material/Alert'
import Button from '@mui/material/Button'
import MenuItem from '@mui/material/MenuItem'
import Pagination from '@mui/material/Pagination'
import Stack from '@mui/material/Stack'
import TextField from '@mui/material/TextField'
import Typography from '@mui/material/Typography'
import { useEffect } from 'react'
import { Link as RouterLink, useSearchParams } from 'react-router'
import { useGetMyAccountsQuery } from '../features/accounts/accountsApi'
import { TransfersTable } from '../features/transfers/TransfersTable'
import { STATUS_LABELS } from '../features/transfers/transferText'
import { useGetMyTransfersQuery, type TransferStatus } from '../features/transfers/transfersApi'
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

      {/* A Stack sets its children's margins itself, so the space comes from it, on every size. */}
      <Stack direction={{ xs: 'column', md: 'row' }} spacing={2} sx={{ my: 2, alignItems: { md: 'flex-start' } }}>
        <TextField
          select
          label="Status"
          value={status ?? ''}
          onChange={(e) => setFilter({ status: e.target.value })}
          size="small"
          sx={{ minWidth: 160 }}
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
          <TransfersTable label="Transfers" transfers={data.content} accounts={accounts} sx={{ opacity: isFetching ? 0.6 : 1 }} />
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
