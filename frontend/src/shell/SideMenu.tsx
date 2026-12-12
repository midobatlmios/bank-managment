import List from '@mui/material/List'
import ListItemButton from '@mui/material/ListItemButton'
import ListItemIcon from '@mui/material/ListItemIcon'
import ListItemText from '@mui/material/ListItemText'
import { NavLink } from 'react-router'
import { menuItems } from '../menu'

interface Props {
  onNavigate: () => void
}

export function SideMenu({ onNavigate }: Props) {
  return (
    <nav aria-label="Main menu">
      <List>
        {menuItems.map((item) => (
          // NavLink knows when its address is the current one: it then adds
          // aria-current="page" (read by screen readers) and the "active" class we style.
          <ListItemButton
            key={item.path}
            component={NavLink}
            to={item.path}
            end // "/" is active only on "/" itself, not on every address
            onClick={onNavigate}
            sx={{ '&.active': { bgcolor: 'action.selected', fontWeight: 600 } }}
          >
            <ListItemIcon>{item.icon}</ListItemIcon>
            <ListItemText primary={item.label} />
          </ListItemButton>
        ))}
      </List>
    </nav>
  )
}
