/**
 * The changes this window has made and the desk has not confirmed (`frontend/docs/ui-saving.md`):
 * sent one at a time, in the order they were made, held through a stall, and taken back on a refusal.
 * No React, store or fetch in it: a change brings its own `send` and its own questions of the desk.
 */

/** The oldest change older than this is *falling behind*. */
export const BEHIND_AFTER_MS = 1_000
/** A send with no answer for this long stops the queue. */
export const NO_ANSWER_AFTER_MS = 5_000
/** Once the desk is back, changes made within this are sent without asking. */
export const RESUME_WITHIN_MS = 10_000
/** With this many waiting, no more are taken until the list shrinks. */
export const MOST_WAITING = 20
/** Why a task [SaveQueue.after] did not run was not done. */
export const NOT_ANSWERING = 'The desk is not answering'
/** Why one it ran and got no answer to may not be done. */
export const NOT_ANSWERED = 'The desk has not answered, and may still do it'
/** Between two attempts to reach a desk that has stopped answering. */
export const RETRY_EVERY_MS = 1_000

/**
 * What the views say (ui-latency plan §3): `saving` is said nowhere; `behind` and `full` are a desk
 * that still answers; `stopped` one that does not; `ask` one that is back after too long to go on
 * unasked.
 */
export type SavePhase = 'idle' | 'saving' | 'behind' | 'full' | 'stopped' | 'ask'

export interface SaveState {
  phase: SavePhase
  /** Changes not confirmed, the one on its way included. */
  count: number
  /** No new change is taken. */
  paused: boolean
  /** In `ask`: the desk may have one of them already, and nothing it says can tell. */
  unsure?: boolean
}

/** What one send came to; `silent` is no answer, so the desk may have saved it or not. */
export type SendOutcome<A> = { kind: 'saved'; answer: A } | { kind: 'refused'; reason: string } | { kind: 'silent' }

/** What the desk's state says of a change the desk no longer remembers. */
export type Comparison = 'saved' | 'unsaved' | 'unclear'

/**
 * Why a change left the queue, other than saved or refused. `unsure` is one the desk may have, which
 * sent again could be made twice.
 */
export type DropReason = 'undone' | 'discarded' | 'depended' | 'unsure'

/** A save that never reached the desk, as its maker's promise rejects: taken back, or not taken while the queue is paused. */
export class SaveDropped extends Error {
  override name = 'SaveDropped'
}

/** What [SaveQueue.request] rejects with: the desk may have done it or not. */
export class NoAnswer extends Error {
  override name = 'NoAnswer'
}

export interface QueuedSave<A> {
  /** Sends the change under [id], which the desk applies once however often it comes. */
  send: (id: string, signal: AbortSignal) => Promise<SendOutcome<A>>
  /** The desk saved it; the answer is null where only the desk's state said so. */
  onSaved: (answer: A | null) => void
  /** [taken] later changes were built on it and went with it. */
  onRefused: (reason: string, taken: number) => void
  /** [taken] as in [onRefused], given with `unsure`. */
  onDropped: (reason: DropReason, taken?: number) => void
  /** Undoes the change once it has saved: the undo of a change already on its way. */
  undoSaved: (answer: A | null) => Promise<unknown>
  /** How this change's id fares on the desk, first sent [ageMs] ago; rejects when the desk does not answer. */
  stateOf: (id: string, ageMs: number, signal: AbortSignal) => Promise<ChangeState>
  /** The gesture it is part of, where one is saved more than once as it goes: undone, they all go back. */
  gesture?: string
  /** Whether this change was built on [earlier], one of the queue's, and goes with it. */
  dependsOn?: (earlier: QueuedSave<unknown>) => boolean
  /** Reads the desk's state again, before anything held is sent. */
  reread?: () => Promise<unknown>
  /** After a [reread]: whether that state has the change, for a desk that forgot its id. */
  compare?: () => Comparison | Promise<Comparison>
  /** After a [reread]: why a held change no longer fits the desk's state, or null. */
  unfit?: () => string | null
  /** Whether sending it again leaves a desk that has it as it was; without this, it does. */
  repeatable?: () => boolean
}

