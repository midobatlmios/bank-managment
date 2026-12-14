import { cleanup, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it } from 'vitest'
import { colourModeOptions } from '../theme'
import { renderRoute, useScreen } from '../test/renderRoute'

// Task 7B.4: the app follows the computer's light / dark setting until the user picks one
// with the switch in the top bar; the pick wins and is still there after a reload.
// The switch's name says what is on screen ("Colours: dark, same as your computer"), and the
// page background shows the theme really changed.

const switchButton = () => screen.findByRole('button', { name: /^Colours:/ })
// CssBaseline paints the page background from the current palette.
const pageBackground = () => getComputedStyle(document.body).backgroundColor

async function choose(text: string) {
  await userEvent.click(await switchButton())
  await userEvent.click(await screen.findByRole('menuitem', { name: text }))
}

describe('colour mode', () => {
  it('follows the computer: dark there means dark here', async () => {
    useScreen('wide', 'dark')
    renderRoute('/products')

    expect(await switchButton()).toHaveAccessibleName('Colours: dark, same as your computer')
    expect(pageBackground()).toBe('rgb(15, 23, 32)') // #0f1720, the dark page
  })

  it('follows the computer: light there means light here', async () => {
    useScreen('wide', 'light')
    renderRoute('/products')

    expect(await switchButton()).toHaveAccessibleName('Colours: light, same as your computer')
    expect(pageBackground()).toBe('rgb(244, 246, 248)') // #f4f6f8, the light page
  })

  it('the switch wins over the computer, and the choice survives a reload', async () => {
    useScreen('wide', 'dark')
    renderRoute('/products')

    await choose('Light')
    expect(await switchButton()).toHaveAccessibleName('Colours: light')
    expect(pageBackground()).toBe('rgb(244, 246, 248)')
    expect(localStorage.getItem(colourModeOptions.modeStorageKey)).toBe('light')

    // A reload: the whole app goes away and starts again, the computer still says dark.
    cleanup()
    renderRoute('/products')
    expect(await switchButton()).toHaveAccessibleName('Colours: light')
    expect(pageBackground()).toBe('rgb(244, 246, 248)')
  })

  it('"Same as my computer" gives the decision back to the computer', async () => {
    useScreen('wide', 'dark')
    localStorage.setItem(colourModeOptions.modeStorageKey, 'light')
    renderRoute('/products')
    expect(await switchButton()).toHaveAccessibleName('Colours: light')

    await choose('Same as my computer')
    expect(await switchButton()).toHaveAccessibleName('Colours: dark, same as your computer')
    expect(pageBackground()).toBe('rgb(15, 23, 32)')
  })
})
