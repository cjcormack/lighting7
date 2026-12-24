import { useCallback, useEffect, useMemo, useRef, useState, type ReactNode } from 'react'
import { useParams } from 'react-router'
import { Pencil } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { ToggleGroup, ToggleGroupItem } from '@/components/ui/toggle-group'
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select'
import { cn } from '@/lib/utils'
import { lightingApi } from '@/api/lightingApi'
import { useFixtureLookup } from '@/hooks/useFixtureLookup'
import {
  compatibleFxFor,
  extraSliderAttributesFor,
  groupMemberFixtures,
  attributesFor,
  offeredFx,
  resolveFxAttribute,
  settingAttributesFor,
  FX_ATTRIBUTE_SENTINELS,
  SETTING_SENTINEL,
  SLIDER_SENTINEL,
  type FxAttributeTarget,
} from '@/lib/fxTargetAttributes'
import { fxCreateAddition, type FxCreateTarget } from '@/lib/fxCreateRequest'
import { hasColourWheel, isColourCycle, reachesColourWheels, wheelStartOf, wheelStartParameters } from '@/lib/wheelChase'
import {
  useActiveFxQuery,
  useAddFixtureFxMutation,
  useFxLibraryQuery,
  usePressProgrammerFxMutation,
  useRemoveFxMutation,
  type FxLibraryEntry,
  type FxPreset,
} from '@/store/fixtureFx'
import { useApplyGroupFxMutation, useRemoveGroupFxMutation } from '@/store/groups'
import { useIsDeskConnected } from '@/store/status'
import { useSpeedMasterForFamily } from '@/store/speedMasters'
import { headPresetOf, isWallClock, newFxDirection, newFxSpeed, presetDefaults, swappedTiming } from '@/lib/fxTiming'
import { usePaletteListQuery } from '@/store/palettes'
import {
  categoryForFamily,
  drivenCategoryOf,
  isPaletteSteps,
  isSlotSteps,
  paletteStepsOffers,
  seedSlots,
  serializeStepList,
  type PaletteStepsOffer,
} from '@/lib/stepFx'
import type { BlendMode } from '@/api/groupsApi'
import type { FxDirection, Timing } from '@/api/fxApi'
import type { Fixture } from '@/store/fixtures'
import type { GroupSummary } from '@/api/groupsApi'
import type { CueTarget } from '@/api/cuesApi'
import { fxFamilyOnAttribute, type AttributeFamily } from '@/lib/attributeFamily'
import { isControlAttribute } from '@/lib/controlAttributes'
import { EditorLabel } from '../editor/EditorLabel'
import { EditorReadout } from '../editor/EditorReadout'
import { normalizeFxName } from '../busking/buskingTypes'
import { getFxDescription, NEW_FX_ELEMENT_MODE } from './fxConstants'
import { familyOfFx } from '../fxEditor/fxEditorList'
import {
  PICKER_FAMILIES,
  PICKER_FAMILY_LABELS,
  pickerFamilyOf,
  startingSpec,
  type PickerFamily,
} from './fxEditorModel'
import { newFxSpread, type SpreadUnit } from '@/lib/spreadShape'
import type { CycleUnit } from '@/lib/fxSpeed'

/**
 * What an effect is started on: one fixture, a group, or a **selection** — several fixtures and
 * groups in order, one effect spread over them as a group's members are (effects plan D3). A
 * selection carries the fixtures it reaches for their properties, and its words for the sheet.
 */
export type FxTarget =
  | { type: 'fixture'; fixture: Fixture }
  | { type: 'group'; group: GroupSummary }
  | { type: 'selection'; targets: CueTarget[]; fixtures: Fixture[]; label: string }

/**
 * What a tap picks in **draft** (show-cue-editing plan D17): the effect with its starting spec, on
 * the property it lands on, for the host to store. Nothing runs.
 */
export interface DraftFxPick {
  fxType: string
  family: string
  attribute: string
  cycle: number
  /** Its type's own Direction — Bounce for the FX that bounce (terminology plan D24). */
  direction: FxDirection
  /** The master tagged with the family (D16); absent on a wall-clock effect, which starts on Natural. */
  speedMasterUuid?: string | null
  blendMode: string
  parameters: Record<string, string>
  elementFilter?: string
  /** One step behind for an FX that steps (fx-settings plan D7); absent otherwise. */
  spread?: number
  spreadUnit?: SpreadUnit
  /** What [cycle] counts on an FX that steps (beat-timing plan D10); absent otherwise. */
  cycleUnit?: CycleUnit
  /** `HEAD` where a preset counts its cycle per head (beats-everywhere plan D6); absent otherwise. */
  timing?: Timing
}

