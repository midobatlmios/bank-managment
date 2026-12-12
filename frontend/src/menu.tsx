import HomeOutlined from '@mui/icons-material/HomeOutlined'
import Inventory2Outlined from '@mui/icons-material/Inventory2Outlined'
import type { ReactNode } from 'react'

export interface MenuItem {
  label: string
  path: string
  icon: ReactNode
}

// The side menu's entries. A new screen adds its route in routes.tsx and, if it belongs in
// the menu, one line here. Role-based menus come in tasks 7.8 and 7.21.
export const menuItems: MenuItem[] = [
  { label: 'Home', path: '/', icon: <HomeOutlined /> },
  { label: 'Products', path: '/products', icon: <Inventory2Outlined /> },
]