/**
 * How a change's id fares on the desk: `UNKNOWN` where it was made before what the desk remembers. An id
 * it answers anything but `SAVED` for is one it refuses from then on.
 */
export type ChangeState = 'SAVED' | 'UNSAVED' | 'UNKNOWN'

/** One change in the queue, for its maker. */
export interface SaveTicket {
  /**
   * Takes the change back: at once where it has not been sent, after its save where it has. False, and
   * nothing done, while the window asks about it and cannot tell whether the desk has it.
   */
  undo: () => boolean
}

interface Item extends SaveTicket {
  /** What it is next sent under: another once the desk has said the last was not saved. */
  id: string
  // The queue holds changes with answers of many kinds, each passed back only to the change it came from.
  save: QueuedSave<unknown>
  madeAt: number
  sentAt: number | null
  undone: boolean
  /** Sent before under an id the desk has since forgotten, and may have. */
  unsure: boolean
}

/** Something to run once every change made before it is settled, and before any made after it is sent. */
interface Task {
  run: () => Promise<unknown>
  /** The desk stopped answering first, so it never ran. */
  drop: () => void
}

export interface SaveQueueOptions {
  now?: () => number
  newId?: () => string
}

export class SaveQueue {
  private entries: (Item | Task)[] = []
  private sending: { item: Item; abort: AbortController } | null = null
  private online = true
  private stopped = false
  private asking = false
  /** Bumped by whatever ends a recovery, so an old one's late answers do nothing. */
  private recovery = 0
  /** A task, or the undo of a change that has just saved: nothing is sent while it runs. */
  private running: Promise<unknown> | null = null
  /** What gives up on each [request] still open. */
  private readonly requests = new Set<() => void>()
  private behindTimer: ReturnType<typeof setTimeout> | null = null
  private retryTimer: ReturnType<typeof setTimeout> | null = null
  private state: SaveState = { phase: 'idle', count: 0, paused: false }
  private readonly listeners = new Set<() => void>()
  private readonly now: () => number
  private readonly newId: () => string

  constructor(options: SaveQueueOptions = {}) {
    this.now = options.now ?? (() => Date.now())
    this.newId = options.newId ?? newChangeId
  }

  readonly subscribe = (fn: () => void): (() => void) => {
    this.listeners.add(fn)
    return () => {
      this.listeners.delete(fn)
    }
  }

  readonly getSnapshot = (): SaveState => this.state

  private get items(): Item[] {
    return this.entries.filter(isChange)
  }

  /** The oldest change not confirmed: the only one that can have been sent. */
  private get head(): Item | undefined {
    return this.items[0]
  }

  /** Takes [gone] out; answers the changes made after it, the only ones that can be built on it. */
  private remove(gone: Item): Item[] {
    const { items } = this
    this.entries = this.entries.filter((e) => e !== gone)
    return items.slice(items.indexOf(gone) + 1)
  }

  /**
   * Queues a change, or answers null while the queue is paused. [held] is one made before the pause,
   * such as a typed value whose save was still to come: it is taken, and waits with the rest.
   */
  add<A>(save: QueuedSave<A>, held = false): SaveTicket | null {
    if (this.state.paused && !held) return null
    const item: Item = {
      id: this.newId(),
      save: save as QueuedSave<unknown>,
      madeAt: this.now(),
      sentAt: null,
      undone: false,
      unsure: false,
      undo: () => this.undoItem(item),
    }
    this.entries.push(item)
    if (!this.online && !this.asking) this.stopped = true
    this.publish()
    this.pump()
    return item
  }

  /** Whether the desk's connection is up; losing it stops the queue, and having it back resumes it. */
  setOnline(online: boolean): void {
    if (this.online === online) return
    this.online = online
    if (!online) {
      if (this.entries.length > 0 && !this.asking) this.stop()
      this.publish()
      return
    }
    this.publish()
    if (this.stopped) this.recover()
    else this.pump()
  }

  /**
   * Takes back the newest change not confirmed yet; false where there is none, or none that can be until
   * the question is answered ([SaveTicket.undo]), and the history's own undo is next.
   */
  undoNewest(): boolean {
    const item = this.items.findLast((i) => !i.undone)
    return item != null && this.undoItem(item)
  }

