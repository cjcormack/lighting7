import { useState, type ReactNode } from 'react'
import { Check, Play, StickyNote } from 'lucide-react'
import type { CheckOrder, CheckState } from '@/api/checkWsApi'
import type { FixturePatch } from '@/api/patchApi'
import type { RiggingDto } from '@/api/riggingApi'
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from '@/components/ui/alert-dialog'
import { CHECK_ORDER_LABEL, checkTally } from '@/lib/check'
import { checkListSections, type CheckListRow } from '@/lib/checkList'
import { cn } from '@/lib/utils'
import { ignoreReportedError } from '@/store/errorToastMiddleware'
import { useGoToCheckMutation, useResetCheckMutation, useSetCheckOrderMutation } from '@/store/check'
import { useGroupListQuery } from '@/store/groups'

const ORDERS: readonly CheckOrder[] = ['BAR', 'ADDRESS', 'GROUP', 'SELECTION']

/**
 * The body of Check's list: the four orders as chips, the fixtures under their bars (their universes
 * *By address*) with their marks and open notes, and a tap to bring one up. The fixtures Locate can
 * bring nothing up on are listed last and do nothing. Check's view draws it in its own shell, with
 * *‹ Check* and *New check* in the header.
 */
export function CheckListBody({
  projectId,
  check,
  patches,
  riggings,
  connected,
  noted,
  onJumped,
}: {
  projectId: number
  check: CheckState
  patches: readonly FixturePatch[] | undefined
  riggings: readonly RiggingDto[] | undefined
  connected: boolean
  /** The patches with an open note, by uuid. */
  noted?: ReadonlyMap<string, unknown>
  onJumped: () => void
}) {
  const [goTo, { isLoading: jumping }] = useGoToCheckMutation()
  const { sections, apart } = checkListSections(check, patches, riggings, noted)

  const jump = (key: string) => {
    goTo({ projectId, key }).unwrap().then(onJumped, ignoreReportedError)
  }

  return (
    <div className="flex flex-col gap-3 p-3" data-check-list="">
      <OrderChips projectId={projectId} check={check} connected={connected} />
      {sections.length === 0 && (
        <p className="py-6 text-center text-sm text-muted-foreground" data-check-list-empty="">
          Nothing to check in this order.
        </p>
      )}
      {sections.map((section, i) => (
        <section key={`${i}-${section.title}`} className="flex flex-col">
          <h3 className="pb-1 text-xs font-semibold text-muted-foreground">
            {section.title} · {section.rows.length}
          </h3>
          {section.rows.map((row) => (
            <ListRow key={row.key} row={row} disabled={!connected || jumping} onClick={() => jump(row.key)} />
          ))}
        </section>
      ))}
      {apart.length > 0 && (
        <section className="flex flex-col" data-check-apart="">
          <h3 className="pb-1 text-xs font-semibold text-muted-foreground">Nothing to bring up · {apart.length}</h3>
          {apart.map((row) => (
            <ListRow key={row.key} row={row} />
          ))}
        </section>
      )}
    </div>
  )
}

/**
 * One fixture: its mark (OK, the one up, or none yet), its name, a note's mark and its address. Apart,
 * it does nothing.
 */
function ListRow({ row, disabled, onClick }: { row: CheckListRow; disabled?: boolean; onClick?: () => void }) {
  const content = (
    <>
      <span className="flex w-5 shrink-0 justify-center" aria-hidden>
        {row.up ? (
          <Play className="size-3.5 fill-current" />
        ) : row.ok ? (
          <Check className="size-4 text-green-600" />
        ) : null}
      </span>
      <span className="min-w-0 flex-1 truncate">{row.name}</span>
      {row.ok && <span className="sr-only">OK</span>}
      {row.noted && (
        <span className="shrink-0 text-amber-600 dark:text-amber-400" title="Open note" data-check-row-note="">
          <StickyNote className="size-3.5" aria-hidden />
          <span className="sr-only">Open note</span>
        </span>
      )}
      <span className="shrink-0 text-xs tabular-nums text-muted-foreground">{row.address}</span>
    </>
  )
  const className = cn(
    'flex min-h-11 items-center gap-2 border-b px-1 text-left text-sm',
    row.up && 'bg-accent font-semibold',
  )
  if (onClick == null) {
    return (
      <div className={cn(className, 'text-muted-foreground')} data-check-row={row.key}>
        {content}
      </div>
    )
  }
  return (
    <button
      type="button"
      className={className}
      disabled={disabled}
      onClick={onClick}
      data-check-row={row.key}
      aria-current={row.up || undefined}
    >
      {content}
    </button>
  )
}

