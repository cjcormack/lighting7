import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { MOST_WAITING, NoAnswer, NO_ANSWER_AFTER_MS, SaveQueue, saveWords, type ChangeState, type QueuedSave, type SendOutcome } from './saveQueue'

/** A desk whose answers the test gives, with what it applied by change id. */
class Desk {
  answering = true
  /** Applies the change but loses the answer. */
  losing = false
  /** What it says of an id it does not hold, as after a restart. */
  forgets = false
  readonly applied: string[] = []
  readonly saved = new Map<string, string>()
  readonly held: (() => void)[] = []
  holding = false
  /** Ids it was asked about and had not saved: refused from then on, as the real one does. */
  readonly dropped = new Set<string>()
  /** Requests sent while it was not answering, which it has yet to read. */
  readonly unread: (() => void)[] = []

  send = (name: string, refusal?: string) => (id: string, signal: AbortSignal): Promise<SendOutcome<string>> => {
    if (!this.answering && !this.losing) {
      this.unread.push(() => {
        if (this.dropped.has(id) || this.saved.has(id)) return
        this.applied.push(name)
        this.saved.set(id, `${name} saved`)
      })
      return hang(signal)
    }
    if (this.dropped.has(id)) return Promise.resolve({ kind: 'refused', reason: 'too late' })
    if (refusal != null) return Promise.resolve({ kind: 'refused', reason: refusal })
    const answer = () => {
      if (!this.saved.has(id)) {
        this.applied.push(name)
        this.saved.set(id, `${name} saved`)
      }
      return { kind: 'saved' as const, answer: this.saved.get(id)! }
    }
    if (this.holding) return new Promise((resolve) => this.held.push(() => resolve(answer())))
    const result = answer()
    return this.losing ? hang(signal) : Promise.resolve(result)
  }

  stateOf = (id: string, _age: number, signal: AbortSignal): Promise<ChangeState> => {
    if (!this.answering) return hang(signal)
    if (this.saved.has(id)) return Promise.resolve('SAVED')
    this.dropped.add(id)
    return Promise.resolve(this.forgets ? 'UNKNOWN' : 'UNSAVED')
  }

  release(): void {
    this.held.shift()?.()
  }

  readLate(): void {
    for (const read of this.unread.splice(0)) read()
  }
}

function hang(signal: AbortSignal): Promise<never> {
  return new Promise((_, reject) => signal.addEventListener('abort', () => reject(new Error('aborted'))))
}

let desk: Desk
let queue: SaveQueue
let log: string[]

function change(name: string, more: Partial<QueuedSave<string>> & { refusal?: string } = {}): QueuedSave<string> {
  const { refusal, ...rest } = more
  return {
    send: desk.send(name, refusal),
    onSaved: (answer) => log.push(`saved ${name}: ${answer}`),
    onRefused: (reason, taken) => log.push(`refused ${name}: ${reason}, ${taken} with it`),
    onDropped: (reason) => log.push(`dropped ${name}: ${reason}`),
    undoSaved: async (answer) => log.push(`undid ${name}: ${answer}`),
    stateOf: desk.stateOf,
    ...rest,
  }
}

const tick = (ms = 0) => vi.advanceTimersByTimeAsync(ms)

beforeEach(() => {
  vi.useFakeTimers()
  desk = new Desk()
  queue = new SaveQueue()
  log = []
})
afterEach(() => vi.useRealTimers())

