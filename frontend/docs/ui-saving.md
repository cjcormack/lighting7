# Saving behind the screen

An edit is drawn the moment it is made, and saved behind the screen. A healthy desk shows nothing of
the saving; a slow or stopped one is named in the view, with a count. The Timeline and the cue editor
work this way (lighting7 `docs/plans/ui-latency-plan.md`, decisions D1 to D5 and D9 to D11). The Show
output is not part of it: a GO is never drawn before the desk's word (P1).

Three pieces, one on top of the other:

| Piece | Where | Holds |
|---|---|---|
| The queue | `lib/saveQueue/` (`saveQueue`, one per window) | every change not confirmed, in the order made |
| The ledger | `lib/stackTimeline/pendingEdits.ts` (one per stack) | what those changes do to a Timeline, over the desk's reads |
| The banner | `components/saves/SaveBanner.tsx` | what a view says when saves fall behind |

Neither of the first two belongs to a component, so moving to another view loses nothing: the
window's own banner (`WindowSaveBanner`, in `Layout`) says it there.

## The queue

`saveQueue.add(save)` takes a change and sends it when those before it have settled, one at a time.
The change brings its own `send`, and hears how it ended: `onSaved`, `onRefused` with the desk's
reason, or `onDropped`. It knows no React, store or fetch. `store/saves.ts` joins it to the desk: the
connection's state, what became of a change, and the question on closing the window.

| Phase | When | The view says | Takes edits |
|---|---|---|---|
| `saving` | the oldest change is under 1 s old | nothing | yes |
| `behind` | over 1 s | *Saving 3 changes*, dashed edges on the unsaved cells | yes |
| `full` | 20 waiting, the desk still answering | *Saving is behind: 20 changes waiting.* | no, until the list shrinks |
| `stopped` | 5 s with no answer, or the connection dropped | *3 changes not saved. The desk is not answering.* | no |
| `ask` | the desk is back over 10 s after the oldest unsaved change was made, or may have one of them and cannot say | *3 changes not saved: Save now · Discard*, or *3 changes may not be saved* where it may have one (`unsure`) | no |

The four figures are constants at the top of `saveQueue.ts`.

**A refusal** takes back the change and the later ones built on it (`dependsOn`), and says
*Not saved:* with what the change was, its cue and the desk's reason (`sayNotSaved`,
`components/saves/notSaved.ts`). The Timeline and the cue editor share that one toast, which lists each
change refused while it is up, since one recovery can refuse several at once. A cue editor's save is
named when it is made (`savedCue`, and what it changes), because the cue may be gone by the time it is
refused.

**No answer is not a refusal.** `sendOutcome` counts a network failure, a lapsed session (401) and a
proxy's 502, 503 or 504 as no answer, since the desk did not judge the change.

**Each change carries an id** (`X-Change-Id`). When the desk is back, the queue asks what became of the
change it never heard about (`GET …/history/changes/{id}`), and reads the desk's state again, before it
sends anything:

- `SAVED`: the change is sent again under its id, which brings back the lost answer and writes nothing.
- `UNSAVED`: it is sent, under a new id.
- `UNKNOWN`, where the desk restarted or cleared its history: `compare` sets the state just read against
  what the change was sent over and what it would leave, and where that cannot tell, the window asks.
  Sent again, it too has a new id. State the same as before says *not saved* only of a change a read
  would show. A run broken or joined shows as which cells share a run with the cell above, never by its
  keys, which the desk gives. These always ask: in the Timeline, an effect that differs only in its
  delay, interval or random window, and whatever the window did not predict (a state copied, an own row
  set or cleared, a cue restored, an effect picked); in the cue editor, a field, and a save whose cue has
  gone. A Values row, a layer or effect list or a press asks where the cue has moved since.

**A change the desk may have is never made twice.** *Save now* sends it again only where that leaves a
desk that has it as it was, which the desk's rules allow for all but a few: a break on a cell that starts
its run already does nothing, and neither does an effect or a state copied over its like
(`CueStackTimelineEditRouteTest` sends each twice). The rest are not `repeatable`: a press, which is a
toggle; a copy from a cell its own batch writes, as a block moved down the cues or a cut; and a cue
editor's layer or effect list, whose edit is made over whatever the cue holds. Those, and one that names
a cue, a layer or an effect that has gone, are dropped with *Not sent again: … The desk may have it
already* (`sayNotSentAgain`).

