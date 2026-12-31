# Saving behind the screen

An edit is drawn the moment it is made, and saved behind the screen. A healthy desk shows nothing of
the saving; a slow or stopped one is named in the view, with a count (lighting7
`docs/plans/completed/ui-latency-plan.md`, decisions D1 to D5 and D9 to D11). The Show output is not part of it: a GO
is never drawn before the desk's word (P1).

What follows the rule:

- **The Timeline**: every cell and run edit.
- **The cue editor**: every save it makes.
- **The cue table, the cards and the show's list of stacks**: a cue's name, fade, curve and notes; an entry's
  number and follow; order, *Fix Order* and *Renumber*; separators; cues duplicated, added, moved, taken out
  or deleted; stacks created, renamed, reordered, deleted, and their settings.
- **The library sheets and their forms**: a palette, a Look's name and notes, a speed master, a script.
- **The patch and its groups**: every cell of the patch sheet, unpatching, hiding a venue's fixture, a
  fixture's form; a group's name, colour, members and order, and its deletion.

**Any other edit of stored show data follows it too**, unless §"What is exempt" says why not. §"Adding an edit" is how.

Three pieces, one on top of the other:

| Piece | Where | Holds |
|---|---|---|
| The queue | `lib/saveQueue/` (`saveQueue`, one per window) | every change not confirmed, in the order made |
| The ledger | `lib/stackTimeline/pendingEdits.ts` (one per stack), `lib/showEdits/ledger.ts` and `lib/recordEdits/ledger.ts` (one each per project) | what those changes do to a Timeline, to the list of stacks, or to the library, the patch and the groups, over the desk's reads |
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

A view reads the one answer it draws from, never the whole state, which is a new object for every edit made and saved:
`useSavesPaused()` says why nothing may be edited, `useSavesKeepUp()` whether unsaved cells go unmarked, and
`useAnyUnsaved()` whether Undo has a change to take back first (`hooks/useSaveState.ts`). Only the banner
reads `useSaveState()`.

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

