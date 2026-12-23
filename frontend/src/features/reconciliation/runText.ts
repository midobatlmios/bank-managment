import type { RunStatus } from './reconciliationApi'

// Words for a run's result, shared by the runs list (7.29) and the admin dashboard (7B.11).
export const RUN_STATUS_TEXT: Record<RunStatus, { label: string; color: 'info' | 'success' | 'error' | 'warning' }> = {
  RUNNING: { label: 'Running', color: 'info' },
  OK: { label: 'OK', color: 'success' },
  MISMATCH: { label: 'Mismatch', color: 'error' },
  ERROR: { label: 'Error', color: 'warning' },
}
