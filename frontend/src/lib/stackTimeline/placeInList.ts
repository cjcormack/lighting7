/** [items] with [id] taken out and put at [overId]'s place: after it when it was before it, else before it. */
export function placeInList<T>(items: readonly T[], idOf: (item: T) => string, id: string, overId: string): T[] {
  const from = items.findIndex((item) => idOf(item) === id)
  const over = items.findIndex((item) => idOf(item) === overId)
  if (from < 0 || over < 0 || from === over) return [...items]
  const list = [...items]
  const [moved] = list.splice(from, 1)
  list.splice(list.findIndex((item) => idOf(item) === overId) + (from < over ? 1 : 0), 0, moved)
  return list
}
