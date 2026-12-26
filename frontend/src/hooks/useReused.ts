import { useRef } from 'react'
import { reuseById, sameValue } from '@/lib/sameValue'

/**
 * [items], each keeping the object it had while its data has not changed: a memoised row or column
 * drawn from one then redraws for its own change only, however often the list is rebuilt.
 */
export function useReusedById<T extends { readonly id: string }>(items: readonly T[]): readonly T[] {
  const last = useRef({ given: items, kept: items })
  last.current = { given: items, kept: reuseById(last.current.kept, items, last.current.given) }
  return last.current.kept
}

/** [value], or the last one while it holds the same data. */
export function useReused<T>(value: T): T {
  const last = useRef(value)
  if (!sameValue(last.current, value)) last.current = value
  return last.current
}
