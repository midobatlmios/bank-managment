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
    // Form tests type every key of a whole form (2–3 s each alone); with all files running at
    // once the slowest went past the 5 s default. A stuck test still fails, just later.
    testTimeout: 15_000,
    // Half the CPU threads: with all 14, the workers fought over the CPU (on battery the full
    // run took 52 s and the slowest first-of-file test went past 13 s); with 7 it took 40 s.
    maxWorkers: '50%',
    // A computer in a far zone (UTC+14): a date shown in the computer's zone instead of
    // Casablanca's would be off by a day, so a test would catch it.
    env: { TZ: 'Pacific/Kiritimati' },
  },
})
