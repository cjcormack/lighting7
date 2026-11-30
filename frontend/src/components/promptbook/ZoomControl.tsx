import { Minus, Plus } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { Tooltip, TooltipContent, TooltipTrigger } from '@/components/ui/tooltip'
import {
  setPromptBookZoom,
  usePromptBookZoom,
  zoomIn,
  zoomLabel,
  zoomOut,
  ZOOM_STEPS,
} from '@/lib/promptBook/zoom'

/**
 * The prompt book's zoom in its toolbar (hall-notes plan D14): minus, the percentage, plus. The
 * percentage reads *Fit* until zoomed, and a press on it goes back to Fit. ⌘+ / ⌘− / ⌘0, pinch and
 * Ctrl-wheel do the same from the page.
 */
export function ZoomControl() {
  const zoom = usePromptBookZoom()
  const smallest = zoom === ZOOM_STEPS[0]
  const largest = zoom === ZOOM_STEPS[ZOOM_STEPS.length - 1]
  return (
    <div role="group" aria-label="Zoom" className="flex shrink-0 items-center rounded-md border bg-background px-0.5 py-0.5">
      <Button
        variant="ghost"
        size="icon-sm"
        className="size-6"
        onClick={() => setPromptBookZoom(zoomOut(zoom))}
        disabled={smallest}
        aria-label="Zoom out"
        title="Zoom out (⌘−)"
      >
        <Minus className="size-3" />
      </Button>
      <Tooltip>
        <TooltipTrigger asChild>
          <button
            type="button"
            onClick={() => setPromptBookZoom('fit')}
            disabled={zoom === 'fit'}
            aria-label={zoom === 'fit' ? 'Zoom: Fit' : `Zoom: ${zoomLabel(zoom)}, fit to width`}
            className="min-w-11 rounded px-1 text-center font-mono text-xs tabular-nums enabled:hover:bg-muted disabled:cursor-default"
          >
            {zoomLabel(zoom)}
          </button>
        </TooltipTrigger>
        <TooltipContent side="bottom">{zoom === 'fit' ? 'Fit to width' : 'Fit to width (⌘0)'}</TooltipContent>
      </Tooltip>
      <Button
        variant="ghost"
        size="icon-sm"
        className="size-6"
        onClick={() => setPromptBookZoom(zoomIn(zoom))}
        disabled={largest}
        aria-label="Zoom in"
        title="Zoom in (⌘+)"
      >
        <Plus className="size-3" />
      </Button>
    </div>
  )
}
