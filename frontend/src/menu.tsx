import AccountBalanceOutlined from '@mui/icons-material/AccountBalanceOutlined'
import BalanceOutlined from '@mui/icons-material/BalanceOutlined'
import BadgeOutlined from '@mui/icons-material/BadgeOutlined'
import DashboardOutlined from '@mui/icons-material/DashboardOutlined'
import FactCheckOutlined from '@mui/icons-material/FactCheckOutlined'
import GavelOutlined from '@mui/icons-material/GavelOutlined'
import GroupOutlined from '@mui/icons-material/GroupOutlined'
import HomeOutlined from '@mui/icons-material/HomeOutlined'
import Inventory2Outlined from '@mui/icons-material/Inventory2Outlined'
import PauseCircleOutlined from '@mui/icons-material/PauseCircleOutlined'
import PointOfSaleOutlined from '@mui/icons-material/PointOfSaleOutlined'
import RuleOutlined from '@mui/icons-material/RuleOutlined'
import ShieldOutlined from '@mui/icons-material/ShieldOutlined'
import type { ReactNode } from 'react'
import type { User } from './features/auth/authSlice'

type Role = User['role']

export interface MenuItem {
  label: string
  path: string
  icon: ReactNode
  /** Who sees the entry. Left out: everyone, logged in or not. */
  roles?: Role[]
  /**
   * Only this exact address marks the entry as the current one. Without it, the pages under
   * it count too (/back-office/customers/42 lights up "Customers").
   */
  exact?: boolean
  /** The task that builds the screen. Until then its route shows a "not built yet" page. */
  task?: string
}

export interface MenuSection {
  /** Shown above the entries; the first section has none. */
  title?: string
  items: MenuItem[]
}

const STAFF: Role[] = ['EMPLOYEE', 'ADMIN']
const ADMIN: Role[] = ['ADMIN']

// The side menu, in sections. A new screen adds its route in routes.tsx and, if it belongs
// in the menu, one line here.
//
// Each back-office entry's roles are copied from the API it calls (DESIGN §6.3 and the
// endpoint tables), not from a simple "admin sees everything": there is no role hierarchy on
// the server, so an admin may NOT use the cash desk (POST /api/cash/deposits is EMPLOYEE only).
// A menu entry that leads to a 403 would only confuse. routes.tsx builds the back-office
// routes from these same entries, so the menu and the page gate can never disagree.
//
// Freezes (7.27) have no entry: the API has no list of all freezes, only an account's own
// (GET /api/accounts/{id}), so they live on the account's page from the customer search.
export const menuSections: MenuSection[] = [
  {
    items: [
      { label: 'Home', path: '/', icon: <HomeOutlined />, exact: true },
      { label: 'Products', path: '/products', icon: <Inventory2Outlined /> },
    ],
  },
  {
    title: 'Back office',
    items: [
      { label: 'Overview', path: '/back-office', icon: <DashboardOutlined />, roles: STAFF, exact: true },
      { label: 'KYC queue', path: '/back-office/kyc', icon: <FactCheckOutlined />, roles: STAFF, task: '7.22' },
      { label: 'Customers', path: '/back-office/customers', icon: <GroupOutlined />, roles: STAFF, task: '7.23' },
      { label: 'Cash desk', path: '/back-office/cash', icon: <PointOfSaleOutlined />, roles: ['EMPLOYEE'], task: '7.24' },
      { label: 'Approvals', path: '/back-office/approvals', icon: <GavelOutlined />, roles: STAFF, task: '7.25' },
      { label: 'Fraud alerts', path: '/back-office/alerts', icon: <ShieldOutlined />, roles: STAFF, task: '7.26' },
      { label: 'Held transfers', path: '/back-office/held-transfers', icon: <PauseCircleOutlined />, roles: STAFF, task: '7.26' },
    ],
  },
  {
    title: 'Administration',
    items: [
      { label: 'Users and staff', path: '/back-office/users', icon: <BadgeOutlined />, roles: ADMIN, task: '7.28' },
      { label: 'Manage products', path: '/back-office/products', icon: <AccountBalanceOutlined />, roles: ADMIN, task: '7.29' },
      { label: 'Fraud rules', path: '/back-office/fraud-rules', icon: <RuleOutlined />, roles: ADMIN, task: '7.29' },
      { label: 'Reconciliation', path: '/back-office/reconciliation', icon: <BalanceOutlined />, roles: ADMIN, task: '7.29' },
    ],
  },
]

/** The sections this user sees: entries for other roles are left out, and so are empty sections. */
export function menuFor(role: Role | undefined): MenuSection[] {
  return menuSections
    .map((section) => ({ ...section, items: section.items.filter((item) => !item.roles || (role !== undefined && item.roles.includes(role))) }))
    .filter((section) => section.items.length > 0)
}

/** Every back-office entry (all but the first section), for routes.tsx. */
export const backOfficeItems: MenuItem[] = menuSections.slice(1).flatMap((section) => section.items)
