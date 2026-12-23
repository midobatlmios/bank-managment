import { BarChart } from '@mui/x-charts/BarChart'
import type { AdminStats } from '../features/backoffice/statsApi'
import { formatCount, formatDay, formatMoney, formatShortDay } from '../format/format'
import { ChartCard } from './ChartCard'

// The stats have no currency field: the bank has one currency (transfers in others are out of
// scope, DESIGN §1), so the server adds all amounts together.
export const BANK_CURRENCY = 'MAD'
const money = (amount: number) => formatMoney(amount, BANK_CURRENCY)

export interface VolumeChartProps {
  days: AdminStats['volumePerDay']
  loading: boolean
  error: boolean
  /** Only for tests: jsdom has no layout, so a chart that measures its box draws nothing. */
  width?: number
}

// Task 7B.11: the money that moved per bank day (COMPLETED transfers, by the day they completed).
// Bars and not a line: each day is its own total, and a line would draw values between two days.
export function VolumeChart({ days, loading, error, width }: VolumeChartProps) {
  return (
    <ChartCard
      title="Money sent per day"
      loading={loading}
      error={error}
      empty={days.every((d) => d.transfers === 0)}
      emptyText="No transfer was completed in the last 30 days."
      height={260}
      summary={<Summary days={days} />}
    >
      <BarChart
        height={260}
        width={width}
        skipAnimation
        hideLegend
        borderRadius={4}
        xAxis={[
          {
            data: days.map((d) => d.date),
            scaleType: 'band',
            valueFormatter: (day: string, context) => (context.location === 'tick' ? formatShortDay(day) : formatDay(day)),
            // One name a week, counted back from today, so today always has its name.
            tickLabelInterval: (_day: string, index: number) => (days.length - 1 - index) % 7 === 0,
            categoryGapRatio: 0.3,
          },
        ]}
        yAxis={[{ valueFormatter: (v: number) => compact.format(v), width: 48 }]}
        series={[
          {
            data: days.map((d) => d.amount),
            label: 'Sent',
            valueFormatter: (v, { dataIndex }) => (v === null ? '' : `${money(v)} in ${transfers(days[dataIndex].transfers)}`),
          },
        ]}
      />
    </ChartCard>
  )
}

const compact = new Intl.NumberFormat('en-GB', { notation: 'compact', maximumFractionDigits: 1 })
const transfers = (n: number) => (n === 1 ? '1 transfer' : `${formatCount(n)} transfers`)

// Three days in exact amounts. The busiest is a comparison: nothing is added up in the browser.
function Summary({ days }: { days: AdminStats['volumePerDay'] }) {
  const today = days.at(-1)
  const yesterday = days.at(-2)
  if (!today) return null
  const busiest = days.reduce((best, d) => (d.amount > best.amount ? d : best))
  const words = (d: AdminStats['volumePerDay'][number]) => `${money(d.amount)} in ${transfers(d.transfers)}`
  return (
    <>
      <div>Today so far: {words(today)}.</div>
      {yesterday && <div>Yesterday: {words(yesterday)}.</div>}
      <div>
        Busiest day, {formatDay(busiest.date)}: {words(busiest)}.
      </div>
    </>
  )
}
