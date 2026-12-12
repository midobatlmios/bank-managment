import CssBaseline from '@mui/material/CssBaseline'
import { ThemeProvider } from '@mui/material/styles'
import { render } from '@testing-library/react'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { vi } from 'vitest'
import { makeStore } from '../app/store'
import { routes } from '../routes'
import { theme } from '../theme'

// Renders the real routes at an address, like typing it in the browser. A memory router
// keeps the address in memory (there is no address bar in a test), and the test can read
// router.state.location to see where a click took it. The Redux store is new each time.
export function renderRoute(path: string) {
  const router = createMemoryRouter(routes, { initialEntries: [path] })
  const store = makeStore() // fresh for every test: no cached answers from another test
  const view = render(
    <Provider store={store}>
      <ThemeProvider theme={theme}>
        <CssBaseline />
        <RouterProvider router={router} />
      </ThemeProvider>
    </Provider>,
  )
  return { router, store, ...view }
}

// jsdom has no screen, so it has no window.matchMedia and MUI's useMediaQuery says "no".
// A test picks the screen it wants: 'wide' answers yes to every min-width question.
export function useScreen(size: 'wide' | 'phone') {
  vi.stubGlobal('matchMedia', (query: string) => ({
    matches: size === 'wide',
    media: query,
    onchange: null,
    addEventListener: () => {},
    removeEventListener: () => {},
    addListener: () => {},
    removeListener: () => {},
    dispatchEvent: () => false,
  }))
}
