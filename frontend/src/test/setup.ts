import '@testing-library/jest-dom/vitest'
import { cleanup } from '@testing-library/react'
import { afterAll, afterEach, beforeAll, beforeEach, vi } from 'vitest'
import { FakeEventSource } from './fakeEventSource'
import { server } from './server'

// 'error': a request that no test answered fails the test, instead of silently going
// to the network. That catches a wrong URL at once.
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
// jsdom has no EventSource: each test gets a fresh fake (unstubGlobals removes it after).
beforeEach(() => {
  FakeEventSource.reset()
  vi.stubGlobal('EventSource', FakeEventSource)
})
afterEach(() => {
  server.resetHandlers() // the routes one test added do not leak into the next one
  cleanup() // remove what the test rendered
  localStorage.clear() // e.g. the colour mode a test chose (task 7B.4)
})
afterAll(() => server.close())
