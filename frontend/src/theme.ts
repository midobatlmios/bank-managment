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
//
// The four parts (task 7B.3, DESIGN §15 "Second round"):
// - colours: the palette below; text is near-black on a light grey page, cards are white.
// - type scale: one size per level. h1 = the page title (PageHeader), h6 = a section title
//   inside a page (written as <h2> for screen readers), body1 = text, body2 = smaller text
//   (help lines, table cells), caption = the smallest (dates under a title).
// - spacing: MUI's unit is 8 px; sx={{ mb: 2 }} means 16 px. Pages use 1, 2 and 3 only.
// - shape: corners of 8 px everywhere.
export const theme = createTheme({
  palette: {
    primary: { main: primary },
    secondary: { main: secondary },
    success: { main: success },
    error: { main: error },
    background: { default: '#f4f6f8', paper: '#ffffff' },
    text: { primary: '#1a2733', secondary: '#55636f' },
    divider: '#dde3e8',
  },
  spacing: 8,
  shape: { borderRadius: 8 },
  typography: {
    fontFamily: 'system-ui, "Segoe UI", Roboto, sans-serif',
    h1: { fontSize: '1.75rem', fontWeight: 600, lineHeight: 1.25 },
    h2: { fontSize: '1.375rem', fontWeight: 600, lineHeight: 1.3 },
    h3: { fontSize: '1.25rem', fontWeight: 600, lineHeight: 1.3 },
    h4: { fontSize: '1.125rem', fontWeight: 600, lineHeight: 1.35 },
    h5: { fontSize: '1.125rem', fontWeight: 600, lineHeight: 1.35 },
    h6: { fontSize: '1.0625rem', fontWeight: 600, lineHeight: 1.4 },
    body1: { fontSize: '1rem', lineHeight: 1.5 },
    body2: { fontSize: '0.875rem', lineHeight: 1.5 },
    caption: { fontSize: '0.75rem', lineHeight: 1.4 },
  },
  components: {
    // Buttons keep the case they are written in ("Send", not "SEND").
    MuiButton: { defaultProps: { disableElevation: true }, styleOverrides: { root: { textTransform: 'none' } } },
    // Cards and outlined boxes: a thin line instead of a shadow, the same on every page.
    MuiCard: { defaultProps: { variant: 'outlined' } },
    // Links are underlined only on hover, except inside running text (MUI's default there).
    MuiLink: { defaultProps: { underline: 'hover' } },
    // A table's header row in the smaller text and a quieter colour, so the data stands out.
    MuiTableCell: { styleOverrides: { head: { fontWeight: 600, color: '#55636f' } } },
    // Every chart (line, bar, pie...) is drawn inside a ChartsDataProvider, so setting its
    // colours here colours all of them, instead of each chart picking MUI X's rainbow.
    MuiChartsDataProvider: { defaultProps: { colors: chartColors } },
  },
})
