import type { LookDetails, LookInput, LookSummary } from '@/api/looksApi'
import type { PaletteInput, PaletteSummary } from '@/api/palettesApi'
import { isVenueOwned, type FacetWriteResponse, type FixturePatch, type PatchGroup, type PatchGroupDetail, type UpdatePatchGroupRequest } from '@/api/patchApi'
import type { ProjectScriptDetail } from '@/api/projectApi'
import type { SpeedMaster, UpdateSpeedMasterRequest } from '@/api/speedMastersApi'
import { placeInOrder } from '@/lib/memberOrder'
import { setFields, valueOf, type AlsoMoves, type RecordChange, type RecordEdit, type RecordId, type RecordList, type RecordLists } from './recordEdits'

/** The changes to one record of a list. */
const one = <T,>(id: RecordId, change: RecordChange<T>): ReadonlyMap<RecordId, RecordChange<T>> => new Map([[id, change]])

const valuesOf = (list: RecordList, id: RecordId, body: object): string[] => Object.keys(body).map((field) => valueOf(list, id, field))

/** A palette keeps the later of its two last presses: one can be drawn before the answer that was read before it. */
const palette =
  (answer: PaletteSummary): RecordChange<PaletteSummary> =>
  (held) => {
    const later = Date.parse(held.lastPressedAt ?? '') > (Date.parse(answer.lastPressedAt ?? '') || 0)
    return later ? { ...answer, lastPressedAt: held.lastPressedAt } : answer
  }

export function paletteEdit({ id, name }: PaletteSummary, body: PaletteInput): RecordEdit {
  const { notesPresent: _notes, fadeDurationMsPresent: _fade, ...fields } = body
  const values = valuesOf('palettes', id, fields)
  return {
    needs: [['palettes', id]],
    changes: { palettes: one(id, setFields<PaletteSummary>(fields)) },
    answered: (answer) => ({ palettes: one(id, palette(answer as PaletteSummary)) }),
    // A cue shows a palette's name, and works out its times and its look from the rest.
    alsoMoves: Object.keys(fields).some((f) => f !== 'notes') ? ['Cue', 'CueList'] : [],
    request: { url: `palettes/${id}`, method: 'PUT', body },
    words: `the change to ${name}`,
    sets: values,
    builtOn: values.filter((v) => v === valueOf('palettes', id, 'fx') || v === valueOf('palettes', id, 'rows')),
  }
}

/** A Look's name or notes; its contents are its editor's to save. */
export function lookEdit({ id, name }: Pick<LookSummary, 'id' | 'name'>, body: Pick<LookInput, 'name' | 'notes'>): RecordEdit {
  return {
    needs: [['looks', id]],
    changes: { looks: one(id, setFields<LookSummary>(body)), lookDetails: one(id, setFields<LookDetails>(body)) },
    answered: (answer) => {
      const look = answer as LookDetails
      return { looks: one(id, setFields<LookSummary>({ name: look.name, notes: look.notes })), lookDetails: one(id, () => look) }
    },
    alsoMoves: body.name == null ? [] : ['Cue', 'CueList'],
    request: { url: `looks/${id}`, method: 'PUT', body },
    words: `the change to ${name}`,
    sets: valuesOf('looks', id, body),
  }
}

export function speedMasterEdit({ id, name }: SpeedMaster, body: UpdateSpeedMasterRequest): RecordEdit {
  const follows = valueOf('speedMasters', id, 'follows')
  return {
    needs: [['speedMasters', id]],
    changes: { speedMasters: one(id, setFields<SpeedMaster>(body)) },
    answered: (answer) => ({ speedMasters: one(id, () => answer as SpeedMaster) }),
    // The masters it followed and follows count it.
    alsoMoves: 'followNum' in body || 'followTargetUuid' in body ? ['SpeedMasterList'] : [],
    request: { url: `speed-masters/${id}`, method: 'PUT', body },
    words: `the change to ${name}`,
    sets: 'followNum' in body ? [follows] : valuesOf('speedMasters', id, body),
    // A ratio is of the master it follows, and a tempo of one that follows none.
    builtOn: 'followNum' in body || 'bpm' in body ? [follows] : [],
  }
}

