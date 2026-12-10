/**
 * Session Replay held off while the show runs (`lib/sentry.ts` drives it). Replay records every DOM
 * mutation, which on the desk's own PC is CPU the show needs, so a recording replay is stopped when
 * the show starts and resumed in the same mode when it stops; one that arrives mid-show is added
 * only once the show stops. Kept apart from `lib/sentry.ts` so a test can drive it.
 * See `docs/observability-engineering.md` §"The browser".
 */

/** The part of the SDK's replay integration this needs. */
export interface PausableReplay {
  getRecordingMode(): 'session' | 'buffer' | undefined
  stop(options?: { flush?: boolean }): Promise<void>
  start(): void
  startBuffering(): void
}

export class ReplayShowPause<R extends PausableReplay> {
  private replay: R | null = null
  private added = false
  /** Telemetry was turned off after [replay] was added: the SDK allows no second, so it stays off. */
  private retired = false
  private enabled = false
  private showRunning = false
  private pausedMode: 'session' | 'buffer' | null = null
  /** A pause's stop, still flushing: a resume waits for it, or the stop would clear the new session. */
  private stopping: Promise<void> | null = null

  constructor(private readonly add: (replay: R) => void) {}

  /**
   * Telemetry is on. Replay records for its client, using the page's one replay, which [create]
   * makes the first time; one made earlier and never added joins this client.
   */
  enable(create: () => R): void {
    this.replay ??= create()
    this.enabled = true
    this.apply()
  }

  /** Telemetry is off, which withdraws consent: an added replay stops without flushing. */
  disable(): void {
    this.enabled = false
    this.pausedMode = null
    if (!this.added || this.retired || this.replay == null) return
    this.retired = true
    void this.replay.stop({ flush: false })
  }

  setShowRunning(running: boolean): void {
    if (running === this.showRunning) return
    this.showRunning = running
    this.apply()
  }

  private apply(): void {
    const replay = this.replay
    if (!this.enabled || this.retired || replay == null) return
    if (!this.added) {
      if (this.showRunning) return
      this.added = true
      this.add(replay)
      return
    }
    if (this.stopping) return
    if (this.showRunning && this.pausedMode == null) {
      const mode = replay.getRecordingMode()
      if (mode == null) return
      this.pausedMode = mode
      const stopping: Promise<void> = replay
        .stop()
        .catch(() => undefined)
        .then(() => {
          if (this.stopping !== stopping) return
          this.stopping = null
          this.apply()
        })
      this.stopping = stopping
    } else if (!this.showRunning && this.pausedMode != null) {
      const mode = this.pausedMode
      this.pausedMode = null
      if (mode === 'session') replay.start()
      else replay.startBuffering()
    }
  }
}