  /**
   * Runs [task] after every change made so far has settled and before any made later is sent: an undo,
   * which must find what it undoes saved. Undefined where the desk is not answering, and it did not run.
   */
  after<T>(task: () => Promise<T>): Promise<T | undefined> {
    if (this.stopped || this.asking || !this.online) return Promise.resolve(undefined)
    return new Promise((resolve, reject) => {
      this.entries.push({
        run: () => {
          const done = task()
          done.then(resolve, reject)
          return done
        },
        drop: () => resolve(undefined),
      })
      this.pump()
    })
  }

  /**
   * One request of a task or of an undo, under a save's time limit: no answer rejects with [NoAnswer]
   * and stops the queue where changes are held behind it. What the task asks the operator has no limit.
   */
  request<T>(run: () => Promise<T>): Promise<T> {
    if (this.stopped || !this.online) return Promise.reject(new NoAnswer())
    return new Promise((resolve, reject) => {
      const settle = () => {
        clearTimeout(timer)
        this.requests.delete(giveUp)
      }
      const giveUp = () => {
        settle()
        reject(new NoAnswer())
      }
      const timer = setTimeout(() => {
        giveUp()
        if (this.items.length === 0 || this.stopped || this.asking) return
        this.stop()
        this.publish()
      }, NO_ANSWER_AFTER_MS)
      this.requests.add(giveUp)
      run().then(resolve, reject).finally(settle)
    })
  }

  /**
   * *Save now*: sends what is held, each checked against the desk's state as it was last read. One the
   * desk may have goes again only where that cannot make it twice.
   */
  saveNow(): void {
    if (!this.asking) return
    this.asking = false
    const { head } = this
    if (head?.unsure && (head.save.repeatable?.() === false || head.save.unfit?.() != null)) {
      const taken = this.dropDependents(head, this.remove(head))
      head.save.onDropped('unsure', taken)
    }
    this.dropUnfit()
    this.publish()
    this.pump()
  }

  /** *Discard*: every change not confirmed goes. */
  discard(): void {
    if (!this.asking) return
    this.asking = false
    const dropped = this.items
    this.entries = []
    for (const item of dropped.reverse()) item.save.onDropped('discarded')
    this.publish()
  }

  /** Forgets everything, telling nobody: for tests, which share the window's one queue. */
  reset(): void {
    this.recovery++
    this.sending?.abort.abort()
    this.entries = []
    this.sending = null
    this.running = null
    for (const giveUp of [...this.requests]) giveUp()
    this.stopped = false
    this.asking = false
    this.online = true
    if (this.retryTimer != null) clearTimeout(this.retryTimer)
    this.retryTimer = null
    this.publish()
  }

  // ── Sending ───────────────────────────────────────────────────────────────────────────────────

  private pump(): void {
    if (this.sending != null || this.running != null || this.stopped || this.asking || !this.online) return
    const item = this.entries[0]
    if (item == null) return
    if (!isChange(item)) {
      this.entries.shift()
      this.hold(item.run())
      return
    }
    item.sentAt = this.now()
    void this.attempt(item).then((outcome) => {
      if (outcome == null) return
      if (outcome.kind === 'silent') this.stop()
      else this.settle(item, outcome)
      this.publish()
      this.pump()
    })
  }

  /** One send of [item], given up on after the time limit; null where the queue has moved on meanwhile. */
  private async attempt(item: Item): Promise<SendOutcome<unknown> | null> {
    const abort = new AbortController()
    const sending = { item, abort }
    this.sending = sending
    const outcome = await withLimit<SendOutcome<unknown>>(
      () => item.save.send(item.id, abort.signal),
      abort,
      () => ({ kind: 'silent' }),
    )
    if (this.sending !== sending) return null
    this.sending = null
    return outcome
  }

  private settle(item: Item, outcome: Exclude<SendOutcome<unknown>, { kind: 'silent' }>): void {
    if (outcome.kind === 'refused') {
      item.save.onRefused(outcome.reason, this.dropDependents(item, this.remove(item)))
      return
    }
    this.confirm(item, outcome.answer)
  }

