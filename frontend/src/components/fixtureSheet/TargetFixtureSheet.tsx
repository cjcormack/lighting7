import { useEffect, useState } from 'react'
import { Sheet, SheetContent, SheetDescription, SheetTitle } from '@/components/ui/sheet'
import { useEditorForm } from '@/components/editor/EditorSurface'
import { FixtureSheet } from './FixtureSheet'
import { PhoneSheet } from './PhoneSheet'
import { SheetCloseContext } from './sheetContext'
import { useFixtureLookup } from '@/hooks/useFixtureLookup'
import { useGroupListQuery } from '@/store/groups'

/** What a host opens the fixture sheet on: a fixture, or a group. */
export type SheetTarget = { type: 'fixture'; key: string } | { type: 'group'; name: string }

/**
 * **The fixture sheet over a view**, opened on a fixture or a group by a host that has no sheet of its
 * own: the busk view's rig tiles and the phone's Control list.
 *
 * Its form is the editor kit's (`useEditorForm`). On a desk it is the pop-up's own 512px right-hand
 * Radix sheet (`host="popup"`) rather than `EditorSurface`'s narrower side form, since the sheet draws
 * its own header. On a phone it is the fixture sheet's **phone** host (`PhoneSheet`, the Stage view's,
 * so a phone has one fixture sheet): the three-height bottom sheet held upright, the right-hand sheet
 * held landscape, finger-sized rows. [modal] is the host's call, as `PhoneSheet` says, in either form. A group's member
 * opens its own sheet in place, as the group sheet's Members view does. [marker] names a `data-`
 * attribute the sheet carries, valued `bottom` or `side`.
 */
export function TargetFixtureSheet({
  target,
  onClose,
  modal,
  description,
  marker,
}: {
  target: SheetTarget | null
  onClose: () => void
  modal: boolean
  description: string
  marker: string
}) {
  const form = useEditorForm()
  const { fixtureByKey } = useFixtureLookup()
  const { data: groups } = useGroupListQuery()
  // A member opened from the group sheet's Members view, in place of the group.
  const [member, setMember] = useState<string | null>(null)
  useEffect(() => setMember(null), [target])
  // What the sheet draws: the target, held through the close — the host clears `target` at once,
  // and Radix animates the sheet out for 300ms, which would otherwise show the bare fallback title.
  const [shown, setShown] = useState<SheetTarget | null>(target)
  if (target != null && target !== shown) setShown(target)

  const fixtureKey = member ?? (shown?.type === 'fixture' ? shown.key : null)
  const fixture = fixtureKey != null ? fixtureByKey.get(fixtureKey) : undefined
  const group = member == null && shown?.type === 'group' ? groups?.find((g) => g.name === shown.name) : undefined
  const host = form === 'popover' ? 'popup' : 'phone'

  const sheet =
    fixture != null ? (
      <FixtureSheet key={fixture.key} fixture={fixture} host={host} titleComponent={SheetTitle} />
    ) : group != null ? (
      <FixtureSheet key={group.name} group={group} host={host} titleComponent={SheetTitle} onOpenMember={setMember} />
    ) : (
      <SheetTitle className="p-4">{shown?.type === 'group' ? shown.name : 'Fixture'}</SheetTitle>
    )
  const body = <SheetCloseContext.Provider value={onClose}>{sheet}</SheetCloseContext.Provider>
  const markedAs = (value: 'bottom' | 'side') => ({ [`data-${marker}`]: value })

  if (form !== 'popover') {
    return (
      <PhoneSheet
        open={target != null}
        onClose={onClose}
        form={form}
        modal={modal}
        description={description}
        {...markedAs(form === 'bottom-sheet' ? 'bottom' : 'side')}
      >
        {body}
      </PhoneSheet>
    )
  }
  return (
    <Sheet open={target != null} onOpenChange={(open) => !open && onClose()} modal={modal}>
      <SheetContent
        side="right"
        {...markedAs('side')}
        className="flex flex-col gap-0 p-0 sm:max-w-lg"
        onInteractOutside={modal ? undefined : (e) => e.preventDefault()}
        onOpenAutoFocus={modal ? undefined : (e) => e.preventDefault()}
      >
        <SheetDescription className="sr-only">{description}</SheetDescription>
        {body}
      </SheetContent>
    </Sheet>
  )
}
