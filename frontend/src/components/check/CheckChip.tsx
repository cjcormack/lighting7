import { ScanEye } from 'lucide-react'
import { cn } from '@/lib/utils'
import { checkFixtureName } from '@/lib/check'
import { useCheck, useEndCheckMutation } from '@/store/check'
import { useVisiblePatchListQuery } from '@/store/patches'
import { useIsDeskConnected } from '@/store/status'

/**
 * The **Check** chip (phone-views plan D17): drawn on every desk window while a check is up, since
 * the light stays up when the phone that started it goes. It names the fixture, *Alone* when on, and
 * who started it, with *End*, which is anyone's. In the app header beside the ARMED chip, in the
 * `ShowHeader` while immersive, and in the phone shell on every view but Check.
 *
 * Nothing while no check runs.
 */
export function CheckChip({ className }: { className?: string }) {
  const check = useCheck()
  const connected = useIsDeskConnected()
  const projectId = check.projectId
  const { data: patches } = useVisiblePatchListQuery(projectId ?? 0, { skip: !check.active || projectId == null })
  const [end, { isLoading }] = useEndCheckMutation()
  if (!check.active || projectId == null) return null

  const name = checkFixtureName(check, patches)
  const parts = ['Check', name ?? 'starting', check.alone ? 'Alone' : null, check.startedBy].filter(
    (p): p is string => p != null && p !== '',
  )
  const label = parts.join(' · ')

  return (
    <span
      data-check-chip=""
      className={cn(
        'inline-flex h-7 min-w-0 max-w-72 shrink items-center gap-1.5 rounded-md border border-primary/60 bg-card pl-2 text-[11px] font-semibold text-foreground shadow-sm',
        className,
      )}
      title={`${label}. End puts the stage back.`}
    >
      <ScanEye className="size-3.5 shrink-0 text-primary" />
      <span className="min-w-0 truncate">{label}</span>
      <button
        type="button"
        onClick={() => void end({ projectId })}
        disabled={isLoading || !connected}
        className="h-full shrink-0 rounded-r-md border-l border-primary/40 px-2 font-bold underline-offset-2 hover:bg-primary/10 hover:underline disabled:opacity-60"
        aria-label={`End the check${name != null ? ` on ${name}` : ''}`}
      >
        End
      </button>
    </span>
  )
}