/**
 * One row of the picker: an FX type, or one of its presets on the attribute it names (fx-settings plan
 * D4). A type listed under a family other than its own — Wave under Beam — lands on [attribute], the
 * target's first one of that family (D5).
 */
interface PickerItem {
  entry: FxLibraryEntry
  preset?: FxPreset
  attribute?: string
}

/** The effect a picker session started and is auditioning — the one a second tap swaps. */
export interface AuditionedFx {
  fxId: number
  fxType: string
  attribute: string
  /** Started with `stack: true` — what every swap of it keeps. */
  stacked?: boolean
}

/**
 * The FX tray's *adding* state (fixture-fx-sheets plan D9; Fx board, "Adding"): a family segment and
 * the effect rows. **A tap is the start** — the effect runs at once with its defaults, on the
 * property the sheet came from, as a programmer effect (D10: Clear sweeps it, Blind stages it,
 * Record captures it); **another tap swaps it** through `updateFx`, which keeps the phase (session 1
 * made a type swap carry the new type's timing source), so the operator auditions by tapping down
 * the list. *Edit <name>* goes on to `FxEditor`.
 *
 * A swap sends the new type's defaults with it — the old type's parameters mean nothing to the new
 * one — and its starting blend, so a Circle swapped for a Figure 8 is still *Around*. A tap on an
 * effect that lands on a **different property** (another family, or another setting) cannot be a
 * swap: an instance keeps its target. That one is a fresh start, and the auditioned effect it
 * replaces is stopped, so a picker session still holds one effect.
 *
 * The family opens on the row the sheet came from ([initialFamily]); a family the target cannot take
 * is disabled. An effect the library offers through a sentinel (`setting`, `slider`) on a target
 * with several such properties draws an *On* row that restarts it on the one chosen — the add
 * sheet's *Target setting* and *Target property* pickers, kept.
 */
