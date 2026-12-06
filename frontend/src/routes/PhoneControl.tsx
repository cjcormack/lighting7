import { useState, type MouseEvent, type ReactNode } from 'react'
import { useParams } from 'react-router'
import { ChevronRight, Loader2 } from 'lucide-react'
import { PhoneShell } from '@/components/phone/PhoneShell'
import { TargetFixtureSheet, type SheetTarget } from '@/components/fixtureSheet/TargetFixtureSheet'
import { toPct } from '@/components/editor/cellPercent'
import { useEditorForm } from '@/components/editor/EditorSurface'
import { Input } from '@/components/ui/input'
import type { GroupColourAttributeDescriptor, GroupSliderAttributeDescriptor } from '@/api/groupsApi'
import { useColourValue, useSliderValue } from '@/hooks/useAttributeValues'
import { useFixtureLookup } from '@/hooks/useFixtureLookup'
import { useGroupColourValues, useGroupSliderValues } from '@/hooks/useGroupAttributeValues'
import { colourMagnitude } from '@/lib/colourMath'
import { formatPatchAddress } from '@/lib/patchAddress'
import { controlSections, groupMatches, patchMatches } from '@/lib/phoneControl'
import { cn } from '@/lib/utils'
import {
  findDimmerAttribute,
  findGroupColourSource,
  type ColourAttributeDescriptor,
  type Fixture,
  type SliderAttributeDescriptor,
} from '@/store/fixtures'
import { useGroupListQuery } from '@/store/groups'
import { useVisiblePatchListQuery } from '@/store/patches'
import { useProjectListQuery } from '@/store/projects'
import { useRiggingListQuery } from '@/store/riggings'

/**
 * `/projects/:id/phone/control`, Control: find, then set (phone-views plan D25). A filter over the
 * rig's groups and fixtures by name, key or address; the groups, then the fixtures under their bars in
 * Check's *By bar* order, each with its level. A tap opens the fixture sheet over the list at half
 * height, not modal, so the list still scrolls and another tap moves the sheet onto that target. The
 * sheet is the existing one, whole: its writes are ordinary programmer values.
 */
export function PhoneControl() {
  const { projectId } = useParams<{ projectId: string }>()
  const id = Number(projectId)
  const { data: projects, isError } = useProjectListQuery()
  const project = projects?.find((p) => p.id === id)

  if (projects == null || project == null) {
    return (
      <PhoneShell title="Control">
        {projects == null && !isError ? (
          <div className="flex justify-center py-8">
            <Loader2 className="size-6 animate-spin text-muted-foreground" />
          </div>
        ) : (
          <p className="py-8 text-center text-sm text-destructive">
            {isError ? 'Couldn’t load the projects' : 'Project not found'}
          </p>
        )}
      </PhoneShell>
    )
  }
  if (!project.isCurrent) {
    return (
      <PhoneShell title="Control">
        <p className="p-6 text-center text-sm text-muted-foreground" data-not-on-rig="">
          {project.name} isn&rsquo;t on the rig. Control sets the rig that&rsquo;s live.
        </p>
      </PhoneShell>
    )
  }
  return <ControlOnRig projectId={id} />
}

function ControlOnRig({ projectId }: { projectId: number }) {
  const [query, setQuery] = useState('')
  const [target, setTarget] = useState<SheetTarget | null>(null)
  const { data: patches } = useVisiblePatchListQuery(projectId)
  const { data: riggings } = useRiggingListQuery(projectId)
  const { data: groups } = useGroupListQuery()
  const { fixtureByKey } = useFixtureLookup()

  const loading = patches == null || riggings == null || groups == null
  const shownGroups = (groups ?? []).filter((g) => groupMatches(g, query))
  const sections = loading ? [] : controlSections(patches, riggings, (p) => patchMatches(p, query))
  const openId = target != null ? targetId(target) : null
  const isOpen = (t: SheetTarget) => targetId(t) === openId
  const bottomSheet = useEditorForm() === 'bottom-sheet'
  const openOn = (t: SheetTarget) => (e: MouseEvent<HTMLElement>) => {
    const row = e.currentTarget
    setTarget(t)
    // The bottom sheet covers the lower half: the row's scroll margin keeps it above, once the
    // spacer under the list is drawn.
    if (bottomSheet) requestAnimationFrame(() => row.scrollIntoView({ block: 'nearest', behavior: 'smooth' }))
  }

  return (
    <PhoneShell title="Control">
      <div className="flex flex-col" data-phone-control="">
        <div className="sticky top-0 z-10 border-b bg-background p-2">
          <Input
            type="search"
            inputMode="search"
            placeholder="Filter fixtures and groups"
            aria-label="Filter fixtures and groups"
            value={query}
            onChange={(e) => setQuery(e.target.value)}
          />
        </div>
        {loading ? (
          <div className="flex justify-center py-8">
            <Loader2 className="size-6 animate-spin text-muted-foreground" />
          </div>
        ) : shownGroups.length === 0 && sections.length === 0 ? (
          <p className="py-8 text-center text-sm text-muted-foreground" data-control-empty="">
            {query.trim() === '' ? 'Nothing patched on the rig.' : `Nothing matches “${query.trim()}”.`}
          </p>
        ) : (
          <>
            {shownGroups.length > 0 && (
              <ControlSection title="Groups" id="groups">
                {shownGroups.map((group) => {
                  const t: SheetTarget = { type: 'group', name: group.name }
                  return (
                    <ControlRow key={group.name} open={isOpen(t)} onClick={openOn(t)} data-control-group={group.name}>
                      <span className="min-w-0 flex-1 truncate">{group.name}</span>
                      <span className="shrink-0 text-xs text-muted-foreground tabular-nums">{group.memberCount}</span>
                    </ControlRow>
                  )
                })}
              </ControlSection>
            )}
            {sections.map((section) => (
              <ControlSection key={section.id} title={section.title} id={section.id}>
                {section.patches.map((patch) => {
                  const t: SheetTarget = { type: 'fixture', key: patch.key }
                  return (
                    <ControlRow key={patch.key} open={isOpen(t)} onClick={openOn(t)} data-control-fixture={patch.key}>
                      <span className="flex min-w-0 flex-1 flex-col">
                        <span className="truncate">{patch.displayName}</span>
                        <span className="text-xs text-muted-foreground tabular-nums">
                          {formatPatchAddress(patch.universe, patch.startChannel)}
                        </span>
                      </span>
                      <FixtureLevel fixture={fixtureByKey.get(patch.key)} />
                    </ControlRow>
                  )
                })}
              </ControlSection>
            ))}
          </>
        )}
        {/* Room to scroll the last rows above the bottom sheet, which covers the lower half. */}
        {target != null && bottomSheet && <div aria-hidden data-control-spacer="" className="h-[50svh] shrink-0" />}
      </div>
      <TargetFixtureSheet
        target={target}
        onClose={() => setTarget(null)}
        modal={false}
        description="The values, FX and layers of the fixture or group picked in Control"
        marker="control-sheet"
      />
    </PhoneShell>
  )
}

