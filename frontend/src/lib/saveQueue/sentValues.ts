import { SaveDropped } from './saveQueue'
import { writesAnswered } from './writeOrder'

/** A cue's number or follow in one place, by name. */
export function entryField(projectId: number, entryId: number | null | undefined, field: 'number' | 'follow'): string {
  return `${projectId}|entry ${entryId}|${field}`
}

/** One value sent, and still on its way or saved since the desk's own word of it. */
export interface SentEntry {
  value: unknown
  /** Once saved, the writes a read must hold to have it (`writeOrder.ts`). */
  savedAt?: number
}

interface Field {
  /** On their way, oldest first. */
  sending: SentEntry[]
  /** The last to be saved. */
  saved: SentEntry | null
  /** The last to end, where the desk refused it. */
  refused: SentEntry | null
  readers: Set<() => void>
}

/**
 * What this window has sent of each field and whole list it edits, by the field's name. Held here and
 * not in the control: one that is drawn again, or a second one of the same field, reads what is on its
 * way rather than the stored value behind it. A save taken back or refused takes only its own value out.
 */
class SentValues {
  private readonly fields = new Map<string, Field>()

  private open(name: string): Field {
    let field = this.fields.get(name)
    if (field == null) {
      field = { sending: [], saved: null, refused: null, readers: new Set() }
      this.fields.set(name, field)
    }
    return field
  }

  /** A saved value is kept with nobody reading it: a control drawn again may be given a read older than it. */
  private closeUnused(name: string, field: Field): void {
    if (field.readers.size === 0 && field.sending.length === 0 && field.saved == null && this.fields.get(name) === field) this.fields.delete(name)
  }

  subscribe(name: string, reader: () => void): () => void {
    const field = this.open(name)
    field.readers.add(reader)
    return () => {
      field.readers.delete(reader)
      this.closeUnused(name, field)
    }
  }

  saved(name: string): SentEntry | null {
    return this.fields.get(name)?.saved ?? null
  }

  newest(name: string): SentEntry | null {
    const field = this.fields.get(name)
    return field?.sending.at(-1) ?? field?.saved ?? null
  }

  refused(name: string): SentEntry | null {
    return this.fields.get(name)?.refused ?? null
  }

  /** Notes [value] as sent until [saving] ends; [holds] reads what the field came to hold from its answer. */
  send<A>(name: string, value: unknown, saving: Promise<A>, holds?: (answer: A) => unknown): void {
    const field = this.open(name)
    const entry: SentEntry = { value }
    field.sending.push(entry)
    field.refused = null
    const ended = () => {
      field.sending = field.sending.filter((e) => e !== entry)
      this.tell(field)
      this.closeUnused(name, field)
    }
    saving.then(
      (answer) => {
        const held = holds?.(answer)
        if (held !== undefined) entry.value = held
        entry.savedAt = writesAnswered()
        field.saved = entry
        ended()
      },
      (error: unknown) => {
        if (!(error instanceof SaveDropped)) field.refused = entry
        ended()
      },
    )
    this.tell(field)
  }

  /** Notes [value] as what a write other than a [send] has just left the field holding. */
  landed(name: string, value: unknown): void {
    const field = this.open(name)
    field.saved = { value, savedAt: writesAnswered() }
    this.tell(field)
  }

  /** The stored value is the field's again: an undo or redo may have put it back from under a save. */
  forgetSaved(name: string): void {
    const field = this.fields.get(name)
    if (field?.saved == null) return
    field.saved = null
    this.tell(field)
  }

  /** Forgets everything, telling nobody: for tests, which share the window's one set. */
  reset(): void {
    this.fields.clear()
  }

  private tell(field: Field): void {
    for (const reader of [...field.readers]) reader()
  }
}

export const sentValues = new SentValues()
