import { useEffect, useState } from "react"
import { useDispatch } from "react-redux"
import { AlertTriangle, Clock, Loader2 } from "lucide-react"
import { toast } from "sonner"
import { lightingApi } from "@/api/lightingApi"
import { restApi } from "@/store/restApi"
import {
  useCloudSyncTakeMutation,
  useCloudSyncWaitingQuery,
  useLazyCloudSyncWaitingReviewQuery,
  type SyncRunResult,
  type WaitingChange,
  type WaitingReview,
} from "@/store/cloudSync"
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog"
import { Alert, AlertDescription } from "@/components/ui/alert"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import { errorCode } from "@/lib/venueSyncRefusal"
import { formatError } from "@/lib/formatError"
import { cn } from "@/lib/utils"

/** *3 changes waiting from Office desk*: the words for [count] of other desks' changes from the desks [from]. */
export function waitingSentence(count: number, from: string[]): string {
  const changes = count === 1 ? "1 change" : `${count} changes`
  const desks =
    from.length === 0
      ? "other desks"
      : from.length === 1
        ? from[0]
        : `${from.slice(0, -1).join(", ")} and ${from[from.length - 1]}`
  return `${changes} waiting from ${desks}`
}

/** The count of what waits for [projectId], kept current by the cloud-sync stream. Every cloud-sync route is an admin's. */
export function useWaitingCount(projectId: number, { skip = false }: { skip?: boolean } = {}) {
  const dispatch = useDispatch()
  const query = useCloudSyncWaitingQuery(projectId, { skip })
  useEffect(() => {
    if (skip) return
    const sub = lightingApi.cloudSync.subscribeWaiting((event) => {
      if (event.projectId === projectId) dispatch(restApi.util.invalidateTags(["CloudSyncWaiting"]))
    })
    return () => sub.unsubscribe()
  }, [skip, projectId, dispatch])
  return query.data
}

/**
 * The count on the Sync tab and the show's home: nothing while nothing waits, else which desks' changes wait and that
 * they come in when the show stops.
 */
export function WaitingLine({ projectId, className }: { projectId: number; className?: string }) {
  const waiting = useWaitingCount(projectId)
  if (!waiting || waiting.count === 0) return null
  return (
    <div className={cn("flex items-start gap-2 text-xs", className)} data-sync-waiting="">
      <Clock className="mt-0.5 size-3.5 shrink-0 text-amber-600" />
      <span className="min-w-0">
        <span className="font-medium">{waitingSentence(waiting.count, waiting.from)}</span>
        <span className="block text-muted-foreground">
          They come in when the show stops. Your own changes are still being sent.
        </span>
      </span>
    </div>
  )
}

const CHANGE_WORDS: Record<WaitingChange, string> = { ADDED: "new", CHANGED: "changed", REMOVED: "deleted" }

/**
 * What waits, before it comes in during a show: each record and what it is, what would move on stage and the fixtures
 * that would reload. *Take them now* is held to what was shown: if it has changed, the dialog reads it again and asks
 * again. With [onApply] it asks before applying a resolved conflict instead, and applies, held to it the same way.
 */
