import MenuIcon from '@mui/icons-material/Menu'
import AppBar from '@mui/material/AppBar'
import Box from '@mui/material/Box'
import Drawer from '@mui/material/Drawer'
import IconButton from '@mui/material/IconButton'
import Toolbar from '@mui/material/Toolbar'
import Typography from '@mui/material/Typography'
import useMediaQuery from '@mui/material/useMediaQuery'
import { useTheme } from '@mui/material/styles'
import { Suspense, useEffect, useState } from 'react'
import { Outlet } from 'react-router'
import { useAppDispatch } from '../app/hooks'
import { sessionChecked } from '../features/auth/authSlice'
import { refreshSession } from '../features/auth/session'
import { ColourModeSwitch } from './ColourModeSwitch'
import { GlobalSnackbar } from './GlobalSnackbar'
import { PageSkeleton } from './PageSkeleton'
import { SideMenu } from './SideMenu'
import { UserArea } from './UserArea'

const DRAWER_WIDTH = 240

// The frame around every page: a top bar, a side menu and the page itself.
// Wide screens: the menu is always open on the left. Phones: it is hidden and slides in
// from the menu button, so the page gets the whole width.
export function AppShell() {
  const theme = useTheme()
  const wide = useMediaQuery(theme.breakpoints.up('md'))
  const [menuOpen, setMenuOpen] = useState(false)
  const dispatch = useAppDispatch()

  // Once at startup (and after a page reload): ask for a new access token with the refresh
  // cookie, so a reload keeps you logged in. In development React runs this twice on
  // purpose; refreshSession shares one call, so the cookie is used only once.
  useEffect(() => {
    void refreshSession(dispatch, { wasLoggedIn: false }).then((ok) => {
      if (!ok) dispatch(sessionChecked())
    })
  }, [dispatch])

  return (
    <Box sx={{ display: 'flex', minHeight: '100vh' }}>
      <AppBar position="fixed" sx={{ zIndex: (t) => t.zIndex.drawer + 1 }}>
        <Toolbar>
          {!wide && (
            <IconButton color="inherit" edge="start" aria-label="Open menu" onClick={() => setMenuOpen(true)} sx={{ mr: 1 }}>
              <MenuIcon />
            </IconButton>
          )}
          <Typography variant="h6" component="span" sx={{ fontWeight: 600, flexGrow: 1 }}>
            Bank
          </Typography>
          <ColourModeSwitch />
          <UserArea />
        </Toolbar>
      </AppBar>

      <Drawer
        variant={wide ? 'permanent' : 'temporary'}
        open={wide || menuOpen}
        onClose={() => setMenuOpen(false)}
        sx={{ width: DRAWER_WIDTH, flexShrink: 0, '& .MuiDrawer-paper': { width: DRAWER_WIDTH } }}
      >
        <Toolbar /> {/* room for the top bar, which sits above the menu */}
        <SideMenu onNavigate={() => setMenuOpen(false)} />
      </Drawer>

      <Box component="main" sx={{ flexGrow: 1, minWidth: 0, p: { xs: 2, md: 3 } }}>
        <Toolbar />
        {/* Pages are downloaded when first opened (routes.tsx): until a page's code has
            arrived, this one boundary shows the shared skeleton. The top bar and the menu
            stay where they are. */}
        <Suspense fallback={<PageSkeleton />}>
          <Outlet />
        </Suspense>
      </Box>

      <GlobalSnackbar />
    </Box>
  )
}
