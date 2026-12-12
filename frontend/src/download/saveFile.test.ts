import { afterEach, describe, expect, it, vi } from 'vitest'
import { fileNameFrom, saveFile, startsWithBom } from './saveFile'

describe('saveFile', () => {
  const original = { create: URL.createObjectURL, revoke: URL.revokeObjectURL }
  afterEach(() => {
    URL.createObjectURL = original.create
    URL.revokeObjectURL = original.revoke
  })

  it('clicks a temporary download link for the bytes, with the file name', () => {
    let blob: Blob | undefined
    URL.createObjectURL = vi.fn<(b: Blob) => string>((b: Blob) => ((blob = b), 'blob:bank/1'))
    URL.revokeObjectURL = vi.fn<(url: string) => void>()
    const clicks: HTMLAnchorElement[] = []
    vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) {
      clicks.push(this)
    })

    saveFile(['a,b\r\n'], 'statement.csv', 'text/csv;charset=utf-8')

    expect(clicks).toHaveLength(1)
    expect(clicks[0].download).toBe('statement.csv')
    expect(clicks[0].href).toBe('blob:bank/1')
    expect(clicks[0].isConnected).toBe(false) // removed again
    expect(blob?.type).toBe('text/csv;charset=utf-8')
  })
})

describe('helpers', () => {
  it('reads the file name from Content-Disposition', () => {
    expect(fileNameFrom('attachment; filename="statement-2026-12-01-to-2026-12-31.csv"')).toBe('statement-2026-12-01-to-2026-12-31.csv')
    expect(fileNameFrom('attachment; filename=plain.csv')).toBe('plain.csv')
    expect(fileNameFrom('attachment')).toBeNull()
    expect(fileNameFrom(null)).toBeNull()
  })

  it('knows the UTF-8 mark', () => {
    expect(startsWithBom(new Uint8Array([0xef, 0xbb, 0xbf, 0x61]))).toBe(true)
    expect(startsWithBom(new TextEncoder().encode('date,type'))).toBe(false)
  })
})
