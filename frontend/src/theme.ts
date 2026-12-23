import { createTheme } from '@mui/material/styles'
// Teaches TypeScript the chart components' names in `components` below (MuiChartsDataProvider).
import type {} from '@mui/x-charts/themeAugmentation'

// Light colours: dark ink on a light page.
const primary = '#0b4f6c' // deep blue: calm and serious, as a bank should look
const secondary = '#b7791f'
const success = '#2e7d32' // MUI's own green and red, written here so charts can use them too
const error = '#d32f2f'

// Dark colours (task 7B.4): the same hues, made lighter. The deep blue that reads well on
// white almost disappears on a dark page, so each colour gets a brighter twin that keeps
// at least 4.5 : 1 contrast with the dark cards (the accessibility minimum for text).
const darkPrimary = '#6cb4d8'
const darkSecondary = '#e0a84a'
const darkSuccess = '#66bb6a'
const darkError = '#f2726f'

// The order charts give colours to their series: the first is the bank's blue, the second gold,
// then green and red. Money in and out (task 7B.9) are the first two, blue and gold, and not
// green and red: to a reader with red-green colour blindness (about 1 man in 12) our green and
// red are nearly the same colour, in dark mode above all, while blue and gold stay far apart.
export const chartColors = [primary, secondary, success, error, '#5e548e', '#00838f']
export const darkChartColors = [darkPrimary, darkSecondary, darkSuccess, darkError, '#b39ddb', '#4dd0e1']

// How the app picks light or dark (task 7B.4), given to ThemeProvider in App.tsx and in tests:
// - 'system' until the user chooses: the computer's setting (prefers-color-scheme) decides.
// - the choice made with the switch in the top bar is kept in localStorage under this key,
//   so it survives a reload. MUI's ThemeProvider reads and writes it itself.
export const colourModeOptions = { defaultMode: 'system', modeStorageKey: 'bank-colour-mode' } as const

// One theme for the whole app: colours, shapes and fonts are chosen here once, and every
// MUI component reads them. Changing the look later means changing this file, not 30 screens.
//
// The four parts (task 7B.3, DESIGN §15 "Second round"):
// - colours: two palettes (colorSchemes). Light: near-black text on a light grey page, white
//   cards. Dark: light text on a dark blue-grey page, slightly lighter cards. Pages never write
//   a colour themselves (they say 'text.secondary', 'error.main'...), so both work everywhere.
// - type scale: one size per level. h1 = the page title (PageHeader), h6 = a section title
//   inside a page (written as <h2> for screen readers), body1 = text, body2 = smaller text
//   (help lines, table cells), caption = the smallest (dates under a title).
// - spacing: MUI's unit is 8 px; sx={{ mb: 2 }} means 16 px. Pages use 1, 2 and 3 only.
// - shape: corners of 8 px everywhere.
export const theme = createTheme({
  colorSchemes: {
    light: {
      palette: {
        primary: { main: primary },
        secondary: { main: secondary },
        success: { main: success },
        error: { main: error },
        background: { default: '#f4f6f8', paper: '#ffffff' },
        text: { primary: '#1a2733', secondary: '#55636f' },
        divider: '#dde3e8',
      },
    },
    dark: {
      palette: {
        primary: { main: darkPrimary },
        secondary: { main: darkSecondary },
        success: { main: darkSuccess },
        error: { main: darkError },
        background: { default: '#0f1720', paper: '#16212c' },
        text: { primary: '#e6edf2', secondary: '#9fb0bd' },
        divider: '#2a3946',
      },
    },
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
    MuiTableCell: { styleOverrides: { head: ({ theme }) => ({ fontWeight: 600, color: theme.palette.text.secondary }) } },
    // Every chart (line, bar, pie...) is drawn inside a ChartsDataProvider, so setting its
    // colours here colours all of them, instead of each chart picking MUI X's rainbow. The
    // chart calls this with the current mode, so dark pages get the brighter set.
    MuiChartsDataProvider: { defaultProps: { colors: (mode) => (mode === 'dark' ? darkChartColors : chartColors) } },
  },
})
