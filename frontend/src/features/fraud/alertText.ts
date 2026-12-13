import type { AlertStatus, Severity, StaffAlert } from './alertsApi'

// Words for the staff fraud screens (7.26), shared by the list, the details and the held
// transfers, so a status or a rule always reads the same.

/** Staff words: plainer about what happens than the customer's ("Waiting for the bank"). */
export const ALERT_STATUS_TEXT: Record<AlertStatus, { label: string; color: 'warning' | 'info' | 'error' | 'success' }> = {
  OPEN: { label: 'Open', color: 'warning' },
  INVESTIGATING: { label: 'Investigating', color: 'info' },
  CONFIRMED_FRAUD: { label: 'Confirmed fraud', color: 'error' },
  FALSE_POSITIVE: { label: 'False positive', color: 'success' },
}

export const SEVERITY_COLORS: Record<Severity, 'default' | 'info' | 'warning' | 'error'> = {
  LOW: 'default',
  MEDIUM: 'info',
  HIGH: 'warning',
  CRITICAL: 'error',
}

export const SEVERITIES: Severity[] = ['LOW', 'MEDIUM', 'HIGH', 'CRITICAL']
export const ALERT_STATUSES: AlertStatus[] = ['OPEN', 'INVESTIGATING', 'CONFIRMED_FRAUD', 'FALSE_POSITIVE']

// The seeded rules (DESIGN §9), in words. No numbers: an admin can change the thresholds, and
// a label with an old number would mislead. A code we don't know (a rule added later) shows as is.
const RULE_NAMES: Record<string, string> = {
  HIGH_AMOUNT: 'High amount',
  VELOCITY: 'Many transfers in a few minutes',
  NEW_DESTINATION: 'First payment to this account',
  NIGHT_ACTIVITY: 'At night',
  REPEATED_FAILURES: 'Several refused transfers just before',
}

export function ruleName(code: string): string {
  return RULE_NAMES[code] ?? code
}

export function isResolved(alert: Pick<StaffAlert, 'status'>): boolean {
  return alert.status === 'CONFIRMED_FRAUD' || alert.status === 'FALSE_POSITIVE'
}

/** What the decision did to the transfer when the alert was raised (§8.5, §9). */
export const DECISION_TEXT: Record<StaffAlert['decision'], string> = {
  REVIEW: 'Review: the transfer is held until someone decides',
  BLOCK: 'Block: the transfer was refused and the account frozen',
}

/** "HIGH" → "High". */
export function severityWord(severity: Severity): string {
  return severity.charAt(0) + severity.slice(1).toLowerCase()
}
