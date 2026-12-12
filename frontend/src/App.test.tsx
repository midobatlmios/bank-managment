import { render, screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import App from './App'

// The real App (browser router, theme): jsdom starts at "/", so the home page shows.
describe('App', () => {
  it('renders the home page inside the shell', () => {
    render(<App />)

    expect(screen.getByRole('banner')).toHaveTextContent('Bank')
    expect(screen.getByRole('heading', { level: 1, name: 'Welcome' })).toBeInTheDocument()
  })
})
