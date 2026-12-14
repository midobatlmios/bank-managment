import { render, screen } from '@testing-library/react'
import { Suspense } from 'react'
import { describe, expect, it } from 'vitest'
import { lazyPage } from './lazyPage'
import { PageSkeleton } from './PageSkeleton'

// A page whose code arrives only when the test says so, like a slow network.
function slowPage() {
  let arrive = () => {}
  const loaded = new Promise<{ SlowPage: () => React.JSX.Element }>((resolve) => {
    arrive = () => resolve({ SlowPage: () => <h1>Slow page</h1> })
  })
  return { Page: lazyPage(() => loaded, 'SlowPage'), arrive }
}

function show(Page: React.ComponentType) {
  return render(
    <Suspense fallback={<PageSkeleton />}>
      <Page />
    </Suspense>,
  )
}

describe('lazyPage', () => {
  it('shows the shared skeleton until the page code arrives, then the page', async () => {
    const { Page, arrive } = slowPage()
    show(Page)

    expect(screen.getByRole('progressbar', { name: 'Loading page' })).toBeInTheDocument()
    expect(screen.queryByRole('heading', { name: 'Slow page' })).not.toBeInTheDocument()

    arrive()

    expect(await screen.findByRole('heading', { name: 'Slow page' })).toBeInTheDocument()
    expect(screen.queryByRole('progressbar', { name: 'Loading page' })).not.toBeInTheDocument()
  })

  it('shows a page whose code was loaded before at once, with no skeleton', async () => {
    const { Page, arrive } = slowPage()
    arrive()
    await Page.preload()

    show(Page)

    // getBy, not findBy: it is there in the very first render.
    expect(screen.getByRole('heading', { name: 'Slow page' })).toBeInTheDocument()
    expect(screen.queryByRole('progressbar', { name: 'Loading page' })).not.toBeInTheDocument()
  })

  it('downloads the code only once, however often it is asked for', async () => {
    let downloads = 0
    const Page = lazyPage(async () => {
      downloads += 1
      return { OncePage: () => <p>Once</p> }
    }, 'OncePage')

    await Promise.all([Page.preload(), Page.preload()])
    show(Page)

    expect(screen.getByText('Once')).toBeInTheDocument()
    expect(downloads).toBe(1)
  })
})
