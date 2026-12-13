import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { describe, expect, it } from 'vitest'
import type { ReconciliationRun } from '../features/reconciliation/reconciliationApi'
import { authResponse } from '../test/data'
import { renderRoute } from '../test/renderRoute'
import { server } from '../test/server'
import { RUN_POLL_MS } from './ReconciliationPage'

const OK_DETAILS = {
  trialBalance: [{ balanced: true, currency: 'MAD', debitNormalTotal: '20093000.00', creditNormalTotal: '20093000.00' }],
  balanceMismatches: [],
  unbalancedEntryIds: [],
  balanceMismatchCount: 0,
  unbalancedEntryCount: 0,
}

function run(id: number, status: ReconciliationRun['status'], details: ReconciliationRun['details'] = null): ReconciliationRun {
  return { id, startedAt: '2026-12-13T03:00:00Z', finishedAt: status === 'RUNNING' ? null : '2026-12-13T03:00:25Z', status, details }
}

/** The ledger's reconciliation endpoints. `finishAfter`: list reads before the new run ends. */
function ledger(runs: ReconciliationRun[], finishAfter = 1) {
  const state = { runs: [...runs], reads: 0, posts: 0 }
  server.use(
    http.post('/auth/refresh', () => HttpResponse.json(authResponse({ id: 3, role: 'ADMIN' }))),
    http.get('/api/admin/reconciliation/runs', () => {
      const current = state.runs.find((r) => r.status === 'RUNNING')
      if (current && state.reads++ >= finishAfter) {
        state.runs = state.runs.map((r) => (r === current ? { ...r, status: 'OK', finishedAt: '2026-12-13T12:00:31Z', details: OK_DETAILS } : r))
      }
      return HttpResponse.json({ content: state.runs, page: 0, size: 20, totalElements: state.runs.length, totalPages: state.runs.length ? 1 : 0 })
    }),
    http.post('/api/admin/reconciliation/run', () => {
      state.posts++
      const started = { ...run(20, 'RUNNING'), startedAt: '2026-12-13T12:00:00Z' }
      state.runs = [started, ...state.runs]
      state.reads = 0
      return HttpResponse.json(started, { status: 202 })
    }),
  )
  return state
}

describe('reconciliation (admin)', () => {
  it('a run started in the browser shows OK', async () => {
    const state = ledger([run(19, 'OK', OK_DETAILS)])
    renderRoute('/back-office/reconciliation')

    expect(await screen.findByLabelText('Run 19: OK')).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Run now' }))

    // 202 at once: the row is there, RUNNING, and the button waits for it.
    expect(await screen.findByLabelText('Run 20: Running')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Running…' })).toBeDisabled()
    expect(state.posts).toBe(1)

    // The list is asked again every 2 s until the run ends: no reload needed.
    expect(await screen.findByLabelText('Run 20: OK', {}, { timeout: RUN_POLL_MS * 3 })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Run now' })).toBeEnabled()
    // The new run's details open by themselves.
    const details = await screen.findByRole('region', { name: 'Run 20 details' })
    expect(details).toHaveTextContent('Every entry is balanced.')
    expect(details).toHaveTextContent('Every account’s balance equals its postings.')
    expect(details).toHaveTextContent('Trial balance MAD: MAD 20,093,000.00 on each side, even.')
  })

  it('a mismatch lists the accounts that differ', async () => {
    ledger([
      run(18, 'MISMATCH', {
        ...OK_DETAILS,
        balanceMismatchCount: 1,
        balanceMismatches: [{ accountId: 1007, cachedBalance: '500.00', balanceFromPostings: '400.00', lastBalanceAfter: '500.00' }],
      }),
    ])
    renderRoute('/back-office/reconciliation')

    await userEvent.click(await screen.findByRole('button', { name: 'Details of run 18' }))
    const details = await screen.findByRole('region', { name: 'Run 18 details' })
    expect(details).toHaveTextContent('1 account whose balance differs from its postings')
    const row = within(within(details).getByRole('table', { name: 'Accounts that differ in run 18' })).getByText('#1007').closest('tr')!
    expect(row).toHaveTextContent('500.00400.00500.00')
  })

  it('an error says the run proves nothing', async () => {
    ledger([run(17, 'ERROR', { error: 'QueryTimeoutException: timed out' })])
    renderRoute('/back-office/reconciliation')

    await userEvent.click(await screen.findByRole('button', { name: 'Details of run 17' }))
    expect(await screen.findByText(/proves nothing either way: QueryTimeoutException: timed out/)).toBeInTheDocument()
  })

  it('a run already going (the night’s) is followed, and Run now waits for it', async () => {
    ledger([run(21, 'RUNNING'), run(19, 'OK', OK_DETAILS)], 1)
    renderRoute('/back-office/reconciliation')

    expect(await screen.findByLabelText('Run 21: Running')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Running…' })).toBeDisabled()
    await waitFor(() => expect(screen.getByLabelText('Run 21: OK')).toBeInTheDocument(), { timeout: RUN_POLL_MS * 3 })
  })
})
