import List from '@mui/material/List'
import ListItemButton from '@mui/material/ListItemButton'
import ListItemIcon from '@mui/material/ListItemIcon'
import ListItemText from '@mui/material/ListItemText'
import ListSubheader from '@mui/material/ListSubheader'
import { NavLink } from 'react-router'
import { useAppSelector } from '../app/hooks'
import { menuFor } from '../menu'

interface Props {
  onNavigate: () => void
}

// The menu shows only what the user's role may open (7.21). Like the page gates, this is for
// comfort: hiding an entry protects nothing, the server refuses the API calls anyway.
export function SideMenu({ onNavigate }: Props) {
  const role = useAppSelector((state) => state.auth.user?.role)

  return (
    <nav aria-label="Main menu">
      {menuFor(role).map((section) => {
        const headingId = section.title ? `menu-${section.title.replace(/\s+/g, '-').toLowerCase()}` : undefined
        return (
          // Each titled section is its own list, named by its title, so a screen reader (and a
          // test) can tell "Back office" from "Administration".
          <List
            key={section.title ?? 'main'}
            aria-labelledby={headingId}
            subheader={
              section.title && (
                <ListSubheader id={headingId} disableSticky>
                  {section.title}
                </ListSubheader>
              )
            }
          >
            {section.items.map((item) => (
              // NavLink knows when its address is the current one: it then adds
              // aria-current="page" (read by screen readers) and the "active" class we style.
              <ListItemButton
                key={item.path}
                component={NavLink}
                to={item.path}
                end={item.exact}
                onClick={onNavigate}
                sx={{ '&.active': { bgcolor: 'action.selected', fontWeight: 600 } }}
              >
                <ListItemIcon>{item.icon}</ListItemIcon>
                <ListItemText primary={item.label} />
              </ListItemButton>
            ))}
          </List>
        )
      })}
    </nav>
  )
}
