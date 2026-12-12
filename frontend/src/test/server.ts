import { setupServer } from 'msw/node'

// The fake API used by every test (DESIGN §15). It starts with no routes: each test adds
// the answers it needs with server.use(...), so a test shows its own data.
export const server = setupServer()
