import { createTheme } from '@mui/material/styles'
// Teaches TypeScript the chart components' names in `components` below (MuiChartsDataProvider).
import type {} from '@mui/x-charts/themeAugmentation'

const primary = '#0b4f6c' // deep blue: calm and serious, as a bank should look
const secondary = '#b7791f'
const success = '#2e7d32' // MUI's own green and red, written here so charts can use them too
const error = '#d32f2f'

// The order charts give colours to their series: the first line is the bank's blue, the
// second gold, then green and red (money in and out, task 7B.9 sets those explicitly).
export const chartColors = [primary, secondary, success, error, '#5e548e', '#00838f']

// One theme for the whole app: colours, shapes and fonts are chosen here once, and every
// MUI component reads them. Changing the look later means changing this file, not 30 screens.
export const theme = createTheme({
  palette: {
    primary: { main: primary },
    secondary: { main: secondary },
    success: { main: success },
    error: { main: error },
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
    // Every chart (line, bar, pie...) is drawn inside a ChartsDataProvider, so setting its
    // colours here colours all of them, instead of each chart picking MUI X's rainbow.
    MuiChartsDataProvider: { defaultProps: { colors: chartColors } },
  },
})
