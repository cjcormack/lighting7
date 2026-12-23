import { useCallback, useMemo, useRef } from 'react'
import { Plus, X } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select'
import { EditorLabel } from '@/components/editor/EditorLabel'
import { useFieldAutosave } from '@/hooks/useFieldAutosave'
import { useFieldDraft } from '@/hooks/useFieldDraft'
import { useSpeedMasterListQuery } from '@/store/speedMasters'
import type { SpeedMaster } from '@/api/speedMastersApi'
import type { Cue, CueSpeedMaster } from '@/api/cuesApi'
import { useCueTempos } from './useCueTempos'

const MIN_BPM = 20
const MAX_BPM = 300

/** `M2 · Chase`, or what a row names when its master has gone. */
function masterLabel(master: SpeedMaster | undefined): string {
  return master ? `M${master.masterIndex} · ${master.name}` : 'Deleted master'
}

/** Why a GO skips this row, or null when it sets the master. */
function skipReason(master: SpeedMaster | undefined, byUuid: Map<string, SpeedMaster>): string | null {
  if (master == null) return 'The master was deleted — skipped on GO'
  if (master.followNum == null || master.followDen == null) return null
  const leader = master.followTargetUuid ? byUuid.get(master.followTargetUuid) : undefined
  const leaderLabel = leader ? `M${leader.masterIndex}` : 'M1'
  return `Follows ${leaderLabel} — skipped on GO`
}

/**
 * The Cue tab's **Tempo on GO** (venue-visit plan S16, D20; fx-speed plan D7): the masters this cue sets on every GO
 * into it and every press of it, each a master and a BPM. Every gesture saves the **whole list**
 * through the cue's PATCH, and draws it until the desk has it; a refusal is toasted. Locked, the tab reads.
 */
export function CueSpeedMasters({
  projectId,
  cue,
  locked,
  paused,
  idBase,
}: {
  projectId: number
  cue: Cue
  locked: boolean
  /** Takes no new edit; a tempo typed before it still saves. */
  paused: boolean
  idBase: string
}) {
  const { data: masters } = useSpeedMasterListQuery({ projectId })
  const byUuid = useMemo(() => new Map((masters ?? []).map((m) => [m.uuid, m])), [masters])
  const sorted = useMemo(() => [...(masters ?? [])].sort((a, b) => a.masterIndex - b.masterIndex), [masters])

  const { rows, save: saveRows } = useCueTempos(cue, projectId)
  const save = (change: (rows: readonly CueSpeedMaster[]) => CueSpeedMaster[], field?: string) => {
    if (paused && field == null) return
    saveRows(change, field)
  }

  if (locked) {
    return (
      <div className="space-y-1.5" data-cue-speed-masters="read">
        <EditorLabel>Tempo on GO</EditorLabel>
        {rows.length === 0 ? (
          <p className="text-sm italic text-muted-foreground">None.</p>
        ) : (
          <ul className="space-y-0.5 text-sm">
            {rows.map((row) => (
              <li key={row.speedMasterUuid} className="flex items-baseline gap-2">
                <span className="min-w-0 truncate">{masterLabel(byUuid.get(row.speedMasterUuid))}</span>
                <span className="shrink-0 font-mono text-xs text-muted-foreground">{formatBpm(row.bpm)} bpm</span>
              </li>
            ))}
          </ul>
        )}
      </div>
    )
  }

  const used = new Set(rows.map((r) => r.speedMasterUuid))
  // A follower is skipped on GO, so one is offered only when nothing else is free.
  const free = sorted.filter((m) => !used.has(m.uuid))
  const firstFree = free.find((m) => m.followNum == null) ?? free[0]
  const add = () => {
    if (firstFree == null) return
    save((now) => [...now, { speedMasterUuid: firstFree.uuid, bpm: clampBpm(Math.round(firstFree.bpm)) }])
  }
  const update = (uuid: string, patch: Partial<CueSpeedMaster>, field?: string) =>
    save((now) => now.map((r) => (r.speedMasterUuid === uuid ? { ...r, ...patch } : r)), field)
  const remove = (uuid: string) => save((now) => now.filter((r) => r.speedMasterUuid !== uuid))

  return (
    <div className="space-y-1.5" data-cue-speed-masters="edit">
      <div className="flex items-center justify-between gap-2">
        <EditorLabel>Tempo on GO</EditorLabel>
        <Button
          variant="outline"
          size="sm"
          className="h-7 gap-1 text-xs"
          disabled={paused || firstFree == null}
          title={firstFree == null ? 'This cue already sets every master.' : undefined}
          onClick={add}
        >
          <Plus className="size-3" />
          Master
        </Button>
      </div>
      {rows.length === 0 ? (
        <p className="text-[11px] text-muted-foreground">
          None. A cue can set masters&rsquo; tempo on every GO into it; Record writes the tempos the programmer holds here. A tap afterwards wins until the next cue.
        </p>
      ) : (
        <div className="space-y-1.5">
          {rows.map((row, index) => {
            const master = byUuid.get(row.speedMasterUuid)
            const reason = skipReason(master, byUuid)
            return (
              <div key={row.speedMasterUuid} className="space-y-0.5" data-cue-speed-master-row={row.speedMasterUuid}>
                <div className="grid grid-cols-[minmax(0,16rem)_5.5rem_1.75rem] items-center gap-1.5">
                  <Select
                    value={row.speedMasterUuid}
                    disabled={paused}
                    onValueChange={(uuid) => {
                      if (uuid !== row.speedMasterUuid) update(row.speedMasterUuid, { speedMasterUuid: uuid })
                    }}
                  >
                    <SelectTrigger id={`${idBase}-master-${index}`} size="sm" className="w-full text-xs" aria-label="Speed master">
                      <SelectValue />
                    </SelectTrigger>
                    <SelectContent>
                      {master == null && (
                        <SelectItem value={row.speedMasterUuid} disabled>
                          Deleted master
                        </SelectItem>
                      )}
                      {sorted.map((m) => (
                        <SelectItem key={m.uuid} value={m.uuid} disabled={m.uuid !== row.speedMasterUuid && used.has(m.uuid)}>
                          {masterLabel(m)}
                        </SelectItem>
                      ))}
                    </SelectContent>
                  </Select>
                  <BpmField
                    id={`${idBase}-bpm-${index}`}
                    bpm={row.bpm}
                    label={`${masterLabel(master)} tempo`}
                    readOnly={paused}
                    onCommit={(bpm) => update(row.speedMasterUuid, { bpm }, `bpm ${row.speedMasterUuid}`)}
                  />
                  <Button
                    type="button"
                    variant="ghost"
                    size="icon"
                    className="size-7"
                    aria-label={`Remove ${masterLabel(master)}`}
                    disabled={paused}
                    onClick={() => remove(row.speedMasterUuid)}
                  >
                    <X className="size-3.5" />
                  </Button>
                </div>
                {reason != null && <p className="text-[11px] text-amber-600 dark:text-amber-400">{reason}</p>}
              </div>
            )
          })}
        </div>
      )}
    </div>
  )
}

