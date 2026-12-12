import CssBaseline from '@mui/material/CssBaseline'
import { ThemeProvider } from '@mui/material/styles'
import { Provider } from 'react-redux'
import { createBrowserRouter, RouterProvider } from 'react-router'
import { makeStore } from './app/store'
import { routes } from './routes'
import { theme } from './theme'

// Created once, outside the component, so a re-render never builds a new router or store.
const router = createBrowserRouter(routes)
const store = makeStore()

function App() {
  return (
    <Provider store={store}>
      <ThemeProvider theme={theme}>
        <CssBaseline /> {/* same starting styles in every browser */}
        <RouterProvider router={router} />
      </ThemeProvider>
    </Provider>
  )
}

export default App
