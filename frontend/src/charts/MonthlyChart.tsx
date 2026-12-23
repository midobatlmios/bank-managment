import { BarChart } from '@mui/x-charts/BarChart'
import type { ReactNode } from 'react'
import { useGetMonthlySummaryQuery, type MonthlySummary } from '../features/accounts/accountsApi'
import { formatMoney, formatMonth, formatShortMonth } from '../format/format'
import { ChartCard } from './ChartCard'

export interface MonthlyChartProps {
  accountId: number
  /** Beside the title: the choice of account, when there is more than one. */
  action?: ReactNode
  height?: number
  /** Only for tests: jsdom has no layout, so a chart that measures its box draws nothing. */
  width?: number
}

// Task 7B.9: money in and money out of one account per month, from
// GET /api/accounts/{id}/monthly-summary. The sums are the server's: one pair of bars per month,
// zeros included.
export function MonthlyChart({ accountId, action, height = 240, width }: MonthlyChartProps) {
  // currentData, not data: after a change of account, `data` still holds the previous account's
  // answer until the new one arrives, and its bars would stand under the new account's name.
  const { currentData, isFetching, isError } = useGetMonthlySummaryQuery({ accountId })
  const months = currentData?.months ?? []
  const currency = currentData?.currency ?? 'MAD'
  const money = (amount: number | null) => (amount === null ? '' : formatMoney(amount, currency))

  return (
    <ChartCard
      title="Money in and out per month"
      action={action}
      loading={isFetching && !currentData}
      error={isError}
      empty={months.every((m) => m.postings === 0)}
      emptyText="No money has come in or gone out yet."
      height={height}
      summary={<Summary months={months} money={money} />}
    >
      <BarChart
        height={height}
        width={width}
        skipAnimation
        borderRadius={4}
        xAxis={[
          {
            data: months.map((m) => m.month),
            scaleType: 'band',
            // "Dec" under the bars, "December 2026" in the tooltip.
            valueFormatter: (month: string, context) => (context.location === 'tick' ? formatShortMonth(month) : formatMonth(month)),
            // 12 names don't fit on a phone, and the chart's own way of dropping some starts from
            // the left, so the current month could lose its name. Every second month instead,
            // counted back from the current one: that one is always named. The tooltip names all.
            tickLabelInterval: (_month: string, index: number) => (months.length - 1 - index) % 2 === 0,
            categoryGapRatio: 0.4,
          },
        ]}
        yAxis={[{ valueFormatter: (v: number) => compact.format(v), width: 48 }]}
        // The theme's first two chart colours: blue in, gold out (theme.ts says why).
        series={[
          { data: months.map((m) => m.moneyIn), label: 'Money in', valueFormatter: money },
          { data: months.map((m) => m.moneyOut), label: 'Money out', valueFormatter: money },
        ]}
      />
    </ChartCard>
  )
}

const compact = new Intl.NumberFormat('en-GB', { notation: 'compact', maximumFractionDigits: 1 })

// This month and the one before, in exact amounts: what a customer compares first.
function Summary({ months, money }: { months: MonthlySummary['months']; money: (amount: number) => string }) {
  const current = months.at(-1)
  const previous = months.at(-2)
  if (!current) return null
  return (
    <>
      <div>
        {formatMonth(current.month)} so far: {money(current.moneyIn)} in, {money(current.moneyOut)} out.
      </div>
      {previous && (
        <div>
          {formatMonth(previous.month)}: {money(previous.moneyIn)} in, {money(previous.moneyOut)} out.
        </div>
      )}
    </>
  )
}
