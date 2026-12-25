import type { ChangedRecord, RecordsChanged } from '../api/recordsWsApi'
import { lightingApi } from '../api/lightingApi'
import { ownChanges } from '../lib/saveQueue/ownChanges'
import { store } from './index'
import { projectsApi } from './projects'
import { restApi, SHOW_RECORD_TAGS } from './restApi'
import type { RestTagType } from './restApi'
import { refreshCues, type RefreshOptions } from './stackCues'

type Tag = RestTagType | { type: RestTagType; id: number }

/** What a message makes this window read again: by tag, and cue by cue. */
export interface ToRead {
  tags: Tag[]
  cues: Map<number, RefreshOptions>
}

/** A cue's own rows: each says which cue it is on. */
const ON_A_CUE = new Set(['cueLayers', 'cueAdHocFx', 'cueAttributeAssignments', 'cueTriggers'])

/** An entry's fields that say something of its cue's place, and not which place it is. */
const ENTRY_SETTINGS = new Set(['cueNumber', 'autoAdvance', 'autoAdvanceDelayMs'])

/** A stack's fields that the reads of its cues hold: its name and place, and the set they track. */
const IN_A_CUE = ['name', 'sortOrder', 'scenery']

/** A Look or palette's contents, whose cues the desk names itself (`cuesRecomposed`). */
const CONTENTS = new Set(['rows', 'fx'])

const only = (record: ChangedRecord, fields: ReadonlySet<string>) =>
  record.change === 'changed' && record.fields.length > 0 && record.fields.every((f) => fields.has(f))

/**
 * What named records move. A kind not here is followed through its own message: the patch, groups,
 * scene, book, busk, scripts, speed masters and surfaces.
 */
export function toRead(records: readonly ChangedRecord[]): ToRead {
  const tags = new Map<string, Tag>()
  const cues = new Map<number, RefreshOptions>()
  const tag = (...wanted: Tag[]) => {
    for (const t of wanted) tags.set(typeof t === 'string' ? t : `${t.type}|${t.id}`, t)
  }
  const gone = new Set(records.flatMap((r) => (r.folder === 'cues' && r.change === 'removed' ? [r.id] : [])))
  const cue = (id: number | null, options: RefreshOptions = {}) => {
    if (id == null) return tag('Cue', 'CueStackRows', 'CueRows')
    if (gone.has(id)) return
    tag('CueRows')
    cues.set(id, { ...cues.get(id), ...options })
  }

  for (const record of records) {
    const { folder, id, change, fields } = record
    if (ON_A_CUE.has(folder)) {
      cue(record.cueId)
      continue
    }
    switch (folder) {
      case 'cues':
        if (change === 'changed') {
          const scenery = fields.length === 0 || fields.includes('scenery')
          // What moves an element names a cue by its number, or its name.
          if (scenery || fields.includes('name')) tag('ElementScenery')
          cue(id, scenery ? { scenery } : {})
        } else tag('CueRows', 'ElementScenery', { type: 'CueDetail', id })
        break
      case 'cueStackEntries':
        if (only(record, ENTRY_SETTINGS) && fields.includes('cueNumber')) {
          // The auto numbers after a typed one move with it, and no record says so.
          tag('CueStackRows', 'CueRows', 'CuePlaces', 'CueDetail', 'ElementScenery')
        } else if (only(record, ENTRY_SETTINGS) && record.cueId != null) {
          cue(record.cueId)
          // An entry's settings are its place's, which no read of the cue alone answers.
          tag('CuePlaces', { type: 'CueDetail', id: record.cueId })
          cues.set(record.cueId, { ...cues.get(record.cueId), detail: false })
        } else {
          tag('CueStackList', 'CueRows')
          if (record.cueId != null) tag({ type: 'CueDetail', id: record.cueId })
        }
        break
      case 'cueStacks':
        tag('CueStackList')
        if (change !== 'changed' || fields.length === 0 || IN_A_CUE.some((f) => fields.includes(f))) tag('CueRows')
        if (fields.includes('scenery')) tag('CueDetail')
        break
      case 'looks':
      case 'palettes': {
        const look = folder === 'looks'
        if (look) tag({ type: 'Look', id })
        if (look && change === 'added') tag('ElementScenery')
        if (only(record, CONTENTS) || change === 'added') tag(look ? 'LookRows' : 'PaletteRows')
        else tag(look ? 'LookList' : 'PaletteList', 'Cue', 'CueList')
        break
      }
      case 'cueSlots':
        tag('CueSlotList', 'CueRows')
        break
    }
  }
  // A list read again whole has these cues in it.
  if (tags.has('CueStackList')) {
    for (const [id, { detail = true }] of cues) if (detail) tag({ type: 'CueDetail', id })
    cues.clear()
  }
  return { tags: [...tags.values()], cues }
}

/** Whether [message] changed a Look or palette's contents in a project the desk does not have open, where an undo names no cues. */
function movesUnnamedCues({ projectId, records }: RecordsChanged): boolean {
  const current = projectsApi.endpoints.currentProject.select()(store.getState()).data?.id
  return current != null && projectId !== current && records.some((r) => (r.folder === 'looks' || r.folder === 'palettes') && only(r, CONTENTS))
}

function read(message: RecordsChanged): void {
  if (message.everything) {
    store.dispatch(restApi.util.invalidateTags([...SHOW_RECORD_TAGS]))
    return
  }
  const { tags, cues } = toRead(message.records)
  if (movesUnnamedCues(message)) tags.push('Cue')
  const own = message.changeId != null && ownChanges.readsItsCue(message.changeId)
  const wanted = own ? tags.filter((t) => typeof t === 'string' || t.type !== 'CueDetail') : tags
  if (wanted.length > 0) store.dispatch(restApi.util.invalidateTags(wanted))
  for (const [id, options] of cues) refreshCues([id], own ? { ...options, detail: false } : options)
}

/**
 * Follows the desk's stored records (`docs/websocket-engineering.md` §"Changed records"). Called from
 * `main.tsx`, not on import: the slices it reaches are imported from the earliest render path.
 */
export function startRecordsBridge(): void {
  lightingApi.records.subscribe((message) => {
    if (message.changeId == null) read(message)
    else ownChanges.hear(message.changeId, () => read(message))
  })
  // A Look or palette's contents moved what these cues compose to, and none of their own records.
  lightingApi.cues.subscribeRecomposed((cueIds) => refreshCues(cueIds, { rows: false }))
}