describe('a desk that answers', () => {
  it('sends one change at a time, in the order they were made', async () => {
    desk.holding = true
    queue.add(change('A'))
    queue.add(change('B'))
    await tick()
    expect(desk.held).toHaveLength(1)
    expect(queue.getSnapshot()).toEqual({ phase: 'saving', count: 2, paused: false })
    desk.release()
    await tick()
    expect(desk.applied).toEqual(['A'])
    expect(desk.held).toHaveLength(1)
    desk.release()
    await tick()
    expect(log).toEqual(['saved A: A saved', 'saved B: B saved'])
    expect(queue.getSnapshot().phase).toBe('idle')
  })

  it('takes back a refused change and those built on it, and sends the rest', async () => {
    const a = change('A', { refusal: 'no such cue' })
    const b = change('B', { dependsOn: (earlier) => earlier === (a as unknown) })
    const c = change('C', { dependsOn: (earlier) => earlier === (b as unknown) })
    for (const save of [a, b, c, change('D')]) queue.add(save)
    await tick()
    expect(log).toEqual(['dropped C: depended', 'dropped B: depended', 'refused A: no such cue, 2 with it', 'saved D: D saved'])
    expect(desk.applied).toEqual(['D'])
  })

  it('says it is falling behind once the oldest change is a second old, and still takes changes', async () => {
    desk.holding = true
    queue.add(change('A'))
    await tick(900)
    queue.add(change('B'))
    expect(queue.getSnapshot().phase).toBe('saving')
    await tick(100)
    expect(queue.getSnapshot()).toEqual({ phase: 'behind', count: 2, paused: false })
    expect(saveWords(queue.getSnapshot())).toBe('Saving 2 changes')
    expect(queue.add(change('C'))).not.toBeNull()
  })

  it('takes no more than twenty while the desk still answers, and goes on when the list shrinks', async () => {
    desk.holding = true
    for (let i = 0; i < MOST_WAITING; i++) expect(queue.add(change(`${i}`))).not.toBeNull()
    expect(queue.getSnapshot()).toEqual({ phase: 'full', count: 20, paused: true })
    expect(saveWords(queue.getSnapshot())).toBe('Saving is behind: 20 changes waiting.')
    expect(queue.add(change('one more'))).toBeNull()
    await tick(3_000)
    desk.release()
    await tick()
    expect(queue.getSnapshot()).toEqual({ phase: 'behind', count: 19, paused: false })
    expect(queue.add(change('one more'))).not.toBeNull()
  })
})