export function WaitingChangesDialog({
  projectId,
  open,
  onOpenChange,
  onApply,
}: {
  projectId: number
  open: boolean
  onOpenChange: (open: boolean) => void
  onApply?: (expect: string) => Promise<SyncRunResult>
}) {
  const [read, { data: review, isFetching, error: readError }] = useLazyCloudSyncWaitingReviewQuery()
  const [take, { isLoading: taking }] = useCloudSyncTakeMutation()
  const [applying, setApplying] = useState(false)
  const [changed, setChanged] = useState(false)

  useEffect(() => {
    if (!open) return
    setChanged(false)
    read(projectId)
  }, [open, projectId, read])

  const busy = taking || applying
  const close = () => {
    if (!busy) onOpenChange(false)
  }

  const takeNow = async () => {
    if (!review) return
    const id = `cloud-sync-${projectId}`
    setApplying(true)
    try {
      const result = onApply
        ? await onApply(review.token)
        : await take({ projectId, expect: review.token }).unwrap()
      if (result.outcome === "CONFLICTS_PENDING") toast.warning(result.message, { id })
      else toast.success(result.message || (onApply ? "Conflicts applied" : "Changes taken"), { id })
      onOpenChange(false)
    } catch (err) {
      if (errorCode(err) === "WAITING_CHANGED") {
        setChanged(true)
        read(projectId)
      } else {
        toast.error(`${onApply ? "Apply" : "Sync"} failed: ${formatError(err)}`, { id })
      }
    } finally {
      setApplying(false)
    }
  }

  return (
    <Dialog open={open} onOpenChange={(next) => (next ? onOpenChange(true) : close())}>
      <DialogContent className="flex max-h-[85vh] flex-col sm:max-w-lg" showCloseButton={!busy}>
        <DialogHeader>
          <DialogTitle className="pr-8">
            {review && review.count > 0 ? waitingSentence(review.count, review.from) : "Changes waiting"}
          </DialogTitle>
          <DialogDescription>
            {onApply
              ? review && review.count === 0
                ? "A show is on. Applying the conflict's choices brings none of other desks' changes into it."
                : "A show is on. Applying the conflict's choices brings other desks' changes into it."
              : "They come in when the show stops, or now if you take them."}
          </DialogDescription>
        </DialogHeader>
        <div className="-mx-6 min-h-0 flex-1 space-y-3 overflow-y-auto px-6 text-sm">
          {changed && (
            <Alert>
              <AlertTriangle className="size-4" />
              <AlertDescription>What is waiting changed since this opened. This is what it is now.</AlertDescription>
            </Alert>
          )}
          {review && !isFetching ? (
            <WaitingBody review={review} applying={!!onApply} />
          ) : readError ? (
            <Alert variant="destructive">
              <AlertTriangle className="size-4" />
              <AlertDescription>{formatError(readError)}</AlertDescription>
            </Alert>
          ) : (
            <p className="flex items-center gap-2 text-muted-foreground">
              <Loader2 className="size-4 animate-spin" /> Reading what is waiting…
            </p>
          )}
        </div>
        <DialogFooter>
          <Button variant="outline" disabled={busy} onClick={close}>
            {onApply ? "Cancel" : "After the show"}
          </Button>
          <Button
            disabled={busy || isFetching || !review || (!onApply && review.count === 0)}
            onClick={takeNow}
            data-take-waiting=""
          >
            {busy && <Loader2 className="size-4 animate-spin" />}
            {onApply ? "Apply now" : "Take them now"}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  )
}

function WaitingBody({ review, applying }: { review: WaitingReview; applying: boolean }) {
  if (review.count === 0) {
    return (
      <p className="text-muted-foreground">
        {applying ? "The choices keep this desk's version of each change, so nothing on stage moves." : "Nothing is waiting now."}
      </p>
    )
  }
  return (
    <>
      {review.reloadsShow ? (
        <Alert>
          <AlertTriangle className="size-4" />
          <AlertDescription>The whole show reloads to take them, and a GO may wait behind it.</AlertDescription>
        </Alert>
      ) : review.mayHoldGo ? (
        <Alert>
          <AlertTriangle className="size-4" />
          <AlertDescription>So many changes take a moment to go in, and a GO may wait behind them.</AlertDescription>
        </Alert>
      ) : null}
      <section className="space-y-1" data-waiting-moves="">
        <h3 className="text-xs font-semibold uppercase tracking-wider text-muted-foreground">On stage</h3>
        {review.moves.length === 0 && review.fixtures.length === 0 ? (
          <p className="text-muted-foreground">Nothing on stage moves.</p>
        ) : (
          <ul className="list-disc space-y-0.5 pl-5">
            {review.moves.map((move) => (
              <li key={move}>{move}</li>
            ))}
            {review.fixtures.length > 0 && (
              <li data-waiting-fixtures="">
                {review.fixtures.length === 1 ? "This fixture reloads" : "These fixtures reload"}:{" "}
                {review.fixtures.join(", ")}
              </li>
            )}
          </ul>
        )}
      </section>
      {review.kinds.map((kind) => (
        <section key={kind.folder} className="space-y-1">
          <h3 className="text-xs font-semibold uppercase tracking-wider text-muted-foreground">
            {kind.records.length} {kind.records.length === 1 ? kind.noun : kind.plural}
          </h3>
          <ul className="space-y-0.5">
            {kind.records.map((record) => (
              <li key={record.uuid} className="flex items-baseline justify-between gap-2">
                <span className="min-w-0 break-words">{record.label}</span>
                <Badge variant="outline" className="shrink-0 font-normal">
                  {CHANGE_WORDS[record.change]}
                </Badge>
              </li>
            ))}
          </ul>
        </section>
      ))}
    </>
  )
}
