import List from '@mui/material/List'
import ListItemButton from '@mui/material/ListItemButton'
import ListItemIcon from '@mui/material/ListItemIcon'
import ListItemText from '@mui/material/ListItemText'
import Typography from '@mui/material/Typography'
import { Suspense } from 'react'
import { Link } from 'react-router'
import { useAppSelector } from '../app/hooks'
import { WaitingTiles } from '../features/backoffice/WaitingTiles'
import { menuFor } from '../menu'
import { LoadingState } from '../ui/LoadingState'
import { PageHeader } from '../ui/PageHeader'
import { LazyAdminDashboard } from './adminDashboardLazy'

// /back-office: the staff's start page. First what waits for this person (task 7B.10), then for
// an admin the bank in charts (7B.11), then the same tools as the menu, for this role only, so a
// phone (where the menu is hidden) still has them one tap away.
//
// The admin part is downloaded only for an admin; its own Suspense keeps the tiles on screen
// meanwhile.
export function BackOfficeHomePage() {
  const user = useAppSelector((state) => state.auth.user)
  const isAdmin = user?.role === 'ADMIN'
  const sections = menuFor(user?.role).filter((section) => section.title) // the back-office sections

  return (
    <>
      <PageHeader title="Back office" help={`Logged in as ${isAdmin ? 'an administrator' : 'an employee'}. This is what waits for you now.`} />
      <WaitingTiles />
      {isAdmin && (
        <Suspense fallback={<LoadingState label="Loading the charts" rows={2} rowHeight={240} />}>
          <LazyAdminDashboard />
        </Suspense>
      )}
      {sections.map((section) => (
        <section key={section.title} aria-label={section.title}>
          <Typography variant="h6" component="h2" sx={{ mt: 3 }}>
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
