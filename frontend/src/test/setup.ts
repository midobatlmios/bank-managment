import '@testing-library/jest-dom/vitest'
import { cleanup } from '@testing-library/react'
import { afterAll, afterEach, beforeAll } from 'vitest'
import { server } from './server'

// 'error': a request that no test answered fails the test, instead of silently going
// to the network. That catches a wrong URL at once.
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
afterEach(() => {
  server.resetHandlers() // the routes one test added do not leak into the next one
  cleanup() // remove what the test rendered
})
afterAll(() => server.close())