/** The four orders. *A group* opens the groups to pick from; picking one, or another order, rebuilds the list. */
function OrderChips({ projectId, check, connected }: { projectId: number; check: CheckState; connected: boolean }) {
  const [setOrder, { isLoading }] = useSetCheckOrderMutation()
  const [picking, setPicking] = useState(false)
  const { data: groups } = useGroupListQuery(undefined, { skip: !picking && check.order !== 'GROUP' })
  const disabled = !connected || isLoading

  const pick = (order: CheckOrder) => {
    if (order === 'GROUP') {
      setPicking((p) => !p)
      return
    }
    setPicking(false)
    void setOrder({ projectId, order }).unwrap().catch(ignoreReportedError)
  }

  return (
    <div className="flex flex-col gap-2">
      <div className="flex flex-wrap gap-1.5" role="group" aria-label="Order">
        {ORDERS.map((order) => (
          <Chip key={order} on={check.order === order} disabled={disabled} onClick={() => pick(order)}>
            {order === 'GROUP' && check.order === 'GROUP' && check.group != null
              ? check.group
              : CHECK_ORDER_LABEL[order]}
          </Chip>
        ))}
      </div>
      {picking && (
        <div className="flex flex-wrap gap-1.5 rounded-lg border p-2" role="group" aria-label="Group" data-check-groups="">
          {groups == null ? (
            <span className="text-xs text-muted-foreground">Loading groups…</span>
          ) : groups.length === 0 ? (
            <span className="text-xs text-muted-foreground">This rig has no groups.</span>
          ) : (
            groups.map((group) => (
              <Chip
                key={group.name}
                on={check.order === 'GROUP' && check.group === group.name}
                disabled={disabled}
                onClick={() => {
                  setOrder({ projectId, order: 'GROUP', group: group.name })
                    .unwrap()
                    .then(() => setPicking(false), ignoreReportedError)
                }}
              >
                {group.name}
              </Chip>
            ))
          )}
        </div>
      )}
    </div>
  )
}

function Chip({
  on,
  disabled,
  onClick,
  children,
}: {
  on: boolean
  disabled: boolean
  onClick: () => void
  children: ReactNode
}) {
  return (
    <button
      type="button"
      aria-pressed={on}
      disabled={disabled}
      onClick={onClick}
      className={cn(
        'h-8 rounded-full border px-3 text-sm disabled:opacity-50',
        on ? 'border-primary bg-primary text-primary-foreground' : 'bg-background',
      )}
    >
      {children}
    </button>
  )
}

/** *New check*'s confirmation, which names the tally it clears. */
export function CheckResetConfirm({
  projectId,
  check,
  open,
  onOpenChange,
  onReset,
}: {
  projectId: number
  check: CheckState
  open: boolean
  onOpenChange: (open: boolean) => void
  onReset: () => void
}) {
  const [reset] = useResetCheckMutation()
  const tally = checkTally(check)
  return (
    <AlertDialog open={open} onOpenChange={onOpenChange}>
      <AlertDialogContent>
        <AlertDialogHeader>
          <AlertDialogTitle>Start a new check?</AlertDialogTitle>
          <AlertDialogDescription>
            This puts the stage back and clears the tally: {tally.seen > 0 ? `at ${tally.seen} of ${tally.total}` : `${tally.total} ${tally.total === 1 ? 'fixture' : 'fixtures'}`}, {tally.ok} OK.
          </AlertDialogDescription>
        </AlertDialogHeader>
        <AlertDialogFooter>
          <AlertDialogCancel>Keep it</AlertDialogCancel>
          <AlertDialogAction
            onClick={(event) => {
              event.preventDefault()
              reset({ projectId })
                .unwrap()
                .then(() => {
                  onOpenChange(false)
                  onReset()
                }, ignoreReportedError)
            }}
          >
            New check
          </AlertDialogAction>
        </AlertDialogFooter>
      </AlertDialogContent>
    </AlertDialog>
  )
}
