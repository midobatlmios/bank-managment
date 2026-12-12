import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { saveFile } from '../download/saveFile'
import { authResponse, productsHandler } from '../test/data'
import { renderRoute } from '../test/renderRoute'
import { server } from '../test/server'

// The real helpers, but no real download: record what would be saved.
vi.mock('../download/saveFile', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../download/saveFile')>()),
  saveFile: vi.fn<typeof import('../download/saveFile').saveFile>(),
}))

// What the ledger sends (StatementCsv): amounts written exactly, an accent, a quoted comma.
const CSV =
  'date,type,direction,amount,balance_after,currency,description,reference\r\n' +
  '2026-12-01T09:00:00Z,DEPOSIT,CREDIT,123456789012345.67,123456789012345.67,MAD,Dépôt,ref-1\r\n' +
  '2026-12-02T10:30:00Z,TRANSFER,DEBIT,0.10,123456789012345.57,MAD,"Rent, December",ref-2\r\n'

let asked: URLSearchParams | undefined

beforeEach(() => {
  asked = undefined
  vi.mocked(saveFile).mockClear()
  server.use(
    http.post('/auth/refresh', () => HttpResponse.json(authResponse())),
    http.get('/api/accounts/41', () => HttpResponse.json({ id: 41, accountNumber: '007780000000000000004127', balance: 0, currency: 'MAD' })),
    http.get('/api/accounts/41/statement', () => HttpResponse.json({ content: [], page: 0, size: 20, totalElements: 0, totalPages: 0 })),
    http.get('/api/accounts/41/statement/export', ({ request }) => {
      asked = new URL(request.url).searchParams
      return new HttpResponse(CSV, {
        headers: {
          'Content-Type': 'text/csv;charset=UTF-8',
          'Content-Disposition': 'attachment; filename="statement-2026-12-01-to-2026-12-31.csv"',
        },
      })
    }),
    productsHandler(),
  )
})

/** Everything saveFile was given, as the bytes of the file. */
async function savedBytes() {
  const [parts, filename, type] = vi.mocked(saveFile).mock.calls[0]
  return { bytes: new Uint8Array(await new Blob(parts).arrayBuffer()), filename, type }
}

describe('statement CSV', () => {
  it('saves the bytes the server sent, untouched, after the UTF-8 mark', async () => {
    renderRoute('/accounts/41?from=2026-12-01&to=2026-12-31')

    await userEvent.click(await screen.findByRole('button', { name: 'Download CSV' }))

    await expect.poll(() => vi.mocked(saveFile).mock.calls.length).toBe(1)
    const { bytes, filename, type } = await savedBytes()
    expect([...bytes.slice(0, 3)]).toEqual([0xef, 0xbb, 0xbf])
    // Every byte, so every amount, as sent. (As plain number lists: jsdom's Uint8Array and
    // Node's are different classes, so toEqual would never call them equal.)
    expect([...bytes.slice(3)]).toEqual([...new TextEncoder().encode(CSV)])
    expect(new TextDecoder().decode(bytes.slice(3))).toContain('123456789012345.67') // past what a JS number holds exactly
    expect(filename).toBe('statement-2026-12-01-to-2026-12-31.csv')
    expect(type).toBe('text/csv;charset=utf-8')
    expect(asked?.get('from')).toBe('2026-12-01')
    expect(asked?.get('to')).toBe('2026-12-31')
  })

  it('needs both dates first', async () => {
    renderRoute('/accounts/41?from=2026-12-01')

    expect(await screen.findByRole('button', { name: 'Download CSV' })).toBeDisabled()
    expect(screen.getByText(/Choose "From" and "To"/)).toBeInTheDocument()
  })

  it('at most 366 days, both days counted', async () => {
    const { unmount } = renderRoute('/accounts/41?from=2025-12-31&to=2026-12-31') // 366 days
    expect(await screen.findByRole('button', { name: 'Download CSV' })).toBeEnabled()
    unmount()

    renderRoute('/accounts/41?from=2025-12-30&to=2026-12-31') // 367 days
    expect(await screen.findByRole('button', { name: 'Download CSV' })).toBeDisabled()
    expect(screen.getByText('A download covers at most 366 days.')).toBeInTheDocument()
  })

  it("the server's refusal is shown, and nothing is saved", async () => {
    server.use(
      http.get('/api/accounts/41/statement/export', () =>
        HttpResponse.json({ code: 'VALIDATION_FAILED', message: 'an export can cover at most 366 days', errors: [] }, { status: 400 }),
      ),
    )
    renderRoute('/accounts/41?from=2026-12-01&to=2026-12-31')

    await userEvent.click(await screen.findByRole('button', { name: 'Download CSV' }))

    expect(await screen.findByRole('alert')).toHaveTextContent('an export can cover at most 366 days')
    expect(saveFile).not.toHaveBeenCalled()
  })

  it('an expired token is refreshed and the download tried again', async () => {
    let calls = 0
    server.use(
      http.get('/api/accounts/41/statement/export', () => {
        calls += 1
        return calls === 1
          ? HttpResponse.json({ code: 'UNAUTHORIZED', message: 'Token expired', errors: [] }, { status: 401 })
          : new HttpResponse(CSV, { headers: { 'Content-Type': 'text/csv' } })
      }),
    )
    renderRoute('/accounts/41?from=2026-12-01&to=2026-12-31')

    await userEvent.click(await screen.findByRole('button', { name: 'Download CSV' }))

    await expect.poll(() => vi.mocked(saveFile).mock.calls.length).toBe(1)
    expect(calls).toBe(2)
    expect((await savedBytes()).filename).toBe('statement-2026-12-01-to-2026-12-31.csv') // no header: our own name
  })
})
