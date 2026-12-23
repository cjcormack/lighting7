import type { CueTarget } from '@/api/cuesApi'

/** The rig as a press reads it: a group's members, a fixture's cells, a cell's parent. */
export interface CoverageRig {
  members: (group: string) => readonly string[] | undefined
  cellsOf: (fixture: string) => readonly string[] | undefined
  parentOf: (key: string) => string | undefined
}

const fixture = (key: string): CueTarget => ({ type: 'fixture', key })

export function targetKeyOf(target: CueTarget): string {
  return `${target.type}:${target.key}`
}

export function distinctTargets(targets: readonly CueTarget[]): CueTarget[] {
  const seen = new Set<string>()
  return targets.filter((t) => !seen.has(targetKeyOf(t)) && seen.add(targetKeyOf(t)))
}

/**
 * Which heads a layer's targets reach, by the desk's rules (`fx/TargetCoverage.kt`): the two are held
 * to one list of cases, `src/test/resources/stackTimeline/edits.fixture.json`.
 */
export class Coverage {
  constructor(private readonly rig: CoverageRig) {}

  /** [targets] with each group replaced by its whole-fixture members; a group with none stands for itself. */
  expand(targets: readonly CueTarget[]): CueTarget[] {
    return targets.flatMap((target) => {
      if (target.type !== 'group') return [target]
      const members = (this.rig.members(target.key) ?? []).filter((key) => this.rig.parentOf(key) == null)
      return members.length === 0 ? [target] : members.map(fixture)
    })
  }

  /** [targets] expanded, as the set [covers] reads. */
  headSet(targets: readonly CueTarget[]): Set<string> {
    return new Set(this.expand(targets).map(targetKeyOf))
  }

  /** Whether [held] has [pressed], or has the parent of the cell it is — never a parent by its cells. */
  covers(held: ReadonlySet<string>, pressed: CueTarget): boolean {
    if (held.has(targetKeyOf(pressed))) return true
    const parent = pressed.type === 'fixture' ? this.rig.parentOf(pressed.key) : undefined
    return parent != null && held.has(targetKeyOf(fixture(parent)))
  }

  cells(target: CueTarget): CueTarget[] {
    return target.type === 'fixture' ? (this.rig.cellsOf(target.key) ?? []).map(fixture) : []
  }

  /**
   * [held] without the heads [pressed] names: the same array when it names none. A group partly named
   * is rewritten as its other members, and a fixture some of whose cells are named as its other cells.
   */
  narrow(held: readonly CueTarget[], pressed: ReadonlySet<string>): readonly CueTarget[] {
    if (held.length === 0 || pressed.size === 0) return held
    let changed = false
    const remaining = held.flatMap((entry) => {
      const expanded = this.expand([entry])
      let touched = false
      const kept = expanded.flatMap((head) => {
        if (this.covers(pressed, head)) {
          touched = true
          return []
        }
        const cells = this.cells(head)
        if (!cells.some((cell) => pressed.has(targetKeyOf(cell)))) return [head]
        touched = true
        return cells.filter((cell) => !pressed.has(targetKeyOf(cell)))
      })
      if (!touched) return [entry]
      changed = true
      return kept
    })
    return changed ? distinctTargets(remaining) : held
  }

  /** Whether every head of [target] is among [heads]. */
  within(target: CueTarget, heads: ReadonlySet<string>): boolean {
    return this.expand([target]).every((head) => this.covers(heads, head))
  }

  /** The fixture and cell keys [targets] reach, each once. */
  keysOf(targets: readonly CueTarget[]): string[] {
    return [...new Set(this.expand(targets).map((t) => t.key))]
  }
}
