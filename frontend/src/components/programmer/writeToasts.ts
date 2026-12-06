import { toast } from 'sonner'
import type {
  IncludeResponse,
  RecordLookResponse,
  RecordResponse,
  UpdateResponse,
} from '@/store/programmerOps'
import { describeSkips } from './maskPicker'
import { describeSceneryWrite } from './RecordSceneryRow'
import { describeTempoWrite } from '@/lib/heldTempo'

/**
 * What a programmer write landed, said as a toast once its sheet has closed: Record, Record look,
 * Include and Update all close on success. Reported rather than assumed — a silent Record reads as
 * "everything went in", which is exactly the impression the old lossy snapshot gave — and amber
 * whenever the desk skipped something or warned.
 */
export interface WriteNote {
  title: string
  description?: string
  warn: boolean
}

/** A warning stays long enough to read with the sheet gone — the Sync toasts' precedent. */
const WARNING_DURATION_MS = 10_000

/** [action] is the toast's Undo, taking the write back from the history (undo plan §4.4). */
export function announceWrite(note: WriteNote, action?: { label: string; onClick: () => void }) {
  if (note.warn) toast.warning(note.title, { description: note.description, duration: WARNING_DURATION_MS, action })
  else toast.success(note.title, { description: note.description, action })
}

export function plural(n: number, noun: string): string {
  return `${n} ${noun}${n === 1 ? '' : 's'}`
}

function joined(parts: readonly (string | null | undefined)[], separator: string): string | undefined {
  const kept = parts.filter((part): part is string => part != null && part !== '')
  return kept.length > 0 ? kept.join(separator) : undefined
}

export function recordNote(result: RecordResponse): WriteNote {
  const preserved = result.preserved
  const notes: string[] = []
  if (result.groupRowsEmitted > 0) notes.push(plural(result.groupRowsEmitted, 'group row'))
  if ((result.layersWritten ?? 0) > 0) notes.push(plural(result.layersWritten ?? 0, 'layer'))
  if (result.fxWritten > 0) notes.push(`${result.fxWritten} FX`)
  notes.push(...describeSceneryWrite(result.sceneryWritten, result.sceneryRemoved, result.sceneryAlreadyTracked))
  notes.push(...describeTempoWrite(result.tempoWritten, result.tempoRemoved))
  const triggersKept = preserved.triggers ?? 0
  // One sentence for both kinds of timed child: what the operator needs to know is that a timed
  // thing was preserved rather than dropped, not which shape it had.
  const timedKept = (preserved.timedLayers ?? 0) + (preserved.timedAdHocFx ?? 0)
  const outOfMaskKept = preserved.outOfMaskAssignments ?? 0
  const outOfScopeKept = preserved.outOfScopeAssignments ?? 0
  if (triggersKept > 0) notes.push(`${triggersKept} trigger(s) kept`)
  if (timedKept > 0) notes.push(`${timedKept} timed FX kept`)
  if (outOfMaskKept > 0) notes.push(`${outOfMaskKept} out-of-mask row(s) kept`)
  if (outOfScopeKept > 0) notes.push(`${outOfScopeKept} out-of-selection row(s) kept`)
  if (result.republishedLive) notes.push('the live cue was republished')

  const skipNote = describeSkips(result.skipped ?? [])
  return {
    title:
      `${result.created ? 'Created' : 'Updated'} “${result.cue.name}” — ` +
      `${plural(result.assignmentsWritten, 'value')} written` +
      (result.assignmentsRemoved > 0 ? `, ${result.assignmentsRemoved} removed` : '') +
      '.',
    description: joined([joined(notes, ' · '), skipNote, ...result.warnings], ' — '),
    warn: skipNote != null || result.warnings.length > 0,
  }
}

