/**
 * A stack's Timeline, derived (lighting7 stack-timeline plan §3.7, P6): the read's stored rows in,
 * columns, cells, runs and the filtered list out; the rig read in, its columns, faces and joins out
 * (`rig.ts`), a rig cell's drag and fill as ops (`rigEdits.ts`), and every cell's copy and paste
 * (`paste.ts`). Pure; the per-window
 * stores are `columnOrder.ts`, the desk-wide clipboard `clipboard.ts`.
 */
export * from './model'
export {
  columns,
  applyColumnOrder,
  moveColumn,
  placeColumn,
  layerColumnId,
  fxColumnId,
  sceneryColumnId,
  recordColumnId,
  extraColumnId,
  extraIsDerived,
  withExtraColumns,
  type TimelineNames,
} from './columns'
export { unchangedCells } from './changes'
export { cells, cellAt, layerGlyphs, type TimelineCells } from './cells'
export { runs, joins, runMarkAt, sameSettings, type TimelineRuns } from './runs'
export {
  cellDrawAt,
  cueRowDraws,
  cuesOfCells,
  darkRowDraw,
  markerRowMarks,
  type TimelineCellDraw,
  type TimelineDarkDraw,
  type TimelineRowDraws,
} from './rowDraws'
export { filter, kindCounts, type TimelineFilter } from './filter'
export { darkColumn, darkSpanStartWords, NO_DARK_COLUMN, type DarkColumn, type DarkSpan, type DarkSpanMark } from './darkSpans'
export {
  cellTargetOf,
  movesScenery,
  cueRangeWords,
  dragOps,
  dragPlan,
  editsColumn,
  entryHolds,
  fillDownOps,
  nearestFilled,
  offOp,
  offOps,
  onOp,
  onOps,
  pickerCell,
  replacePlan,
  selectedLayers,
  sharedValue,
  sourceOf,
  toggleOps,
  type RunEdge,
  type TimelineCellAddress,
  type TimelineCueRef,
} from './edits'
export { breakRunVerb, fxCycleWords, fxRunAt, joinRunVerb, settingsChangeLabel, type FxRunCell, type FxRunVerb } from './fxRuns'
export {
  RIG_FAMILIES,
  addRigColumns,
  moveRigColumn,
  placeRigColumn,
  removeRigColumn,
  rigCells,
  rigColumnId,
  rigColumns,
  rigFace,
  rigControls,
  rigLevelWords,
  rigRunMarkAt,
  rigRuns,
  rigSourceWords,
  rigSetsBeam,
  rigValueWords,
  rigTargetsOf,
  rigWrite,
  setRigShowHeads,
  type RigFace,
  type RigRunMark,
  type TimelineRigCells,
} from './rig'
export {
  describeStateCopies,
  rigAddresses,
  rigDragCrossed,
  rigDragOps,
  rigFillDownOps,
  rigGhosts,
  rigClearOps,
} from './rigEdits'
export { clipHolds, timelineCopy, timelinePasteOps, type TimelinePaste, type TimelinePasteGrid } from './paste'
export { parseTimelineClip, timelineClipboard, type TimelineClip, type TimelineClipCell, type TimelineClipColumn } from './clipboard'
