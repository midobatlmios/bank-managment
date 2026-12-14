import CssBaseline from '@mui/material/CssBaseline'
import { ThemeProvider } from '@mui/material/styles'
import { render } from '@testing-library/react'
import { Provider } from 'react-redux'
import { createMemoryRouter, type InitialEntry } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { vi } from 'vitest'
import { makeStore } from '../app/store'
import { lazyPages, routes } from '../routes'
import { colourModeOptions, theme } from '../theme'

// The app downloads each page's code when it is first opened (task 7B.2). A test wants the
// page itself, not the loading skeleton, so every page is loaded once here, before the file's
// tests run; lazyPage then hands it to React at once. (The skeleton has its own test.)
await Promise.all(lazyPages.map((page) => page.preload()))

// Renders the real routes at an address, like typing it in the browser. A memory router
// keeps the address in memory (there is no address bar in a test), and the test can read
// router.state.location to see where a click took it. The Redux store is new each time.
// The entry can carry router state too: { pathname: '/login', state: { from: '/x' } }.
export function renderRoute(path: InitialEntry) {
  const router = createMemoryRouter(routes, { initialEntries: [path] })
  const store = makeStore() // fresh for every test: no cached answers from another test
  const view = render(
    <Provider store={store}>
      <ThemeProvider theme={theme} {...colourModeOptions}>
        <CssBaseline />
        <RouterProvider router={router} />
      </ThemeProvider>
    </Provider>,
  )
  return { router, store, ...view }
}

// jsdom has no screen, so it has no window.matchMedia and MUI's useMediaQuery says "no".
// A test picks the screen it wants: 'wide' answers yes to every min-width question.
// `colours` is the computer's light / dark setting (prefers-color-scheme, task 7B.4).
export function useScreen(size: 'wide' | 'phone', colours: 'light' | 'dark' = 'light') {
  vi.stubGlobal('matchMedia', (query: string) => ({
    matches: query.includes('prefers-color-scheme') ? query.includes(colours) : size === 'wide' && query.includes('min-width'),
    media: query,
    onchange: null,
    addEventListener: () => {},
    removeEventListener: () => {},
    addListener: () => {},
    removeListener: () => {},
    dispatchEvent: () => false,
  }))
}
