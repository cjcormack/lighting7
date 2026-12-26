/**
 * One answer kept per object, made again only when something it was made from is another one: what an
 * edit to one cue costs is then that cue's work, however long the stack. For pure work only, whose
 * answers nobody changes in place.
 */
export function kept<K extends object, V>(): (key: K, from: readonly unknown[], make: () => V) => V {
  const answers = new WeakMap<K, { from: readonly unknown[]; value: V }>()
  return (key, from, make) => {
    const held = answers.get(key)
    if (held != null && held.from.length === from.length && held.from.every((v, i) => Object.is(v, from[i]))) return held.value
    const value = make()
    answers.set(key, { from, value })
    return value
  }
}