/** A script's name or code: the desk takes the row whole. */
export function scriptEdit({ id, name }: ProjectScriptDetail, body: Pick<ProjectScriptDetail, 'name' | 'script' | 'scriptType'>): RecordEdit {
  const values = valuesOf('scripts', id, body)
  return {
    needs: [['scripts', id]],
    changes: { scripts: one(id, setFields<ProjectScriptDetail>(body)) },
    answered: (answer) => ({ scripts: one(id, () => answer as ProjectScriptDetail) }),
    alsoMoves: ['FxLibrary'],
    request: { url: `scripts/${id}`, method: 'PUT', body },
    words: `the change to ${name}`,
    sets: values,
    builtOn: values,
  }
}

// ─── The patch ───────────────────────────────────────────────────────────────

/** Fields the running rig's fixture list has too, which the desk does not rebuild the rig for. */
const FIXTURE_FIELDS = ['gelCode', 'infrastructure']
/** Fields a group's member list has too. */
const MEMBER_FIELDS = ['displayName', 'key']

const has = (body: object, fields: readonly string[]): boolean => fields.some((f) => f in body)

function movedByPatch(body: object): AlsoMoves[] {
  return ['PatchDerived', ...(has(body, FIXTURE_FIELDS) ? (['Fixture'] as const) : []), ...(has(body, MEMBER_FIELDS) ? (['PatchGroupMembers'] as const) : [])]
}

/** What a patch write draws. A venue's colour under the show's own is the desk's to say, so taking it back waits. */
const patched =
  (body: Partial<FixturePatch>): RecordChange<FixturePatch> =>
  (patch) => {
    if (!('colour' in body) || !isVenueOwned(patch)) return { ...patch, ...body }
    return body.colour == null ? patch : { ...patch, ...body, colourOwner: 'SHOW' }
  }

export function patchEdit({ id, displayName }: FixturePatch, body: Partial<FixturePatch>, builtOn: readonly string[] = []): RecordEdit {
  return {
    needs: [['patches', id]],
    changes: { patches: one(id, patched(body)) },
    answered: (answer) => ({ patches: one(id, () => answer as FixturePatch) }),
    alsoMoves: movedByPatch(body),
    request: { url: `patches/${id}`, method: 'PUT', body },
    words: `the change to ${displayName}`,
    sets: valuesOf('patches', id, body),
    builtOn,
  }
}

/**
 * One column over several fixtures as one request, which the desk takes whole or refuses whole. Only for
 * the fields its bulk route takes: those it rebuilds no rig for, a head number and a colour.
 */
export function patchesEdit(updates: readonly ({ patchId: number } & Partial<FixturePatch>)[], words: string): RecordEdit {
  const bodies = updates.map(({ patchId, ...body }) => ({ patchId, body }))
  return {
    needs: bodies.map(({ patchId }) => ['patches', patchId]),
    changes: { patches: new Map(bodies.map(({ patchId, body }) => [patchId, patched(body)])) },
    answered: (answer) => ({
      patches: new Map((answer as { updated: FixturePatch[] }).updated.map((p) => [p.id, () => p])),
    }),
    alsoMoves: [...new Set(bodies.flatMap(({ body }) => movedByPatch(body)))],
    request: { url: 'patches/placements', method: 'PUT', body: { updates, atomic: true } },
    words,
    sets: bodies.flatMap(({ patchId, body }) => valuesOf('patches', patchId, body)),
  }
}

/** A venue fixture's name in this show, or null for the venue's own again. */
export function venueNameEdit(patch: FixturePatch, name: string | null): RecordEdit {
  const { id } = patch
  const venues = patch.facets?.find((f) => f.facet === 'NAME')?.venue as { displayName: string } | undefined
  const displayName = name ?? venues?.displayName
  return {
    needs: [['patches', id]],
    changes: { patches: one(id, displayName == null ? (p) => p : setFields<FixturePatch>({ displayName })) },
    answered: (answer) => ({ patches: one(id, () => (answer as FacetWriteResponse).patch) }),
    alsoMoves: ['PatchDerived', 'PatchGroupMembers'],
    request: { url: `patches/${id}/facets/NAME`, method: 'PUT', body: { value: name == null ? null : { displayName: name } } },
    words: `the change to ${patch.displayName}`,
    sets: [valueOf('patches', id, 'displayName')],
  }
}

