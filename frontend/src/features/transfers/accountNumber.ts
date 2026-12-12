// The bank's account numbers (DESIGN §8.2): bank (3) + branch (3) + sequence (16) + check key (2).
// Check key = 97 − (first 22 digits mod 97). The key is there to catch typos: one wrong or two
// swapped digits change it. Checking it here tells the user at once, without asking the server.
// (Whether the number belongs to this bank and branch is left to the server's lookup.)

/** What people type or paste: spaces and dashes allowed ("1270 0100 ..."). */
export function normalizeAccountNumber(typed: string): string {
  return typed.replace(/[\s-]/g, '')
}

export function isAccountNumberShape(number: string): boolean {
  return /^\d{24}$/.test(number)
}

export function hasValidCheckKey(number: string): boolean {
  if (!isAccountNumberShape(number)) return false
  // 22 digits don't fit in a JS number exactly (above 2^53): BigInt does the sum exactly.
  const expected = 97n - (BigInt(number.slice(0, 22)) % 97n)
  return BigInt(number.slice(22)) === expected
}
