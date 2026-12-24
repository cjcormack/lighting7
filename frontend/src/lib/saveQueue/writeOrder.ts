/**
 * Orders this window's reads against its writes, by how many writes the desk has answered: a read asked
 * for after that many holds them all, however late its own answer comes.
 */
let answered = 0

export function writesAnswered(): number {
  return answered
}

/** Counted by the base query as an answer comes in, before anything the answer makes this window read again. */
export function noteWriteAnswered(): void {
  answered++
}