function targetId(target: SheetTarget): string {
  return target.type === 'fixture' ? `fixture:${target.key}` : `group:${target.name}`
}

function ControlSection({ title, id, children }: { title: string; id: string; children: ReactNode }) {
  return (
    <section className="flex flex-col" data-control-section={id}>
      <h3 className="bg-muted/40 px-3 pt-3 pb-1 text-xs font-semibold text-muted-foreground">{title}</h3>
      {children}
    </section>
  )
}

function ControlRow({
  open,
  onClick,
  children,
  ...data
}: {
  open: boolean
  onClick: (e: MouseEvent<HTMLElement>) => void
  children: ReactNode
} & { [key: `data-${string}`]: string }) {
  return (
    <button
      type="button"
      onClick={onClick}
      aria-current={open ? 'true' : undefined}
      {...data}
      className={cn(
        'flex min-h-12 w-full scroll-mt-14 scroll-mb-[50svh] items-center gap-3 border-b px-3 py-1.5 text-left text-sm active:bg-accent',
        open && 'bg-accent',
      )}
    >
      {children}
      <ChevronRight className="size-4 shrink-0 text-muted-foreground" aria-hidden />
    </button>
  )
}

/**
 * The fixture's level as the output has it: its dimmer, else its elements' dimmers, else its colour's
 * brightest emitter, or its elements', as the stage reads a dimmerless head. Nothing for a fixture with
 * none of them.
 */
function FixtureLevel({ fixture }: { fixture: Fixture | undefined }) {
  if (fixture == null) return null
  const dimmer = findDimmerAttribute(fixture.attributes)
  if (dimmer != null) return <SliderLevel attribute={dimmer} />
  const elementDimmer = fixture.elementGroupAttributes?.find(
    (p): p is GroupSliderAttributeDescriptor => p.type === 'slider' && p.category === 'dimmer',
  )
  if (elementDimmer != null) return <ElementsLevel attribute={elementDimmer} />
  const colour = fixture.attributes.find((p): p is ColourAttributeDescriptor => p.type === 'colour')
  if (colour != null) return <ColourLevel attribute={colour} />
  const elementColour = findGroupColourSource(fixture)
  if (elementColour != null) return <ElementsColourLevel attribute={elementColour} />
  return null
}

function Level({ text }: { text: string }) {
  return (
    <span className="shrink-0 text-sm tabular-nums" data-control-level="">
      {text}
    </span>
  )
}

function SliderLevel({ attribute }: { attribute: SliderAttributeDescriptor }) {
  return <Level text={`${toPct(useSliderValue(attribute))}%`} />
}

function ElementsLevel({ attribute }: { attribute: GroupSliderAttributeDescriptor }) {
  return <Level text={useGroupSliderValues(attribute).displayText} />
}

function ColourLevel({ attribute }: { attribute: ColourAttributeDescriptor }) {
  const { r, g, b, w, a, uv } = useColourValue(attribute)
  return <Level text={`${Math.round(colourMagnitude(r, g, b, w, a, uv) * 100)}%`} />
}

function ElementsColourLevel({ attribute }: { attribute: GroupColourAttributeDescriptor }) {
  const levels = useGroupColourValues(attribute).members.map((m) =>
    Math.round(colourMagnitude(m.r, m.g, m.b, m.w, m.a, m.uv) * 100),
  )
  if (levels.length === 0) return null
  const min = Math.min(...levels)
  const max = Math.max(...levels)
  return <Level text={min === max ? `${min}%` : `${min}-${max}%`} />
}