  private confirm(item: Item, answer: unknown): void {
    this.remove(item)
    item.save.onSaved(answer)
    if (!item.undone) return
    // It was the first, so every other was made after it.
    this.dropDependents(item, this.items)
    // A recovery that confirmed it is over by then, and the desk can be asked.
    this.hold(Promise.resolve().then(() => item.save.undoSaved(answer)))
  }

  /** Sends nothing until [work] is done. */
  private hold(work: Promise<unknown>): void {
    this.running = work
    const done = () => {
      if (this.running !== work) return
      this.running = null
      this.publish()
      this.pump()
    }
    work.then(done, done)
  }

  private undoItem(item: Item): boolean {
    const { items } = this
    const at = items.indexOf(item)
    if (at < 0) return true
    let first = at
    while (first > 0 && item.save.gesture != null && items[first - 1].save.gesture === item.save.gesture) first--
    const gesture = items.slice(first, at + 1).reverse()
    if (this.asking && gesture.some((i) => i.unsure)) return false
    for (const one of gesture) {
      if (one.sentAt != null) {
        one.undone = true
        continue
      }
      this.dropDependents(one, this.remove(one))
      one.save.onDropped('undone')
      // The question was about changes held, and there are none.
      if (this.items.length === 0) this.asking = false
      this.publish()
    }
    return true
  }

  /** Drops those of [later] built on [item], and on those in turn, newest first; answers how many. */
  private dropDependents(item: Item, later: readonly Item[]): number {
    const gone = [item]
    for (const other of later) {
      if (gone.some((g) => other.save.dependsOn?.(g.save))) gone.push(other)
    }
    this.entries = this.entries.filter((e) => !gone.some((g) => g === e))
    for (const other of gone.slice(1).reverse()) other.save.onDropped('depended')
    return gone.length - 1
  }

  // ── Stopping, and the desk coming back ──────────────────────────────────────────────────────────

  private stop(): void {
    this.stopped = true
    this.recovery++
    for (const giveUp of [...this.requests]) giveUp()
    const waiting = this.entries.filter((e): e is Task => !isChange(e))
    this.entries = this.items
    for (const task of waiting) task.drop()
    this.scheduleRetry()
  }

  private scheduleRetry(): void {
    if (this.retryTimer != null) clearTimeout(this.retryTimer)
    this.retryTimer = setTimeout(() => {
      this.retryTimer = null
      if (this.stopped && this.online) this.recover()
    }, RETRY_EVERY_MS)
  }

  /** Asks the desk what became of the change it never answered, then goes on, or asks to. */
  private recover(): void {
    const run = ++this.recovery
    if (this.retryTimer != null) clearTimeout(this.retryTimer)
    this.retryTimer = null
    // A send still open is given up on: its id says whether it landed.
    this.sending?.abort.abort()
    this.sending = null
    void this.reach(run).then((reached) => {
      if (run !== this.recovery) return
      if (!reached) this.scheduleRetry()
      this.publish()
      this.pump()
    })
  }

  private async reach(run: number): Promise<boolean> {
    const live = () => run === this.recovery
    let unclear = false
    const { head } = this
    if (head != null) {
      const state = await this.ask(head)
      if (!live() || state == null) return false
      const rereads = [...new Set(this.items.map((i) => i.save.reread))].filter((r) => r != null)
      const read = await withLimit(() => Promise.all(rereads.map((r) => r())).then(() => true), null, () => false)
      if (!live() || !read) return false
      if (state === 'SAVED') {
        // The same id again brings back the answer that was lost.
        const outcome = await this.attempt(head)
        if (!live() || outcome == null || outcome.kind === 'silent') return false
        // Saved, whatever it answers now: a clear point may have taken the id since.
        this.confirm(head, outcome.kind === 'saved' ? outcome.answer : null)
      } else if (this.head === head) {
        let found: Comparison | null = 'unsaved'
        // `UNSAVED` is of the last id alone, and an earlier one may have saved it.
        if (head.unsure || (state === 'UNKNOWN' && head.sentAt != null)) {
          found = head.save.compare == null ? 'unclear' : await withLimit(async () => head.save.compare!(), null, () => null)
        }
        if (!live() || found == null) return false
        if (found === 'saved') this.confirm(head, null)
        else {
          // The last id's request may still be on its way, and is refused when it gets there.
          head.id = this.newId()
          unclear = found === 'unclear'
          head.unsure = unclear
          if (!unclear) {
            // Never saved, so it is as if never sent, and a waiting undo of it has nothing to undo.
            head.sentAt = null
            if (head.undone) this.undoItem(head)
          }
        }
      }
    }
    this.stopped = false
    const oldest = this.head
    if (oldest == null) return true
    if (unclear || this.now() - oldest.madeAt > RESUME_WITHIN_MS) this.asking = true
    else this.dropUnfit()
    return true
  }

