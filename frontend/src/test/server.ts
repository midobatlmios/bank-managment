import { http, HttpResponse } from 'msw'
import { setupServer } from 'msw/node'

// The fake API used by every test (DESIGN §15). Its only standing answer: the startup
// refresh finds no session (no refresh cookie), like a first visit. Each test adds the
// answers it needs with server.use(...), which win over this one, and are removed after it.
export const server = setupServer(
  http.post('/auth/refresh', () =>
    HttpResponse.json({ code: 'UNAUTHORIZED', message: 'Invalid refresh token', errors: [] }, { status: 401 }),
  ),
)
