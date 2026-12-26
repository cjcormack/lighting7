import { useLayoutEffect, useSyncExternalStore } from 'react'
import { CircleAlert, LoaderCircle } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { useAnyUnsaved, useSaveState } from '@/hooks/useSaveState'
import { saveQueue, saveWords } from '@/lib/saveQueue'
import { cn } from '@/lib/utils'

/** Views on screen saying it themselves, which the window's own banner leaves to them. */
let saying = 0
const listeners = new Set<() => void>()

function say(by: 1 | -1) {
  saying += by
  for (const fn of [...listeners]) fn()
}

function useSaidInView(): boolean {
  return useSyncExternalStore(
    (fn) => {
      listeners.add(fn)
      return () => {
        listeners.delete(fn)
      }
    },
    () => saying > 0,
  )
}

/**
 * What a slow or stopped desk has not saved (`docs/ui-saving.md`), at the top of the view that edits:
 * nothing while saves keep up. *Save now* and *Discard* are the question a gap of more than ten
 * seconds leaves.
 */
export function SaveBanner() {
  useLayoutEffect(() => {
    say(1)
    return () => say(-1)
  }, [])
  return <SaveBannerBody />
}

/** The same, for any other view of a window with changes not saved: moving there keeps them, and their warning. */
export function WindowSaveBanner() {
  const unsaved = useAnyUnsaved()
  const said = useSaidInView()
  return said || !unsaved ? null : <SaveBannerBody />
}

function SaveBannerBody() {
  const state = useSaveState()
  const words = saveWords(state)
  if (words == null) return null
  const behind = state.phase === 'behind'
  return (
    <div
      role={behind ? 'status' : 'alert'}
      data-save-state={state.phase}
      className={cn(
        'flex shrink-0 items-center gap-2 border-b px-3 py-1 text-xs',
        behind ? 'text-muted-foreground' : 'border-amber-500/40 bg-amber-500/10 text-amber-700 dark:text-amber-300',
      )}
    >
      {state.phase === 'behind' || state.phase === 'full' ? (
        <LoaderCircle aria-hidden className="size-3.5 shrink-0 animate-spin" />
      ) : (
        <CircleAlert aria-hidden className="size-3.5 shrink-0" />
      )}
      <span className="min-w-0 truncate">{words}</span>
      {state.phase === 'ask' && (
        <>
          <Button size="sm" className="h-6 px-2 text-xs" onClick={() => saveQueue.saveNow()}>
            Save now
          </Button>
          <Button variant="outline" size="sm" className="h-6 px-2 text-xs" onClick={() => saveQueue.discard()}>
            Discard
          </Button>
        </>
      )}
    </div>
  )
}
