import Box from '@mui/material/Box'
import Typography from '@mui/material/Typography'
import { formatDateTime, formatDay } from '../../format/format'
import type { StaffUser } from './usersApi'
import { KYC_TEXT, STATUS_TEXT } from './userText'

// What staff see about one person (GET /api/users/{id}), as a list of label and value.
// Shared by the KYC review (7.22) and the customer page (7.23).
export function UserDetails({ user }: { user: StaffUser }) {
  const rows: [string, string][] = [
    ['Email', user.email],
    ['Phone', user.phone],
    ['Date of birth', formatDay(user.dateOfBirth)],
    ['National ID', user.nationalId],
    ['Language', user.language === 'FR' ? 'French' : 'English'],
    ['Signed up', formatDateTime(user.createdAt)],
    ['KYC', KYC_TEXT[user.kycStatus]],
    ['Login', STATUS_TEXT[user.status]],
  ]
  if (user.kycNote) rows.push(['Earlier note', user.kycNote])
  return (
    <Box component="dl" sx={{ display: 'grid', gridTemplateColumns: 'max-content 1fr', columnGap: 2, rowGap: 0.5, m: 0 }}>
      {rows.map(([label, value]) => (
        <Box key={label} sx={{ display: 'contents' }}>
          <Typography component="dt" color="text.secondary">
            {label}
          </Typography>
          <Typography component="dd" sx={{ m: 0, wordBreak: 'break-word' }}>
            {value}
          </Typography>
        </Box>
      ))}
    </Box>
  )
}
