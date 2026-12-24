/** Whether two values hold the same data: plain objects, arrays, maps and sets by content, all else by identity. */
export function sameValue(a: unknown, b: unknown): boolean {
  if (Object.is(a, b)) return true
  if (typeof a !== 'object' || typeof b !== 'object' || a === null || b === null) return false
  if (Array.isArray(a)) return Array.isArray(b) && a.length === b.length && a.every((item, i) => sameValue(item, b[i]))
  if (a instanceof Map) {
    if (!(b instanceof Map) || a.size !== b.size) return false
    for (const [key, value] of a) if (!b.has(key) || !sameValue(value, b.get(key))) return false
    return true
  }
  if (a instanceof Set) {
    if (!(b instanceof Set) || a.size !== b.size) return false
    for (const item of a) if (!b.has(item)) return false
    return true
  }
  if (!isPlainData(a) || !isPlainData(b)) return false
  const keys = Object.keys(a)
  if (keys.length !== Object.keys(b).length) return false
  return keys.every((key) => Object.hasOwn(b, key) && sameValue(a[key], b[key]))
}

/** An object literal; a React element is one too, but points back at the tree it was drawn from. */
function isPlainData(value: object): value is Record<string, unknown> {
  const proto: unknown = Object.getPrototypeOf(value)
  return (proto === Object.prototype || proto === null) && !('$$typeof' in value)
}

/** [next] with each item that holds what [previous]'s item of the same id does swapped for that one, or [previous] itself. */
export function reuseById<T extends { readonly id: string }>(previous: readonly T[], next: readonly T[]): readonly T[] {
  if (previous === next) return previous
  const byId = new Map(previous.map((item) => [item.id, item]))
  const out = next.map((item) => {
    const before = byId.get(item.id)
    return before !== undefined && sameValue(before, item) ? before : item
  })
  return out.length === previous.length && out.every((item, i) => item === previous[i]) ? previous : out
}
