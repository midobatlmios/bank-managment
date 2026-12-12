import Logout from '@mui/icons-material/Logout'
import NotificationsOutlined from '@mui/icons-material/NotificationsOutlined'
import PersonOutline from '@mui/icons-material/PersonOutlineOutlined'
import Badge from '@mui/material/Badge'
import Box from '@mui/material/Box'
import Button from '@mui/material/Button'
import MuiLink from '@mui/material/Link'
import IconButton from '@mui/material/IconButton'
import Tooltip from '@mui/material/Tooltip'
import { Link, useNavigate } from 'react-router'
import { baseApi } from '../api/baseApi'
import { useAppDispatch, useAppSelector } from '../app/hooks'
import { useLogoutMutation } from '../features/auth/authApi'
import { loggedOut } from '../features/auth/authSlice'
import { useLiveUnreadCount } from '../features/notifications/liveUnread'
import { useGetUnreadCountQuery } from '../features/notifications/notificationsApi'

const visuallyHidden = { position: 'absolute', width: 1, height: 1, overflow: 'hidden', clip: 'rect(0 0 0 0)', whiteSpace: 'nowrap' } as const

// The right side of the top bar: who is logged in and a logout button, or a way to log in.
export function UserArea() {
  const { user, sessionChecked } = useAppSelector((state) => state.auth)
  // The count: asked once, then kept live by the stream, which writes into the same cache entry.
  const { data: unread } = useGetUnreadCountQuery(undefined, { skip: !user })
  useLiveUnreadCount(user?.id)
  const count = user ? (unread?.count ?? 0) : 0
  const dispatch = useAppDispatch()
  const navigate = useNavigate()
  const [logout] = useLogoutMutation()

  async function onLogout() {
    try {
      await logout().unwrap() // the server revokes the session and deletes the cookie
    } catch {
      // Even if the server can't be reached, this page forgets the user.
    }
    // Leave the page first: a page still on screen would fetch its data again as soon as the
    // cache is cleared, now without a token (a 401, then "your session has ended").
    // flushSync: React draws the login page right now, so the old page is really gone
    // (otherwise React would only redraw a little later, after the cache is cleared).
    await navigate('/login', { replace: true, flushSync: true })
    dispatch(loggedOut())
    // Forget every cached answer too: the next person on this computer must not see the
    // last one's accounts for a moment.
    dispatch(baseApi.util.resetApiState())
  }

  if (!sessionChecked) {
    return null // still asking the server whether there is a session: show neither
  }
  if (!user) {
    return (
      <Button color="inherit" component={Link} to="/login">
        Log in
      </Button>
    )
  }
  return (
    <Box sx={{ display: 'flex', alignItems: 'center', gap: 1 }}>
      {/* The inbox (7.19), with the live unread count (7.20). */}
      <Tooltip title="Notifications">
        <IconButton color="inherit" component={Link} to="/notifications" aria-label={count > 0 ? `Notifications, ${count} unread` : 'Notifications'}>
          <Badge badgeContent={count} max={99} color="error">
            <NotificationsOutlined />
          </Badge>
        </IconButton>
      </Tooltip>
      <PersonOutline aria-hidden />
      {/* The name opens the profile (7.18). */}
      <MuiLink component={Link} to="/profile" color="inherit" underline="hover">
        {/* Read by screen readers, not shown: the icon says it for sighted users. */}
        <Box component="span" sx={visuallyHidden}>
          Logged in as{' '}
        </Box>
        {user.firstName} {user.lastName}
      </MuiLink>
      <Tooltip title="Log out">
        <IconButton color="inherit" aria-label="Log out" onClick={onLogout}>
          <Logout />
        </IconButton>
      </Tooltip>
    </Box>
  )
}
