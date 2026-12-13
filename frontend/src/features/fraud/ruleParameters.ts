import { AMOUNT_PATTERN, normalizeAmount } from '../transfers/amount'
import type { RuleParameters, RuleType } from './rulesApi'

// The settings each type of rule takes, with the server's ranges (fraud-service RuleParameters
// and the *Rule classes). Checked in the browser first, so a typo is a word under the box, not a 400.
export interface ParameterField {
  name: string
  label: string
  kind: 'amount' | 'integer' | 'zone'
  min?: number
  max?: number
  hint?: string
}

const MIN_AMOUNT: ParameterField = { name: 'minAmount', label: 'From an amount of', kind: 'amount', hint: 'MAD' }
const WINDOW: ParameterField = { name: 'windowMinutes', label: 'Within (minutes)', kind: 'integer', min: 1, max: 24 * 60 }

export const RULE_PARAMETERS: Record<RuleType, ParameterField[]> = {
  HIGH_AMOUNT: [MIN_AMOUNT],
  NEW_DESTINATION: [{ ...MIN_AMOUNT, hint: 'MAD, to an account this customer never paid' }],
  VELOCITY: [{ name: 'maxChecks', label: 'More than (transfers)', kind: 'integer', min: 1, max: 1000 }, WINDOW],
  REPEATED_FAILURES: [{ name: 'minFailures', label: 'At least (refused transfers)', kind: 'integer', min: 1, max: 1000 }, WINDOW],
  NIGHT_ACTIVITY: [
    { name: 'startHour', label: 'From hour', kind: 'integer', min: 0, max: 23 },
    { name: 'endHour', label: 'To hour', kind: 'integer', min: 0, max: 23 },
    { name: 'timeZone', label: 'Time zone', kind: 'zone', hint: 'E.g. Africa/Casablanca' },
    MIN_AMOUNT,
  ],
}

export const RULE_TYPE_TEXT: Record<RuleType, string> = {
  HIGH_AMOUNT: 'High amount',
  VELOCITY: 'Many transfers in a few minutes',
  NEW_DESTINATION: 'First payment to an account',
  NIGHT_ACTIVITY: 'At night',
  REPEATED_FAILURES: 'Several refused transfers',
}

/** A problem with one typed value, or null. */
export function checkParameter(field: ParameterField, typed: string): string | null {
  const value = typed.trim()
  if (field.kind === 'amount') {
    const amount = normalizeAmount(value)
    return AMOUNT_PATTERN.test(amount) && /[1-9]/.test(amount) ? null : 'An amount above 0, with at most 2 decimals.'
  }
  if (field.kind === 'integer') {
    const n = Number(value)
    return /^\d+$/.test(value) && n >= field.min! && n <= field.max! ? null : `A whole number from ${field.min} to ${field.max}.`
  }
  return /^[A-Za-z_]+(\/[A-Za-z_+-]+)+$|^UTC$/.test(value) ? null : 'A time zone such as Africa/Casablanca.'
}

/**
 * The typed values as the server wants them: amounts as strings with 2 decimals
 * ("2000.00": the server refuses a JSON number for money), counts as numbers.
 */
export function toParameters(type: RuleType, typed: Record<string, string>): RuleParameters {
  const out: RuleParameters = {}
  for (const field of RULE_PARAMETERS[type]) {
    const value = (typed[field.name] ?? '').trim()
    if (field.kind === 'amount') {
      const [whole, fraction = ''] = normalizeAmount(value).split('.')
      out[field.name] = `${whole}.${fraction.padEnd(2, '0')}`
    } else if (field.kind === 'integer') out[field.name] = Number(value)
    else out[field.name] = value
  }
  return out
}

/** A rule's stored settings as text in the boxes. */
export function toTyped(parameters: RuleParameters): Record<string, string> {
  return Object.fromEntries(Object.entries(parameters).map(([k, v]) => [k, String(v)]))
}

/** One line in words, for the list: "from MAD 20,000.00", "more than 5 in 10 min". */
export function describeParameters(type: RuleType, p: RuleParameters): string {
  switch (type) {
    case 'HIGH_AMOUNT':
    case 'NEW_DESTINATION':
      return `from ${p.minAmount} MAD`
    case 'VELOCITY':
      return `more than ${p.maxChecks} in ${p.windowMinutes} min`
    case 'REPEATED_FAILURES':
      return `${p.minFailures} refused in ${p.windowMinutes} min`
    case 'NIGHT_ACTIVITY':
      return `${p.startHour}:00–${p.endHour}:00 (${p.timeZone}), from ${p.minAmount} MAD`
  }
}