  private ask(item: Item): Promise<ChangeState | null> {
    const abort = new AbortController()
    const age = this.now() - (item.sentAt ?? item.madeAt)
    return withLimit<ChangeState | null>(() => item.save.stateOf(item.id, age, abort.signal), abort, () => null)
  }

  /** Refuses each held change the desk's state no longer has room for. */
  private dropUnfit(): void {
    for (const item of [...this.items]) {
      if (!this.items.includes(item)) continue
      const reason = item.save.unfit?.() ?? null
      if (reason != null) this.settle(item, { kind: 'refused', reason })
    }
  }

  // ── What the views see ──────────────────────────────────────────────────────────────────────────

  private publish(): void {
    if (this.behindTimer != null) clearTimeout(this.behindTimer)
    this.behindTimer = null
    const { items } = this
    const phase = this.phase(items)
    const paused = phase === 'full' || phase === 'stopped' || phase === 'ask'
    if (phase === 'saving') {
      const left = BEHIND_AFTER_MS - (this.now() - items[0].madeAt)
      this.behindTimer = setTimeout(() => this.publish(), Math.max(1, left))
    }
    const { state } = this
    const count = items.length
    const unsure = (phase === 'ask' && items[0]?.unsure) || undefined
    if (state.phase !== phase || state.count !== count || state.paused !== paused || state.unsure !== unsure) this.state = { phase, count, paused, unsure }
    for (const fn of [...this.listeners]) fn()
  }

  private phase(items: readonly Item[]): SavePhase {
    if (this.stopped || !this.online) return 'stopped'
    if (this.asking) return 'ask'
    if (items.length === 0) return 'idle'
    if (items.length >= MOST_WAITING) return 'full'
    return this.now() - items[0].madeAt >= BEHIND_AFTER_MS ? 'behind' : 'saving'
  }
}

function isChange(entry: Item | Task): entry is Item {
  return 'save' in entry
}

/** [run]'s answer, or [otherwise]'s when it fails or takes past the time limit, which aborts [abort]. */
function withLimit<T>(run: () => Promise<T>, abort: AbortController | null, otherwise: () => T): Promise<T> {
  return new Promise((resolve) => {
    const timer = setTimeout(() => {
      resolve(otherwise())
      abort?.abort()
    }, NO_ANSWER_AFTER_MS)
    run().then(
      (value) => {
        clearTimeout(timer)
        resolve(value)
      },
      () => {
        clearTimeout(timer)
        resolve(otherwise())
      },
    )
  })
}

/** An id for `X-Change-Id` or `X-Change-Gesture`. Not `crypto.randomUUID`, which a desk opened over plain HTTP has not got. */
export function newChangeId(): string {
  const bytes = crypto.getRandomValues(new Uint8Array(12))
  return Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('')
}

/** What one state says, as every view words it. */
export function saveWords({ phase, count, unsure }: SaveState): string | null {
  const changes = `${count} change${count === 1 ? '' : 's'}`
  switch (phase) {
    case 'idle':
    case 'saving':
      return null
    case 'behind':
      return `Saving ${changes}`
    case 'full':
      return `Saving is behind: ${changes} waiting.`
    case 'stopped':
      return count === 0 ? 'The desk is not answering.' : `${changes} not saved. The desk is not answering.`
    case 'ask':
      return unsure ? `${changes} may not be saved` : `${changes} not saved`
  }
}

/** This window's one queue: one desk to save to, so one order and one pause. */
export const saveQueue = new SaveQueue()