Held changes that no longer fit the state (`unfit`: a cue that left the stack, a layer that has gone; for
the show's ledger, the state with the held edits before it made)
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
a new gesture is refused with the phase's words. A stack's form stays open, on what was typed,
where its Save comes in a pause.

## The Timeline's ledger

The view is worked out, never patched: the desk's last read, then each answer that read does not hold
yet, then each unsaved edit in order. A refused edit is taken out by leaving it out.

- **Sending.** A change is on its way from the moment the queue takes it up, but the request itself starts once the
  edit has been painted (`lib/afterPaint.ts`), since starting it costs a slow browser part of that frame. A hidden window,
  which paints nothing, sends at once, as does one hidden while it waits.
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

## The show's ledger

`sendShowEdit` (`components/runner/sendShowEdit.ts`) is the one door for an edit of the stack list, and
`useShowStacks` draws the list with those edits over it. One ledger holds a project's, because a move, a deleted
cue and the order of the stacks each reach more than one stack.

- **Who draws it.** Everything that lists the show. The Show view, its Timeline included, draws all of it
  (`useShowStacks`). The stack tabs, the Prompt Book's rail and the phone's cue list and stack picker stand beside
  the transport, so theirs leaves out what has no id yet (`useListedStacks`).
- **Who does not.** What runs the show reads the list as the desk has it (P1): the GO bar, *Next* and *Go to this
  cue*, the phone's Current and Next cards, and the Prompt Book's script. So a cue taken out of its stack
  leaves the rail at once, and its card and the GO bar once the desk has answered. A cue drawn where the desk has
  not put it yet, moved or new, cannot be armed, opened, gone to or put in the programmer: *Not saved yet*.
- **The one check** is `refuseUnsavedPlace` (`components/runner/deskPlace.ts`): whether the desk's own list has that
  entry in that stack. `setStandby` and `useCueGoTo` make it themselves, so whatever arms or goes to a cue through
  them needs none of its own; a cue already in the stack is never armed in place of the one named. What
  puts a cue in the programmer makes it too. Edits do not, since the queue sends them after the move.
- **Its marks.** Once saves fall behind, a row with an edit not saved has the dashed edge in every one of the Show
  view's layouts and in the rail (`useMarkedUnsaved`). In the Timeline that is the whole row; a cell's own mark
  is a Timeline edit's.
- **Predicting.** `showEdits.ts` and `cueNumbering.ts` follow the desk's rules, auto numbers included. The
  shared cases are `src/test/resources/cueStack/edits.fixture.json` (`showEdits.test.ts` and
  `CueStackEditSharedCasesTest.kt`). A number out of order asks where it goes with no request, since the
  window can tell.
- **Ids.** A cue, separator or stack made here has a negative id until its answer. Until then it can be
  edited, but not opened, drilled into, or given a cue action (`isUnsavedId`). It keeps that first id as its
  row's key afterwards (`drawnId`), so the row is not drawn again as another. The desk counts a stack's, an
  entry's and a cue's ids apart, so `drawnId` takes which. A new stack opens once it has its id, unless the
  operator has opened something else by then.
- **The answer.** A write asks for what it left: `?after=cues` for one cue's fields, `?after=stacks` for
  anything that moves a list. `store/showEdits.ts` lands it over the reads the window has, and reads again only
  what the answer cannot say: where cues read in the script, the scenery they track, a deleted cue's slots, and
  an open Timeline of a stack whose list changed.
- **An open cue.** Its number is what its row draws: a place whose number an edit moves, an auto number's included,
  is noted as sent (`noteSentNumbers`), taken back on a refusal, and is the desk's own once saved. The answer's
  numbers and follows replace what was last sent of the other places (`sentValues.landed`). An open cue or a Move in dark plan whose
  read was on its way as the answer landed is read again.
- **The playhead.** An answer's run state is dropped where a GO moved it after the edit was sent.
- **Several cues at once** are one save each and one undo each. `sendShowEdits` takes the gesture whole, so
  its own length does not pause it halfway, and one refused does not stop the rest.

## The records' ledger

A palette, a Look, a speed master, a script, a patch and a group are each a record in a list, so one ledger holds
a project's edits of them all. `lib/recordEdits/edits.ts` has a builder for each edit: what it draws in which
lists, the request, what its answer says, and what else it moves.

- **Sending.** `makeRecordEdit(projectId, edit)` for a cell or a button. Calls made in one go, as a sheet's `write`
  over its marquee, are one gesture: taken or refused whole by a pause, and taken back whole by ⌘Z while they wait. Once
  saved, each request is a step of its own to undo, since the desk joins a gesture's saves only on the same
  records. `sendRecordEdit` is the same with a promise.
  `useRecordForm` is a form's Save: the list draws at once, and the form stays open until the desk has it, so
  a refusal is shown beside what was typed. It is toasted only where the form has closed or moved to another record since.
- **Drawing.** `useRecords(projectId, list, records)` over what the query read, and `useUnsavedEdge` for the
  row's dashed edge once saves fall behind. The sheets, forms and group views draw through them. What runs the show
  (the programmer, busk pads, the Stage view, pickers) reads the list as the desk has it (P1).
- **Several fixtures at once.** `patchesEdit` is one request, taken or refused whole, for the fields the desk's bulk
  route has. An address and a key rebuild the rig, and a role has the desk
  announce the fixtures again. That route does neither, so each head is a save of its own.
- **Built on.** A batch of new keys is sent in the order that frees each key before it is taken. Each step names the
  one before it (`builtOn`), so one refused takes the rest of its batch with it.
- **What waits.** A venue's own colour or order, given back, and a group made by typing a new name: the desk has the value.
- **The answer** is the record as saved, landed in every read the window has of it (`store/recordEdits.ts`), so nothing
  is read again. `alsoMoves` names the tags of what the answer cannot say, such as the cues that show a
  palette's name: only a view that is open reads them. An answer is never put into a read that already has the save,
  since a group's member count is changed by one. A list has nowhere to carry its `X-Saved-Revision`, so
  `LandingReads` keeps it, and puts an answer into a read that was already on its way.
- **Gone meanwhile.** `needs` names the records the request is of. A held edit is refused only where one of those has gone,
  so a group is still renamed after one of its fixtures has been unpatched.
- **A change that rebuilds the rig** still brings `fixturesChanged`, and the running rig's own lists are read again.

## What is exempt

| Edit | Why |
|---|---|
| Creating, duplicating or copying a library record or a patch; recording a cue or palette from the programmer; a copy left in no stack, or a cue added from no stack | The desk gives the id, and values the window does not have |
| Deleting a palette, a Look, a speed master or a script | The desk may ask first, naming what uses it. It runs behind the queue (`saveQueue.after`), under a save's 5 s (`saveQueue.request`), since later edits wait for it. So does a duplicate |
| A stack's set, and a busk stack put back in the running order | As a delete: the desk may ask about its pads |
| A venue fixture's facets, *Show in this show* | The value under it is the venue's, which the desk has |
| An FX definition, a fixture's notes | Not under `/projects/{id}`, so the desk keeps no change id: a lost answer could not be told from a refusal |
| A universe's address | Set on a form that waits, for this machine alone |
| The Stage view's drags and focus | They draw their own drag, and save once at its end |
| The Transition tab's *Stretch all* | Only the desk knows how long a transition is, which the ratio comes from. The tab takes no other edit until it answers. It goes through the queue, but is not sent again unasked |
| The Transition tab's *Start from* shapes | The desk works a shape's lanes out, so the tab and Claude write the same ones. The tab takes no other edit until it answers. It goes through the queue. *No timing of its own* is drawn at once |
| *Copy timing to…* | One change to many cues, in any stack, made on a form that closes as it is sent. It goes through the queue, and a toast says what it changed |
| Riggings, stage regions, scene elements and saved viewpoints, in their forms | Each is set up one at a time on a form that waits, and no list is edited cell by cell |
| Show settings, a run's kind, a project's name and stage size | One choice at a time, away from the cue list |
| Busk pages, pads and the busk rig; cue slots; the Prompt Book's cover pages, marks and bookmarks; a Timeline's rig columns; a Look's set | They have their own drawing, older than the queue: most draw at once and go back on a refusal. One the desk does not answer is not held or sent again |
| Publishing, updating, extracting, attaching or detaching a venue | One operation over the whole rig, whose result the desk works out |
| A Look's contents from the programmer; *Copy the values*; *Update* | What is saved is what the rig shows |
| *Put into the Look…* | Only the desk can say which cues it changes, so its dialog waits for the plan. In the cue editor the plan is asked behind the queue and the write goes through it |
| The first edit to a focused Look, and to the scenery in a Look's sheet | It is held until the desk has counted the other cues using it and the operator has said to change them |
| The programmer, a live tempo, a follower's ratio on the busk speed rail, a press, a GO | They are the show's output, never drawn before the desk's word (P1) |
| MIDI surface bindings | Out of the plan's scope |

A form or a button that waits says so: it is disabled, or shows a spinner.

## What another window reads

The desk names what each change wrote (`records.changed`, lighting7 `docs/websocket-engineering.md`
§"Changed records"), and a window reads again only what it drew from that.

- **`store/records.ts`** turns a message into tags and cues (`toRead`). A cue, and any row of one, is read
  through one request a stack, `GET …/timeline/cues`; a Look, palette, slot, entry or stack is a tag. A record
  of any other kind is left to that kind's own frame. *Everything* invalidates `SHOW_RECORD_TAGS`.
- **`store/stackCues.ts`** makes that request and puts the answer in the reads the window has. An edit's
  own answer has the same body and lands the same way. Past 100 cues or 4 stacks, or where the request
  fails, it reads them whole.
- **`lib/saveQueue/ownChanges.ts`** knows this window's own changes by their id, which `patchListChanged`,
  `speedMasters.listChanged` and `scriptListChanged` carry as `records.changed` does. The message can come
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

## Adding an edit

An edit of a record in one of `RecordLists` (`lib/recordEdits/recordEdits.ts`):

1. Write its builder in `edits.ts`. Predict only what the window can work out from what it has, and name in `alsoMoves`
   whatever else the desk changes with it.
2. Send it with `makeRecordEdit`, or `useRecordForm` in a form that stays open for a refusal.
3. Draw it: `useRecords` where the list is read, and `useUnsavedEdge` on its rows.
4. Add it to the table of edits in `sendRecordEdit.test.tsx`, which checks that it draws before its answer, comes back
   on a refusal, and makes one request.

A new list of records needs its entry in `RecordLists`, its read in `store/recordEdits.ts` (`ENDPOINTS`),
`recordReads` on its endpoint, and its frame through `ownChanges.hear`.

Never patch the read cache for an edit, or invalidate its list after one. An edit that cannot follow the rule goes in
§"What is exempt" with its reason.

## Adding a view

For a view whose edits need a ledger of their own:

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
`TimelineEditing.saves.test.tsx`, `sendShowEdit.test.ts` and `sendRecordEdit.test.tsx` for both against a slow, silent, restarted or refusing desk.
`test/setup.ts` empties the queue, what the fields have sent and the ledgers after each test.
