import List from '@mui/material/List'
import ListItemButton from '@mui/material/ListItemButton'
import ListItemIcon from '@mui/material/ListItemIcon'
import ListItemText from '@mui/material/ListItemText'
import Typography from '@mui/material/Typography'
import { Link } from 'react-router'
import { useAppSelector } from '../app/hooks'
import { menuFor } from '../menu'

// /back-office: the staff's start page. It lists the same tools as the menu, for this role
// only, so a phone (where the menu is hidden) still has them one tap away.
export function BackOfficeHomePage() {
  const user = useAppSelector((state) => state.auth.user)
  const sections = menuFor(user?.role).filter((section) => section.title) // the back-office sections

  return (
    <>
      <Typography variant="h1" gutterBottom>
        Back office
      </Typography>
      <Typography gutterBottom>
        Logged in as {user?.role === 'ADMIN' ? 'an administrator' : 'an employee'}. Choose a tool:
      </Typography>
      {sections.map((section) => (
        <section key={section.title} aria-label={section.title}>
          <Typography variant="h6" component="h2" sx={{ mt: 2 }}>
            {section.title}
          </Typography>
          <List dense>
            {section.items
              .filter((item) => item.path !== '/back-office') // this page itself
              .map((item) => (
                <ListItemButton key={item.path} component={Link} to={item.path}>
                  <ListItemIcon>{item.icon}</ListItemIcon>
                  <ListItemText primary={item.label} />
                </ListItemButton>
              ))}
          </List>
        </section>
      ))}
    </>
  )
}
