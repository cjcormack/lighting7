/**
 * One programmer step for a gesture that writes many cells (`docs/lighting-composition-model.md`
 * §"Programmer history"). While [inHistoryStep] runs, every programmer write frame carries the step's key
 * and label, and the desk folds frames sharing a key into one step, as it folds a fader's drag.
 * A REST write joins it by sending [HISTORY_STEP_HEADER].
 */
export interface HistoryStep {
  key: string
  label: string
}

export const HISTORY_STEP_HEADER = 'X-History-Step'

let current: HistoryStep | null = null

/** The step the running gesture's writes belong to, or null outside one. */
export function currentHistoryStep(): HistoryStep | null {
  return current
}

/** A REST write's headers that put it in [step]; none outside one. */
export function historyStepHeaders(step: HistoryStep | undefined): { headers?: Record<string, string> } {
  return step ? { headers: { [HISTORY_STEP_HEADER]: `${step.key};${encodeURIComponent(step.label)}` } } : {}
}

/** Run [write] synchronously with its programmer frames folded into [step]. */
export function inHistoryStep<T>(step: HistoryStep, write: () => T): T {
  const outer = current
  current = step
  try {
    return write()
  } finally {
    current = outer
  }
}

/**
 * A short key naming [parts]: the same cells give the same key, so a drag's repeated batches fold
 * into one step, and the key stays small however many cells there are.
 */
export function historyStepKey(kind: string, parts: readonly string[]): string {
  let hash = 0x811c9dc5
  for (const part of [...parts].sort()) {
    for (let i = 0; i < part.length; i++) hash = Math.imul(hash ^ part.charCodeAt(i), 0x01000193)
    hash = Math.imul(hash ^ 0x1f, 0x01000193)
  }
  return `${kind}|${parts.length}|${(hash >>> 0).toString(36)}`
}
