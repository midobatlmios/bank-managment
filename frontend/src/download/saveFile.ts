// Hands bytes to the browser as a download (the "Save" of a file the page fetched itself).
// A plain <a href> can't be used for the bank's files: it can't send the login token header.
export function saveFile(parts: BlobPart[], filename: string, type: string) {
  const url = URL.createObjectURL(new Blob(parts, { type }))
  const link = document.createElement('a')
  link.href = url
  link.download = filename
  document.body.append(link)
  link.click()
  link.remove()
  // The browser has started the download by now; give it a moment before freeing the memory.
  setTimeout(() => URL.revokeObjectURL(url), 10_000)
}

// The 3 bytes that tell Excel "this file is UTF-8". Without them Excel on Windows reads the
// file in the old Windows code page and "Réinitialisation" turns into "RÃ©initialisation".
// Other programs ignore them.
export const UTF8_BOM = new Uint8Array([0xef, 0xbb, 0xbf])

export function startsWithBom(bytes: Uint8Array) {
  return bytes[0] === 0xef && bytes[1] === 0xbb && bytes[2] === 0xbf
}

/** "attachment; filename="statement-2026-12-01-to-2026-12-31.csv"" → the file name, if any. */
export function fileNameFrom(contentDisposition: string | null): string | null {
  return contentDisposition?.match(/filename="?([^";]+)"?/)?.[1] ?? null
}
