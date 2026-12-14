import { ThemeProvider } from '@mui/material/styles'
import { LineChart } from '@mui/x-charts/LineChart'
import { render, screen, within } from '@testing-library/react'
import { delay, http, HttpResponse } from 'msw'
import { Provider } from 'react-redux'
import { describe, expect, it } from 'vitest'
import { baseApi } from '../api/baseApi'
import { makeStore } from '../app/store'
import { server } from '../test/server'
import { chartColors, colourModeOptions, darkChartColors, theme } from '../theme'
import { ChartCard } from './ChartCard'

// A chart made only for these tests: the real ones come with the dashboards (7B.8–7B.11),
// but the path is the same: an RTK Query answer, strings turned into numbers only to draw.
interface Point {
  day: string
  balance: string
}

const testApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    getTestPoints: build.query<Point[], void>({ query: () => '/api/test/points' }),
  }),
})

function TestChart() {
  const { data, isLoading, isError } = testApi.useGetTestPointsQuery()
  const points = data ?? []
  return (
    <ChartCard
      title="Balance"
      loading={isLoading}
      error={isError}
      empty={points.length === 0}
      emptyText="No balance history yet."
      summary={points.length > 0 && `From ${points[0].balance} to ${points[points.length - 1].balance}.`}
      height={200}
    >
      {/* A fixed width: jsdom has no layout, so a chart that sizes itself to its box gets 0. */}
      <LineChart
        width={300}
        height={200}
        skipAnimation
        xAxis={[{ data: points.map((p) => p.day), scaleType: 'point' }]}
        series={[{ data: points.map((p) => Number(p.balance)), label: 'Balance' }]}
      />
    </ChartCard>
  )
}

function renderChart() {
  return render(
    <Provider store={makeStore()}>
      <ThemeProvider theme={theme} {...colourModeOptions}>
        <TestChart />
      </ThemeProvider>
    </Provider>,
  )
}

const answer = (body: Point[] | null, status = 200) => server.use(http.get('/api/test/points', () => HttpResponse.json(body, { status })))

describe('ChartCard', () => {
  it('shows a skeleton while the answer is on its way', async () => {
    server.use(
      http.get('/api/test/points', async () => {
        await delay('infinite')
        return HttpResponse.json([])
      }),
    )
    renderChart()

    const card = screen.getByRole('region', { name: 'Balance' })
    expect(within(card).getByRole('progressbar', { name: 'Loading Balance' })).toBeInTheDocument()
    expect(card).toHaveAttribute('aria-busy', 'true')
  })

  it('says so when there is nothing to draw', async () => {
    answer([])
    renderChart()

    expect(await screen.findByText('No balance history yet.')).toBeInTheDocument()
    expect(screen.queryByRole('progressbar')).not.toBeInTheDocument()
    expect(document.querySelector('svg .MuiLineChart-line')).toBeNull()
  })

  it('says so when the call fails', async () => {
    answer(null, 500)
    renderChart()

    expect(await screen.findByText('This chart could not be loaded. Try again later.')).toBeInTheDocument()
    expect(document.querySelector('svg .MuiLineChart-line')).toBeNull()
  })

  it('draws the line from the answer, in the theme colour, with its summary beside it', async () => {
    answer([
      { day: '2026-12-01', balance: '100.00' },
      { day: '2026-12-02', balance: '180.50' },
      { day: '2026-12-03', balance: '250.00' },
    ])
    const { container } = renderChart()

    const card = await screen.findByRole('region', { name: 'Balance' })
    expect(await within(card).findByText('From 100.00 to 250.00.')).toBeInTheDocument()
    expect(card).toHaveAttribute('aria-busy', 'false')

    const line = container.querySelector('svg .MuiLineChart-line')
    expect(line).not.toBeNull()
    // A real path through the 3 points (M = start, then 2 more segments), not an empty one.
    expect(line?.getAttribute('d')).toMatch(/^M/)
    // The first series takes the first theme chart colour, not MUI X's default palette.
    expect(line?.getAttribute('stroke')).toBe(chartColors[0])
  })

  it('in dark mode the line takes the brighter dark chart colour, readable on a dark card', async () => {
    localStorage.setItem(colourModeOptions.modeStorageKey, 'dark') // as if chosen before a reload
    answer([
      { day: '2026-12-01', balance: '100.00' },
      { day: '2026-12-02', balance: '250.00' },
    ])
    const { container } = renderChart()

    expect(await screen.findByText('From 100.00 to 250.00.')).toBeInTheDocument()
    expect(container.querySelector('svg .MuiLineChart-line')?.getAttribute('stroke')).toBe(darkChartColors[0])
  })
})