describe('a desk that stops', () => {
  it('pauses after five seconds with no answer, and sends the rest when it is back within ten', async () => {
    desk.answering = false
    queue.add(change('A'))
    queue.add(change('B'))
    await tick(NO_ANSWER_AFTER_MS)
    expect(queue.getSnapshot()).toEqual({ phase: 'stopped', count: 2, paused: true })
    expect(saveWords(queue.getSnapshot())).toBe('2 changes not saved. The desk is not answering.')
    expect(queue.add(change('C'))).toBeNull()
    desk.answering = true
    await tick(1_000)
    expect(log).toEqual(['saved A: A saved', 'saved B: B saved'])
    expect(queue.getSnapshot()).toEqual({ phase: 'idle', count: 0, paused: false })
  })

  it('asks after more than ten seconds, and saves or discards as told', async () => {
    desk.answering = false
    queue.add(change('A'))
    queue.add(change('B'))
    await tick(12_000)
    desk.answering = true
    await tick(6_000)
    expect(queue.getSnapshot()).toEqual({ phase: 'ask', count: 2, paused: true })
    expect(desk.applied).toEqual([])
    queue.saveNow()
    await tick()
    expect(desk.applied).toEqual(['A', 'B'])

    desk.answering = false
    queue.add(change('C'))
    queue.add(change('D'))
    await tick(12_000)
    desk.answering = true
    await tick(6_000)
    log.length = 0
    queue.discard()
    await tick(2_000)
    expect(log).toEqual(['dropped D: discarded', 'dropped C: discarded'])
    expect(desk.applied).toEqual(['A', 'B'])
    expect(queue.getSnapshot().phase).toBe('idle')
  })

  it.each([
    ['discarded', () => queue.discard()],
    ['undone', () => void queue.undoNewest()],
  ])('is not given a change since %s by its request arriving late', async (reason, takeBack) => {
    desk.answering = false
    queue.add(change('A'))
    await tick(12_000)
    desk.answering = true
    await tick(6_000)
    expect(queue.getSnapshot().phase).toBe('ask')
    takeBack()
    expect(log).toEqual([`dropped A: ${reason}`])
    expect(desk.unread).toHaveLength(1)
    desk.readLate()
    expect(desk.applied).toEqual([])
  })

  it('applies a change once when its first request arrives after it was sent again', async () => {
    for (const downFor of [NO_ANSWER_AFTER_MS, 12_000]) {
      desk.answering = false
      desk.applied.length = 0
      queue.add(change('A'))
      await tick(downFor)
      desk.answering = true
      await tick(6_000)
      queue.saveNow()
      await tick()
      expect(desk.applied).toEqual(['A'])
      expect(desk.unread).toHaveLength(1)
      desk.readLate()
      expect(desk.applied).toEqual(['A'])
    }
  })

  it('takes a change it said it had as saved, though a clear point then lost the answer', async () => {
    desk.losing = true
    queue.add(change('A', { reread: async () => void desk.dropped.add([...desk.saved.keys()][0]) }))
    await tick(NO_ANSWER_AFTER_MS)
    desk.losing = false
    await tick(1_000)
    expect(log).toEqual(['saved A: null'])
    expect(desk.applied).toEqual(['A'])
  })

  it('draws the line at ten seconds from the first change still unsaved', async () => {
    for (const [downFor, phase] of [
      [9_000, 'idle'],
      [10_500, 'ask'],
    ] as const) {
      queue.setOnline(false)
      const ticket = queue.add(change('A'), true)
      expect(ticket).not.toBeNull()
      await tick(downFor)
      queue.setOnline(true)
      await tick()
      expect(queue.getSnapshot().phase).toBe(phase)
    }
  })

  it('applies a change once when its answer was lost, and still brings the answer back', async () => {
    desk.losing = true
    queue.add(change('A'))
    queue.add(change('B'))
    await tick(NO_ANSWER_AFTER_MS)
    desk.losing = false
    await tick(1_000)
    expect(desk.applied).toEqual(['A', 'B'])
    expect(log).toEqual(['saved A: A saved', 'saved B: B saved'])
  })

  it('stops at once when the connection drops, and resumes when it is back', async () => {
    desk.holding = true
    queue.add(change('A'))
    queue.setOnline(false)
    expect(queue.getSnapshot()).toEqual({ phase: 'stopped', count: 1, paused: true })
    await tick(3_000)
    desk.holding = false
    queue.setOnline(true)
    await tick()
    expect(log).toEqual(['saved A: A saved'])
  })

  it('says so with nothing unsaved, and takes changes again once the connection is back', () => {
    queue.setOnline(false)
    expect(queue.getSnapshot()).toEqual({ phase: 'stopped', count: 0, paused: true })
    expect(saveWords(queue.getSnapshot())).toBe('The desk is not answering.')
    queue.setOnline(true)
    expect(queue.getSnapshot().paused).toBe(false)
  })

  it('reads the desk again before it sends what it held, once for the changes that share a read', async () => {
    const order: string[] = []
    const reread = vi.fn(async () => order.push('read'))
    desk.answering = false
    queue.add(change('A', { reread }))
    queue.add(change('B', { reread }))
    await tick(NO_ANSWER_AFTER_MS)
    desk.answering = true
    await tick(1_000)
    expect(reread).toHaveBeenCalledTimes(1)
    expect(desk.applied).toEqual(['A', 'B'])
  })

  it('refuses a held change the desk has no room for any more', async () => {
    desk.answering = false
    queue.add(change('A', { unfit: () => 'its cue has gone' }))
    queue.add(change('B'))
    await tick(NO_ANSWER_AFTER_MS)
    desk.answering = true
    await tick(1_000)
    expect(log).toEqual(['refused A: its cue has gone, 0 with it', 'saved B: B saved'])
  })
})

