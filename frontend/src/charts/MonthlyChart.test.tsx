import { ThemeProvider } from '@mui/material/styles'
import { render, screen } from '@testing-library/react'
import { http, HttpResponse } from 'msw'
import { Provider } from 'react-redux'
import { describe, expect, it } from 'vitest'
import { makeStore } from '../app/store'
import { server } from '../test/server'
import { chartColors, colourModeOptions, theme } from '../theme'
import { MonthlyChart } from './MonthlyChart'

type Month = { month: string; moneyIn: number; moneyOut: number; postings: number }

function renderChart(months: Month[]) {
  const asked: string[] = []
  server.use(
    http.get('/api/accounts/41/monthly-summary', ({ request }) => {
      asked.push(new URL(request.url).search)
      return HttpResponse.json({ accountId: 41, currency: 'MAD', months })
    }),
  )
  const view = render(
    <Provider store={makeStore()}>
      <ThemeProvider theme={theme} {...colourModeOptions}>
        <MonthlyChart accountId={41} width={600} />
      </ThemeProvider>
    </Provider>,
  )
  return { ...view, asked }
}

describe('MonthlyChart', () => {
  it('draws one blue bar in and one gold bar out per month, as high as the amounts', async () => {
    const { container, asked } = renderChart([
      { month: '2026-11', moneyIn: 1000, moneyOut: 500, postings: 3 },
      { month: '2026-12', moneyIn: 4000, moneyOut: 250.5, postings: 9 },
    ])

    expect(await screen.findByText(/^December 2026 so far: MAD\s4,000\.00 in, MAD\s250\.50 out\.$/)).toBeInTheDocument()
    expect(screen.getByText(/^November 2026: MAD\s1,000\.00 in, MAD\s500\.00 out\.$/)).toBeInTheDocument()
    expect(asked).toEqual(['?months=12'])

    const bars = [...container.querySelectorAll('.MuiBarChart-element')]
    const heights = (colour: string) => bars.filter((bar) => bar.getAttribute('fill') === colour).map((bar) => Number(bar.getAttribute('height')))
    const moneyIn = heights(chartColors[0])
    const moneyOut = heights(chartColors[1])
    expect(moneyIn).toHaveLength(2)
    expect(moneyOut).toHaveLength(2)
    // Compared with each other, since the scale is the chart's own choice: 4000 is 4 × 1000...
    expect(moneyIn[1] / moneyIn[0]).toBeCloseTo(4, 1)
    // ...and 1000 in is twice 500 out. Swapped series would give 0.5.
    expect(moneyIn[0] / moneyOut[0]).toBeCloseTo(2, 1)
    // The two colours are named, not left to be guessed.
    expect(screen.getByText('Money in')).toBeInTheDocument()
    expect(screen.getByText('Money out')).toBeInTheDocument()
  })

  it('always names the current month under its bars, however many months there are', async () => {
    const months = Array.from({ length: 12 }, (_, i) => ({ month: `2026-${String(i + 1).padStart(2, '0')}`, moneyIn: 10, moneyOut: 5, postings: 1 }))
    const { container } = renderChart(months)

    await screen.findByText(/^December 2026 so far/)
    const names = [...container.querySelectorAll('svg text')].map((t) => t.textContent).filter((t) => /^[A-Z]/.test(t ?? ''))
    expect(names).toEqual(['Feb', 'Apr', 'Jun', 'Aug', 'Oct', 'Dec'])
  })

  it('an account where nothing ever happened gets a sentence, not twelve empty months', async () => {
    const { container } = renderChart([
      { month: '2026-11', moneyIn: 0, moneyOut: 0, postings: 0 },
      { month: '2026-12', moneyIn: 0, moneyOut: 0, postings: 0 },
    ])

    expect(await screen.findByText('No money has come in or gone out yet.')).toBeInTheDocument()
    expect(container.querySelector('.MuiBarChart-element')).toBeNull()
  })
})
