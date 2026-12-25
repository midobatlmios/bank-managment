import { LineChart } from '@mui/x-charts/LineChart'
import { BALANCE_HISTORY_DAYS, useGetBalanceHistoryQuery } from '../features/accounts/accountsApi'
import { formatDay, formatMoney, formatShortDay } from '../format/format'
import { ChartCard } from './ChartCard'

export interface BalanceChartProps {
  accountId: number
  /** Inside an account card (the dashboard) rather than a card of its own (the statement). */
  plain?: boolean
  height?: number
  /** Only for tests: jsdom has no layout, so a chart that measures its box draws nothing. */
  width?: number
}

// Task 7B.8: an account's balance at the end of each bank day over the last 90 days, from
// GET /api/accounts/{id}/balance-history. The server sends one point per day, already worked out
// from the postings; this only draws them, and says the same in words beside the drawing.
export function BalanceChart({ accountId, plain = false, height = plain ? 120 : 240, width }: BalanceChartProps) {
  const { data, isLoading, isError } = useGetBalanceHistoryQuery({ accountId })
  const days = data?.days ?? []
  const currency = data?.currency ?? 'MAD'
  const money = (amount: number) => formatMoney(amount, currency)

  return (
    <ChartCard
      title={`Balance over ${BALANCE_HISTORY_DAYS} days`}
      plain={plain}
      loading={isLoading}
      error={isError}
      empty={days.length === 0}
      emptyText="No balance history yet."
      height={height}
      summary={days.length > 0 && <Summary days={days} money={money} />}
    >
      <LineChart
        height={height}
        width={width}
        skipAnimation
        hideLegend
        margin={plain ? { top: 8, bottom: 0, left: 0, right: 8 } : undefined}
        xAxis={[{ data: days.map((d) => d.date), scaleType: 'point', valueFormatter: formatShortDay, tickNumber: 4 }]}
        // Compact labels ("12k") on the axis: the exact amounts are in the tooltip and the summary.
        yAxis={[{ valueFormatter: (v: number) => compact.format(v), width: plain ? 40 : 56 }]}
        // On the day the account opens there is one point, and a line needs two: a dot shows it.
        series={[{ data: days.map((d) => d.balance), label: 'Balance', area: true, showMark: days.length === 1, valueFormatter: (v) => (v == null ? '' : money(v)) }]}
      />
    </ChartCard>
  )
}

const compact = new Intl.NumberFormat('en-GB', { notation: 'compact', maximumFractionDigits: 1 })

// Lowest and highest are comparisons, not sums: nothing is added up in the browser.
function Summary({ days, money }: { days: { date: string; balance: number }[]; money: (n: number) => string }) {
  const first = days[0]
  const last = days[days.length - 1]
  let low = first
  let high = first
  for (const d of days) {
    if (d.balance < low.balance) low = d
    if (d.balance > high.balance) high = d
  }
  return (
    <>
      Today {money(last.balance)}; on {formatDay(first.date)} {money(first.balance)}.
      {days.length > 1 && ` Lowest ${money(low.balance)} (${formatDay(low.date)}), highest ${money(high.balance)} (${formatDay(high.date)}).`}
    </>
  )
}
