import { act } from '@testing-library/react'
import { vi } from 'vitest'
import { installRelativeUrlRequest } from './backendMock'

/**
 * A desk for a test that mounts a real view over the real store and the real `lightingApi`: it
 * answers the REST calls, records them, and sends the frames a write sets off. Install it before
 * importing anything that reaches `lightingApi`, which opens its socket as it loads.
 */
export interface FakeDesk {
  /** Every request since the last `clear`, as `METHOD path?query`, in the order made. */
  requests(): string[]
  clear(): void
  /** Sends one frame to the page. */
  frame(body: object): void
  /** Resolves once the page has asked for nothing for a while. */
  settled(): Promise<void>
}

/** Answers a request with a body, a promise of one for an answer that is slow, or `undefined` for a path the desk does not know (a 404). */
export type DeskAnswer = (method: string, path: string, body: unknown, request: { query: URLSearchParams; headers: Headers }) => unknown

/** Turns of the event loop, not elapsed time: a slow render must not pass for the page being quiet. */
const QUIET_TURNS = 20
const TURN_MS = 20

/** [headers] go on every answer, read as [answer] returns. */
export function installFakeDesk(answer: DeskAnswer, headers: () => Record<string, string> = () => ({})): FakeDesk {
  installRelativeUrlRequest()
  const sockets: FakeSocket[] = []
  class FakeSocket {
    static readonly CONNECTING = 0
    static readonly OPEN = 1
    static readonly CLOSING = 2
    static readonly CLOSED = 3
    readyState = FakeSocket.OPEN
    onopen: ((ev: Event) => void) | null = null
    onmessage: ((ev: MessageEvent) => void) | null = null
    onclose: ((ev: Event) => void) | null = null
    onerror: ((ev: Event) => void) | null = null
    constructor() {
      sockets.push(this)
      setTimeout(() => this.onopen?.(new Event('open')), 0)
    }
    send() {}
    close() {
      this.readyState = FakeSocket.CLOSED
    }
  }
  vi.stubGlobal('WebSocket', FakeSocket)

  let requests: string[] = []
  let inFlight = 0
  let quietTurns = 0
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: Request) => {
      const url = new URL(input.url)
      const path = url.pathname.replace(/^\/api\/rest/, '')
      requests.push(`${input.method} ${path}${url.search}`)
      quietTurns = 0
      inFlight++
      try {
        const text = await input.clone().text()
        const answered = answer(input.method, path, text === '' ? undefined : JSON.parse(text), { query: url.searchParams, headers: input.headers })
        const sent = { 'Content-Type': 'application/json', ...headers() }
        const body = await answered
        // Off the microtask queue: an answer that beats RTK Query's abort handling loops under StrictMode.
        await new Promise((done) => setTimeout(done, 1))
        if (input.signal.aborted) throw new DOMException('Aborted', 'AbortError')
        return new Response(JSON.stringify(body ?? { error: `No ${path} here` }), {
          status: body === undefined ? 404 : 200,
          headers: sent,
        })
      } finally {
        inFlight--
      }
    }),
  )

  return {
    requests: () => [...requests],
    clear: () => {
      requests = []
    },
    frame: (body) => sockets[sockets.length - 1].onmessage?.(new MessageEvent('message', { data: JSON.stringify(body) })),
    settled: () =>
      act(async () => {
        quietTurns = 0
        while (quietTurns < QUIET_TURNS) {
          await new Promise((done) => setTimeout(done, TURN_MS))
          quietTurns = inFlight > 0 ? 0 : quietTurns + 1
        }
      }),
  }
}