/** Takes a fixture out of the rig, and out of its groups. */
export function unpatchEdit(patch: FixturePatch): RecordEdit {
  return {
    needs: [['patches', patch.id]],
    changes: { patches: one<FixturePatch>(patch.id, () => null), patchGroups: countedIn(patch.groups.map((g) => g.id), -1) },
    // A cue that fired it has lost that event.
    alsoMoves: ['PatchDerived', 'PatchGroupMembers', 'UniverseConfig', 'Cue', 'CueList'],
    request: { url: `patches/${patch.id}`, method: 'DELETE' },
    words: `unpatching ${patch.displayName}`,
  }
}

/** Hides a venue's fixture in this show. */
export function hidePatchEdit({ id, displayName, groups }: FixturePatch): RecordEdit {
  return {
    needs: [['patches', id]],
    changes: { patches: one<FixturePatch>(id, () => null), patchGroups: countedIn(groups.map((g) => g.id), -1) },
    alsoMoves: ['PatchDerived', 'PatchGroupMembers', 'PatchHidden', 'Fixture', 'UniverseConfig'],
    request: { url: `patches/${id}/hidden`, method: 'PUT', body: { hidden: true } },
    words: `hiding ${displayName}`,
  }
}

// ─── Groups ──────────────────────────────────────────────────────────────────

const countedIn = (groupIds: readonly number[], by: number): ReadonlyMap<RecordId, RecordChange<PatchGroup>> =>
  new Map(groupIds.map((id) => [id, (g: PatchGroup) => ({ ...g, memberCount: g.memberCount + by })]))

/** A group as an edit of it names it; with its members, whose rows in the patch list name it too, once they are read. */
type Group = Pick<PatchGroupDetail, 'id' | 'name'> & Partial<Pick<PatchGroupDetail, 'members'>>

/** The patch list too, where the members whose rows name the group are not known. */
const movedByGroup = ({ members }: Group): AlsoMoves[] => ['PatchDerived', 'GroupList', ...(members == null ? (['Patch'] as const) : [])]

const membersOf = ({ id, members = [] }: Group, change: (group: { id: number; name: string }) => { id: number; name: string } | null): ReadonlyMap<RecordId, RecordChange<FixturePatch>> =>
  new Map(members.map((m) => [m.patchId, (p: FixturePatch) => ({ ...p, groups: p.groups.flatMap((g) => (g.id === id ? (change(g) ?? []) : [g])) })]))

/**
 * A patch group's name, colour or member order. The order draws in the running rig's groups too, where
 * [keys] names the members it moves; a venue's own colour or order, taken back, is the desk's to say.
 */
export function groupEdit(group: Group, body: UpdatePatchGroupRequest, keys?: readonly string[]): RecordEdit {
  const { id, name } = group
  const { memberOrder, ...rest } = body
  const renamed = body.name
  const shared = <T extends PatchGroup | PatchGroupDetail>(g: T): T => {
    const venue = isVenueOwned(g)
    const { colour, ...named } = rest
    return {
      ...g,
      ...named,
      ...(colour === undefined || (venue && colour == null) ? {} : { colour, ...(venue ? { colourOwner: 'SHOW' } : {}) }),
      ...(memberOrder != null && venue ? { orderOwner: 'SHOW' } : {}),
    }
  }
  const detail = (g: PatchGroupDetail): PatchGroupDetail => {
    if (memberOrder == null) return shared(g)
    const members = [...g.members].sort((a, b) => a.sortOrder - b.sortOrder)
    return { ...shared(g), members: placeInOrder(members, memberOrder.map(String), (m) => String(m.patchId)).map((m, i) => ({ ...m, sortOrder: i })) }
  }
  return {
    needs: [['patchGroups', id]],
    changes: {
      patchGroups: one(id, shared),
      patchGroupDetails: one(id, detail),
      ...(renamed == null ? {} : { patches: membersOf(group, (g) => ({ ...g, name: renamed })) }),
      ...(keys == null ? {} : liveOrder(name, keys)),
    },
    answered: (answer) => {
      const { members, ...said } = answer as PatchGroupDetail
      return {
        patchGroups: one(id, setFields<PatchGroup>({ ...said, memberCount: members.length })),
        patchGroupDetails: one(id, () => answer as PatchGroupDetail),
      }
    },
    alsoMoves: renamed == null ? ['PatchDerived', 'GroupList'] : movedByGroup(group),
    request: { url: `patch-groups/${id}`, method: 'PUT', body },
    words: `the change to ${name}`,
    sets: valuesOf('patchGroups', id, body),
  }
}

