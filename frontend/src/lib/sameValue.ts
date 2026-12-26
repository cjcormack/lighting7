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

/** Whether two items are made of the same objects: [sameValue] one level down. */
function sameParts(a: object, b: object): boolean {
  const keys = Object.keys(a)
  return keys.length === Object.keys(b).length && keys.every((key) => Object.is((a as Record<string, unknown>)[key], (b as Record<string, unknown>)[key]))
}

/**
 * [next] with each item that holds what [previous]'s item of the same id does swapped for that one, or
 * [previous] itself. [given] is the list [previous] was made from, whose items need no second look at
 * what is in them.
 */
export function reuseById<T extends { readonly id: string }>(previous: readonly T[], next: readonly T[], given: readonly T[] = previous): readonly T[] {
  if (previous === next || given === next) return previous
  const byId = new Map(previous.map((item) => [item.id, item]))
  const givenById = given === previous ? byId : new Map(given.map((item) => [item.id, item]))
  const out = next.map((item) => {
    const before = byId.get(item.id)
    if (before === undefined) return item
    const last = givenById.get(item.id)
    return (last !== undefined && sameParts(last, item)) || sameValue(before, item) ? before : item
  })
  return out.length === previous.length && out.every((item, i) => item === previous[i]) ? previous : out
}
