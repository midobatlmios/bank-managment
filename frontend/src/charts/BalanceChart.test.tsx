import { ThemeProvider } from '@mui/material/styles'
import { render, screen } from '@testing-library/react'
import { http, HttpResponse } from 'msw'
import { Provider } from 'react-redux'
import { describe, expect, it } from 'vitest'
import { makeStore } from '../app/store'
import { server } from '../test/server'
import { colourModeOptions, theme } from '../theme'
import { BalanceChart } from './BalanceChart'

function renderChart(days: { date: string; balance: number }[]) {
  server.use(http.get('/api/accounts/41/balance-history', () => HttpResponse.json({ accountId: 41, currency: 'MAD', days })))
  return render(
    <Provider store={makeStore()}>
      <ThemeProvider theme={theme} {...colourModeOptions}>
        <BalanceChart accountId={41} width={600} />
      </ThemeProvider>
    </Provider>,
  )
}

const dots = (container: HTMLElement) => container.querySelectorAll('.MuiLineChart-mark')

describe('BalanceChart', () => {
  // Found in the demo of task 7B.16: the chart of a new customer was empty the whole first day.
  it('an account opened today has one day to show: a dot, because a line needs two', async () => {
    const { container } = renderChart([{ date: '2026-12-25', balance: 4500 }])

    expect(await screen.findByText(/^Today MAD\s4,500\.00; on 25 December 2026 MAD\s4,500\.00\.$/)).toBeInTheDocument()
    expect(dots(container)).toHaveLength(1)
  })

  it('from the second day on, a line without dots', async () => {
    const { container } = renderChart([
      { date: '2026-12-24', balance: 5000 },
      { date: '2026-12-25', balance: 4500 },
    ])

    expect(await screen.findByText(/^Today MAD\s4,500\.00; on 24 December 2026 MAD\s5,000\.00\./)).toBeInTheDocument()
    expect(container.querySelector('.MuiLineChart-line')).toBeInTheDocument()
    expect(dots(container)).toHaveLength(0)
  })
})
