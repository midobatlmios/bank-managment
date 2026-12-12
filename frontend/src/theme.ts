import { createTheme } from '@mui/material/styles'

// One theme for the whole app: colours, shapes and fonts are chosen here once, and every
// MUI component reads them. Changing the look later means changing this file, not 30 screens.
export const theme = createTheme({
  palette: {
    primary: { main: '#0b4f6c' }, // deep blue: calm and serious, as a bank should look
    secondary: { main: '#b7791f' },
    background: { default: '#f4f6f8' },
  },
  shape: { borderRadius: 8 },
  typography: {
    fontFamily: 'system-ui, "Segoe UI", Roboto, sans-serif',
    h1: { fontSize: '1.75rem', fontWeight: 600 },
  },
  components: {
    // Buttons keep the case they are written in ("Send", not "SEND").
    MuiButton: { defaultProps: { disableElevation: true }, styleOverrides: { root: { textTransform: 'none' } } },
  },
})
