import { render, screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import App from './App'

// The real App (browser router, theme): jsdom starts at "/", so the home page shows once the
// startup refresh has answered (nobody logged in here).
describe('App', () => {
  it('renders the home page inside the shell', async () => {
    render(<App />)

    expect(screen.getByRole('banner')).toHaveTextContent('Bank')
    expect(await screen.findByRole('heading', { level: 1, name: 'Welcome' })).toBeInTheDocument()
  })
})
