import { useContext, type ReactNode } from 'react'
import { Button } from '@/components/ui/button'
import { cn } from '@/lib/utils'
import { CoveredValueContext } from './coveredValue'
import { useEditorForm } from './EditorSurface'

/**
 * The popover's first line: what the edit lands on, and which column it is (editor-kit plan D8).
 *
 * *4 heads · Yours* on the left — the batch and the scope, or the Look's name in layer scope, which
 * no editor said before — and the column on the right. It replaced *Applying to N targets*, which
 * was drawn only for a batch, said nothing about where the value would land, and left the popover
 * nameless: a popover has no header, so this is the one place its column is written.
 *
 * **Drawn in the popover form only.** Both sheet forms keep their title row — a Radix dialog needs
 * a title, and it already names the column — so a label line there would say the column twice and
 * the count where the band above the grid already says it. Read off the same shared media store
 * `EditorSurface` decides the form from, so the line and the surface cannot disagree; a
 * subscription per *open* editor, since this mounts inside the content and not per cell.
 *
 * Under it, in every form, the layer value the cell's own one covers, *Back to the Look* and *Put into
 * the Look…* (`CoveredValueContext`).
 */
export function EditorLabelLine({
  subject,
  column,
  className,
  title,
  chip,
}: {
  subject: string
  column: string
  /** The line's own inset where the host's content is not padded — the two list editors. It goes
   *  with the line, so a sheet form draws no empty band where the line is not drawn. */
  className?: string
  /** The subject's hover — the refusal's full sentence where the subject is a scope's short word. */
  title?: string
  /**
   * The programmer grid's **source chip** (fixture-fx-sheets plan D19, `CellSourceChip`): on the
   * line's right side, after the column, in the popover form — and, since both sheet forms draw no
   * line, as a row of its own under the sheet's title there, so a phone reaches the stack too.
   */
  chip?: ReactNode
}) {
  const form = useEditorForm()
  const covered = useContext(CoveredValueContext)
  const line =
    form !== 'popover' ? (
      chip != null && (
        <div data-editor-source-row className={cn('flex min-w-0 items-center gap-2', className)}>
          {chip}
        </div>
      )
    ) : (
      <div
        data-editor-label-line
        className={cn('flex items-baseline justify-between gap-2 text-[10px] text-muted-foreground', className)}
      >
        <span className="min-w-0 truncate" title={title}>
          {subject}
        </span>
        <span className="flex shrink-0 items-center gap-1.5">
          {column}
          {chip}
        </span>
      </div>
    )
  return (
    <>
      {line}
      {covered && (
        <div data-editor-covered className={cn('flex min-w-0 flex-wrap items-center gap-x-2 gap-y-1 text-[11px]', className)}>
          {covered.sentence != null && (
            <span className="min-w-0 flex-1 truncate text-violet-700 dark:text-violet-300" title={covered.sentence}>
              {covered.sentence}
            </span>
          )}
          {covered.onBack && (
            <Button type="button" variant="outline" size="sm" className="h-6 shrink-0 px-1.5 text-[11px]" onClick={covered.onBack}>
              Back to the Look
            </Button>
          )}
          {covered.onPut && (
            <Button type="button" variant="outline" size="sm" className="h-6 shrink-0 px-1.5 text-[11px]" onClick={covered.onPut}>
              Put into the Look…
            </Button>
          )}
        </div>
      )}
    </>
  )
}