function liveOrder(name: string, keys: readonly string[]): Pick<RecordEdit['changes'], 'liveGroups' | 'liveGroupDetails'> {
  return {
    liveGroups: one(name, (g: RecordLists['liveGroups']) => (g.memberKeys ? { ...g, memberKeys: placeInOrder(g.memberKeys, keys, (k) => k) } : g)),
    liveGroupDetails: one(name, (g: RecordLists['liveGroupDetails']) => {
      const last = g.members.length - 1
      return {
        ...g,
        members: placeInOrder(g.members, keys, (m) => m.fixtureKey).map((m, i) => ({ ...m, index: i, normalizedPosition: last > 0 ? i / last : 0.5 })),
      }
    }),
  }
}

/** Puts a fixture into a group, or takes it out. */
export function memberEdit(patch: FixturePatch, group: Group, member: boolean): RecordEdit {
  const { id, displayName, key, fixtureTypeKey } = patch
  return {
    needs: [['patches', id], ['patchGroups', group.id]],
    changes: {
      patches: one(id, (p: FixturePatch) => {
        const others = p.groups.filter((g) => g.id !== group.id)
        return { ...p, groups: member ? [...others, { id: group.id, name: group.name }] : others }
      }),
      patchGroups: countedIn([group.id], member ? 1 : -1),
      patchGroupDetails: one(group.id, (g: PatchGroupDetail) => {
        const others = g.members.filter((m) => m.patchId !== id)
        if (!member) return { ...g, members: others }
        const sortOrder = Math.max(-1, ...others.map((m) => m.sortOrder)) + 1
        return { ...g, members: [...others, { patchId: id, fixtureKey: key, fixtureName: displayName, fixtureTypeKey, sortOrder }] }
      }),
    },
    answered: (answer) => ({ patches: one(id, () => answer as FixturePatch) }),
    alsoMoves: ['PatchDerived'],
    request: { url: `patches/${id}`, method: 'PUT', body: member ? { addToGroup: group.name } : { removeFromGroupId: group.id } },
    words: `${member ? 'adding' : 'taking'} ${displayName} ${member ? 'to' : 'out of'} ${group.name}`,
    // The desk finds the group to add to by its name, making one of a name it does not have.
    builtOn: member ? [valueOf('patchGroups', group.id, 'name')] : [],
  }
}

/** Puts a fixture into a group of a name the project does not have, which the desk makes: nothing draws until it has. */
export function newGroupEdit({ id, displayName }: FixturePatch, name: string): RecordEdit {
  return {
    needs: [['patches', id]],
    changes: {},
    answered: (answer) => ({ patches: one(id, () => answer as FixturePatch) }),
    alsoMoves: ['Patch'],
    request: { url: `patches/${id}`, method: 'PUT', body: { addToGroup: name } },
    words: `adding ${displayName} to ${name}`,
  }
}

export function deleteGroupEdit(group: Group): RecordEdit {
  const { id, name } = group
  return {
    needs: [['patchGroups', id]],
    changes: { patchGroups: one<PatchGroup>(id, () => null), patches: membersOf(group, () => null) },
    alsoMoves: [...movedByGroup(group), 'Fixture'],
    request: { url: `patch-groups/${id}`, method: 'DELETE' },
    words: `deleting ${name}`,
  }
}