The new id is what makes *Discard* and Undo true. The first request may still be waiting at the desk,
which refuses an id it has said was not saved, so it changes nothing when it is read. Never send an id
again once the desk has been asked about it and did not say `SAVED`.

Held changes that no longer fit the state (`unfit`: a cue that left the stack, a layer that has gone)
are refused by name, before they are sent. A cue editor's save of a deleted cue is refused by the desk
when it is sent, and named the same way.

**Undo** and ⌘Z take the newest unsaved change first (`undoNewest`). One still waiting is dropped with
those built on it. One on its way stays drawn, is saved, and is then undone from the history. One the
desk may have cannot be undone until the operator has answered, so ⌘Z and its toast's *Undo* say to
choose *Save now* or *Discard* first (`sayNotRun`). An undo of a saved change, and a redo, run through `saveQueue.after`: behind every change made before them,
and not at all while the desk is not answering or the window asks about what it holds (`sayNotRun`).
Each request they make goes through `saveQueue.request`, which gives it a save's 5 s before the changes
behind it stop; a question to the operator has no limit. A change known saved only by the desk's state
has no history entry the window can name, so its undo says so (`sayNoEntry`).

**One gesture saved as it goes**, a drag or a typed note, is one undo. Its saves carry the same
`X-Change-Gesture` (`gestureOf`), which the desk folds into one entry, and the queue takes those still
waiting back together. A press, a toggle and a list's edit name none, and stay one undo each.

**A save taken back is not a refusal.** The cue editor's promise rejects with `SaveDropped`: the field
or the list goes back to what was sent before it, and no error is drawn. A note refused stays in
its field, and is sent again only once it is typed in again.

**A value typed before a pause is kept.** `add(save, held = true)` takes it and it waits with the rest;
a new gesture is refused with the phase's words.

## The Timeline's ledger

The view is worked out, never patched: the desk's last read, then each answer that read does not hold
yet, then each unsaved edit in order. A refused edit is taken out by leaving it out.

- **Predicting.** `predict.ts`, `layerPress.ts` and `coverage.ts` follow the desk's rules for what a
  batch does. One file of cases, `src/test/resources/stackTimeline/edits.fixture.json`, runs against
  both sides (`predict.test.ts` and `CueStackTimelineSharedCasesTest.kt`). Change a rule on the desk and
  add a case; the test on the other side fails until it follows.
- **Built on.** A later edit goes with a refused one where it names a cell that one wrote, or turns a
  record on or off on heads that one's press gave it or took it from, a released palette's included.
- **Waiting.** Copied states, and rig cells the desk must cook, are not predicted. Their cells keep
  what they last held, with a small pulsing dot (`data-timeline-waiting`), until the answer.
- **The answer** carries what the stack's three reads would say of the changed cues (`after`), so the
  window that made the edit does not read them again. The edit names the changed cues the window has
  open, and the answer has those whole too: a toggle is one request.
- **Late reads.** Every read under a project carries `X-Saved-Revision`, and so does every saved
  change's answer. An answer stands over a read until the read's count has reached it, so one asked for
  before the save cannot flick a cell back.
- **Ids.** A row made here has a temporary id until its answer names the desk's (`resolve`). A later
  edit that names it is sent with the real one. The temporary ids are this window's own and known to
  all its ledgers, and a copy that holds one is put on the clipboard again under the desk's id once
  there is one, so it pastes into another stack or window.
- **Dry runs** (a drag's ghosts, Paste's title) ask the desk about what it has, so they wait until
  nothing is unsaved.

`useTimelineEdits` (`components/runner/TimelineEditing.tsx`) is the hook over both. Its toast is said from the
prediction, as the edit is made, and again from the answer only where the words differ.

## What another window reads

The desk names what each change wrote (`records.changed`, lighting7 `docs/websocket-engineering.md`
§"Changed records"), and a window reads again only what it drew from that.

- **`store/records.ts`** turns a message into tags and cues (`toRead`). A cue, and any row of one, is read
  through one request a stack, `GET …/timeline/cues`; a Look, palette, slot, entry or stack is a tag. A record
  of any other kind is left to that kind's own frame. *Everything* invalidates `SHOW_RECORD_TAGS`.
- **`store/stackCues.ts`** makes that request and puts the answer in the reads the window has. An edit's
  own answer has the same body and lands the same way. Past 100 cues or 4 stacks, or where the request
  fails, it reads them whole.
- **`lib/saveQueue/ownChanges.ts`** knows this window's own changes by their id. The message can come
  before the answer, so it is held until the answer says what changed, and then dropped. Where the answer
  could not say, the message is read as any other window's.
