import react from '@vitejs/plugin-react'
import { defineConfig } from 'vitest/config'

// One file for both: Vite (dev server, build) and Vitest (tests) read the same settings,
// so the tests compile the code exactly like the real app does.
export default defineConfig({
  plugins: [react()],
  test: {
    // jsdom: a fake browser in Node, so components can render without a real browser.
    environment: 'jsdom',
    setupFiles: ['./src/test/setup.ts'],
    // Each test file starts from a clean slate (no state left over from another file).
    restoreMocks: true,
  },
})
