import { http, HttpResponse } from 'msw'
import { describe, expect, it } from 'vitest'
import { server } from './server'

// Proves the fake API is wired: later tasks rely on it for every screen.
describe('test server', () => {
  it('answers a route that a test adds', async () => {
    server.use(http.get('/api/products', () => HttpResponse.json([{ code: 'CHECKING' }])))

    const response = await fetch('/api/products')

    expect(await response.json()).toEqual([{ code: 'CHECKING' }])
  })

  it('refuses a request that no test answered', async () => {
    // Check the reason, not just "it failed": a real network error would fail too, and
    // that would hide a request quietly leaving the test.
    const error = await fetch('/api/unknown').catch((e: unknown) => e)

    expect(error).toBeInstanceOf(TypeError)
    expect(String((error as TypeError).cause)).toContain('"error" strategy')
  })
})
