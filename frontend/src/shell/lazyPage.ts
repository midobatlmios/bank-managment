import { lazy, type ComponentType, type LazyExoticComponent } from 'react'

export type LazyPage = LazyExoticComponent<ComponentType> & {
  /** Downloads the page's code now, without showing it (the tests load every page first). */
  preload: () => Promise<ComponentType>
}

// A page whose code is downloaded the first time it is shown (task 7B.2). Until it has
// arrived, React shows the nearest <Suspense> fallback (the shell's PageSkeleton).
//
// Two details:
// - React.lazy wants a module whose *default* export is the component; our pages use named
//   exports (export function LoginPage), so we pick the one named `name`.
// - Once the code has arrived, React.lazy is handed a "thenable" that answers at once
//   (React accepts any object with a then(), not only a real Promise). A real Promise always
//   answers a moment later, even when it is already done, and React would flash the skeleton
//   for nothing. This is what lets a test (or a page opened after a preload) render at once.
export function lazyPage<K extends string>(load: () => Promise<Record<K, ComponentType>>, name: K): LazyPage {
  let loaded: ComponentType | undefined
  let loading: Promise<ComponentType> | undefined

  const preload = () => {
    loading ??= load().then((module) => {
      loaded = module[name]
      return loaded
    })
    return loading
  }

  const page = lazy(() => {
    if (loaded) {
      const component = loaded
      const now = { then: (resolve: (module: { default: ComponentType }) => void) => resolve({ default: component }) }
      return now as unknown as Promise<{ default: ComponentType }>
    }
    return preload().then((component) => ({ default: component }))
  })
  return Object.assign(page, { preload })
}