export function FxPicker({
  target,
  initialFamily,
  preferredAttribute,
  current,
  onCurrent,
  onEdit,
  elementFilter,
  press,
  draft,
  onLanding,
  underFamilies,
}: {
  target: FxTarget
  /**
   * Start through the **bare effect press** (`POST /programmer/fx`, apply-model plan §3.4, D5)
   * under the door's mask: one Local effect over the target, which first takes those heads off every
   * other Local effect of its family. Absent — a focused Look, which a press must leave as the stage
   * was — the effect starts on `/fx/add` alone, for its host to absorb.
   *
   * [stackOn] is *Replace · Stack* (FX editor plan D6), asked of the attribute a fresh start lands
   * on ([useReplaceStack]): yes, and the press stops and narrows nothing and sends no blend, so the
   * desk starts it on its family's stacking blend and Amount. A swap, and the *On* row's move within
   * the auditioned FX's family, are not asked: they keep how it started ([AuditionedFx.stacked]).
   */
  press?: {
    projectId: number
    families: readonly AttributeFamily[] | null
    stackOn?: (attribute: string) => boolean
  }
  /**
   * Start on some of a multi-head fixture's heads — the sheet's head strip picking exactly the odd,
   * even or a half of them (`elementFilterFor`). Absent: every head.
   */
  elementFilter?: string
  /** The row the sheet came from, as a picker family. */
  initialFamily?: PickerFamily | null
  /** The property that row writes, preferred over the effect's first compatible one. */
  preferredAttribute?: string | null
  /** The effect this session has started, if any. Unused in [draft]. */
  current?: AuditionedFx | null
  onCurrent?: (next: AuditionedFx | null) => void
  /**
   * *Edit <name>* — the host opens the editor on what this session started or picked. Absent, no
   * *Edit*: the cue editor's bands store a draft the FX tab edits.
   */
  onEdit?: () => void
  /**
   * **Draft**: a tap starts nothing (D17). It hands [DraftFxPick] to the host, which stores the
   * effect — the cue editor's FX tab — and a second tap hands the next, which the host swaps in for
   * [draft.current], the one this session picked. No socket is needed.
   */
  draft?: {
    current: { fxType: string; attribute: string } | null
    onPick: (pick: DraftFxPick) => void
  }
  /**
   * Told the attributes a tap on the listed FX would **start afresh** on whenever they change — every
   * one they land on but the auditioned FX's, where a tap swaps it.
   */
  onLanding?: (attributes: readonly string[]) => void
  /** Drawn between the family segment and the rows — the FX arm's *Replace · Stack*. */
  underFamilies?: ReactNode
}) {
  const { data: library } = useFxLibraryQuery()
  // In draft nothing runs, so nothing running is read.
  const { data: active } = useActiveFxQuery(undefined, { skip: draft != null })
  const { fixtures } = useFixtureLookup()
  const connected = useIsDeskConnected()
  const [addFixtureFx] = useAddFixtureFxMutation()
  const [pressFx] = usePressProgrammerFxMutation()
  const [applyGroupFx] = useApplyGroupFxMutation()
  const [removeFx] = useRemoveFxMutation()
  const [removeGroupFx] = useRemoveGroupFxMutation()

  const attributeTarget = useMemo(
    (): FxAttributeTarget =>
      target.type === 'fixture'
        ? { type: 'fixture', fixture: target.fixture }
        : target.type === 'selection'
          ? { type: 'group', capabilities: [], members: target.fixtures }
          : { type: 'group', capabilities: target.group.capabilities, members: groupMemberFixtures(fixtures, target.group.name) },
    [target, fixtures],
  )
  const targetNames = useMemo(() => attributesFor([attributeTarget]), [attributeTarget])
  const memberFixtures = useMemo(
    () => (attributeTarget.type === 'fixture' ? [attributeTarget.fixture] : attributeTarget.members),
    [attributeTarget],
  )
  // A wheel head takes a stepping colour FX on `rgbColour`: the desk lands each step on its nearest slot.
  const wheelReach = useMemo(() => hasColourWheel(memberFixtures), [memberFixtures])
  const wheelStart = useMemo(() => wheelStartOf(memberFixtures), [memberFixtures])
  const offered = useCallback(
    (entry: FxLibraryEntry, name: string) => targetNames.has(name) || (name === 'rgbColour' && wheelReach && reachesColourWheels(entry)),
    [targetNames, wheelReach],
  )
  // Palette Steps names no property of its own — it steps whichever its palettes name — so it is
  // never offered through the library's property match, only through [stepOffers] below.
  const compatible = useMemo(
    () =>
      wheelReach
        ? offeredFx(library ?? []).filter((e) => !isPaletteSteps(e.name) && e.compatibleAttributes.some((name) => offered(e, name)))
        : compatibleFxFor(library, targetNames).filter((e) => !isPaletteSteps(e.name)),
    [library, targetNames, wheelReach, offered],
  )
  // Palette Steps (effects plan §4.4): offered in every family with two or more generic value
  // palettes naming a property this target has, stepping those palettes on that property.
  const { projectId } = useParams<{ projectId: string }>()
  const projectIdNum = projectId ? Number(projectId) : NaN
  const { data: templates } = usePaletteListQuery({ projectId: projectIdNum }, { skip: !Number.isFinite(projectIdNum) })
  const paletteStepsEntry = useMemo(() => library?.find((e) => isPaletteSteps(e.name)), [library])
  const stepOffers = useMemo(() => {
    if (paletteStepsEntry == null) return new Map<PickerFamily, PaletteStepsOffer>()
    const has = (name: string) => targetNames.has(name) || (name === 'rgbColour' && (targetNames.has('colour') || wheelReach))
    return new Map(paletteStepsOffers(templates ?? [], has, preferredAttribute).map((o): [PickerFamily, PaletteStepsOffer] => [o.family, o]))
  }, [paletteStepsEntry, templates, targetNames, preferredAttribute, wheelReach])
  const settingProps = settingAttributesFor([attributeTarget])
  const hasStepControl = settingProps.some(isControlAttribute)
  // Each type under the family it drives, then its presets the target can take, each under the family
  // its attribute gives — Wave's *Zoom Wave* under Beam (fx-settings plan D4, D5).
  const byFamily = useMemo(() => {
    const grouped = new Map<PickerFamily, PickerItem[]>()
    const add = (family: PickerFamily, item: PickerItem) => grouped.set(family, [...(grouped.get(family) ?? []), item])
    for (const entry of compatible) {
      const home = pickerFamilyOf(drivenCategoryOf(entry))
      add(home, { entry })
      // Its attributes in another family (Wave's beam attributes): listed there too, on the first the
      // target has — the row's own where it is one.
      const elsewhere = new Map<PickerFamily, string>()
      for (const name of entry.compatibleAttributes) {
        if (!offered(entry, name)) continue
        const family = pickerFamilyOf(fxFamilyOnAttribute(entry.family, name))
        // Slot Steps is listed under Controls only where the target has a step control to land on.
        if (family === 'CONTROLS' && name === SETTING_SENTINEL && !hasStepControl) continue
        if (family !== home && (!elsewhere.has(family) || name === preferredAttribute)) elsewhere.set(family, name)
      }
      for (const [family, attribute] of elsewhere) add(family, { entry, attribute })
    }
    if (paletteStepsEntry != null) {
      for (const family of stepOffers.keys()) add(family, { entry: paletteStepsEntry })
    }
    for (const entry of compatible) {
      for (const preset of entry.presets ?? []) {
        if (offered(entry, preset.attribute)) add(pickerFamilyOf(fxFamilyOnAttribute(entry.family, preset.attribute)), { entry, preset })
      }
    }
    return grouped
  }, [compatible, paletteStepsEntry, stepOffers, preferredAttribute, offered, hasStepControl])

  const isSettingRow = preferredAttribute != null && settingProps.some((p) => p.name === preferredAttribute)
  const firstFamily = PICKER_FAMILIES.find((f) => (byFamily.get(f)?.length ?? 0) > 0) ?? 'INTENSITY'
  // A Beam row opens on Beam where a beam effect drives its property — a beam built-in's own, Slot
  // Steps' on a setting, Palette Steps' over that property's palettes — and otherwise (prism without
  // slots or palettes) on Controls, where that lists anything.
  const openingFamily =
    initialFamily === 'BEAM' &&
    preferredAttribute != null &&
    (byFamily.get('CONTROLS')?.length ?? 0) > 0 &&
    !(byFamily.get('BEAM') ?? []).some(({ entry: e, preset }) =>
      preset != null
        ? preset.attribute === preferredAttribute
        : isPaletteSteps(e.name)
          ? stepOffers.get('BEAM')?.attribute === preferredAttribute
          : e.compatibleAttributes.includes(preferredAttribute) ||
            (isSettingRow && e.compatibleAttributes.includes(SETTING_SENTINEL)),
    )
      ? 'CONTROLS'
      : initialFamily
  const [chosenFamily, setChosenFamily] = useState<PickerFamily | null>(null)
  // Opened on a control with nothing to run on it, it stays on the empty Controls: another family's FX
  // would land on an attribute that is not the control's.
  const staysOnControls = initialFamily === 'CONTROLS'
  const family =
    chosenFamily ??
    (openingFamily != null && (staysOnControls || (byFamily.get(openingFamily)?.length ?? 0) > 0) ? openingFamily : firstFamily)

  // The auditioned effect is only a swap target while it is still running — stopped elsewhere, the
  // next tap starts afresh. One this session has just started counts as running until the effect
  // list has caught up with it: a second tap inside that refetch would otherwise start a second
  // effect and orphan the first.
  const [justStarted, setJustStarted] = useState<number | null>(null)
  const runningFx = current != null ? (active ?? []).find((e) => e.id === current?.fxId) : undefined
  const masterForCategory = useSpeedMasterForFamily()
  // This picker's own swap, sent and not yet in the running list: until it is, the list's older type
  // is no swap made elsewhere.
  const [ownSwap, setOwnSwap] = useState<{ fxId: number; from: string } | null>(null)
  const listedType = runningFx != null ? normalizeFxName(runningFx.fxType) : null
  const awaitingOwn = ownSwap != null && ownSwap.fxId === current?.fxId && listedType === normalizeFxName(ownSwap.from)
  // Swapped by the editor's header (fx-settings plan D9): the type the desk now runs is the one a tap
  // swaps from, and no preset of the type it left is picked.
  const swappedElsewhere =
    current != null && runningFx != null && !awaitingOwn && listedType !== normalizeFxName(current.fxType)
  const running =
    current != null && (runningFx != null || justStarted === current.fxId)
      ? swappedElsewhere && runningFx != null
        ? { ...current, fxType: runningFx.fxType }
        : current
      : null
  /** What the rows mark as picked: the auditioned effect, or in draft the one the host stored. */
  const shown = draft != null ? draft.current : running
  useEffect(() => {
    if (justStarted != null && (active ?? []).some((e) => e.id === justStarted)) setJustStarted(null)
  }, [active, justStarted])
  useEffect(() => {
    if (ownSwap != null && !awaitingOwn) setOwnSwap(null)
  }, [ownSwap, awaitingOwn])

  const [chosen, setChosen] = useState<{ setting?: string; slider?: string }>({})
  /** The preset this session last started or swapped to, by name; null for a type's own row. */
  const [chosenPreset, setPickedPreset] = useState<string | null>(null)
  const pickedPreset = swappedElsewhere ? null : chosenPreset
  const busy = useRef(false)
  const [pending, setPending] = useState(false)

  const attributeFor = (entry: FxLibraryEntry, pick = chosen, preset?: FxPreset, landing?: string): string | null => {
    if (preset != null) return offered(entry, preset.attribute) ? preset.attribute : null
    if (landing === SETTING_SENTINEL) {
      const steps = settingProps.filter(isControlAttribute)
      return (steps.find((p) => p.name === pick.setting) ?? steps.find((p) => p.name === preferredAttribute) ?? steps[0])?.name ?? null
    }
    if (landing != null && !FX_ATTRIBUTE_SENTINELS.has(landing)) return landing
    if (isPaletteSteps(entry.name)) return stepOffers.get(family)?.attribute ?? null
    if (
      preferredAttribute != null &&
      entry.compatibleAttributes.includes(preferredAttribute) &&
      targetNames.has(preferredAttribute)
    ) {
      return preferredAttribute
    }
    // A setting row takes an effect offered through the setting sentinel (Slot Steps) itself.
    if (isSettingRow && pick.setting == null && entry.compatibleAttributes.includes(SETTING_SENTINEL)) {
      return preferredAttribute
    }
    // Slot Steps from anywhere else starts on a gobo wheel where the head has one (Chris's call,
    // the palette editor's own default), else the first setting; the *On* row moves it.
    if (isSlotSteps(entry.name) && pick.setting == null) {
      const gobo = settingProps.find((p) => p.category === 'gobo')
      if (gobo != null) return gobo.name
    }
    return resolveFxAttribute(attributeTarget, entry, pick) ?? (offered(entry, 'rgbColour') ? 'rgbColour' : null)
  }

  /**
   * The effect's starting spec, with the step lists filled so a tap shows it stepping: Palette
   * Steps through the family's palettes, Slot Steps through the setting's first slots past its open.
   */
  const specFor = (entry: FxLibraryEntry, attribute: string, preset?: FxPreset) => {
    const spec = startingSpec(entry, { attribute, preset })
    if (isPaletteSteps(entry.name)) {
      const offer = stepOffers.get(family)
      if (offer != null) {
        spec.parameters = { ...spec.parameters, palettes: serializeStepList(offer.palettes.map((p) => `pal:${p.uuid}`)) }
      }
    } else if (isSlotSteps(entry.name)) {
      spec.parameters = { ...spec.parameters, slots: seedSlots(settingProps.find((p) => p.name === attribute)) }
    } else if (isColourCycle(entry.name) && wheelStart != null) {
      spec.parameters = { ...spec.parameters, ...wheelStartParameters(wheelStart, preset?.parameters) }
    }
    return spec
  }

  /** The category a master is stamped by, and a draft stored under: a Steps FX's is what it steps. */
  const categoryOf = (entry: FxLibraryEntry) => {
    const offer = isPaletteSteps(entry.name) ? stepOffers.get(family) : undefined
    return offer != null ? categoryForFamily(offer.family) : drivenCategoryOf(entry)
  }

  /** The desk replaces in the family of the attribute an FX drives, so a move within one is no new question. */
  const targetFixtures = attributeTarget.type === 'fixture' ? [attributeTarget.fixture] : attributeTarget.members
  const sameFamily = (a: string, b: string) =>
    familyOfFx({ id: -1, attribute: a }, targetFixtures) === familyOfFx({ id: -1, attribute: b }, targetFixtures)

  /**
   * [moving] is the *On* row's move of the auditioned FX: within its family it keeps how it started,
   * as a swap does; into another it is asked, as any fresh start is.
   */
  const start = async ({ entry, preset, attribute: landing }: PickerItem, pick = chosen, moving = false) => {
    if (busy.current) return
    const attribute = attributeFor(entry, pick, preset, landing)
    if (attribute == null) return
    const spec = specFor(entry, attribute, preset)
    // A preset starts at its own cycle and Direction, else its FX's (fx-settings plan D4).
    const defaults = presetDefaults(entry, preset)
    // The master tagged for the family the FX drives on this attribute (D16; fx-settings plan D5).
    const master = masterForCategory(fxFamilyOnAttribute(categoryOf(entry), attribute))
    const samePick = (fxType: string) =>
      normalizeFxName(fxType) === normalizeFxName(entry.name) && (preset?.name ?? null) === pickedPreset

    if (draft != null) {
      if (draft.current != null && draft.current.attribute === attribute && samePick(draft.current.fxType)) {
        return
      }
      draft.onPick({
        fxType: entry.name,
        family: categoryOf(entry),
        attribute,
        // A new effect runs at its type's own cycle and Direction on the master tagged for its
        // family (D16), as below.
        ...newFxSpeed(entry, preset),
        direction: newFxDirection(defaults),
        ...(entry.timingSource === 'WALL_CLOCK' ? {} : { speedMasterUuid: master }),
        blendMode: spec.blendMode,
        parameters: spec.parameters,
        ...(elementFilter != null && target.type === 'fixture' ? { elementFilter } : {}),
        ...newFxSpread(entry.stepsFrom),
      })
      setPickedPreset(preset?.name ?? null)
      return
    }

    if (running != null && running.attribute === attribute) {
      if (samePick(running.fxType)) return
      // A swap across units (a beat effect for a wall-clock flicker) would carry the number across
      // them — 16 beats becoming 16 seconds — so it lands on the new type's own cycle; a swap within
      // one unit keeps the operator's speed and Direction, but for one still at the old type's
      // default ([swappedTiming]). A beat effect on its own tempo reports the `WALL_CLOCK` loop, but
      // its cycle is beats.
      const fromUnit = runningFx != null && isWallClock(runningFx, runningFx.timingSource ?? 'BEAT') ? 'seconds' : 'beats'
      const toUnit = entry.timingSource === 'WALL_CLOCK' ? 'seconds' : 'beats'
      const fromEntry = library?.find((e) => normalizeFxName(e.name) === normalizeFxName(running.fxType))
      const fromPreset =
        pickedPreset != null ? fromEntry?.presets?.find((p) => p.name === pickedPreset) : headPresetOf(fromEntry?.presets, runningFx)
      const timing = swappedTiming(runningFx ?? {}, presetDefaults(fromEntry, fromPreset), defaults, fromUnit === toUnit)
      const speed = {
        ...(timing.cycle === runningFx?.cycle && (timing.cycleUnit == null || timing.cycleUnit === runningFx.cycleUnit)
          ? {}
          : { cycle: timing.cycle, ...(timing.cycleUnit != null ? { cycleUnit: timing.cycleUnit } : {}) }),
        ...(timing.timing != null ? { timing: timing.timing } : {}),
      }
      const direction = timing.direction === (runningFx?.direction ?? 'FORWARD') ? {} : { direction: timing.direction }
      const { blendMode, ...unblended } = spec
      const swapped = running.stacked === true ? unblended : { ...unblended, blendMode }
      if (lightingApi.fx.updateFx(running.fxId, { fxType: entry.name, ...swapped, ...speed, ...direction })) {
        setOwnSwap({ fxId: running.fxId, from: running.fxType })
        onCurrent?.({ ...running, fxType: entry.name })
        setPickedPreset(preset?.name ?? null)
      }
      return
    }

    const stacked =
      moving && running != null && sameFamily(attribute, running.attribute) ? running.stacked === true : press?.stackOn?.(attribute) === true
    busy.current = true
    setPending(true)
    try {
      if (running != null) {
        const request =
          target.type === 'group'
            ? removeGroupFx({ id: running.fxId, groupName: target.group.name })
            : removeFx({ id: running.fxId, fixtureKey: target.type === 'fixture' ? target.fixture.key : '' })
        await request.unwrap().catch(() => {
          // Reported by errorToastMiddleware; the start below goes ahead.
        })
      }
      const request = {
        fxType: entry.name,
        attribute,
        // A new effect runs at its type’s own cycle (four beats but for the FX that bounce) on the
        // master tagged with its family, else master 1 (venue-visit plan D16) — stamped
        // here, as the palette editor stamps one, so a null still means master 1 everywhere. A
        // wall-clock effect starts on Natural.
        ...newFxSpeed(entry, preset),
        direction: newFxDirection(defaults),
        ...(entry.timingSource === 'WALL_CLOCK' ? {} : { speedMasterUuid: master }),
        blendMode: spec.blendMode as BlendMode,
        phaseOffset: 0,
        parameters: spec.parameters,
        elementMode: NEW_FX_ELEMENT_MODE,
        ...(elementFilter != null && target.type === 'fixture' ? { elementFilter } : {}),
        ...newFxSpread(entry.stepsFrom),
      }
      const created = await (
        press != null
          ? pressFx({
              ...request,
              ...(stacked ? { blendMode: undefined, stack: true } : {}),
              speedMasterUuid: request.speedMasterUuid ?? undefined,
              projectId: press.projectId,
              targets: pressTargetsOf(target),
              ...(press.families != null && press.families.length > 0 ? { families: [...press.families] } : {}),
            })
          : startOn(fxCreateAddition(fxCreateTargetOf(target), { ...request, programmerOwned: true }))
      )
        .unwrap()
        // Reported by errorToastMiddleware — a mask refusal in the desk's own words; a failed start
        // leaves nothing auditioned.
        .catch(() => null)
      if (created) setJustStarted(created.fxId)
      setPickedPreset(created ? (preset?.name ?? null) : null)
      onCurrent?.(created ? { fxId: created.fxId, fxType: entry.name, attribute, ...(stacked ? { stacked } : {}) } : null)
    } finally {
      busy.current = false
      setPending(false)
    }
  }

  /** `/fx/add`, or the group route for a group. */
  const startOn = (addition: ReturnType<typeof fxCreateAddition>) =>
    addition.kind === 'group' ? applyGroupFx({ groupName: addition.groupName, ...addition.payload }) : addFixtureFx(addition.payload)

  const effects = byFamily.get(family) ?? []
  const currentEntry =
    shown != null
      ? [...compatible, ...(paletteStepsEntry != null ? [paletteStepsEntry] : [])].find(
          (e) => normalizeFxName(e.name) === normalizeFxName(shown.fxType),
        )
      : undefined
  // The *On* row: an effect offered through a sentinel names no property of its own, so where the
  // target has several it could land on, the operator picks — and the pick restarts it there.
  const sliderProps = extraSliderAttributesFor([attributeTarget])
  const sentinel =
    currentEntry == null || shown == null
      ? null
      : currentEntry.compatibleAttributes.includes(SETTING_SENTINEL) && settingProps.some((p) => p.name === shown.attribute)
        ? { kind: 'setting' as const, options: settingProps }
        : currentEntry.compatibleAttributes.includes(SLIDER_SENTINEL) && sliderProps.some((p) => p.name === shown.attribute)
          ? { kind: 'slider' as const, options: sliderProps }
          : null
  // Where a tap or an *On* move would start afresh in a family of its own: the rows' landings but the
  // auditioned FX's (a swap), and the *On* row's options in another family than it runs in.
  const moves = running != null && sentinel != null ? sentinel.options.map((p) => p.name).filter((n) => !sameFamily(n, running.attribute)) : []
  // Joined, so the report fires on a change of what a tap would drive and not on every render.
  const landingKey = [...new Set([...effects.flatMap((item) => attributeFor(item.entry, chosen, item.preset, item.attribute) ?? []), ...moves])]
    .filter((a) => a !== running?.attribute)
    .join('\n')
  useEffect(() => onLanding?.(landingKey === '' ? [] : landingKey.split('\n')), [landingKey, onLanding])

  return (
    <div data-fx-picker className="flex min-h-0 flex-col gap-2">
      <ToggleGroup
        type="single"
        size="sm"
        value={family}
        aria-label="FX family"
        onValueChange={(v) => v && setChosenFamily(v as PickerFamily)}
        className="flex w-full"
      >
        {PICKER_FAMILIES.map((f) => (
          <ToggleGroupItem
            key={f}
            value={f}
            disabled={(byFamily.get(f)?.length ?? 0) === 0}
            className="min-w-0 flex-1 truncate px-1.5 text-xs"
          >
            {PICKER_FAMILY_LABELS[f]}
          </ToggleGroupItem>
        ))}
      </ToggleGroup>

      {underFamilies}

      {library == null ? (
        <EditorReadout>Reading the FX library…</EditorReadout>
      ) : effects.length === 0 ? (
        <EditorReadout>
          {staysOnControls && family === 'CONTROLS' ? 'No FX in the library runs on this control.' : `Nothing in the library fits this ${target.type}.`}
        </EditorReadout>
      ) : (
        <ul className="flex flex-col gap-0.5" aria-label={`${PICKER_FAMILY_LABELS[family]} FX`}>
          {effects.map((item) => {
            const { entry, preset } = item
            // Lit in the family the shown FX runs in on its attribute: a Wave on zoom under Beam, not Intensity.
            const isCurrent =
              currentEntry != null &&
              shown != null &&
              currentEntry.name === entry.name &&
              (preset?.name ?? null) === pickedPreset &&
              // Slot Steps on a control is lit under Controls too, though the desk runs it in Beam.
              ((item.attribute === SETTING_SENTINEL && settingProps.some((p) => p.name === shown.attribute && isControlAttribute(p))) ||
                pickerFamilyOf(fxFamilyOnAttribute(drivenCategoryOf(entry), shown.attribute)) === family)
            const label = preset?.name ?? entry.name
            return (
              <li key={preset != null ? `${entry.name}:${preset.name}` : `${entry.name}:${item.attribute ?? ''}`}>
                <button
                  type="button"
                  {...(preset != null ? { 'data-effect-preset': preset.name } : { 'data-effect-pick': entry.name })}
                  disabled={(draft == null && !connected) || pending}
                  aria-label={label}
                  aria-pressed={isCurrent}
                  title={preset != null ? `${entry.name} on ${preset.attribute}` : getFxDescription(entry.name, entry.description)}
                  onClick={() => void start(item)}
                  className={cn(
                    'flex w-full min-w-0 items-center gap-2 rounded-md border border-transparent px-2.5 py-1.5 text-left text-[12.5px] hover:bg-accent disabled:opacity-50',
                    isCurrent && 'border-violet-500/55 bg-violet-500/[0.08]',
                  )}
                >
                  <span className={cn('size-[7px] shrink-0 rounded-full', isCurrent ? 'bg-violet-500' : 'bg-muted-foreground/40')} />
                  <span className="min-w-0 flex-1 truncate font-medium">{label}</span>
                  {preset != null && <span className="shrink-0 text-[10px] text-muted-foreground">{entry.name}</span>}
                  {isCurrent && (
                    <span className="shrink-0 text-[10px] text-violet-600 dark:text-violet-300">{draft != null ? 'in the cue' : 'running'}</span>
                  )}
                </button>
              </li>
            )
          })}
        </ul>
      )}

      {sentinel != null && shown != null && currentEntry != null && sentinel.options.length > 1 && (
        <div className="flex flex-col gap-1">
          <EditorLabel>On</EditorLabel>
          <Select
            value={shown.attribute}
            disabled={(draft == null && !connected) || pending}
            onValueChange={(name) => {
              const pick = sentinel.kind === 'setting' ? { ...chosen, setting: name } : { ...chosen, slider: name }
              setChosen(pick)
              void start({ entry: currentEntry }, pick, true)
            }}
          >
            <SelectTrigger aria-label="Attribute" className="h-7 text-xs">
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              {sentinel.options.map((p) => (
                <SelectItem key={p.name} value={p.name} className="text-xs">
                  {p.displayName}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        </div>
      )}

      <div className="flex items-center gap-2 pt-1">
        <p className="min-w-0 flex-1 text-[10.5px] text-muted-foreground">
          {draft != null ? 'A tap adds it to the cue, running nothing; another tap swaps it.' : 'A tap starts it; another tap swaps it, phase kept.'}
        </p>
        {shown != null && onEdit != null && (
          <Button variant="outline" size="sm" className="h-7 shrink-0 gap-1 px-2 text-xs" onClick={onEdit}>
            <Pencil className="size-3" />
            Edit {currentEntry?.name ?? shown.fxType}
          </Button>
        )}
      </div>
    </div>
  )
}

/** The create route's address for a target. */
function fxCreateTargetOf(target: FxTarget): FxCreateTarget {
  return target.type === 'group'
    ? { type: 'group', groupName: target.group.name }
    : target.type === 'selection'
      ? { type: 'selection', targets: target.targets }
      : { type: 'fixture', fixtureKey: target.fixture.key }
}

/** A target as the press names it: a fixture or a cell by its key, a group by its name, a selection's items in order. */
export function pressTargetsOf(target: FxTarget): CueTarget[] {
  return target.type === 'group'
    ? [{ type: 'group', key: target.group.name }]
    : target.type === 'selection'
      ? [...target.targets]
      : [{ type: 'fixture', key: target.fixture.key }]
}
