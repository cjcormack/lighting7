import { useState, type Ref } from 'react'

interface PageFieldProps {
  inputRef: Ref<HTMLInputElement>
  /** The PDF page (from 0) at the top of the viewport. */
  page: number
  pageCount: number
  /** Front-matter pages before the script's printed page 1. */
  coverPages: number
  /** Go to a PDF page, from 0. */
  onGoToPage: (page: number) => void
}

/**
 * *Go to page* (prompt-book navigation plan D9): the toolbar's page readout is a field in the script's
 * printed numbering, the front matter counted off, so *34* is the page the director calls page 34.
 * On a front-matter page it is empty and says *cover*. `Enter` goes; `Esc` or leaving it puts the
 * readout back.
 */
export function PageField({ inputRef, page, pageCount, coverPages, onGoToPage }: PageFieldProps) {
  const total = Math.max(1, pageCount - coverPages)
  const printed = page >= coverPages ? String(page - coverPages + 1) : ''
  // What the operator is typing, or null while the field shows the readout.
  const [draft, setDraft] = useState<string | null>(null)

  return (
    <label className="inline-flex h-7 shrink-0 items-center gap-1 rounded-md border px-2 font-mono text-xs text-muted-foreground focus-within:border-violet-500">
      p.
      <input
        ref={inputRef}
        value={draft ?? printed}
        placeholder={printed === '' ? 'cover' : undefined}
        inputMode="numeric"
        aria-label="Go to page"
        onFocus={(e) => {
          setDraft(printed)
          e.currentTarget.select()
        }}
        onChange={(e) => setDraft(e.target.value.replace(/[^0-9]/g, ''))}
        onBlur={() => setDraft(null)}
        onKeyDown={(e) => {
          if (e.key === 'Enter') {
            e.preventDefault()
            const n = Number(draft)
            if (draft != null && draft !== '' && Number.isFinite(n)) {
              const target = Math.min(Math.max(n, 1), total) - 1 + coverPages
              onGoToPage(target)
            }
            e.currentTarget.blur()
          } else if (e.key === 'Escape') {
            e.preventDefault()
            e.stopPropagation()
            e.currentTarget.blur()
          }
        }}
        className="w-8 bg-transparent p-0 text-right text-foreground outline-none placeholder:text-muted-foreground/70"
      />
      <span>/ {total}</span>
    </label>
  )
}