- **A cue in several stacks.** A Timeline edit's answer has its own stack alone, so the window that made it
  reads the changed cues in any other stack through the same request.
- **A typed number** names one entry, and the auto numbers after it move too: the stack list is read whole.
- **A name elsewhere.** A read that shows a record's name or number needs that record's tag too: *Moves with*
  names cues (`ElementScenery`), and the cue list names stacks (`CueRows`).
- **Another project's Look or palette.** An undo names the cues its contents reach (`cuesRecomposed`) only in the
  project the desk has open. In any other, a window reads that project's cues again.
- **Late reads.** Each answer has its `X-Saved-Revision`. One older than what a cue last landed from, or than
  the read it would go into, is dropped. A read already on its way when an answer lands is asked again, and so
  is a stack's first read when a change is named during it.

A list patched with an answer keeps every entry that did not change as the same object
(`replaceIn`). Put a new list in instead and every row draws again.

## The cue editor

Every save the editor makes goes through `components/cues/editor/queuedCueSave.ts`, so it keeps its
place between two Timeline edits of the same cue and stops when they do. `CueRowStore` builds each
PATCH from the cue as read when its turn comes. While the queue is paused the editor's fields are read-only, with the
phase's words as their title; what was typed before is held. A Values cell opens no editor, and one
already open closes, in the Timeline's rig popover too. The open tab stays mounted, since
what is typed and not sent is held in it, and a text field is `readOnly` rather than `disabled`: a disabled one drops the focus,
and the keys being typed go to the show.

**Every field and whole list goes through `useSentValue`** (`hooks/useSentValue.ts`), since the stored
value is behind until a save lands and is read back. It answers what to draw, compare a commit with and
build the next list on: the newest value sent, else the stored one. A save that is taken back or
refused takes only its own value out. What was sent is held by the field's name (`cueField`,
`lib/saveQueue/sentValues.ts`), not in the control, so a tab opened again, a second editor of the cue
and the FX tab's Tap all build on it. Never hold a list in a component's state, or put back one
captured when the edit was made. A text field's own text follows through `hooks/useFieldDraft.ts`,
which leaves only what has been typed since. An open FX row holds a draft of its whole effect, so it
starts again from what is drawn when a save of it does not land, and when a read brings what an undo or
redo put back. The Values rows are the store's own draft, by the same
rule (`CueRowDraft.drop`).

**A saved value stands until a read that holds it.** A read of the cue asked for before the save can
arrive after it, and is neither drawn nor built on. `lib/saveQueue/writeOrder.ts` counts the writes the
desk has answered this window, and `Cue.writesHeld` is that count as the cue was asked for: pass it to
`useSentValue`. The count is the window's own because it covers every write, where `X-Saved-Revision`
comes only on a save sent with an id. A later read shows an edit made elsewhere, and an undo or redo
forgets the saved value. Four scenery lists edit what another read gave them, with no count: the cue
table's, the Prompt Book's, a stack's set and a Look's. There a late read can still draw the list
before the last.

A save whose answer was lost across a restart is compared by its rows. A layer or effect list, or a
press, is known not saved where the cue has not moved, and asks where it has. A field asks.

The Timeline's rig popover hosts the same store, but its writes are Timeline edits: they go straight
to `useTimelineEdits`. A pause makes its grid read-only in the same way.

## Adding a view

1. Predict what the view draws from the change, and share the cases with the desk if its rules decide it.
2. Wrap the mutation: a `changeId` argument sent with `changeHeaders`, and `sendOutcome` around the call.
   Its answer can be missing: a save known only by the desk's state, or one whose answer the desk could not
   send again. That is still saved.
   `errorToastMiddleware` leaves a mutation with a `changeId` to its sender.
3. Give `saveQueue.add` the change, with `reread`, `compare` and `dependsOn` where the view can answer them,
   and `repeatable` where made twice is not the same as made once.
4. Say a refusal with `sayNotSaved`, naming the change and its record as they were when it was made.
5. Draw `<SaveBanner />` at the top of the view.
6. Where the answer says everything the save changed, call `ownChanges.awaits` as it is sent and `settled`
   when it ends. Otherwise leave it out, and the desk's message brings the rest.

Tests: `saveQueue.test.ts` for the states and their timing, `pendingEdits.test.ts` for the view,
`TimelineEditing.saves.test.tsx` for both against a slow, silent, restarted or refusing desk.
`test/setup.ts` empties the queue, what the fields have sent and the ledgers after each test.
