import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select'
import type { WindowViewPickerProps } from '@/lib/windowViews'
import { ZOOM_STEPS, parseZoom, zoomLabel } from '@/lib/promptBook/zoom'

/**
 * A Prompt Book row's *Zoom* on the Screens sheet (hall-notes plan D14): Fit and the steps, written
 * as the `zoom` view option, which the target applies.
 */
export default function PromptBookZoomRowPicker({ value, onSet, label, rowName }: WindowViewPickerProps) {
  const zoom = parseZoom(value)
  return (
    <Select value={zoom == null ? '' : String(zoom)} onValueChange={onSet}>
      <SelectTrigger className="h-7 min-w-[5.5rem]" aria-label={`${label} on ${rowName}`}>
        <SelectValue placeholder="—" />
      </SelectTrigger>
      <SelectContent>
        <SelectItem value="fit">{zoomLabel('fit')}</SelectItem>
        {ZOOM_STEPS.map((step) => (
          <SelectItem key={step} value={String(step)}>
            {zoomLabel(step)}
          </SelectItem>
        ))}
      </SelectContent>
    </Select>
  )
}
