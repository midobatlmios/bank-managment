import type { MenuItem } from '../menu'
import { PageHeader } from '../ui/PageHeader'
import { EmptyState } from '../ui/EmptyState'

// Stands in for a back-office screen that a later task builds. The menu entry and its role
// gate exist already (7.21), so the task that builds the screen only swaps this page out.
export function NotBuiltPage({ item }: { item: MenuItem }) {
  return (
    <>
      <PageHeader title={item.label} />
      <EmptyState text="This screen is not built yet." hint={item.task ? `It comes with task ${item.task}.` : undefined} />
    </>
  )
}
