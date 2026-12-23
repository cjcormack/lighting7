import { formatError } from '@/lib/formatError'
import type { SendOutcome } from './saveQueue'

/** An RTK Query mutation's trigger, as one was just made. */
export interface Sent<A> {
  unwrap: () => Promise<A>
  abort?: () => void
}

/** The session has lapsed, or a proxy answered for a desk that did not: the change was not judged. */
const NOT_JUDGED: ReadonlySet<unknown> = new Set([401, 502, 503, 504, 'FETCH_ERROR', 'TIMEOUT_ERROR', 'PARSING_ERROR'])

/** Whether [error] is the desk not answering, rather than its refusal. */
export function isNoAnswer(error: unknown): boolean {
  const { status, name } = (error ?? {}) as { status?: unknown; name?: unknown }
  return name === 'AbortError' || NOT_JUDGED.has(status)
}

/**
 * What [sent] came to, stopped by [signal]: only the desk's own refusal is one, in [reasonOf]'s words;
 * anything else is no answer.
 */
export async function sendOutcome<A>(sent: Sent<A>, signal: AbortSignal, reasonOf: (error: unknown) => string = formatError): Promise<SendOutcome<A>> {
  const abort = () => sent.abort?.()
  if (signal.aborted) abort()
  signal.addEventListener('abort', abort)
  try {
    return { kind: 'saved', answer: await sent.unwrap() }
  } catch (error) {
    return isNoAnswer(error) ? { kind: 'silent' } : { kind: 'refused', reason: reasonOf(error) }
  } finally {
    signal.removeEventListener('abort', abort)
  }
}
