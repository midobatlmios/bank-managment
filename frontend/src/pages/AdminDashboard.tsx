import Box from '@mui/material/Box'
import Card from '@mui/material/Card'
import CardContent from '@mui/material/CardContent'
import Chip from '@mui/material/Chip'
import Link from '@mui/material/Link'
import Stack from '@mui/material/Stack'
import Typography from '@mui/material/Typography'
import { Link as RouterLink } from 'react-router'
import { CountChart } from '../charts/CountChart'
import { BANK_CURRENCY, VolumeChart } from '../charts/VolumeChart'
import { ServiceHealth } from '../features/backoffice/ServiceHealth'
import { useGetAdminStatsQuery, type AdminStats } from '../features/backoffice/statsApi'
import { ALERT_STATUSES, ALERT_STATUS_TEXT, ruleName, SEVERITIES, severityWord } from '../features/fraud/alertText'
import { useGetFraudStatsQuery } from '../features/fraud/rulesApi'
import { useGetProductsQuery } from '../features/products/productsApi'
import { useGetRunsQuery } from '../features/reconciliation/reconciliationApi'
import { RUN_STATUS_TEXT } from '../features/reconciliation/runText'
import { STATUS_LABELS } from '../features/transfers/transferText'
import type { TransferStatus } from '../features/transfers/transfersApi'
import { formatCount, formatDateTime, formatMoney, formatPercent } from '../format/format'
import { LoadingState } from '../ui/LoadingState'

// Read fresh each time the page opens, not every 30 s like the tiles: these are totals over the
// bank's whole life (the server reads whole tables for them), so half a minute changes nothing.
const fresh = { refetchOnMountOrArgChange: true }

const TRANSFER_STATUSES = Object.keys(STATUS_LABELS) as TransferStatus[]

interface Props {
  /** Only for tests: jsdom has no layout, so a chart that measures its box draws nothing. */
  chartWidth?: number
}

// The admin's part of /back-office, under the tiles: is everything running (7B.15), then the
// charts (7B.11).
export function AdminDashboard({ chartWidth }: Props) {
  return (
    <>
      <ServiceHealth />
      <BankInNumbers chartWidth={chartWidth} />
    </>
  )
}

