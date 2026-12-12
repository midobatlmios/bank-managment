// jsdom has no EventSource (the browser's SSE client). Every test gets this fake instead
// (setup.ts): it records each stream the page opens, and a test can send it events or drop it.
export class FakeEventSource {
  static instances: FakeEventSource[] = []

  /** The newest stream the page opened. */
  static get last(): FakeEventSource | undefined {
    return FakeEventSource.instances.at(-1)
  }

  static reset() {
    FakeEventSource.instances = []
  }

  readonly url: string
  closed = false
  onerror: ((event: Event) => void) | null = null
  private listeners = new Map<string, ((event: MessageEvent) => void)[]>()

  constructor(url: string | URL) {
    this.url = String(url)
    FakeEventSource.instances.push(this)
  }

  addEventListener(type: string, listener: (event: MessageEvent) => void) {
    this.listeners.set(type, [...(this.listeners.get(type) ?? []), listener])
  }

  close() {
    this.closed = true
  }

  /** The server sends `event: <type>` / `data: <data>`. */
  emit(type: string, data: unknown) {
    if (this.closed) throw new Error('the page closed this stream: it would not receive events')
    for (const listener of this.listeners.get(type) ?? []) listener(new MessageEvent(type, { data: JSON.stringify(data) }))
  }

  /** The connection drops (server stopped, 30-minute end, network). */
  drop() {
    this.onerror?.(new Event('error'))
  }
}