describe('a desk that forgot its changes', () => {
  const lost = async (compare?: QueuedSave<string>['compare']) => {
    desk.answering = false
    queue.add(change('A', { compare }))
    queue.add(change('B'))
    await tick(NO_ANSWER_AFTER_MS)
    desk.answering = true
    desk.forgets = true
    await tick(1_000)
  }

  it('drops a change its state shows, and sends the rest', async () => {
    await lost(() => 'saved')
    expect(log).toEqual(['saved A: null', 'saved B: B saved'])
    expect(desk.applied).toEqual(['B'])
  })

  it('sends one its state shows was never made', async () => {
    await lost(() => 'unsaved')
    expect(desk.applied).toEqual(['A', 'B'])
  })

  it('asks where the state cannot tell', async () => {
    await lost()
    expect(queue.getSnapshot()).toEqual({ phase: 'ask', count: 2, paused: true, unsure: true })
    expect(saveWords(queue.getSnapshot())).toBe('2 changes may not be saved')
    expect(desk.applied).toEqual([])
    queue.saveNow()
    await tick()
    desk.readLate()
    expect(desk.applied).toEqual(['A', 'B'])
  })

  describe('and cannot be told of one', () => {
    /** A sent and forgotten, B built on it and C not, both waiting. */
    const unsure = async (more: Partial<QueuedSave<string>> = {}) => {
      const a = change('A', more)
      desk.answering = false
      const ticket = queue.add(a)!
      queue.add(change('B', { dependsOn: (earlier) => earlier === (a as unknown) }))
      queue.add(change('C'))
      await tick(NO_ANSWER_AFTER_MS)
      desk.answering = true
      desk.forgets = true
      await tick(1_000)
      expect(queue.getSnapshot().phase).toBe('ask')
      return ticket
    }

    it('takes back those never sent, and answers that it cannot take back the one that was', async () => {
      const ticket = await unsure()
      expect(queue.undoNewest()).toBe(true)
      expect(queue.undoNewest()).toBe(true)
      expect(log).toEqual(['dropped C: undone', 'dropped B: undone'])
      expect(queue.undoNewest()).toBe(false)
      expect(ticket.undo()).toBe(false)
      expect(log).toHaveLength(2)
      expect(queue.getSnapshot()).toMatchObject({ phase: 'ask', count: 1 })
      queue.saveNow()
      await tick()
      expect(log.at(-1)).toBe('saved A: A saved')
    })

    it('leaves a gesture whole where part of it may be saved', async () => {
      desk.answering = false
      for (const name of ['A', 'B']) queue.add(change(name, { gesture: 'typing' }))
      await tick(NO_ANSWER_AFTER_MS)
      desk.answering = true
      desk.forgets = true
      await tick(1_000)
      expect(queue.undoNewest()).toBe(false)
      expect(log).toEqual([])
      expect(queue.getSnapshot().count).toBe(2)
    })

    it.each<[string, Partial<QueuedSave<string>>]>([
      ['would be made twice', { repeatable: () => false }],
      ['no longer fits', { unfit: () => 'its effect has gone' }],
    ])('does not send again one that %s, says so with what went with it, and sends the rest', async (_, more) => {
      const dropped = vi.fn()
      await unsure({ ...more, onDropped: dropped })
      queue.saveNow()
      await tick()
      expect(dropped).toHaveBeenCalledExactlyOnceWith('unsure', 1)
      expect(log).toEqual(['dropped B: depended', 'saved C: C saved'])
      expect(desk.applied).toEqual(['C'])
    })

    it('still cannot tell when the second sending is lost too, whatever the desk says of its id', async () => {
      await unsure({ compare: () => 'unclear' })
      desk.answering = false
      queue.saveNow()
      queue.undoNewest()
      queue.undoNewest()
      queue.undoNewest()
      await tick(NO_ANSWER_AFTER_MS)
      desk.answering = true
      desk.forgets = false
      await tick(1_000)
      expect(log).toEqual(['dropped C: undone', 'dropped B: undone'])
      expect(queue.getSnapshot()).toMatchObject({ phase: 'ask', count: 1, unsure: true })
    })
  })
})

