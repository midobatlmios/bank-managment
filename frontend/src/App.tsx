import CssBaseline from '@mui/material/CssBaseline'
import { ThemeProvider } from '@mui/material/styles'
import { Provider } from 'react-redux'
import { createBrowserRouter } from 'react-router'
// The DOM version of RouterProvider: it can redraw at once when asked (flushSync, logout).
import { RouterProvider } from 'react-router/dom'
import { makeStore } from './app/store'
import { routes } from './routes'
import { colourModeOptions, theme } from './theme'

// Created once, outside the component, so a re-render never builds a new router or store.
const router = createBrowserRouter(routes)
const store = makeStore()

function App() {
  return (
    <Provider store={store}>
      <ThemeProvider theme={theme} {...colourModeOptions}>
        <CssBaseline /> {/* same starting styles in every browser */}
        <RouterProvider router={router} />
      </ThemeProvider>
    </Provider>
  )
}

export default App
