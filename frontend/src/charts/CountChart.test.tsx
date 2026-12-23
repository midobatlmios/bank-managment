import { ThemeProvider } from '@mui/material/styles'
import { render, screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { chartColors, theme } from '../theme'
import { CountChart } from './CountChart'
import { VolumeChart } from './VolumeChart'

const show = (chart: React.ReactNode) => render(<ThemeProvider theme={theme}>{chart}</ThemeProvider>)
const bars = (container: HTMLElement) => [...container.querySelectorAll('.MuiBarChart-element')]
const texts = (container: HTMLElement) => [...container.querySelectorAll('svg text')].map((t) => t.textContent)

describe('CountChart', () => {
  const chart = (rows: { label: string; count: number }[]) => (
    <CountChart title="Alerts" unit="Alerts" loading={false} error={false} width={500} rows={rows} summary="12 in all" emptyText="No alerts yet." />
  )

  it('draws one bar per row, as long as its count, all one colour, with the number written out', () => {
    const { container } = show(chart([{ label: 'High', count: 1200 }, { label: 'Low', count: 300 }]))

    const widths = bars(container).map((b) => Number(b.getAttribute('width')))
    expect(widths).toHaveLength(2)
    expect(widths[0] / widths[1]).toBeCloseTo(4, 1)
    expect(new Set(bars(container).map((b) => b.getAttribute('fill')))).toEqual(new Set([chartColors[0]]))
    expect(texts(container)).toEqual(expect.arrayContaining(['High', 'Low', '1,200', '300']))
  })

  // The chart cuts off what is drawn outside its plot: found in the browser, where "115,513" read "1".
  it('keeps room after the longest bar for its number', () => {
    const { container } = show(chart([{ label: 'Sent', count: 115513 }, { label: 'On hold', count: 3 }]))
    const longest = Math.max(...bars(container).map((b) => Number(b.getAttribute('width'))))
    const plot = 500 - 130 // the chart's width less the names' column
    expect(plot - longest).toBeGreaterThan(60)
  })

  it('writes a long name on two lines', () => {
    const { container } = show(chart([{ label: 'Several refused transfers just before', count: 4 }]))
    expect([...container.querySelectorAll('svg tspan')].map((t) => t.textContent)).toEqual(['Several refused', 'transfers just before'])
  })

  it('only zeros: a sentence instead of an empty chart', () => {
    const { container } = show(chart([{ label: 'High', count: 0 }]))
    expect(screen.getByText('No alerts yet.')).toBeInTheDocument()
    expect(bars(container)).toHaveLength(0)
  })
})

describe('VolumeChart', () => {
  it('draws one bar per day and always names today', () => {
    const days = Array.from({ length: 30 }, (_, i) => ({ date: `2026-11-${String(i + 1).padStart(2, '0')}`, transfers: 1, amount: 100 * (i + 1) }))
    const { container } = show(<VolumeChart days={days} loading={false} error={false} width={800} />)

    const heights = bars(container).map((b) => Number(b.getAttribute('height')))
    expect(heights).toHaveLength(30)
    expect(heights[29] / heights[14]).toBeCloseTo(2, 1)
    expect(texts(container).filter((t) => t?.endsWith('Nov'))).toEqual(['2 Nov', '9 Nov', '16 Nov', '23 Nov', '30 Nov'])
  })
})
