import { BarChart } from '@mui/x-charts/BarChart'
import type { ReactNode } from 'react'
import { formatCount } from '../format/format'
import { ChartCard } from './ChartCard'

export interface CountChartProps {
  title: string
  loading: boolean
  error: boolean
  emptyText?: string
  /** What is counted, for the tooltip: "Transfers". */
  unit: string
  /** One bar each, first one on top. */
  rows: { label: string; count: number }[]
  summary: ReactNode
  /** Only for tests: jsdom has no layout, so a chart that measures its box draws nothing. */
  width?: number
}

const ROW_HEIGHT = 36
/** Room for the names, in px: the longest is written on two lines (twoLines below). */
const NAMES_WIDTH = 130
// The chart shortens a name ("Several refused trans…") that would not fit on ONE line, even when
// it is written on two. So the axis is told it is wider, and the left margin takes the
// difference back: the bars still start at NAMES_WIDTH.
const MEASURED_WIDTH = 260

// Task 7B.11: "how many of each". Lying bars, because the names are words and stay readable
// written beside a bar, not under it. One colour: the names already say which bar is which, so
// different colours would only suggest a meaning that isn't there. The number is written at the
// end of each bar, because counts differ a lot here (thousands sent, a handful held) and a small
// bar alone can't be read.
export function CountChart({ title, loading, error, emptyText, unit, rows, summary, width }: CountChartProps) {
  const height = Math.max(rows.length, 3) * ROW_HEIGHT + 8
  return (
    <ChartCard title={title} stacked loading={loading} error={error} empty={rows.every((r) => r.count === 0)} emptyText={emptyText} height={height} summary={summary}>
      <BarChart
        layout="horizontal"
        height={height}
        width={width}
        skipAnimation
        hideLegend
        borderRadius={4}
        margin={{ top: 4, right: 0, bottom: 4, left: NAMES_WIDTH - MEASURED_WIDTH }}
        yAxis={[
          {
            data: rows.map((r) => r.label),
            scaleType: 'band',
            width: MEASURED_WIDTH,
            categoryGapRatio: 0.4,
            disableTicks: true,
            valueFormatter: (name: string, context) => (context.location === 'tick' ? twoLines(name) : name),
          },
        ]}
        // No axis under the bars: every bar has its exact number. The scale goes 40 % past the
        // longest bar, because the chart cuts off whatever is drawn outside it, and that bar's
        // number would be lost.
        xAxis={[{ min: 0, max: Math.max(1, ...rows.map((r) => r.count)) * 1.4, position: 'none' }]}
        series={[
          {
            data: rows.map((r) => r.count),
            label: unit,
            valueFormatter: (v) => (v === null ? '' : formatCount(v)),
            barLabel: (item) => (item.value === null ? '' : formatCount(item.value)),
            barLabelPlacement: 'outside',
          },
        ]}
      />
    </ChartCard>
  )
}

// A long name ("Several refused transfers just before") on two lines, cut at the space nearest
// its middle: on one line it would be cut off, or leave a phone no room for the bars.
function twoLines(name: string): string {
  if (name.length <= 20) return name
  const middle = name.length / 2
  const spaces = [...name.matchAll(/ /g)].map((m) => m.index)
  if (spaces.length === 0) return name
  const cut = spaces.reduce((best, i) => (Math.abs(i - middle) < Math.abs(best - middle) ? i : best))
  return `${name.slice(0, cut)}\n${name.slice(cut + 1)}`
}