describe('undo', () => {
  it('takes back the newest change first, at once while it waits', async () => {
    desk.holding = true
    queue.add(change('A'))
    queue.add(change('B'))
    await tick()
    expect(queue.undoNewest()).toBe(true)
    expect(log).toEqual(['dropped B: undone'])
    expect(queue.getSnapshot().count).toBe(1)
  })

  it('waits for the save of a change on its way, then undoes it before the next is sent', async () => {
    desk.holding = true
    queue.add(change('A'))
    await tick()
    expect(queue.undoNewest()).toBe(true)
    expect(queue.undoNewest()).toBe(false)
    queue.add(change('B'))
    desk.release()
    await tick()
    expect(log).toEqual(['saved A: A saved', 'undid A: A saved'])
    desk.release()
    await tick()
    expect(log.at(-1)).toBe('saved B: B saved')
  })

  it('leaves the history to it when nothing is unsaved', () => {
    expect(queue.undoNewest()).toBe(false)
  })

  it('drops an undone change the desk turns out never to have had', async () => {
    desk.answering = false
    queue.add(change('A'))
    await tick(NO_ANSWER_AFTER_MS)
    queue.undoNewest()
    desk.answering = true
    await tick(1_000)
    expect(log).toEqual(['dropped A: undone'])
    expect(desk.applied).toEqual([])
  })

  it('takes a named change back with those built on it, and leaves the others', async () => {
    desk.holding = true
    queue.add(change('A'))
    const b = change('B')
    const ticket = queue.add(b)!
    queue.add(change('C', { dependsOn: (earlier) => earlier === (b as unknown) }))
    queue.add(change('D'))
    ticket.undo()
    expect(log).toEqual(['dropped C: depended', 'dropped B: undone'])
    expect(queue.getSnapshot().count).toBe(2)
  })

  it('leaves the changes made before the one taken back, on the same cell or not', async () => {
    desk.holding = true
    const oneCell = { dependsOn: () => true }
    queue.add(change('Z'))
    queue.add(change('A', oneCell))
    queue.add(change('B', oneCell))!.undo()
    expect(log).toEqual(['dropped B: undone'])
    desk.holding = false
    desk.release()
    await tick()
    expect(desk.applied).toEqual(['Z', 'A'])
  })

  it('takes every waiting save of one gesture back together', async () => {
    desk.holding = true
    queue.add(change('Z'))
    for (const name of ['A', 'B']) queue.add(change(name, { gesture: 'typing' }))
    queue.undoNewest()
    expect(log).toEqual(['dropped B: undone', 'dropped A: undone'])
    expect(queue.getSnapshot().count).toBe(1)
  })

  it('of the last change held takes the question about it away, and goes on', async () => {
    desk.answering = false
    queue.add(change('A'))
    await tick(12_000)
    desk.answering = true
    await tick(6_000)
    expect(queue.getSnapshot().phase).toBe('ask')
    queue.undoNewest()
    expect(log).toEqual(['dropped A: undone'])
    expect(queue.getSnapshot()).toEqual({ phase: 'idle', count: 0, paused: false })
    queue.add(change('B'))
    await tick()
    expect(desk.applied).toEqual(['B'])
  })
})

describe('a task put behind the changes', () => {
  it('runs once those made before it have settled, and holds those made after it', async () => {
    desk.holding = true
    queue.add(change('A'))
    let finish = () => {}
    const task = vi.fn(() => new Promise<string>((resolve) => (finish = () => resolve('done'))))
    const done = queue.after(task)
    queue.add(change('B'))
    await tick()
    expect(task).not.toHaveBeenCalled()
    desk.release()
    await tick()
    expect(task).toHaveBeenCalled()
    expect(desk.held).toHaveLength(0)
    finish()
    await tick()
    expect(await done).toBe('done')
    expect(desk.held).toHaveLength(1)
  })

  it('runs at once with nothing waiting, and not at all while the desk is not answering', async () => {
    const task = vi.fn(async () => 'done')
    void queue.after(task)
    expect(task).toHaveBeenCalledTimes(1)
    await tick()
    desk.answering = false
    queue.add(change('A'))
    const waited = queue.after(task)
    await tick(NO_ANSWER_AFTER_MS)
    expect(await waited).toBeUndefined()
    expect(await queue.after(task)).toBeUndefined()
    expect(task).toHaveBeenCalledTimes(1)
  })

  it('gives a request it makes a save’s five seconds, then stops with what is held behind it', async () => {
    const asked = queue.after(() => queue.request(() => new Promise(() => {})).catch((error: unknown) => error))
    queue.add(change('A'))
    await tick(NO_ANSWER_AFTER_MS - 1)
    expect(desk.applied).toEqual([])
    expect(queue.getSnapshot().phase).toBe('behind')
    desk.answering = false
    await tick(1)
    expect(await asked).toBeInstanceOf(NoAnswer)
    expect(queue.getSnapshot()).toEqual({ phase: 'stopped', count: 1, paused: true })
    desk.answering = true
    await tick(1_000)
    expect(desk.applied).toEqual(['A'])
  })

  it('gives up a request at once when the connection drops', async () => {
    const asked = queue.after(() => queue.request(() => new Promise(() => {})).catch((error: unknown) => error))
    queue.add(change('A'))
    queue.setOnline(false)
    expect(await asked).toBeInstanceOf(NoAnswer)
    queue.setOnline(true)
    await tick()
    expect(desk.applied).toEqual(['A'])
  })
})
