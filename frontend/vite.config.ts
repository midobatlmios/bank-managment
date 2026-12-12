import react from '@vitejs/plugin-react'
import { defineConfig } from 'vitest/config'

// One file for both: Vite (dev server, build) and Vitest (tests) read the same settings,
// so the tests compile the code exactly like the real app does.
export default defineConfig({
  plugins: [react()],
  // 5173 is the address the backend knows (gateway CORS, links in emails: FRONTEND_URL).
  // strictPort: if it is busy, stop with an error instead of quietly moving to 5174, where
  // the gateway would refuse every call.
  server: {
    port: 5173,
    strictPort: true,
    // The dev proxy: the browser calls /api/... and /auth/... on 5173, and Vite passes them on
    // to the gateway on 8080. For the browser it is one address, so there is no CORS step,
    // and the refresh cookie stays on the page's own address.
    proxy: {
      '/api': 'http://localhost:8080',
      '/auth': 'http://localhost:8080',
    },
  },
  test: {
    // jsdom: a fake browser in Node, so components can render without a real browser.
    environment: 'jsdom',
    setupFiles: ['./src/test/setup.ts'],
    // Each test file starts from a clean slate (no state left over from another file).
    restoreMocks: true,
    unstubGlobals: true, // undo vi.stubGlobal (e.g. the screen size) after each test
  },
})
