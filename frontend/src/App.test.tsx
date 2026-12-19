import { render, screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import App from './App'
import { lazyPages } from './routes'

// Pages are downloaded when first opened (7B.2). A cold first import of a page (MUI and all) can
// take longer than findBy's 1 s, so load them first, as renderRoute does for the other tests.
await Promise.all(lazyPages.map((page) => page.preload()))

// The real App (browser router, theme): jsdom starts at "/", so the home page shows once the
// startup refresh has answered (nobody logged in here).
describe('App', () => {
  it('renders the home page inside the shell', async () => {
    render(<App />)

    expect(screen.getByRole('banner')).toHaveTextContent('Bank')
    expect(await screen.findByRole('heading', { level: 1, name: 'Welcome' })).toBeInTheDocument()
  })
})
