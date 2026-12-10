import { requestSpeedMasterBeat, subscribeToSpeedMasterBeat } from '../store/speedMasters'

const FLASH_MS = 80

type BeatListener = (lit: boolean) => void

const clocks = new Map<string | null, BeatClock>()

/**
 * One master's beat, shared by every `BeatIndicator` that beats for it: one local interval, one
 * server subscription, however many dots are mounted, so a master costs the same whether one
 * layout arm of the speed-master block shows its dot or all of them are mounted.
 *
 * Server frames are throttled (one every 16 beats), so the clock free-runs on a local interval
 * between them and uses each frame to re-align. Until the first frame it is unsynced — "not
 * synced" is shown rather than guessed. A tempo change is not drift and cannot wait for the next
 * frame: [retune] re-spaces the grid from the live BPM the moment it moves.
 *
 * Active while anything reads its sync state ([subscribeSync]); the last reader stops it and
 * drops it from [beatClockFor]'s map.
 */
class BeatClock {
  private synced = false
  private lit = false
  private readonly syncListeners = new Set<() => void>()
  private readonly beatListeners = new Set<BeatListener>()
  private subscription: { unsubscribe(): void } | null = null
  private interval: ReturnType<typeof setInterval> | null = null
  // The gap between a retune and the first flash on the new grid — see [retune].
  private reseedTimeout: ReturnType<typeof setTimeout> | null = null
  private flashTimeout: ReturnType<typeof setTimeout> | null = null
  // The grid: when the beat in progress began, and how long a beat is. A flash moves the anchor
  // to each beat; a retune moves it to hold the fraction already travelled.
  private anchor = 0
  private period = 0
  private lastFlash = 0
  private liveBpm: number | null = null

  constructor(private readonly master: string | null) {}

  readonly isSynced = (): boolean => this.synced

  readonly subscribeSync = (listener: () => void): (() => void) => {
    this.syncListeners.add(listener)
    if (this.syncListeners.size === 1) this.start()
    return () => {
      this.syncListeners.delete(listener)
      if (this.syncListeners.size === 0) this.stop()
    }
  }

  /** Every flash on and off, beginning with the state now. */
  subscribeBeat(listener: BeatListener): () => void {
    this.beatListeners.add(listener)
    listener(this.lit)
    return () => {
      this.beatListeners.delete(listener)
    }
  }

  /**
   * Re-space the grid without moving it, keeping the fraction of a beat already travelled. A
   * live-BPM push lands off the beat, so re-anchoring there would shift the grid; and a fixed
   * `lastFlash + period` deadline can recede faster than time on a downward drag and never fire.
   */
  retune(bpm: number | null): void {
    if (bpm == null || bpm === this.liveBpm) return
    this.liveBpm = bpm
    if (this.synced) this.respace(bpm)
  }

  private respace(bpm: number): void {
    const period = 60000 / bpm
    const travelled = this.period > 0 ? Math.min((Date.now() - this.anchor) / this.period, 1) : 1
    this.anchor = Date.now() - period * travelled
    this.runGrid(period, period * (1 - travelled))
  }

  private start(): void {
    if (!clocks.has(this.master)) clocks.set(this.master, this)
    this.subscription = subscribeToSpeedMasterBeat(this.master, (beat) => this.onServerBeat(beat.bpm))
    document.addEventListener('visibilitychange', this.onVisibilityChange)
  }

  private stop(): void {
    this.subscription?.unsubscribe()
    this.subscription = null
    document.removeEventListener('visibilitychange', this.onVisibilityChange)
    this.setSynced(false)
    if (clocks.get(this.master) === this) clocks.delete(this.master)
  }

  /** Every server frame lands on a real beat boundary: re-align there. */
  private onServerBeat(bpm: number): void {
    const wasSynced = this.synced
    this.setSynced(true)
    // Unless the local grid just flashed for this beat.
    if (!wasSynced || Date.now() - this.lastFlash > 60000 / bpm / 2) this.flash()
    const period = 60000 / bpm
    this.runGrid(period, period)
    if (!wasSynced && this.liveBpm != null && this.liveBpm !== bpm) this.respace(this.liveBpm)
  }

  // The interval drifted while the tab was hidden, so drop to unsynced and ask for a frame now
  // rather than wait out the throttle (up to 16 beats, ~48 s at the 20 BPM floor).
  private readonly onVisibilityChange = (): void => {
    if (document.visibilityState !== 'visible') return
    this.setSynced(false)
    requestSpeedMasterBeat(this.master)
  }

  private setSynced(synced: boolean): void {
    if (this.synced === synced) return
    this.synced = synced
    if (!synced) {
      this.stopGrid()
      if (this.flashTimeout) clearTimeout(this.flashTimeout)
      this.flashTimeout = null
      this.emit(false)
    }
    this.syncListeners.forEach((listener) => listener())
  }

  private flash(): void {
    this.lastFlash = Date.now()
    this.anchor = this.lastFlash
    this.emit(true)
    if (this.flashTimeout) clearTimeout(this.flashTimeout)
    this.flashTimeout = setTimeout(() => {
      this.flashTimeout = null
      this.emit(false)
    }, FLASH_MS)
  }

  private emit(lit: boolean): void {
    this.lit = lit
    this.beatListeners.forEach((listener) => listener(lit))
  }

  /** A grid of [period] ms whose first beat lands [firstFlashInMs] from now. */
  private runGrid(period: number, firstFlashInMs: number): void {
    this.stopGrid()
    this.period = period
    const begin = () => {
      this.reseedTimeout = null
      this.flash()
      this.interval = setInterval(() => this.flash(), period)
    }
    if (firstFlashInMs <= 0) begin()
    else this.reseedTimeout = setTimeout(begin, firstFlashInMs)
  }

  private stopGrid(): void {
    if (this.interval) clearInterval(this.interval)
    this.interval = null
    if (this.reseedTimeout) clearTimeout(this.reseedTimeout)
    this.reseedTimeout = null
  }
}


/** The one clock for [master] (null → master 1, by the write-side convention). */
export function beatClockFor(master: string | null): BeatClock {
  let clock = clocks.get(master)
  if (!clock) {
    clock = new BeatClock(master)
    clocks.set(master, clock)
  }
  return clock
}