/** A Look used here as a layer (`asLayer`) says so in the title, and what left Local under it. */
export function recordLookNote(result: RecordLookResponse): WriteNote {
  const layered = result.layerId != null
  const notes: string[] = []
  if (layered && (result.keysReleased ?? 0) > 0) {
    notes.push(`${plural(result.keysReleased ?? 0, 'value')} moved from your values into the layer`)
  }
  if (result.groupRowsEmitted > 0) notes.push(plural(result.groupRowsEmitted, 'group row'))
  if (result.programmerKeysRefreshed > 0) {
    notes.push(`${result.programmerKeysRefreshed} live programmer value(s) re-resolved`)
  }
  notes.push(...describeSceneryWrite(result.sceneryWritten, result.sceneryRemoved))
  if (result.cuesRepublished.length > 0) {
    notes.push(`${result.cuesRepublished.length} live cue(s) moved with it`)
  }

  const skipNote = describeSkips(result.skipped ?? [])
  return {
    title:
      `${result.created ? 'Created' : 'Updated'} “${result.look.name}” — ` +
      `${plural(result.rowsWritten, 'row')} written` +
      (result.rowsRemoved > 0 ? `, ${result.rowsRemoved} removed` : '') +
      (result.fxWritten ? `, ${result.fxWritten} FX moved in` : '') +
      (layered ? ', on here as a layer' : '') +
      '.',
    description: joined([joined(notes, ' · '), skipNote, ...(result.warnings ?? [])], ' — '),
    warn: skipNote != null || (result.warnings ?? []).length > 0,
  }
}

/**
 * Include's own warnings are toasted by `useInclude` as they arrive, so they are not repeated here.
 * The scenery clause is there so a cue that only moves scenery does not read as nothing included.
 */
export function includeNote(result: IncludeResponse): WriteNote {
  const scenery = result.sceneryIncluded ?? 0
  const tempo = result.tempoIncluded ?? 0
  const timedSkipped = result.fxTimedSkipped ?? 0
  const skipNote = describeSkips(result.skipped ?? [])
  return {
    title:
      `Included “${result.name}” — ${plural(result.entriesWritten, 'value')}` +
      (result.fxSpawned > 0 ? `, ${result.fxSpawned} FX` : '') +
      (scenery > 0 ? `, ${plural(scenery, 'scenery change')}` : '') +
      (tempo > 0 ? `, ${plural(tempo, 'tempo')}` : '') +
      '.',
    description: joined(
      [
        result.fxAlreadyRunning > 0 ? `${result.fxAlreadyRunning} FX already running on stage.` : null,
        timedSkipped > 0 ? `${timedSkipped} timed FX not included.` : null,
        skipNote,
      ],
      ' ',
    ),
    warn: skipNote != null || timedSkipped > 0,
  }
}

/**
 * One line per cue written and one for a Look, which writes rows rather than assignments and moves
 * every cue layering it — that second number is the rest of the show changing, the payoff of a
 * Look being a reference at all. Only Mode B's checklist writes several, all of them cues, so then
 * the count is the title and the lines the body.
 */
export function updateNote(result: UpdateResponse): WriteNote {
  const skipNote = describeSkips(result.skipped ?? [])
  if (!result.applied) {
    const name = result.lookResult?.lookName
    return {
      title: `Nothing written${name ? ` to “${name}”` : ''}.`,
      description: joined([skipNote, ...result.warnings], ' — '),
      warn: skipNote != null || result.warnings.length > 0,
    }
  }
  const lines = result.results.map(
    (r) =>
      `Updated “${r.cueName}” — ${plural(r.assignmentsWritten, 'value')} written` +
      (r.assignmentsRemoved ? `, ${r.assignmentsRemoved} removed` : '') +
      (r.layersWritten ? `, ${plural(r.layersWritten, 'layer')}` : '') +
      (r.fxWritten ? `, ${r.fxWritten} FX` : '') +
      (r.sceneryWritten ? `, ${plural(r.sceneryWritten, 'scenery change')}` : '') +
      (r.tempoWritten ? `, ${plural(r.tempoWritten, 'tempo')}` : '') +
      (r.republishedLive ? ' (live cue republished)' : '') +
      '.',
  )
  const look = result.lookResult
  if (look) {
    lines.push(
      `Updated “${look.lookName}” — ${plural(look.rowsWritten, 'row')} written` +
        (look.rowsRemoved ? `, ${look.rowsRemoved} removed` : '') +
        (look.fxWritten ? `, ${look.fxWritten} FX` : '') +
        (look.sceneryWritten ? `, ${plural(look.sceneryWritten, 'scenery change')}` : '') +
        (look.cuesRepublished.length > 0 ? `, ${look.cuesRepublished.length} live cue(s) moved with it` : '') +
        '.',
    )
  }
  const single = lines.length <= 1
  return {
    title: single ? (lines[0] ?? 'Updated.') : `Updated ${plural(lines.length, 'cue')}.`,
    description: joined([single ? undefined : lines.join(' '), skipNote, ...result.warnings], ' — '),
    warn: skipNote != null || result.warnings.length > 0,
  }
}
