import Check from '@mui/icons-material/Check'
import DarkModeOutlined from '@mui/icons-material/DarkModeOutlined'
import LightModeOutlined from '@mui/icons-material/LightModeOutlined'
import IconButton from '@mui/material/IconButton'
import ListItemIcon from '@mui/material/ListItemIcon'
import ListItemText from '@mui/material/ListItemText'
import Menu from '@mui/material/Menu'
import MenuItem from '@mui/material/MenuItem'
import Tooltip from '@mui/material/Tooltip'
import { useColorScheme } from '@mui/material/styles'
import { useState } from 'react'

type Mode = 'system' | 'light' | 'dark'

const CHOICES: { mode: Mode; text: string }[] = [
  { mode: 'system', text: 'Same as my computer' },
  { mode: 'light', text: 'Light' },
  { mode: 'dark', text: 'Dark' },
]

// The light / dark switch in the top bar (task 7B.4). Three choices, not a two-way toggle:
// a toggle could only say "light" or "dark", and then there would be no way back to
// "follow my computer" (which changes by itself at night on many computers).
//
// MUI does the work: useColorScheme() says what was chosen (mode) and what the computer
// prefers (systemMode); setMode() switches the theme and saves the choice in localStorage.
export function ColourModeSwitch() {
  const { mode, systemMode, setMode } = useColorScheme()
  const [anchor, setAnchor] = useState<HTMLElement | null>(null)

  const chosen: Mode = mode ?? 'system'
  // What is on screen now: the choice, or the computer's setting when the choice is "system".
  const shown = chosen === 'system' ? (systemMode ?? 'light') : chosen
  const label = `Colours: ${shown}${chosen === 'system' ? ', same as your computer' : ''}`

  return (
    <>
      <Tooltip title={label}>
        <IconButton color="inherit" aria-label={label} aria-haspopup="menu" onClick={(event) => setAnchor(event.currentTarget)}>
          {shown === 'dark' ? <DarkModeOutlined /> : <LightModeOutlined />}
        </IconButton>
      </Tooltip>
      <Menu anchorEl={anchor} open={anchor !== null} onClose={() => setAnchor(null)}>
        {CHOICES.map((choice) => (
          <MenuItem
            key={choice.mode}
            selected={choice.mode === chosen}
            onClick={() => {
              setMode(choice.mode)
              setAnchor(null)
            }}
          >
            <ListItemIcon>{choice.mode === chosen && <Check fontSize="small" />}</ListItemIcon>
            <ListItemText>{choice.text}</ListItemText>
          </MenuItem>
        ))}
      </Menu>
    </>
  )
}
