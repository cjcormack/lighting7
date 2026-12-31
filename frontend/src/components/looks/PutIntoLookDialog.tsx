import { useCallback, useEffect, useRef, useState } from 'react'
import { Loader2 } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { plural } from '@/components/programmer/writeToasts'
import { formatError } from '@/lib/formatError'
import { LookImpactLines } from './LookImpactLines'
import type { PutIntoLookRequest, PutIntoLookResponse, PutIntoLookValue } from '@/api/looksApi'

/**
 * *Put into the Look…*'s confirm: the desk's plan for [values], and the write once it is agreed. It
 * opens on the plan — each Look with its own count and the cues it changes, or why it is refused —
 * and sends that plan's token to do it. A plan overtaken since comes back afresh, and is asked again.
 */
export function PutIntoLookDialog({
  values,
  send,
  onClose,
}: {
  /** What is being put in; null is closed. */
  values: readonly PutIntoLookValue[] | null
  /** Plan it, or with a token do it — and say so. */
  send: (request: PutIntoLookRequest) => Promise<PutIntoLookResponse>
  onClose: () => void
}) {
  const [plan, setPlan] = useState<PutIntoLookResponse | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)
  const turnRef = useRef(0)
  const sendRef = useRef(send)
  sendRef.current = send

  const ask = useCallback(async (request: PutIntoLookRequest): Promise<PutIntoLookResponse | null> => {
    const turn = ++turnRef.current
    setBusy(true)
    setError(null)
    try {
      const answer = await sendRef.current(request)
      if (turn !== turnRef.current) return null
      setPlan(answer)
      return answer
    } catch (e) {
      if (turn === turnRef.current) setError(formatError(e))
      return null
    } finally {
      if (turn === turnRef.current) setBusy(false)
    }
  }, [])

  useEffect(() => {
    if (values == null) {
      turnRef.current += 1
      return
    }
    setPlan(null)
    void ask({ values })
  }, [values, ask])

  const unset = plan?.unset ?? null
  const chosen = unset?.chosenLookId ?? undefined
  const token = plan?.token ?? null
  const looks = plan?.looks ?? []
  const refused = (plan?.refusals.length ?? 0) > 0

  const confirm = async () => {
    if (values == null || token == null) return
    const answer = await ask({ values, addToLookId: chosen, token })
    if (answer?.applied !== true) return
    onClose()
  }

  return (
    <Dialog open={values != null} onOpenChange={(open) => !open && onClose()}>
      <DialogContent data-put-into-look>
        <DialogHeader>
          <DialogTitle>{looks.length === 1 ? `Put into ${looks[0].lookName}?` : 'Put into the Look?'}</DialogTitle>
          <DialogDescription>
            Nothing moves in the cue you are in. Every other cue using the Look follows it.
          </DialogDescription>
        </DialogHeader>
        <div className="max-h-[50vh] space-y-4 overflow-y-auto overscroll-contain">
          {plan?.stale && (
            <p role="status" className="text-sm text-amber-600 dark:text-amber-500">
              Something has changed since. This is what it would do now.
            </p>
          )}
          {error != null && <p role="alert" className="text-sm text-destructive">{error}</p>}
          {plan == null && error == null && <p className="text-sm text-muted-foreground">Working out what it would change…</p>}
          {plan?.refusals.map((refusal) => (
            <p key={`${refusal.code}:${refusal.message}`} role="alert" className="text-sm text-destructive">
              {refusal.message}
            </p>
          ))}
          {unset != null && (
            <fieldset className="space-y-1" disabled={busy}>
              <legend className="text-sm">No Look here sets {plural(unset.values, 'value')}. Add to:</legend>
              {unset.candidates.map((look) => (
                <label key={look.lookId} className="flex items-center gap-2 text-sm">
                  <input
                    type="radio"
                    name="put-into-look"
                    className="size-4"
                    checked={chosen === look.lookId}
                    onChange={() => values != null && void ask({ values, addToLookId: look.lookId })}
                  />
                  <span className="truncate">{look.lookName}</span>
                </label>
              ))}
            </fieldset>
          )}
          {!refused &&
            looks.map((look) => (
              <section key={look.lookId} data-put-look={look.lookId} className="space-y-1">
                <h3 className="text-sm font-medium">
                  {look.lookName} <span className="font-normal text-muted-foreground">takes {plural(look.values, 'value')}</span>
                </h3>
                <LookImpactLines impact={look} />
              </section>
            ))}
        </div>
        <DialogFooter>
          <Button variant="outline" onClick={onClose}>
            {refused ? 'Close' : 'Cancel'}
          </Button>
          {!refused && (
            <Button onClick={() => void confirm()} disabled={token == null || busy}>
              {busy && <Loader2 className="size-4 animate-spin" />}
              Put into {looks.length > 1 ? `${looks.length} Looks` : 'the Look'}
            </Button>
          )}
        </DialogFooter>
      </DialogContent>
    </Dialog>
  )
}

/** What a put landed, for its toast. */
export function putNote(response: PutIntoLookResponse): string {
  if (response.looks.length === 0) return 'Put into the Look'
  const values = response.looks.reduce((n, look) => n + look.values, 0)
  return `${plural(values, 'value')} put into ${response.looks.map((look) => look.lookName).join(', ')}`
}