// Task 7B.11: the bank in numbers. Every number is the server's (GET /api/admin/stats and
// /api/fraud/stats, both ADMIN only).
function BankInNumbers({ chartWidth }: Props) {
  const stats = useGetAdminStatsQuery(undefined, fresh)
  const fraud = useGetFraudStatsQuery(undefined, fresh)
  const bank = { loading: stats.isLoading, error: stats.isError, width: chartWidth }
  const alerts = { loading: fraud.isLoading, error: fraud.isError, width: chartWidth }

  // The server leaves out a status no transfer has; here it gets its 0, in a fixed order.
  const transfers = TRANSFER_STATUSES.map((status) => ({
    status,
    label: STATUS_LABELS[status],
    ...(stats.data?.transfersByStatus.find((t) => t.status === status) ?? { count: 0, amount: 0 }),
  }))
  const products = useAccountsPerProduct(stats.data)

  return (
    <Box component="section" aria-labelledby="bank-in-numbers">
      <Typography id="bank-in-numbers" variant="h6" component="h2" sx={{ mt: 3, mb: 1 }}>
        The bank in numbers
      </Typography>
      <Stack spacing={2}>
        <VolumeChart days={stats.data?.volumePerDay ?? []} {...bank} />
        <Box sx={{ display: 'grid', gap: 2, gridTemplateColumns: { xs: 'minmax(0, 1fr)', md: 'repeat(2, minmax(0, 1fr))' }, alignItems: 'start' }}>
          <CountChart
            title="Transfers by status"
            unit="Transfers"
            emptyText="No transfers yet."
            rows={transfers}
            {...bank}
            summary={
              <>
                Money in each, since the bank opened:{' '}
                {transfers
                  .filter((t) => t.count > 0)
                  .map((t) => `${t.label} ${formatMoney(t.amount, BANK_CURRENCY)}`)
                  .join('; ')}
                .
              </>
            }
          />
          <CountChart
            title="Open accounts per product"
            unit="Open accounts"
            emptyText="No open accounts yet."
            rows={products.map((p) => ({ label: p.label, count: p.open }))}
            {...bank}
            summary={`Closed accounts, not in the bars: ${products.map((p) => `${p.label} ${formatCount(p.closed)}`).join('; ')}.`}
          />
          <CountChart
            title="Fraud alerts by severity"
            unit="Alerts"
            emptyText="No fraud alerts yet."
            rows={SEVERITIES.toReversed().map((s) => ({ label: severityWord(s), count: fraud.data?.alertsBySeverity[s] ?? 0 }))}
            {...alerts}
            summary={fraud.data && `${formatCount(fraud.data.totalAlerts)} alerts in all, resolved ones included.`}
          />
          <CountChart
            title="Fraud alerts by status"
            unit="Alerts"
            emptyText="No fraud alerts yet."
            rows={ALERT_STATUSES.map((s) => ({ label: ALERT_STATUS_TEXT[s].label, count: fraud.data?.alertsByStatus[s] ?? 0 }))}
            {...alerts}
            summary={
              fraud.data &&
              (fraud.data.falsePositiveRate === null
                ? 'False-positive rate: none yet, no alert is resolved.'
                : `False-positive rate: ${formatPercent(fraud.data.falsePositiveRate)} of the resolved alerts were normal transfers.`)
            }
          />
          <CountChart
            title="Rules that fire most"
            unit="Times fired"
            emptyText="No rule has fired yet."
            rows={fraud.data?.topTriggeredRules.map((r) => ({ label: ruleName(r.code), count: r.count })) ?? []}
            {...alerts}
            summary="Over all the transfers checked, also those that were let through. The top 5."
          />
          <LastRun />
        </Box>
      </Stack>
    </Box>
  )
}

// One line per product, under its public name when it has one: a deactivated product is not in
// the public list, so its code stands in.
function useAccountsPerProduct(stats: AdminStats | undefined) {
  const { data: products } = useGetProductsQuery()
  const byCode = new Map<string, { label: string; open: number; closed: number }>()
  for (const { productCode, status, count } of stats?.accountsByProductAndStatus ?? []) {
    const row = byCode.get(productCode) ?? { label: products?.find((p) => p.code === productCode)?.name ?? productCode, open: 0, closed: 0 }
    if (status === 'ACTIVE') row.open = count
    else row.closed = count
    byCode.set(productCode, row)
  }
  return [...byCode.values()]
}

// The last check that the books add up (DESIGN §8.7).
function LastRun() {
  const { data, isLoading, isError } = useGetRunsQuery({ page: 0, size: 1 }, fresh)
  const run = data?.content[0]
  return (
    <Card component="section" variant="outlined" aria-labelledby="last-reconciliation">
      <CardContent>
        <Typography id="last-reconciliation" variant="h6" component="h2" sx={{ mb: 1 }}>
          Last reconciliation
        </Typography>
        {isLoading && <LoadingState label="Loading the last run" rows={1} />}
        {isError && <Typography color="error">The last run could not be loaded.</Typography>}
        {data && !run && <Typography color="text.secondary">No run yet: the first one is tonight at 03:00.</Typography>}
        {run && (
          <Stack direction="row" spacing={1} sx={{ alignItems: 'center' }}>
            <Chip size="small" label={RUN_STATUS_TEXT[run.status].label} color={RUN_STATUS_TEXT[run.status].color} />
            <Typography variant="body2">
              Run #{run.id}, started {formatDateTime(run.startedAt)}
            </Typography>
          </Stack>
        )}
        <Link component={RouterLink} to="/back-office/reconciliation" variant="body2" sx={{ display: 'inline-block', mt: 1.5 }}>
          All runs
        </Link>
      </CardContent>
    </Card>
  )
}