function clampBpm(bpm: number): number {
  return Math.min(MAX_BPM, Math.max(MIN_BPM, bpm))
}

function formatBpm(bpm: number): string {
  return Number.isInteger(bpm) ? String(bpm) : bpm.toFixed(1)
}

/** The tempo [text] comes to, or null outside 20–300. */
function readBpm(text: string): number | null {
  const bpm = Number(text.trim())
  return text.trim() === '' || !Number.isFinite(bpm) || bpm < MIN_BPM || bpm > MAX_BPM ? null : Math.round(bpm * 10) / 10
}

/**
 * A row's tempo. Its text is its own until it commits — on blur, Enter or a pause in typing — so
 * `1` on the way to `128` is never sent; a number outside 20–300 is not committed and the field
 * goes back to the stored tempo on blur.
 */
function BpmField({
  id,
  bpm,
  label,
  readOnly,
  onCommit,
}: {
  id: string
  bpm: number
  label: string
  readOnly: boolean
  onCommit: (bpm: number) => void
}) {
  const ref = useRef<HTMLInputElement>(null)
  const [text, setText] = useFieldDraft(formatBpm(bpm), ref, readBpm)

  const commit = useCallback(() => {
    const next = readBpm(text)
    if (next != null && next !== bpm) onCommit(next)
  }, [text, bpm, onCommit])
  useFieldAutosave(text, commit)

  return (
    <div className="relative">
      <Input
        ref={ref}
        id={id}
        type="number"
        min={MIN_BPM}
        max={MAX_BPM}
        step="1"
        value={text}
        readOnly={readOnly}
        aria-label={label}
        title="20–300 BPM"
        className="h-8 pr-9 font-mono text-xs read-only:opacity-50 [appearance:textfield] [&::-webkit-inner-spin-button]:appearance-none [&::-webkit-outer-spin-button]:appearance-none"
        onChange={(e) => setText(e.target.value)}
        onBlur={() => {
          commit()
          setText(formatBpm(bpm))
        }}
        onKeyDown={(e) => {
          if (e.key !== 'Enter') return
          e.preventDefault()
          commit()
        }}
      />
      <span className="pointer-events-none absolute inset-y-0 right-2 flex items-center text-[10px] text-muted-foreground">
        bpm
      </span>
    </div>
  )
}
