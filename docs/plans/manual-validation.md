# Manual hardware validation

Operational checks pending an operator session on the rig (most on the X-Touch Compact). No
engineering scope — each is 10–20 minutes end-to-end. Engineering follow-ups live in
[`followups.md`](followups.md); if a check here fails, promote the finding to a `FU-` item there
rather than fixing inline. Checks that have passed move to [Validated](#validated) at the bottom
as a one-line row.

A check whose **core case** has passed but whose extensions have not stays in the table below,
with what closed and what is still unseen said in its row and a status block at the top of its
section. It is not Validated — that word means the whole procedure ran — and it must not simply
lose its row: a procedure listed in neither table is one nobody will find again.

## Outstanding

| Item | What it proves | Origin |
|---|---|---|
| [`FU-MANUAL-TRANSITION-PLAY`](#fu-manual-transition-play) | *Play on the rig* shows the transition a GO plays, as often as it is pressed, with no confetti, no follow and nothing in the run report | [Cue transitions](completed/cue-transitions-plan.md) S9, 2026-12-31 |
| [`FU-MANUAL-TRANSITION-FRAMES`](#fu-manual-transition-frames) | on the show laptop the Stage view follows the playhead through a long cue without lagging, and shows what the rig does | [Cue transitions](completed/cue-transitions-plan.md) S9, 2026-12-31 |
| [`FU-MANUAL-TRANSITION-ORDER`](#fu-manual-transition-order) | a wash rolls on from the centre, and blue goes to amber round through red with no grey | [Cue transitions](completed/cue-transitions-plan.md) S6, 2026-12-31 |
| [`FU-MANUAL-TRANSITION-EDIT`](#fu-manual-transition-edit) | on a touch screen a bar and each of its ends can be taken with a finger, and the next GO plays the lane where it was put | [Cue transitions](completed/cue-transitions-plan.md) S5, 2026-12-31 |
| [`FU-MANUAL-TRANSITION-TAB`](#fu-manual-transition-tab) | the Transition tab of a real cue shows what the eye sees on its GO | [Cue transitions](completed/cue-transitions-plan.md) S4, 2026-12-30 |
| [`FU-MANUAL-LANES`](#fu-manual-lanes) | a cue whose front light goes out in 2 s while the back light comes up over 6 s does that on the rig, and its progress bar lasts 6 s | [Cue transitions](completed/cue-transitions-plan.md) S3, 2026-12-30 |
| [`FU-MANUAL-GO-DURING-FADE`](#fu-manual-go-during-fade) | GO twice quickly through two 5 s fades: no light, colour or head jumps, a chase shrinks from where it stood, and BACK half way goes back from there | [Cue transitions](completed/cue-transitions-plan.md) S2, 2026-12-30 |
| [`FU-MANUAL-GO-LATENCY`](#fu-manual-go-latency) | on the hall PC with the real X-Touch, a press or fader behind a GO is acted on within 20 ms of arriving for 95% of them and never over 40, on the desk's own clock | [GO latency](completed/go-latency-plan.md) S5, 2026-12-29 |
| [`FU-MANUAL-SYNC-BESIDE-SHOW`](#fu-manual-sync-beside-show) | on the hall PC with the cloud, a run-through with auto-sync on at one minute has no GO that waits for a sync | [Sync beside a show](completed/sync-beside-show-plan.md) S7, 2026-12-29 |
| [`FU-MANUAL-CHANGES-THAT-WAIT`](#fu-manual-changes-that-wait) | with two desks on one show, the office desk's edits wait on the show desk while it runs, its count names the office desk at desk and phone widths, *Sync now*'s dialog says what would move, and the edits come in at Stop and not between two stacks | [Sync beside a show](completed/sync-beside-show-plan.md) S6, 2026-12-28 |
| [`FU-MANUAL-STROBE-CLEAR`](#fu-manual-strobe-clear) | on the rig, a programmer fade on a strobing head stops the strobe at once and fades the light, and a fade to a closed shutter shuts it only at the end | [Stepped channels](completed/stepped-channels-plan.md) S2, 2026-12-27 |
| [`FU-MANUAL-STROBE-FADE`](#fu-manual-strobe-fade) | on the rig, an Orbit 70 fades up and down with no flicker, a MAC 250 and a Robe 575 follow their dimmers from the first moment to the last, and a cue with only a dimmer (and, on the RGBW Orbit, a colour) lights each of them | [Stepped channels](completed/stepped-channels-plan.md) S1, 2026-12-27 |
| [`FU-MANUAL-BACK-MOVE-IN-DARK`](#fu-manual-back-move-in-dark) | GO BACK from a cue lighting the FOH Revolutions leaves them still, a GO forward into a dark cue holds them until their move starts, and a cue that lights one with no position brings it up at neutral | [After panto](after-panto-plan.md) S1, 2026-12-23 |
| [`FU-MANUAL-UV-GLOW`](#fu-manual-uv-glow) | the Hall's UV scene in `render_view`, its glows set through `set_scene`, matches a photo from the same seat: the UV flood's beam barely shows in haze, its pool is a dark violet, and only what is UV-painted glows, in the right colours and about as bright | [UV light](completed/uv-light-plan.md) S4, 2026-12-22 |
| [`FU-MANUAL-SHOW-TIME`](#fu-manual-show-time) | a dress run of the show records its pre-show, both acts with their scenes, the interval and Down, and GO BACK changes nothing; the chip reads right at every width on the desk, a laptop and the phone runner; the run report shows Act 1's scenes against the performance average; a run synced to a second desk keeps its runs; a run not recorded leaves nothing; Claude answers how long Act 2 ran and tags tonight's run | [Show time](completed/show-time-plan.md) S5, 2026-12-08 |
| [`FU-MANUAL-TWINSHOT-FIRE`](#fu-manual-twinshot-fire) | a Twin Shot fires one tube, both tubes from *fire all loaded*, and a tube fired while its partner's fire is held, each with the tube's channel raised before the master; a cue event's 2 s fire sets off every tube; a held panel fire keeps the channels up until let go | Confetti fire sequence, 2026-12-07 |
| [`FU-MANUAL-PYRO-ARM-PAD`](#fu-manual-pyro-arm-pad) | on the X-Touch, a button showing the *Arm pyro* pad lights on a press, goes out at the 60 s lapse and when a stack stops, stays lit in Blind, and a press under a venue hold toasts on the desk | [Pyro](completed/pyro-plan.md) S5, 2026-12-06 |
| [`FU-MANUAL-CHECK-NUDGE`](#fu-manual-check-nudge) | a Robe 575 nudged from the stage onto a mark with Check's pad, *Fine* for the last of it, and stored with *Set locate from here*, comes up on that mark in the next check and on Locate | [Phone views](completed/phone-views-plan.md) S4, 2026-12-05 |
| [`FU-MANUAL-CHECK-WIFI`](#fu-manual-check-wifi) | a check's lantern stays up when the phone walks out of Wi-Fi range, the desk's Check chip names it, and the phone carries on when it is back | [Phone views](completed/phone-views-plan.md) S2, 2026-12-05 |
| [`FU-MANUAL-PHONE-HOME`](#fu-manual-phone-home) | the Home Screen icon on an iPhone lands on Phone home, nothing sits under the notch or the home bar, and the screen is still awake after ten minutes, over the hall's http and from a remote session | [Phone views](completed/phone-views-plan.md) S1, 2026-12-05 |
| [`FU-MANUAL-FX-SPEED-OWN-COUNT`](#fu-manual-fx-speed-own-count) | an *FX speed* fader over a three-colour chase and a Wave picks up with no jump and at mid-travel runs a beat a colour and four beats a cycle; an encoder steps the chase onto ½ and 2 beats a colour | [Beats everywhere](completed/beats-everywhere-plan.md) S3, 2026-12-05 |
| [`FU-MANUAL-RESYNC`](#fu-manual-resync) | Resync on the downbeat puts a four-beat chase's first colour on beat 1, on SM1 and on a ½ follower, and with *Tempo only* a tap changes the rate while the chase keeps its place | [Beat timing](completed/beat-timing-plan.md) S3, 2026-12-04 |
| [`FU-MANUAL-TAP-BEAT`](#fu-manual-tap-beat) | tapping SM1 along to a track puts a two-colour Cut chase's changes on the taps from the first, and a single tap with the tempo already right moves the beat onto it | [Beat timing](completed/beat-timing-plan.md) S2, 2026-12-04 |
| [`FU-MANUAL-ACT-BREAK`](#fu-manual-act-break) | on the rig, the GO from Act 1's last cue into Act 2 leaves the house lights still, and a channel the two acts set differently crossfades over Act 2 Q1's fade | [Show run fixes](completed/show-run-fixes-plan.md) S2, 2026-12-03 |
| [`FU-MANUAL-FX-LATEST`](#fu-manual-fx-latest) | on the rig, one head through the page's four presses — Blue, Rainbow, Red, Rainbow brought to front — shows Blue, Rainbow, Red, Rainbow, the card saying *held back* in between | [Hall notes](completed/hall-notes-plan.md) S5, 2026-11-30 |
| [`FU-MANUAL-INCLUDE-LIVE`](#fu-manual-include-live) | including the live cue moves nothing on stage, its FX arrive as editable cards marked *from Q…*, and Clear gives them back to the cue without a restart | [Hall notes](completed/hall-notes-plan.md) S8, 2026-12-01 |
| [`FU-MANUAL-UVFLOOD-PROGRAM`](#fu-manual-uvflood-program) | an Equinox UV Power Flood with channel 3 at 0 stays under DMX (its master and rows answer) rather than running its auto program | [Hall notes](completed/hall-notes-plan.md) S1, 2026-11-30 |
| [`FU-MANUAL-UVFLOOD-ROWS`](#fu-manual-uvflood-rows) | each of the UV Power Flood's four rows dims smoothly over the whole of 0–255, rows 2–4 included, and the master alone lights the unit with the rows untouched | [Hall notes](completed/hall-notes-plan.md) S1, 2026-11-30 |
| [`FU-MANUAL-BEAMRING-SPEED`](#fu-manual-beamring-speed) | which end of the Show-Sound LEDBEAMRING's pan/tilt speed channel (ch 5) is fast, and whether any of its range is something else (tracking, blackout while moving), so the type can declare its speed band | [Moving-head FX](completed/moving-head-fx-plan.md) S8, 2026-11-29 |
| [`FU-MANUAL-WHEEL-SPLITS`](#fu-manual-wheel-splits) | a MAC 250 and a Robe ColorSpot 575 on a Split Chase in wheel order show each split half and half, and the estimated levels land on the wheels' real splits | Wheel colour chases S2, 2026-11-24 |
| [`FU-MANUAL-CLOUD-P3`](#fu-manual-cloud-p3) | Lighting7 Cloud's P3 exit: a desk switched off, and a controller unplugged, each mailed to the owner after its threshold; last night's backup restored onto a fresh install that comes back as the old one, its MCP URL and links working; each step's time recorded | Cloud P3 S4, 2026-11-16 |
| [`FU-MANUAL-CLOUD-P3-S4`](#fu-manual-cloud-p3-s4) | a backup made on demand appears in the portal with its size, and the next night's scheduled one too, waiting for a running stack; the Cloud tab's size beside the plan's measurement | Cloud P3 S4, 2026-11-16 |
| [`FU-MANUAL-CLOUD-P3-S3`](#fu-manual-cloud-p3-s3) | on the rig, unplugging a controller turns its universe chip red on the desk within 40 s and green again within 15 s of plugging it back in, the heartbeat's `reachable` following; nothing goes red on a desk under `dmx.mock` | Cloud P3 S3, 2026-11-16 |
| [`FU-MANUAL-CLOUD-P3-S2`](#fu-manual-cloud-p3-s2) | an adopted desk's install page in the portal shows its project, its universes' frame rates, its disk and its sync state within a minute, and the Cloud tab's *What the desk sends* matches it | Cloud P3 S2, 2026-11-16 |
| [`FU-MANUAL-CLOUD-P2`](#fu-manual-cloud-p2) | Lighting7 Cloud's P2 exit: every owner project moved with its SHAs, a conflict made on two desks and resolved on the venue desk through the cloud, a Claude Code cloud session importing from the cloud, an upgraded desk's `oauth_identities` gone and a straggler moved from its working tree, and `docs/sync-engineering.md` describing the cloud | Cloud P2 S4, 2026-11-12 |
| [`FU-MANUAL-CLOUD-P2-S3`](#fu-manual-cloud-p2-s3) | *Sync to the cloud* on a new show puts it on the portal's Projects page, a second desk imports it from *Import from the cloud*, and an edit on one reaches the other within seconds by `sync.changed`; onboarding lists the org's projects venues first | Cloud P2 S3, 2026-11-12 |
| [`FU-MANUAL-CLOUD-P2-S2`](#fu-manual-cloud-p2-s2) | a show attached to its cloud repo by hand syncs from an adopted desk, a second desk pulls it, and an edit reaches the second by `sync.changed` before its auto-sync interval | Cloud P2 S2, 2026-11-12 |
| [`FU-MANUAL-RIG-SESSION-FIXES`](#fu-manual-rig-session-fixes) | QLab from an address inside a sender range; the OSC tab's address list beside QLab; Safari's Show view not scrolling the page; a blinder stack with follows reading no *too quick*; a Shehds' FX colour offering W; a venue fixture renamed in the show; text anchored in the Prompt Book mid-show | Rig session fixes, 2026-11-10 |
| [`FU-MANUAL-SURFACE-SETUP-S6`](#fu-manual-surface-setup-s6) | *Assign to surface…* from a stack card by touching a button, which does not fire; *Bound on* on the card; a palette pressed from an encoder's push; the picture's click in remote mode | Surface setup session 6, 2026-11-09 |
| [`FU-MANUAL-SURFACE-SETUP-S5`](#fu-manual-surface-setup-s5) | an upgraded show's strips are a groups job; the heads job follows the selection with the faders still; the busk-page row follows a page button; a control made its own beats its job; the Jobs panel's up and down | Surface setup session 5, 2026-11-09 |
| [`FU-MANUAL-SURFACE-SETUP-S4`](#fu-manual-surface-setup-s4) | Record from a button makes a cue at the end of its stack; Update writes back into it; Blind while held; Release on a group; Locate, a fan and FX speed bound on a group; an encoder following the encoder page | Surface setup session 4, 2026-11-09 |
| [`FU-MANUAL-SURFACE-SETUP-S1`](#fu-manual-surface-setup-s1) | an upgraded show's bindings all still work; a pan encoder beats a running Circle; a strip encoder's push does nothing; a flash on a capped head lands at its percentage; the blinder takes a colour move; QLab's OSC cues unchanged; a layer B binding fires | Surface setup session 1, 2026-11-09 |
| [`FU-MANUAL-SURFACE-SETUP-S3`](#fu-manual-surface-setup-s3) | touching a bound GO selects it in the editor without firing it; viewing Layer B leaves the desk on Layer A; a strip control made its own; the mapping table on a phone, with *Fill in order* | Surface setup session 3, 2026-11-09 |
| [`FU-MANUAL-SURFACE-SETUP-S2`](#fu-manual-surface-setup-s2) | a motor fader holds still under a Local FX; Blind shows and keeps the staged value; a held flash leaves the faders alone; the jump rule on a fast flick; the X-Touch adopts a ring value and darkens on `ringOffValue`; a push LED re-asserted on release; two X-Touches keep their own layers | Surface setup session 2, 2026-11-09 |
| [`FU-MANUAL-RESTORE-S3`](#fu-manual-restore-s3) | a cue deleted last week comes back from the History panel with its place in its stack and the Look it layered, nothing else moves, and ⌘Z takes it back | Snapshot restore S3, 2026-11-08 |
| [`FU-MANUAL-BUSK-STACK-S4`](#fu-manual-busk-stack-s4) | a bound `PressPad` on a stack pad lights while its stack runs and goes dark when it stops; `CueStackStop` and OSC's `/stop` fade over the release time | Busk stack session 4, 2026-11-08 |
| [`FU-MANUAL-BUSK-STACK-S3`](#fu-manual-busk-stack-s3) | a stack pad steps a song by taps, a solo bank's song pad releases a sibling song, and moving the stack back into the running order asks first | Busk stack session 3, 2026-11-08 |
| [`FU-MANUAL-RESTORE-S2`](#fu-manual-restore-s2) | restoring from the History panel: the review's counts match what changed, the toast's *Undo* puts it back, and a restore with the network off goes out on the next sync | Snapshot restore S2, 2026-11-08 |
| [`FU-MANUAL-BUSK-STACK-S2`](#fu-manual-busk-stack-s2) | Carabossy on Replaces takes the front wash from 80 % to 0, holds the movers' chase back, and fades the kitchen back on release with the chase growing back in phase; a song on Adds lifts heads over the base and never darkens them; a GO on Act 1 during Carabossy lands under her | Busk stack session 2, 2026-11-08 |
| [`FU-MANUAL-BUSK-STACK-S1`](#fu-manual-busk-stack-s1) | a song stack out of the running order: Act 1's last GO goes to Act 2, not the song; the song's own GO and a follow off its last cue release it over its release time; the Show view's stop fades | Busk stack session 1, 2026-11-07 |
| [`FU-MANUAL-RESTORE-S1`](#fu-manual-restore-s1) | restoring an older snapshot through the API while the show runs crossfades without a dip, the other desk takes it on *Sync now*, and restoring `before` puts it back | Snapshot restore S1, 2026-11-08 |
| [`FU-MANUAL-CLOUD-P1`](#fu-manual-cloud-p1) | Lighting7 Cloud's P1 exit: a phone on 4G busks the venue desk opened from the portal, Claude patches a rig through the desk's cloud URL with no tunnel, an emailed invite approved in the portal lands its operator as `OPERATOR`, unlinking, disabling, removing a membership and *End* each close a session within 5 s, the two switches refuse what they name and cannot be changed remotely, the Remote access tab, `/oauth/*`, `/mcp` and the tunnel are gone and an upgraded desk keeps its policy switches, and a running fade sees nothing of the sidecar or the cloud stopping | Cloud P1 S9, 2026-11-07 |
| [`FU-MANUAL-OSC-S1`](#fu-manual-osc-s1) | a QLab Network cue lands cue 1 and fired again mid-fade moves nothing; a Look's `on` and `off` and a busk Look pad from QLab; a QLab machine off the allowlist shows with *Allow this sender*; an operator sees the log | OSC session 1, 2026-11-07 |
| [`FU-MANUAL-OSC-S2`](#fu-manual-osc-s2) | the grand master follows a QLab fade cue sending floats; a copied address pasted into QLab works first time; renumbering a received cue warns on the desk | OSC session 2, 2026-11-07 |
| [`FU-MANUAL-OSC-S3`](#fu-manual-osc-s3) | a QLab Network cue over TCP lands its cue; a sender with replies on reads `/lighting7/reply` back | OSC session 3, 2026-11-08 |
| [`FU-MANUAL-FX-SPEED-S4`](#fu-manual-fx-speed-s4) | ×½ and ×2 on a busked master halve and double it mid-song, a hold included, and greyed at 20 and 300; a fader and an encoder on *FX speed* move the selection's Local FX with no jump, the fader picking up at the lead FX | FX speed session 4, 2026-11-07 |
| [`FU-MANUAL-FX-SPEED-S3`](#fu-manual-fx-speed-s3) | dragging Speed on a running chase changes its rate with no jump, letting go on ×2 settles it on the beat within a cycle, and TAP in the live FX editor holds its master, the rail reading *Held* | FX speed session 3, 2026-11-07 |
| [`FU-MANUAL-FX-SPEED-S2`](#fu-manual-fx-speed-s2) | a tempo the operator tapped and captured on the rail outlives a GO of a cue that sets the same master, Record puts it into the cue's *Tempo on GO*, and that cue sets it after a Clear | FX speed session 2, 2026-11-07 |
| [`FU-MANUAL-FX-SPEED-S1`](#fu-manual-fx-speed-s1) | a Look whose FX was on *Seconds* before the upgrade runs at the same rate after it and reads *Own tempo*; a Candle or Fluorescent Flicker that was on Seconds flickers as it did, on *Natural* | FX speed session 1, 2026-11-07 |
| [`FU-MANUAL-PROGRAMMER-FIXES`](#fu-manual-programmer-fixes) | the programmer's four fixes at the desk — the FX picker stays open through a colour drag and a dimmer through 0 with Lit on, or the close trace names its door; expanded element rows survive a trip to Show and back; ⌘-clicked cells with gaps take one value, *Add* doing it on the tablet; a recent set on one window lands from another's pop-up over three cells | Programmer fixes S1–S5, 2026-11-07 |
| [`FU-MANUAL-SHOW-VIEW-FIXES`](#fu-manual-show-view-fixes) | the Show view's editing fixes on a real stack — a duplicated follow cue fires its follower, the editor pane toggled and a marquee at the bottom of a long stack, four numbers renumbered from their cells, a cue armed from its pip mid-show, *In production* off and on mid-run, a block of three cues dragged | Show view fixes S1–S5, 2026-11-06 |
| [`FU-MANUAL-UNDO`](#fu-manual-undo) | undo and history on Sleeping Beauty — a Clear undone brings the busk back over its fade with the FX mid-phase, the store round trip is byte-for-byte, History names each window and Claude, a deleted cue comes back with its pad and anchor, a re-address undone asks first, and ⌘Z, ⇧⌘Z and the X-Touch's Undo walk both histories in order | Undo S1–S6, 2026-11-04 |
| [`FU-MANUAL-CLOUD-P1-S5`](#fu-manual-cloud-p1-s5) | an installed MSI and Mac pkg carry the sidecar for their machine and the desk runs it: `link` reads `RUNNING` with *Remote sessions* on, the installers' sizes against the build before | Cloud P1 S5, 2026-11-06 |
| [`FU-MANUAL-PALETTE-REFERENCES-S4`](#fu-manual-palette-references-s4) | a Look recorded from heads that follow a palette still follows it on the rig — retuned live with no GO, a tap in the focused Look writing references and a second taking them off — and *Copy the values* on the Look sheet and in the cue editor turns them to literals with nothing moving | Palette references S4, 2026-11-05 |
| [`FU-MANUAL-PALETTE-REFERENCES-S1-S3`](#fu-manual-palette-references-s1-s3) | a palette reference on the rig — a Look row written as one through MCP follows a retune in a live cue with no GO, a press on two of four heads writes references, an existing show's plain palette layers migrate with nothing moving, and four heads made a per-fixture palette move nothing and show their marks | Palette references S1–S3, 2026-11-05 |
| [`FU-MANUAL-CLOUD-P1A`](#fu-manual-cloud-p1a) | Lighting7 Cloud's P1a gate: the desk's SPA opened from the portal is usable through the shell on desktop Chrome, Firefox and Safari and iOS Safari, Direct and Relayed (TURN on 443 too), within NFR-PERF-1's times, a 100 MB upload, two token refreshes, *End* closing it within 5 s, ten minutes of fades relayed and a cached second visit under 2 s — **passed 2026-11-06 but for the performance checks**, steps 2 and 7, which are deferred | Cloud P1 S4, 2026-11-06 |
| [`FU-MANUAL-CLOUD-P0`](#fu-manual-cloud-p0) | Lighting7 Cloud's P0 exit: each desk adopted from its Cloud tab shows Online in the portal, a running fade and FX see nothing of the cloud's app stopping and the desk is back within 30 s of its return, unadopt from either side lands on the other, and `cloud.enabled = false` connects nowhere — **adoption, Online and a portal removal seen 2026-11-05**; the outage, a desk unadopt and `enabled = false` still unseen | Cloud P0 S6, 2026-11-05 |
| [`FU-MANUAL-ARTNET-TRANSPORT`](#fu-manual-artnet-transport) | a real Art-Net node lights from the desk's own ArtDMX transport as it did from artnet4j: broadcast and unicast universes, a node's status page showing the frames arriving, and a second program on the desk machine still hearing them | Cloud P0 S2, 2026-11-02 |
| [`FU-MANUAL-MOVE-IN-DARK`](#fu-manual-move-in-dark) | movers moved in the dark on the rig: a head moves a second after it goes dark and is in place before the GO, a GO too soon and a GO TO land dark heads at once, a busk press lights a moved head and it returns, a cue *Off* and a head kept live move lit, an older show's flagged cues import on *Early*, and the stack sheet, the Cue tab, the *Dark* columns and the Stage view's rings agree with where the heads come up | Move in dark S1–S5, 2026-11-02 |
| [`FU-MANUAL-RECORD-LOOK-AS-LAYER`](#fu-manual-record-look-as-layer) | *Record → A new Look* and *Make layer* leave the rig still: the new Look goes on top of the programmer's layers, what it took leaves *Your values*, a ticked chase keeps running without a jump, held scenery stays where it is, and a Record into a cue afterwards layers the Look | Record look as a layer, 2026-10-30 |
| [`FU-MANUAL-GROUP-ORDER-S2`](#fu-manual-group-order-s2) | a venue group reordered from a show chases in the show's order on the rig and is taken back, the venue's order unchanged in a second show on it, and an Update across a venue reorder asks and keeps the show's | Group order S1–S2, 2026-10-27 |
| [`FU-MANUAL-TABLES-COLOURS-S5`](#fu-manual-tables-colours-s5) | colour everywhere else at the desk: the busk rig's tile bands and the Stage view's labels and *Bodies · By colour* in a blacked-out room, a second screen set to *By colour* from the Screens sheet, the DMX footprints and a surface's labels, and whether cyan reads as a cue on the rig | Tables and colours S5, 2026-10-19 |
| [`FU-MANUAL-TABLES-COLOURS-S4`](#fu-manual-tables-colours-s4) | colour in the tables at the desk: the Colour column's keymap and popover on the desk and the iPad, the name mark readable on the desk's two screens and the iPad in a dark room and in light, *Colour from group*, and a venue patch recoloured from a show and taken back | Tables and colours S4, 2026-10-19 |
| [`FU-MANUAL-TABLES-COLOURS-S3`](#fu-manual-tables-colours-s3) | a colour set on a venue patch and group from a show is the show's recolour, survives a publish of the venue's own recolour, and is taken back; a venue colour change holds no show | Tables and colours S3, 2026-10-19 |
| [`FU-MANUAL-TABLES-COLOURS-S2`](#fu-manual-tables-colours-s2) | the programmer's FX lens at the desk: a held-back FX's chip struck through with the right reason (your value, Blind, a stomp), the chip opening the live editor, an FX row's cells ringed on Values, colour and Fan from the grid's own editors with its selection kept, the tables carrying everything the rail's lists did, and the phone's tab segment | Tables and colours S2, 2026-10-19 |
| [`FU-MANUAL-TABLES-COLOURS-S1`](#fu-manual-tables-colours-s1) | the programmer's Values · Stack · FX · Scenery tabs on the desk, the iPad frame and a second screen: the grid keeps its selection across a switch, the Stack table reorders the rig's layers and points the grid at one, and the Screens sheet and ⌘K set the tab | Tables and colours S1, 2026-10-18 |
| [`FU-MANUAL-SHOWSOUND-BEAMRING`](#fu-manual-showsound-beamring) | the Show-Sound LEDBEAMRING's channels do what its hand-written ChamSys head file says — the colour wheel, gobos, prism, strobe bands, reset and pan front — and the Stage view's ring matches the unit's: colour band, chases, speed, and whether the dimmer reaches it | Show-Sound LEDBEAMRING type, 2026-10-18 |
| [`FU-MANUAL-VENUE-VISIT-R3-8`](#fu-manual-venue-visit-r3-8) | into the cue editor at the desk — a palette and a Look pressed into Q4's cells and Looks tab while the show runs locked-then-unlocked move nothing on stage, Blue takes Red's heads in the stored cue, the next GO lands them, and a layer's delay and master set from its settings popover take effect on that GO | Venue-visit R3.8, 2026-10-17 |
| [`FU-MANUAL-VENUE-VISIT-ATT-3`](#fu-manual-venue-visit-att-3) | *Attach to venue…* reads and works on the desk's two screens and the iPad: its pick, its review's groups and answers at each width, and a real attach of a running show end to end that closes on its home with the pin | Venue visit Att.3, 2026-10-17 |
| [`FU-MANUAL-VENUE-VISIT-S12`](#fu-manual-venue-visit-s12) | real movers fan out and back in about their own positions from the programmer's Fan, the busk Fan tab and an X-Touch encoder — the middle head still, a group in its member order, Live never fanning a fan, a typed Look's rows the start of a fan into it | Venue visit S12, 2026-10-17 |
| [`FU-MANUAL-VENUE-VISIT-S13`](#fu-manual-venue-visit-s13) | on the Plan the movers land where the operator clicks — downstage at head height and in the house above the seats — and *Aim…* in a position cell's popup aims the cell's heads at a typed point | Venue visit S13, 2026-10-17 |
| [`FU-MANUAL-VENUE-VISIT-R1-7`](#fu-manual-venue-visit-r1-7) | Claude, over MCP on a real show, builds a stack that shares a cue with another stack — one cue, two numbered places, an edit showing in both — moves an entry with its number and anchor, and deletes a cue only after naming its pad and asking | Venue visit R1.7, 2026-10-17 |
| [`FU-MANUAL-VENUE-VISIT-R3-7`](#fu-manual-venue-visit-r3-7) | the busk side sheets at the desk — each family tab (Level, Colour, Position, Beam) presses its palettes and starts its FX over the busk selection on the busk screen and the iPad, the Position tab's pad moves the selected heads, the strip's eight tabs fit the sheet's floor, and a split from the FX tab on a running chase leaves no head jumping | Venue-visit R3.7, 2026-10-17 |
| [`FU-MANUAL-VENUE-VISIT-ATT-2`](#fu-manual-venue-visit-att-2) | a running show detached from a trial venue and attached back at the same version moves no channel, its Patch list, hides and parks as before the detach, and one attached at an older version runs against it rather than going dark | Venue visit Att.2, 2026-10-17 |
| [`FU-MANUAL-VENUE-VISIT-R1-6`](#fu-manual-venue-visit-r1-6) | a cue with a cannon event and a scenery change copied from Panto 2027 into Christmas Concert 2026 on the Commemoration Hall, one version apart, fires the hall's cannon and moves the hall's tabs | Venue visit R1.6, 2026-10-17 |
| [`FU-MANUAL-VENUE-VISIT-R1-5`](#fu-manual-venue-visit-r1-5) | the Cues table on a real show lists every cue once, its live dot follows a GO and a busk press, it honours the show-editing lock while the show runs, a loose cue's pad opens it filtered, and a two-cue delete names the real pad and binding | Venue visit R1.5 (filed at K4), 2026-10-17 |
| [`FU-MANUAL-VENUE-VISIT-R4-5`](#fu-manual-venue-visit-r4-5) | a stack's FX amount on the rig — at 50 % a cue's chase runs at half its weight over what is underneath while another stack's FX and the programmer's run whole, the X-Touch fader and the phone runner move it with the Show view, a reload keeps it and a project switch puts it back to full | Venue visit R4.5 (filed at K4), 2026-10-17 |
| [`FU-MANUAL-VENUE-VISIT-R4-4`](#fu-manual-venue-visit-r4-4) | FX fade with their cue on the rig — over a 3 s GO the outgoing chase shrinks to nothing as the incoming grows, an FX both cues run carries on untouched, an FX-only cue fades, and a pad pressed at a programmer fade grows its FX | Venue visit R4.4 (filed at K4), 2026-10-16 |
| [`FU-MANUAL-VENUE-VISIT-R3-6`](#fu-manual-venue-visit-r3-6) | FX in the popup at the desk — a cell's FX band lights what runs on its heads on the desk and on the iPad's bottom sheet, *+ FX…* over four hexes starts one chase and takes them off the colour FX they ran, and an edit for two heads of a running chase splits them off with no head jumping | Venue-visit R3.6, 2026-10-17 |
| [`FU-MANUAL-VENUE-VISIT-S16`](#fu-manual-venue-visit-s16) | a cue's speed masters set the rig's tempo on every GO, GO TO and GO BACK into it, from either stack it sits in and from a busk pad, a tap afterwards wins until the next cue, and a sync pull mid-show keeps the tap | Venue visit S16, 2026-10-17 |
| [`FU-MANUAL-VENUE-VISIT-R3-5`](#fu-manual-venue-visit-r3-5) | the palette popup and the one picker at the desk — a dimmer, zoom and colour cell each offer their family's palettes round the editor on the desk and in the iPad's bottom sheet, a band press lands on the cells under the cell's family, a press from the picker leaves it open, and the Stack table's *+ Look or palette* presses onto the selection | Venue-visit R3.5, 2026-10-17 |
| [`FU-MANUAL-VENUE-VISIT-S14`](#fu-manual-venue-visit-s14) | *superseded by `FU-MANUAL-TABLES-COLOURS-S1`, which runs its checks on the programmer's tabs* — the applied tables on a second screen list what the programmer's rail lists while it is busked, sort and filter where the address says, act through the rail's own actions, and take their table from the Screens sheet | Venue visit S14, 2026-10-17 |
| [`FU-MANUAL-VENUE-VISIT-NAV-5`](#fu-manual-venue-visit-nav-5) | a venue's home on the desk's screens says where the venue stands — its version and note, the draft counted as the band counts it, its sync — and lists its shows with how far behind each is, opening one and making it current through the confirmation, with no *Make current* for a show whose version is not here | Venue visit Nav.5, 2026-10-16 |
| [`FU-MANUAL-VENUE-VISIT-R3-4`](#fu-manual-venue-visit-r3-4) | one mask at the desk — the family pill picked on the busk screen masks the programmer's next press and its row C pill reads it, *All attributes* clears it on both, the marquee and a row click still move it, and Include opens on it (Record and Update on every attribute) while a change there leaves the pill alone | Venue-visit R3.4, 2026-10-16 |
| [`FU-MANUAL-VENUE-VISIT-NAV-4`](#fu-manual-venue-visit-nav-4) | a show's home on the desk's screens says where the show stands — its venue pin with *Run against* while held, its sync, its live cues — and every place a show's actions are offered offers the same ones, with no *Make current* for a show whose venue is not here | Venue visit Nav.4, 2026-10-16 |
| [`FU-MANUAL-VENUE-VISIT-R2-8`](#fu-manual-venue-visit-r2-8) | the Stage view pointed at Q7 by its editor's *Show on stage* while Q1 is live draws Q7's state, levels and scenery, follows an edit to Q7 within a moment, moves to Q9 on Q9's toggle and back to Output on a second press, and nothing on the rig moves throughout | Venue visit R2.8, 2026-10-17 |
| [`FU-MANUAL-VENUE-VISIT-R2-7`](#fu-manual-venue-visit-r2-7) | a dimmer edited in Q4's Values grid while Q4 is live marks it *Edited since GO* and moves nothing, and *Update stage* fades the rig to the edit over Q4's own fade — an edited FX running on in phase — and clears the mark | Venue visit R2.7, 2026-10-17 |
| [`FU-MANUAL-VENUE-VISIT-R2-6`](#fu-manual-venue-visit-r2-6) | Q1's Looks reordered and one switched off, and a Pulse added in draft on its FX tab, move nothing on the rig — the next GO into Q1 lands the new order, leaves the disabled Look off and runs the Pulse — while a locked ⌫ on either tab asks to unlock and never goes back a cue | Venue visit R2.6, 2026-10-17 |
| [`FU-MANUAL-VENUE-VISIT-R2-5`](#fu-manual-venue-visit-r2-5) | an edit in Q1's Values grid over the Scrim Look moves nothing on the rig, and the next GO into Q1 lands it — the Orbits at 80 % — while ⌫ gives the cell back to the Look (locked, it asks to unlock and never goes back a cue) and Undo puts the list back | Venue visit R2.5, 2026-10-16 |
| [`FU-MANUAL-VENUE-VISIT-R3-2`](#fu-manual-venue-visit-r3-2) | Local FX follow the selection on the rig — a bare chase pressed over four hexes is one chase, a second colour FX on two of them takes those two off the first and nothing else moves, and an edit for two heads of a running chase splits them off with no head jumping, a per-head-timed or ping-pong chase included | Venue-visit R3.2, 2026-10-16 |
| [`FU-MANUAL-VENUE-VISIT-R2-4`](#fu-manual-venue-visit-r2-4) | Q4 edits from its card and from the table's pane alike, the pane keeps its height across a reload, a GO in a stack holding a cue twice walks through both places in order, and the fixture sheet's *on Q12* opens the cue's editor in place | Venue visit R2.4, 2026-10-16 |
| [`FU-MANUAL-VENUE-VISIT-NAV-3`](#fu-manual-venue-visit-nav-3) | the app bar's switcher names the show on the rig and reads its state — amber while held, a hollow ring under *Make rig safe*'s blackout — and its confirmation counts the incoming show's parks, which hold their levels through the switch | Venue visit Nav.3, 2026-10-16 |
| [`FU-MANUAL-VENUE-VISIT-R3-3`](#fu-manual-venue-visit-r3-3) | one press on every door at the desk — a chip's tap puts a layer on and Blue then takes Red's heads, ⌥click sets values, a hold on the iPad opens the menu and never presses, Detach leaves the stage still, and a focused Look takes a palette's values | Venue-visit R3.3, 2026-10-16 |
| [`FU-MANUAL-VENUE-VISIT-R2-3`](#fu-manual-venue-visit-r2-3) | *Blind edit* on a locked, running show puts nothing on stage, *← Show* lands back on the cue that was opened, *Duplicate* puts the copy at the end of its stack, and a cue's *Delete…* lists its busk pad before it goes | Venue visit R2.3, 2026-10-16 |
| [`FU-MANUAL-VENUE-VISIT-R1-4`](#fu-manual-venue-visit-r1-4) | a cue shared between two stacks on the rig changes in both from one edit, a stack deleted leaves its cues, removing the live cue from its stack changes nothing until the next GO fires the one after it, and deleting a cue in use lists everything that names it | Venue visit R1.4, 2026-10-16 |
| [`FU-MANUAL-VENUE-VISIT-R1-3`](#fu-manual-venue-visit-r1-3) | a show syncs across the cue-entries bump on one desk and pulls whole on a second — every stack, number, follow, marker and anchor where it was — and a cue inserted into one gap on both desks lands in the same order on both after they sync | Venue visit R1.3, 2026-10-16 |
| [`FU-MANUAL-VENUE-VISIT-S8`](#fu-manual-venue-visit-s8) | a mover's stored locate — set from where it is focused, coarse and fine — is where Locate lands it, each head of a bar at its own, a show's override leaves the venue's alone, and every other attribute still locates open white | Venue visit S8, 2026-10-15 |
| [`FU-MANUAL-VENUE-VISIT-R4-1`](#fu-manual-venue-visit-r4-1) | an FX's Amount, Direction and Runs on the rig — a Replace dimmer at 50 % sits halfway over the level underneath, an Around circle at 50 % has half its radius, Colour Cycle runs backward and bounces, and a one-shot chase ripples once and hands every head back | Venue visit R4.1, 2026-10-15 |
| [`FU-MANUAL-VENUE-VISIT-R4-3`](#fu-manual-venue-visit-r4-3) | one FX over a hand selection on the rig — eight loose pars and a group of four ripple as one chase in the order picked, a head named twice runs once, and the chase records into a cue and a Look and comes back as one | Venue visit R4.3, 2026-10-16 |
| [`FU-MANUAL-VENUE-VISIT-R4-2`](#fu-manual-venue-visit-r4-2) | the spread's shape on the rig — Spread 50 % tightens a chase into half a cycle, two wings ripple from both ends, segments of three move as threes, parts of two alternate odd and even, and the editor's head ladder matches what the heads do | Venue visit R4.2, 2026-10-16 |
| [`FU-MANUAL-VENUE-VISIT-R1-2`](#fu-manual-venue-visit-r1-2) | one cue held by two stacks stays on stage as one of them steps on, a busk cue pad pressed over a running stack wins on the rig and reads solid, and the same cue live only in the stack reads as an outline | Venue visit R1.2, 2026-10-15 |
| [`FU-MANUAL-VENUE-VISIT-R1-1`](#fu-manual-venue-visit-r1-1) | the cue model's startup migration converts the desk's real database — first on a copy, then the desk itself with its backup kept — every stack listing the same cues with the same numbers and follows, the markers where they were, the prompt book's anchors where they sat, and a second start doing nothing | Venue visit R1.1, 2026-10-15 |
| [`FU-MANUAL-VENUE-VISIT-R2-1`](#fu-manual-venue-visit-r2-1) | Blind holds a busked Pulse on the rig — the pulse stops, the reporters say FX are held — and Blind off paints it in step with a second pulse that ran unblinded | Venue visit R2.1, 2026-10-15 |
| [`FU-MANUAL-S9-WHITES`](#fu-manual-s9-whites) | the blinder takes a colour as the warm/cold mix the desk says — its whites' estimated 3000 K and 6500 K read right beside a known white, a red palette goes full warm and a white one lands both, and the Colour cell's warmth moves the elements as the Stage view draws them | Venue visit S9, 2026-10-15 |
| [`FU-MANUAL-VENUE-VISIT-S7`](#fu-manual-venue-visit-s7) | a group dragged into a new order in its sheet runs its chases and its fans in that order on the rig, and a venue's group in a show reorders as the show's own (`FU-MANUAL-GROUP-ORDER-S2`) | Venue visit S7, 2026-10-15 |
| [`FU-MANUAL-VENUE-VISIT-S15`](#fu-manual-venue-visit-s15) | an FX on *Seconds* holds its speed through a tempo change on the rig, keeps its speed as it moves on and off a master, records and replays as it ran, and a new FX starts one bar on its family's master | Venue visit S15, 2026-10-15 |
| [`FU-MANUAL-VENUE-VISIT-S11`](#fu-manual-venue-visit-s11) | position reads and types centre-relative everywhere on the rig — 0 is the centre of travel on every mover, a generic `pos:` palette lands two models at the same share of travel, and an old degree palette still lands where it did until it is edited | Venue visit S11, 2026-10-15 |
| [`FU-MANUAL-VENUE-VISIT-R2-2`](#fu-manual-venue-visit-r2-2) | a one-value edit to a real show's cue reaches its repo as one changed record — the sync status, the working tree's diff and the history all naming the one row | Venue visit R2.2, 2026-10-15 |
| [`FU-MANUAL-VENUE-VISIT-S6`](#fu-manual-venue-visit-s6) | the end of the night on the rig — *Make rig safe* douses every lamp and blacks out, *Undo* strikes them one at a time once each can restrike, the Robe's estimated 5-minute restrike holds, and the Windows desk quits cleanly with its launcher and tray icon gone | Venue visit S6, 2026-10-15 |
| [`FU-MANUAL-VENUE-VISIT-S5`](#fu-manual-venue-visit-s5) | the grand master dims the whole rig on the wire — a head with a dimmer through its dimmer, the LED bars with none through their colour, a strobe untouched until 0, a park untouched — and an X-Touch fader drives it with its motor following the app bar | Venue visit S5, 2026-10-15 |
| [`FU-MANUAL-VENUE-VISIT-S2`](#fu-manual-venue-visit-s2) | one sidebar state reads right on the desk's real screens — a tablet in portrait with it open leaves the Programmer usable, and collapsing it once holds across every view | Venue visit S2, 2026-10-15 |
| [`FU-MANUAL-SENTRY-RELEASE`](#fu-manual-sentry-release) | the first release build uploads its source maps and commits to Sentry and ships none, and a fresh Windows install sends nothing until an admin turns diagnostics on | Sentry S4, 2026-10-13 |
| [`FU-MANUAL-SCRIM-S1`](#fu-manual-scrim-s1) | a painted cloth's images travel with its show — through the repo to a second desk, and into a clone | Scrim S1, 2026-10-09 |
| [`FU-MANUAL-VENUE-PARKS`](#fu-manual-venue-parks) | a park made on a trial venue reaches its shows only when published and taken, holds its level through a switch between two shows on it, and a show re-parks and releases it for itself without the rig dipping — on a trial venue, since it publishes | Venue parks, 2026-10-13 |
| [`FU-MANUAL-VENUE-S7`](#fu-manual-venue-s7) | the panto is created from the Projects page on the hall with the stalls preset, and a detached copy of a show outputs exactly what it did on the venue | Venue S7, 2026-10-11 |
| [`FU-MANUAL-VENUE-S6`](#fu-manual-venue-s6) | a show behind its venue on output opens held — the rig at zero but for its parks, while the Stage view draws — *Run against* drives the old patch with the cannon's channels idle, and Update clears the hold — on a trial venue, since it publishes | Venue S6, 2026-10-11 |
| [`FU-MANUAL-VENUE-S5`](#fu-manual-venue-s5) | a show re-hangs a mover and re-gels a unit as its own, touching neither the venue's draft nor any other show, and the venue's later change to the same facet shows as drift — on a trial venue, since it publishes | Venue S5, 2026-10-11 |
| [`FU-MANUAL-VENUE-S4`](#fu-manual-venue-s4) | project 9 is extracted into the Commemoration Hall for real, the hall's repo carries `v1`, `v2` as tags, and a cloud session imports the venue and then the show | Venue S4, 2026-10-11 |
| [`FU-MANUAL-VENUE-S3`](#fu-manual-venue-s3) | Extract on a clone of project 9 outputs the same channels on the same nodes as project 9, and a show's hide and key rules hold on the hall's rig | Venue S3, 2026-10-11 |
| [`FU-MANUAL-VENUE-S1`](#fu-manual-venue-s1) | project 9 loads, patches, focuses and syncs as it did before the rig scope — the check to run before anything is extracted | Venue S1, 2026-10-11 |
| [`FU-MANUAL-SCRIM-ESTIMATES`](#fu-manual-scrim-estimates) | the scrim plan's estimates read right on the desk's own GPU — the nets' thread share, the threads' wrap and glow and muslin's τ, judged by eye on SwiftShader and kept — and a far-side seat flags a gauze where the centre seat does not | Scrim S6, 2026-10-10 |
| [`FU-MANUAL-FIXTURE-FX-SHEETS`](#fu-manual-fixture-fx-sheets) | the fixture sheet says who drives each value, clears it, and edits FX live on the rig — a hand-set position over an orbiting Circle, a cue Pulse held back and let go in phase, four heads of a bar, a group row, the busk FX tab's *edited* and Update palette, and the phone's bottom sheet on an iPhone | Fixture and FX sheets S2–S6, 2026-10-08 |
| [`FU-MANUAL-SCENERY-DEVICES`](#fu-manual-scenery-devices) | scenery's whole round trip — held, recorded, edited in the cue table and the book, called on GO — works on an iPhone, an iPad and the desk, by touch where touch is all there is | Scenery programmer S5, 2026-10-07 |
| [`FU-MANUAL-STAGE-LIGHT-BUDGET`](#fu-manual-stage-light-budget) | the surface shader's light budget and the haze governor's thresholds hold a real frame rate in Safari on the Mac and an iPad — the numbers the stage-view plan's §10 left open, now with every beam raymarched and the haze split at up to eight cloths | Stage view S3 · S6, 2026-09-30; scrim S5, 2026-10-10 |
| [`FU-MANUAL-STAGE-HALL-DATA`](#fu-manual-stage-hall-data) | the Commemoration Hall's stored rig and scene agree with the room — P5's balcony and Revolution fixes, and a stage house tall enough for the LX bars | Stage view S6, 2026-09-30 |
| [`FU-MANUAL-S4REV-OPTICS`](#fu-manual-s4rev-optics) | the Source Four Revolution's estimated optics match TCH's units — the front-bay module, the gel string, which frame is which blade, which way everything turns and how fast focus goes soft — the guesses the fixture-optics plan builds on, and that each unit's fitted media draws as loaded | Fixture optics plan, 2026-10-02 |
| [`FU-MANUAL-S5-LIBRARY-OPTICS`](#fu-manual-s5-library-optics) | the library optics pass's estimates match the units — the Varytec's and the Wash-42's colours, the Whex's first program, the Robe's three zoom steps and its iris and frost holding past 179, and an animated colour band reading as the wheel does | Fixture optics plan S5, 2026-10-04 |
| [`FU-MANUAL-S6-STROBE`](#fu-manual-s6-strobe) | the strobe bands' estimated rates and readings match the units — a MAC 250 dark at strobe 0 as in the view, each type's strobe rate at the ends of its band, the bands no manual to hand names, and the view's shimmer reading as a fast strobe does | Fixture optics plan S6, 2026-10-04 |
| [`FU-MANUAL-S7-COMMANDS`](#fu-manual-s7-commands) | every fixture command does what its manual says, on the estimated holds — each reset re-homes, the lamps strike and douse, the MAC 250's preconditions let a reset through a menu that disables DMX reset, and the public listener refuses one | Fixture optics plan S7, 2026-10-04 |
| [`FU-MANUAL-S8-TRAVEL`](#fu-manual-s8-travel) | the Stage view's travel matches the units — each mover's estimated pan, tilt, beam and colour speed, the Revolution's timing channels stretching what the manual says they do, and the speed channels the view leaves unmodelled timed so a curve can be built | Fixture optics plan S8, 2026-10-05 |
| [`FU-MANUAL-FOCUS-DIRECTION`](#fu-manual-focus-direction) | the declared focus ranges run the way the heads do — the Robe ColorSpot 575's far-at-DMX-0 is an estimate, and the Source Four Revolution's and Fusion 100's near-at-DMX-0 are defaults | Fixture focus range, 2026-10-02 |
| [`FU-MANUAL-BUSK-CHROME`](#fu-manual-busk-chrome) | the busk view runs a show with no ShowBar, the band is one row, and any live view can drop the app around it — the fold's live cue, the two-screen Pads/Split pair, real full screen, the *Offline* chip and Safari are the desk's; the rest was run in review | Busk chrome A · A.5 · B, 2026-09-21 |
| [`FU-MANUAL-BUSK-PAGE-FOLLOW`](#fu-manual-busk-page-follow) | two screens on two busk pages press onto one selection — the only half of the follow/local split that review cannot reach | Busk page follow/local, 2026-09-16 |
| [`FU-MANUAL-MULTI-SCREEN-S4`](#fu-manual-multi-screen-s4) | a record dragged off one screen's edge arrives on the next — the gesture is two windows by construction, so every step of it is the desk's; what one window proved is recorded in the entry | Multi-screen S4, 2026-09-17 |
| [`FU-MANUAL-MULTI-SCREEN-S3`](#fu-manual-multi-screen-s3) | a record picked up on one screen lands on the other — the two-window half, the MIDI half, the timeout and two gestures fixed in review but never exercised; what one window proved is recorded in the entry | Multi-screen S3, 2026-09-16 |
| [`FU-MANUAL-MULTI-SCREEN-S2`](#fu-manual-multi-screen-s2) | windows have names, and one screen moves another — the two-tab browser half of steps 1, 2, 4 and 6 and the close-a-window extra were run in review; the tray launch, the iPad, Keyboard Lock, *Open on Display N*, Safari and the duplicated tab are the desk's | Multi-screen S2, 2026-09-16 |
| [`FU-MANUAL-MULTI-SCREEN-S1`](#fu-manual-multi-screen-s1) | a marquee on one screen is a masked press on the other — the X-Touch and iPad steps; the browser steps were run in review | Multi-screen S1, 2026-09-16 |
| [`FU-MANUAL-DESK-S1`](#fu-manual-desk-s1) | the Programmer view, the show-bar ladder and drag-select survive a real desk | Desk simplification S1, 2026-08-23 |
| [`FU-MANUAL-DESK-S2A`](#fu-manual-desk-s2a) | the programmer stack composes on a rig — live retune, a layer dragged under a running FX, second-tab agreement | Desk simplification S2a, 2026-08-23 |
| [`FU-MANUAL-DESK-S2B`](#fu-manual-desk-s2b) | the Run/Show merge's edit lock protects a running show, and off-playhead browsing is safe | Desk simplification S2b, 2026-08-23 |
| [`FU-MANUAL-DESK-S3`](#fu-manual-desk-s3) | one palette resolves per head across three colour types, two tilt ranges and a white/amber policy | Desk simplification S3, 2026-08-23 |
| [`FU-MANUAL-FX-TEMPLATE-COLOUR`](#fu-manual-fx-template-colour) | a running FX follows the palette its parameter names | Palette removal, 2026-08-24 |
| [`FU-MANUAL-PALETTE-TOURING`](#fu-manual-palette-touring) | a Look edit moves a live cue — **core case closed 2026-08-22**, three extensions still unseen | Programmer S4, 2026-08-14; re-scoped Looks S1, 2026-08-21 |
| [`FU-MANUAL-LAYER-PRECEDENCE`](#fu-manual-layer-precedence) | layered intensity is later-wins, not HTP — **core case closed 2026-08-22**, the cross-cue, amount and blend-mode extensions still unseen | Looks S1, 2026-08-21 |
| [`FU-MANUAL-EDITOR-INPROCESS`](#fu-manual-editor-inprocess) | in-process editor compiles don't stutter live output | KCS retire, 2026-08-18 |
| [`FU-MANUAL-SPEED-MASTERS-RIG`](#fu-manual-speed-masters-rig) | two masters drive one show — **restart required first** | Programmer S5, 2026-08-14 |
| [`FU-MANUAL-UPDATE-APPLY`](#fu-manual-update-apply) | the in-app update upgrades in place — now unblocked | Windows updates, 2026-08-17 |
| [`FU-MANUAL-SCALER-PROJECT-SWITCH`](#fu-manual-scaler-project-switch) | scaler state survives a project switch | Control-surface P9 |
| [`FU-MANUAL-SUSPEND-PATH`](#fu-manual-suspend-path) | the suspend path doesn't stutter under load | Control-surface P8 |
| [`FU-MANUAL-SURFACES-FLOW`](#fu-manual-surfaces-flow) | the `/surfaces` MIDI-learn flow works | Control-surface P5 |
| [`FU-MANUAL-DEAD-ASSIGNMENTS`](#fu-manual-dead-assignments) | dead markers render after a fixture rename | Cue-authoring P6 |
| [`FU-MANUAL-RUN-STATE-TWO-SESSIONS`](#fu-manual-run-state-two-sessions) | desk, tablet and MIDI surface agree on what GO fires | Server-owned Next, 2026-08-20 |
| [`FU-MANUAL-CROSSFADE-C3`](#fu-manual-crossfade-c3) | crossfades stay smooth and provenance names the right cue after the C3 republish rework | Sweep C3, 2026-08-26 |
| [`FU-MANUAL-WALLCLOCK-RATE`](#fu-manual-wallclock-rate) | an unassigned wall-clock FX no longer follows master 1's tempo | Sweep C6, 2026-08-26 |
| [`FU-MANUAL-RECONNECT-RESYNC`](#fu-manual-reconnect-resync) | a widened reconnect resync heals a slept tab without a refetch storm | Frontend sweep, 2026-08-29 |
| [`FU-MANUAL-WS-SINGLE-PARSE`](#fu-manual-ws-single-parse) | the single-parse WS seam loses no frame on any bridge | Frontend sweep, 2026-08-29 |
| [`FU-MANUAL-SAVELOOK-INVALIDATION`](#fu-manual-savelook-invalidation) | a layer-scope drag stays smooth, and a Look rename or delete still refreshes the library | Frontend sweep, 2026-08-30 |
| [`FU-MANUAL-FADE-DISPATCH`](#fu-manual-fade-dispatch) | fades still draw, join mid-fade, and complete once with the 60 Hz dispatch gone | Frontend sweep, 2026-08-30 |
| [`FU-MANUAL-FADE-SHOWBAR`](#fu-manual-fade-showbar) | the ShowBar's FADING countdown reads right at 10 Hz and the chrome sits out fades | Frontend sweep, 2026-08-30 |
| [`FU-MANUAL-PROGRAMMER-MEMO`](#fu-manual-programmer-memo) | non-fade `/programmer` traffic no longer re-renders the whole grid/rail subtree | Frontend sweep, 2026-08-30 |
| [`FU-MANUAL-PROVENANCE-REFETCH`](#fu-manual-provenance-refetch) | a crossfade no longer drives a refetch storm, and a MIDI write mid-fade still lands in the grid | Frontend sweep, 2026-08-30 |
| [`FU-MANUAL-MOBILE-SHEET-FADE`](#fu-manual-mobile-sheet-fade) | the phone cue-list sheet and the desktop cue-stack view stay smooth on a big stack | Frontend sweep, 2026-08-30 |
| [`FU-MANUAL-PROMPTBOOK-FADE`](#fu-manual-promptbook-fade) | a live cue's fade animates without re-rendering every other cue in the show | Frontend sweep, 2026-08-30 |
| [`FU-MANUAL-CURSOR-OWNERSHIP`](#fu-manual-cursor-ownership) | GO/BACK/standby and the fade survive the transport's single reconcile effect | Frontend sweep, 2026-08-30 |
| [`FU-MANUAL-CODE-SPLITTING`](#fu-manual-code-splitting) | the three lazy chunks arrive on a real desk, including one with no internet | Frontend sweep, 2026-08-30 |
| [`FU-MANUAL-COLLAPSED-PANELS`](#fu-manual-collapsed-panels) | collapsed overview panels stop working, and reopening one is instant rather than empty | Frontend sweep, 2026-08-30 |
| [`FU-MANUAL-CUE-REPUBLISH-FRAME`](#fu-manual-cue-republish-frame) | a cue expanded on one client refreshes when another retunes a Look it layers | Frontend sweep, 2026-08-30 |
| [`FU-MANUAL-WS-SEND-DROPPED`](#fu-manual-ws-send-dropped) | a WebSocket blip announces itself instead of eating every gesture silently | Frontend sweep, 2026-08-30 |
| [`FU-MANUAL-CHANNEL-FANOUT`](#fu-manual-channel-fanout) | coalesced channel wake-ups still track the rig, on the sheet, the cards and the stage | Frontend sweep, 2026-08-30 |
| [`FU-MANUAL-MARQUEE-COUNT`](#fu-manual-marquee-count) | a large marquee drag on `/fixtures` stays smooth and still reports the right batch count | Frontend sweep, 2026-08-30 |
| [`FU-MANUAL-CHANNEL-THROTTLE`](#fu-manual-channel-throttle) | the channel stream still settles on its final value once the idle interval stops ticking | Frontend sweep, 2026-08-31 |
| [`FU-MANUAL-PALETTE-COLD-OPEN`](#fu-manual-palette-cold-open) | the first ⌘K of a session opens fully populated, not empty | Frontend sweep, 2026-08-31 |
| [`FU-MANUAL-RENDER-IDENTITY`](#fu-manual-render-identity) | the newly-stabilised render inputs still track the desk — GO, a mid-fade reorder, the phone runner, the pads' layer ring | Frontend sweep, 2026-08-31 |
| [`FU-MANUAL-FX-BADGE-COUNTS`](#fu-manual-fx-badge-counts) | the "N FX" badges still count what the per-target endpoints counted, indirect group FX included | Frontend sweep, 2026-08-31 |
| [`FU-MANUAL-STAGE-BUFFER-UPLOADS`](#fu-manual-stage-buffer-uploads) | the 3D stage still draws every beam, pool and pixel wash now that only written buffers upload | Frontend sweep, 2026-08-31 |
| [`FU-MANUAL-SIGNATURE-CACHE`](#fu-manual-signature-cache) | programmer cells still repaint when a value moves, now that the diff trusts a cached signature | Frontend sweep, 2026-08-31 |
| [`FU-MANUAL-CHANNEL-VALUE-HOOK`](#fu-manual-channel-value-hook) | raw channel sliders still track the rig and still write, with the per-channel RTK cache gone | Frontend sweep, 2026-08-31 |
| [`FU-MANUAL-BEAT-PRUNE`](#fu-manual-beat-prune) | beat indicators and the stage's derived sources survive the shared keyed-subscription pool | Frontend sweep, 2026-08-31 |
| [`FU-MANUAL-PROMPTBOOK-RELOCK`](#fu-manual-promptbook-relock) | the prompt book's idle re-lock still catches every edit, and the rail still opens the right cards | Frontend sweep, 2026-08-31 |
| [`FU-MANUAL-BUSK-VIEW`](#fu-manual-busk-view) | the Busk view is a place an operator can run a show from, and a follower tracks its leader | Busking view, 2026-09-01 |
| [`FU-MANUAL-FX-TEMPLATE-PADS`](#fu-manual-fx-template-pads) | a palette that holds an FX is authored, busked and tracked exactly as a value palette is | FX templates, 2026-09-02 |
| [`FU-MANUAL-BUSK-LAYOUT`](#fu-manual-busk-layout) | the page the operator built runs a show: banks, solo across all three kinds, and pads placed from elsewhere | Busk layout, 2026-09-05 |
| [`FU-MANUAL-TEMPLATE-EMITTERS`](#fu-manual-template-emitters) | an explicitly-set white / amber / UV reaches the light, and a colour palette that names one refuses as a whole | Template emitters, 2026-09-09 |

---

## `FU-MANUAL-TRANSITION-PLAY`

**What it proves**: a transition can be tried on the rig outside the show, safely.

**Why it is here**: the tests drive a mock rig and an armed cannon that never fires; only the hall has both.

**Test**, unlocked, the show stopped, with a cue that has lanes, a follow and a confetti event, and nobody near the cannon, left disarmed:

1. In its *Transition* tab press **Play on the rig**. The stage snaps to the cue above, waits half a second, and goes; the playhead crosses
   with it. The follow does not fire, and the desk says nothing of the event.
2. Press it three times quickly. It starts again each time, and goes once.
3. Play another cue's transition further down the stack, then this one again. It names that cue and asks first. While it plays, start the show: the show's GO wins, and
   the transition does not come after it. Stop the show.
4. **Lock the show and press it:** it asks to unlock. **Start the show and press it:** it is refused, and nothing on stage moves.
5. Stop the show. The run report has only the GOs of the show.

10 minutes.

---

## `FU-MANUAL-TRANSITION-FRAMES`

**What it proves**: the Stage view can be scrubbed through a real cue on the machine the show is edited on.

**Why it is here**: the tests compare the frames with the stage's levels; only the laptop shows whether the whole rig draws fast enough.

**Test**, on the laptop, with a cue of 8 s or more that changes most of the rig and moves the tabs, the show running on the desk:

1. Open its *Transition* tab beside the Stage view and press **Show on stage**. The Stage view goes to the cue above, and the rig does nothing.
2. **Drag the playhead across and back.** Beams, colours, heads and tabs keep up with it, with no request a frame in the browser's network list.
3. Press **Play**, then compare with the rig on the real **GO**. They match, but for running FX, which the tab says it does not draw.
4. Close the tab. The Stage view shows the cue as it settles.

10 minutes.

---

## `FU-MANUAL-TRANSITION-ORDER`

**What it proves**: heads start in the lane's order across the stage, and a colour path looks as its name says on real emitters.

**Why it is here**: the tests check each head's start and the colours sent; only the rig shows whether patch order is stage order and what
the LEDs make of the colours between.

**Test**, unlocked, with a wash of four or more colour heads, dark and blue in one cue and at full and amber in the next:

1. In the second cue's *Transition* tab give Intensity up *Each head later by* 0.4 s and *Centre out*, and **GO**. The middle heads come up first and
   the outer pair last, as the tab's lines show.
2. **Set *Random*, GO BACK, GO, GO BACK, GO.** Both times the heads come up in the same order, the tab's.
3. **Give Colour *Round the wheel* over 5 s, GO BACK, GO.** Blue goes through magenta and red to amber, never grey or white.
   *The other way round* goes through green.

10 minutes.

---

## `FU-MANUAL-TRANSITION-EDIT`

**What it proves**: lanes can be edited by touch, and the rig plays the edit.

**Why it is here**: the tests drive the pointer's events; only a finger shows whether a short bar and its ends are big enough to take.

**Test**, on the desk's touch screen or a full-screen iPad, unlocked, with a cue of the show that changes level and colour:

1. Open its *Transition* tab. **Drag the Colour bar to start 2 s late, then drag its right end in.** The page does not scroll under the
   finger, and the bar follows it.
2. **Drag from a lane's name, up and down.** The tab scrolls.
3. **GO BACK, GO.** The colour starts 2 s after the light. ⌘Z twice, GO BACK, GO: it starts with it.
4. **On a phone, open the same tab.** The bars do not drag, and the fields under them set the same times.

10 minutes.

---

## `FU-MANUAL-TRANSITION-TAB`

**What it proves**: the tab draws the GO the rig plays.

**Why it is here**: the tests compare the tab's read with the plan a GO compiles; only the rig shows both at once.

**Test**, with a cue of the show that changes levels, colour and position, its lanes set as in `FU-MANUAL-LANES`:

1. Open its *Transition* tab in the cue pane, full height, with the cue above it live.
2. **GO.** The playhead crosses with the light: each lane starts, ends and reads what its heads do, and it stops at the length
   the Fade cell says.

5 minutes.

---

## `FU-MANUAL-LANES`

**What it proves**: each part of a cue fades on its own lane.

**Why it is here**: the tests read the composed cue layer on a clock of their own; only the rig shows the light.

**Test**, with Q1 lighting the front and Q2 the back, Q2's fade 3 s and its lanes set through the API
(`PATCH …/cues/{id}` `{"transition": [{"kind": "DOWN", "timeMs": 2000}, {"kind": "UP", "timeMs": 6000}]}`):

1. **GO to Q2.** The front is out after 2 s, the back is up after 6 s, and Q2's progress bar lasts 6 s in the Show view and on
   the phone runner.
2. **GO BACK** 3 s into it: no light jumps.

3 minutes.

---

## `FU-MANUAL-GO-DURING-FADE`

**What it proves**: a GO during a running fade starts from what the stage shows.

**Why it is here**: the tests read the composed cue layer; only the rig shows that no light steps.

**Test**, with three cues of 5 s fades that differ in level, colour and head position, Q1 or Q2 running a chase,
and an LED bar with no dimmer in all three:

1. **Two GOs.** From Q1 at rest, GO, then GO again two seconds later. Nothing jumps at the second GO, and
   everything lands on Q3 five seconds after it. The chase shrinks from the size it had.
2. **BACK.** GO, then BACK half way: every light turns round where it is.
3. **A stop.** GO, GO, then stop the stack: all of it fades out from where it stands.

5 minutes.

---

## `FU-MANUAL-GO-LATENCY`

**What it proves**: *a press or fader behind a GO does not wait for it* (go-latency plan §3), on the hall PC with the real
X-Touch.

**Why it is here**: the soak harness measured it on a Mac with a pretend X-Touch, which has no USB and no Windows MIDI
layer.

**Test**, with the show loaded and the X-Touch on:

1. Restart the desk, and use nothing on the surface but this test: the desk's figures run from the start.
2. GO through Act 1 from the surface. Straight behind each GO, move a fader or press something, in turn: a flash, another stack's GO.
   No fader lags, and the GO's light answers each press.
3. Save `GET /api/rest/perf/desk`. From its `histograms` take `maxNanos` and `p99Nanos` of `midi.queue_wait` (arriving to being taken),
   `midi.latency:ingressButton` (a press handled) and `midi.latency:ingressContinuous` (a fader handled).
4. Add the wait to the handling, once for presses and once for faders. **Met:** the two `maxNanos` together are 40 ms or less, and
   the two `p99Nanos` together are 20 ms or less. The desk keeps no figure of the two together, so sums over those limits do not
   prove a miss: for presses, add `surface.queued_ms` to the length of each `surface.input` transaction in Sentry; for faders, record it as
   not settled.
5. Once, hold a flash, GO, and let go during the GO while sweeping two faders and an encoder. The flash goes out, and each
   control lands where it was left.
6. `midiBacklog` in `perf/desk` is 0, and the desk's log has no *Follow-on work* line.
7. Record the figures beside §3's in [`go-latency-plan.md`](completed/go-latency-plan.md).

20 minutes.

---

## `FU-MANUAL-SYNC-BESIDE-SHOW`

**What it proves**: *auto-sync runs through a show and no GO waits for it* (sync-beside-show D6), on the hall PC with the
real cloud.

**Why it is here**: the soak harness measured it on a Mac, with a repo on the same disk. The hall PC is slower, and a sync
with the cloud lasts longer.

**Test**, with the show and its venue on their cloud repos, auto-sync on for both at one minute, Sentry on:

1. Run the show through, at least an act, as on the night. Edit a cue now and then, and once from an office desk.
2. The Sync tab's activity shows pushes during the act and no `AUTO_SYNC_SKIPPED`. The office desk's edit is counted as
   waiting.
3. Before quitting the desk, save `GET /api/rest/perf/desk`. Take the longest hold in any of its `syncRuns` (the last 64), and
   the largest `sync.writer_hold.*_ms` on the `sync.run` transactions in Sentry for the whole run.
4. In Sentry take the slowest `cue.go` of the run-through, and check whether a sync was running then.
5. Record both beside §3's figures in [`sync-beside-show-plan.md`](completed/sync-beside-show-plan.md). A hold over 50 ms with nothing
   taken, or a GO that waited for a sync, is a finding.

One run-through, and 10 minutes after it.

---

## `FU-MANUAL-CHANGES-THAT-WAIT`

**What it proves**: *other desks' changes wait while the show runs, the operator can see them and choose to take
them, and they come in when it ends* (sync-beside-show D1, D2, D5, D8), with two real desks on one cloud repo.

**Why it is here**: the tests stand a `file:` repo in for the cloud and one process for both desks; only two desks
show the count arriving over the socket and the dialog read at a desk's and a phone's width.

**Test**, with the show desk and an office desk both on one show, auto-sync on:

1. On the show desk GO a stack. On the office desk rename a cue and add a Look, and sync.
2. On the show desk: the Sync tab and the show's home read *2 changes waiting from Office desk* and that they come in
   when the show stops, and the rename is not on the desk. Look at both on a phone.
3. Edit a cue on the show desk and press *Sync now*: the office desk gets it, and the dialog lists the rename and the
   Look, and *Nothing on stage moves* unless the renamed cue is held.
4. On the office desk delete the running stack and sync. *Sync now* on the show desk: the dialog names the running
   stack that would stop. Press *After the show*.
5. Stop the GO'd stack and GO another: nothing comes in. Press Stop on the show: the changes come in within a few
   seconds and the count goes.

10 minutes.

---

## `FU-MANUAL-STROBE-CLEAR`

**What it proves**: *a fade on one channel never runs through the settings between* (stepped-channels D5 to D7), in the
programmer and on a list.

**Why it is here**: `SliderStepTest` reads what is asked of each channel; only the units show whether a step looks clean.

**Test**, with a programmer fade of 2 s:

1. On an Orbit 70, set the dimmer full, a colour and a fast strobe, then Clear: the strobe stops at once and the light
   fades over the 2 s, with no pulse or random flash.
2. Set a slow strobe, then a fast one: it speeds up over the 2 s.
3. From full and open, set the strobe to closed: it stays lit, then shuts at the end.
4. On a Robe ColorSpot 575, set an iris pulse, then the iris open: it opens at once. From open to half way it
   closes smoothly.
5. On a Shehds, GO between two cues with different control modes over 5 s: the mode changes once, half way, and no
   program runs between.

5 minutes.

---

## `FU-MANUAL-STROBE-FADE`

**What it proves**: *a fade never runs a head through its strobes* (stepped-channels D1 to D3, D9): the shutter rests
open, the lit side of a fade has the strobe, and a closed cue's dimmer adds nothing to it.

**Why it is here**: `StrobeOnStageTest` reads the channels; the bands are the manuals', and only a real shutter
shows one that is wrong.

**Test**, on an Orbit 70, a MAC 250 and a Robe ColorSpot 575:

1. GO a cue that sets only the dimmer, and red on the Orbit, which is RGBW and dark with no colour, over 5 s: each
   head comes up with its dimmer from the start.
2. Stop the stack over 5 s: each follows its dimmer to dark, the shutter never closing early or flashing.
3. Do both again with a cue that also sets the shutter open.
4. GO from a cue at full with a slow strobe to one at full and open, over 5 s: the strobe stops once, half way,
   with no pulse or random flash. GO between a slow and a fast strobe: it speeds up.
5. GO from a cue at full with the shutter closed to one at 20% and open, over 5 s: each head comes up from dark to
   20%, with no flash. GO back: it fades to dark, then shuts.
   Then stop a stack from an open cue over 10 s and, a second in, GO its closed one over 1 s: the head goes on fading
   out and never brightens.
6. Blackout with the heads lit: they go dark at once.

10 minutes.

---

## `FU-MANUAL-BACK-MOVE-IN-DARK`

**What it proves**: *a head a GO takes dark stays where it is* on a stack using Move in dark.

**Why it is here**: the tests read DMX from a mock controller; only the units show that nothing travels.

**Test**, on the FOH Balcony Revolutions, with a stack at Move in dark's defaults (Early, 1 s, 2 s): Q1 lights
them at one position, Q2 takes them out and sets no position, Q3 lights them at another, Q4 takes them out,
Q5 lights them with no position.

1. **GO BACK.** GO to Q3, let the fade end, then BACK to Q2. The heads fade out and do not move, then or
   after the delay. Do it again pressing BACK half way up Q3's fade.
2. **GO forward.** From Q1, GO Q2: the heads stay at Q1's position for about a second after they go dark,
   then move once, straight to Q3's.
3. **No move planned.** GO Q3, then Q4: the heads stay at Q3's position. GO Q5: they travel to neutral as it
   comes up.

---

## `FU-MANUAL-UV-GLOW`

**What it proves**: *UV looks in the Stage view as it looks in the Hall*, with the glow set by Claude.

**Why it is here**: the two tuned values, `UV_GLOW_GAIN` (0.3) and `UV_VISIBLE_SHARE` (0.06), were set by
eye in the profile harness, against a white wash and not against the rig.

**Test**, in the Hall with a UV-painted cloth or prop on stage and a UV Power Flood on it:

1. In the UV scene, with haze and no other light, take a photo from a seat the scene has (say `F6`),
   with the exposure locked. Take a second at the same exposure with an open white wash instead.
2. Ask Claude to give the painted pieces their glow. It should send `set_scene` a `finish` with `uvGlow`,
   and `get_scene` should read it back.
3. In each of the two states, ask for a `render_view` of that seat with the work lights off, and compare
   it with its photo.

Look at the flood's beam in the haze, the violet of its pool on plain surfaces, each glow's colour, and how
bright a glow is beside the white wash. If the beam or pool is wrong, tune `UV_VISIBLE_SHARE`; if the glow
is, `UV_GLOW_GAIN` (`frontend/docs/stage-vis-engineering.md` §"UV light").

15 minutes.

---

## `FU-MANUAL-SHOW-TIME`

**What it proves**: show time and its runs work through a real evening, end to end: the recorder
follows the GOs, the chip and the run report read what it wrote, the runs sync, and Claude can read
and tag them. This is the show-time plan's §9 in one sitting.

**Why it is here**: `ShowRunRecorderTest`, the chip's and the report's tests and `McpShowTimeTest`
drive each part on a fixed clock with seeded stacks; only the show itself, with its prompt book, a
real evening's GOs and the screens it is run from, shows that they add up.

**Test**, on the desk with the current show, its prompt book's act and scene bookmarks, a curtain time
and an interval length set:

1. Start the show as a *Dress rehearsal* and run it through: pre-show counting down to curtain up,
   Act 1 with its scenes, the interval counting down and turning amber past its length, Act 2, and
   Down at house lights to full. GO BACK once during Act 2: the phase and the scene stay put.
2. Watch the chip throughout on the desk, a laptop at a narrow window and the phone runner: it reads
   right at every width, and Start and Stop sit in the same place.
3. Open *All runs →*: the run is listed as a dress rehearsal, and a performance's report shows Act 1's
   scenes against the performance average.
4. Push, then pull on a second desk: the runs are there. A desk on a format before v66 refuses the
   repo. Restore an older snapshot on the first desk: the runs stay.
5. Start again with *Not recorded* chosen, GO a few cues and Stop: no run is listed, here or on the
   second desk after a push.
6. Ask Claude over the connector how long Act 2 ran last night, then to tag tonight's run as a
   preview: its answer matches the report, and the panel shows *Preview*.

Record anything that read wrong, with the step and the screen.

An evening's show, plus 20 minutes.

---

## `FU-MANUAL-TWINSHOT-FIRE`

**What it proves**: the desk's fire sequence sets off a real Twin Shot every time. A fire raises the
tube's channel, then the master 100 ms later (the manual's order for firing both outputs), holds both
for 2 s, or for as long as the panel's button is held (capped at 10 s), then drops the master and the
tube's channel 100 ms after it. On the first test with the old sequence (master held high for the
whole arm, a 300 ms pulse on the tube), a couple of tubes did not fire.

**Why it is here**: `EffectsRoutesTest` checks the channel order and the timing the desk puts out, but
whether the cannon fires on that order, whether 2 s is long enough for a cartridge, and whether a
tube raised under a master already high fires, can only be seen on the unit.

**Test**, at the desk with a Twin Shot patched, DMX mode, and cartridges to spend (four at least):

1. Watch the Channels view on the cannon's three channels throughout. Armed with nothing firing, all
   three read 0.
2. Fit A only. Hold *Hold to fire A* until it fires, then let go at once: A fires, and channel 1 and
   then channel 3 rise and fall back within about 2 s.
3. Fit A and B. *Hold to fire all loaded*, keep holding for 5 s, then let go: both fire together, and
   channels 1–3 stay up until the release.
4. Fit A and B. Hold *Hold to fire A* for 5 s, and while it is held, fire B from its own button: B
   fires on the press, under the master A's fire is holding.
5. Fit A and B. GO a cue with an *all loaded tubes* event: both fire.

Record any tube that did not fire, with the step. A step-4 miss means the unit fires only on the
master's rise; a step-2 or step-5 miss suggests 2 s is too short.

20 minutes.

---

## `FU-MANUAL-PYRO-ARM-PAD`

**What it proves**: a surface button showing the arm pad tells the operator the truth about the arm
(pyro plan D11): lit while the Twin Shots can fire, dark otherwise, and lit in Blind, where a fire
rehearses.

**Why it is here**: `SurfaceFeedbackPublisherTest` checks the LED against the published arm; whether
the X-Touch's button holds its light through a press and a release, and whether the lapse reaches it
on a real desk, is not something a test sees.

**Test**, at the desk with the X-Touch Compact attached and a Twin Shot patched (no cartridges needed):

1. Put *Arm pyro* on a busk page from the library's *Desk* group. Bind an X-Touch button to that pad
   (or show the page on a busk-page row).
2. Press the button: the desk arms, the Pyro panel counts down, and the button lights and stays lit
   after the release.
3. Wait out the 60 s: the button goes out with the arm.
4. Press again, then GO and stop any stack: the button goes out as the arm drops.
5. Press again, then Blind: the button stays lit and the pad reads *Blind: rehearsing*.
6. Press to disarm: it goes out.
7. If a show on an older venue version is to hand, open it held and press the button: nothing arms
   and every window toasts the hold.

10 minutes.

---

## `FU-MANUAL-CHECK-NUDGE`

**What it proves**: Check's pad aims a moving head well enough to focus it from the stage (phone-views
D21): a drag moves the beam the way the finger goes, *Fine* is fine enough to land on a mark, and the
stored locate is where the beam stood.

**Why it is here**: `CheckNudgeTest` checks the bytes; whether a drag's gain suits a thumb on a real
Robe ColorSpot 575 at a real throw, and which way its pan runs from the stage, is not something a test
sees.

**Test**, on Chris's iPhone, standing on a mark on stage with a Robe 575 rigged above:

1. Open Check, step to the 575. It comes up at its locate, and the card shows the pad.
2. Drag the pad until the beam is near the mark; turn on *Fine* and drag it onto the mark. Note whether
   the beam moved the way the finger did, and whether *Fine* landed it without overshooting.
3. *Centre*: the beam goes to the middle of its travel. Drag it back onto the mark.
4. *Set locate from here*. NEXT, then LAST: the 575 comes back on the mark.
5. *End*, then Locate the 575 from the desk: it points at the mark.

10 minutes.

---

## `FU-MANUAL-CHECK-WIFI`

**What it proves**: a check outlives its phone (phone-views D17): the light stays up while the phone
is gone, every desk screen says which, and a returning phone picks the check up where it was.

**Why it is here**: `CheckSocketTest` closes a socket cleanly; a phone walking out of range leaves a
socket half-open until the desk's ping times it out, and Safari's own reconnect after a sleep is not
something jsdom has.

**Test**, on Chris's iPhone on the hall's Wi-Fi, with the desk's screen in view:

1. Open Check from Phone home, start a check and step to a lantern on LX1. It comes up at full with the
   rest of the rig out, and the desk's app header shows *Check · LX1 … · Alone · Chris* with *End*.
2. Walk out of Wi-Fi range (or turn the phone's Wi-Fi off) for a minute. The lantern stays up and the
   rest stays out. On the phone, the red strip says *Lost the desk. LX1 … stays up.* and NEXT, LAST,
   *Alone* and the level are dimmed.
3. Come back into range. The strip goes, the card still names the same lantern, and NEXT steps on.
4. *End* from the desk's chip: the stage goes back to what it was before the check, and the phone shows
   the start state offering to carry on from the lantern.

10 minutes.

---

## `FU-MANUAL-PHONE-HOME`

**What it proves**: a phone lands on Phone home (phone-views D1), its views use the whole screen
inside the safe areas (D3), and the screen stays awake while one is open (D7), or the page says how
to keep it so.

**Why it is here**: jsdom has no notch, no home bar, no Auto-Lock and no Safari. Whether the muted
looping video keeps an iPhone awake over plain http is the measurement the plan's session 1 *As run*
asks for, and until it is recorded Phone home's foot does not claim it.

**Test**, on Chris's iPhone with Auto-Lock at its usual setting:

1. In Safari, open the desk at its LAN address and sign in by QR. It lands on Phone home: the show on
   the rig, its live cue and *4 of 4 controllers*. *Add to Home Screen*, close Safari, and open the
   desk from the icon: Phone home again.
2. Upright and on its side, nothing is under the notch or the home bar, and Phone home's header and
   foot stay put when its body scrolls. Open Show and Busk: each is full screen with *‹ Home* top
   left, and *Home* comes back.
3. Leave Phone home open, untouched, for ten minutes, over the hall's http. Note whether the screen
   slept, from the icon and in Safari, and what the foot said. Tap once, and repeat: the video starts
   on a tap where Safari refused it before one.
4. The same through a remote session (https): the foot reads *Screen stays awake* and the screen
   stays on.
5. Turn the desk's Wi-Fi off for a moment: the red strip says *Lost the desk*, and goes when it is
   back.

Record what held in the plan's session 1 *As run*. If the video held over http, Phone home may claim
it (`keepAwakeLine` in `hooks/useKeepAwake.ts`); if it did not, add that to `FU-AUTH-TLS-COOKIES`.

30 minutes.

---

## `FU-MANUAL-FX-SPEED-OWN-COUNT`

**What it proves**: a surface's *FX speed* works in each FX's own count (beats-everywhere D8): beats a
step on a chase, beats a cycle on a wave, sticking at the chips.

**Why it is here**: `SelectionFxSpeedTest` writes 7-bit values straight into `SelectionFxSpeed`; this is
a motor fader's pickup and an encoder's detents on real hardware, judged against the beat lamps.

**Test**, on the X-Touch Compact with a fader and an encoder bound to *FX speed* on the selection: a new
three-colour Colour Cycle, Cut, on one hex and a Wave on a dimmer, both Local, both selected, a track
playing with SM1 tapped in:

1. The fader picks up at the chase's position (it leads, first in rig order): mid-travel, a beat a
   step. Move it through mid-travel: the chase changes colour on every beat lamp and the Wave runs
   four beats a cycle. The live FX editor reads *Each colour: 1 beat* and *One cycle: 4 beats*.
2. Push it up to the top: the chase ¼ beat a colour, the Wave a beat a cycle. Pull it to the bottom:
   4 beats a colour, 16 a cycle. The motor holds still where it was let go.
3. Turn the encoder four detents right from a beat a step: the chase lands on ½ beat a colour and
   the editor's ½ chip lights; four left from there land back on 1, four more on 2.

10 minutes.

---

## `FU-MANUAL-RESYNC`

**What it proves**: *Resync restarts a master's FX* (beat-timing D6) and *Tempo only* keeps the beat (D5).

**Why it is here**: `ResyncTest` drives the clocks a tick at a time; this is a press on a real downbeat,
judged by eye.

**Test**, with a four-colour Colour Cycle, Cut, on SM1 at one cycle in four beats, a second on a ½
follower of SM1, and the beat lamps in view:

1. Play a track and tap SM1 in. Press *Resync* on the rail card on a bar's downbeat: SM1's chase shows
   its first colour on that beat, and steps on the beat lamp after it.
2. Press it a little early, then a little late: the chase restarts on the downbeat both times, never
   between beat lamps. The follower's chase restarts on its own beat lamp, and its card offers no
   *Resync*.
3. Resync from a surface button bound to *Resync*: the same.
4. Set SM1 to *Tempo only* in its sheet. Tap a faster tempo: the rate changes and the chase keeps its
   place in the bar, the steps not jumping onto the taps.

10 minutes.

---

## `FU-MANUAL-TAP-BEAT`

**What it proves**: *a tap lands the beat* (beat-timing D1, D2): every tap on a running master moves its
nearest beat boundary onto the tap, catching up at once or waiting, never stepping back.

**Why it is here**: `TapAlignTest` taps a clock on virtual time; this is a real song, a real hand and a
real chase, judged by eye and ear.

**Test**, with a two-colour Colour Cycle, Cut, on SM1 at one cycle in two beats, and SM1's beat lamp in view:

1. Play a track at a tempo SM1 is not running at. Tap SM1 four times on the beat: the chase changes
   colour on each tap from the first, and keeps changing on the beat after the last.
2. Let the track drift off the chase, then tap once on a beat: the change lands on that tap, and the
   tempo stays where it was.
3. Tap once just after a beat and once just before one: the chase holds briefly, or jumps on at once,
   and never shows a colour twice in a row.
4. The beat lamp lights with each colour change.

10 minutes.

---

## `FU-MANUAL-ACT-BREAK`

**What it proves**: *the act break is one GO*: Act 1 stays on until Act 2's first cue is, then goes out
over that cue's fade, so a level both acts hold never moves (show-run-fixes D3, D4, P1).

**Why it is here**: `ShowAdvanceHandoverTest` records every controller write across `/show/advance` on
a mock controller; this is the same on real dimmers and real house lights, watched from the house.

**Test**, with a show whose Act 1 last cue and Act 2 Q1 both hold the house lights at the same level
(40 %, say), and set some other unit to different levels:

1. Run Act 1 to its last cue. Give Act 2 Q1 a 3 s fade.
2. GO into Act 2. The house lights do not flicker or dip; the other unit crossfades over 3 s.
3. Repeat with Act 2 Q1 at 0 s: the house lights still do not move, and the other unit snaps.
4. Repeat from the Show view's *go-to* with *Stand by* on Act 2, then GO: the same.

10 minutes.

---

## `FU-MANUAL-WHEEL-SPLITS`

**What it proves**: the split levels the MAC 250 and the Robe ColorSpot 575 declare
(`continuousLevel`, wheel-colour-chase plan D5) are where their wheels really split.

**Why it is here**: neither manual tables its continuous band, so each slot's level is spread evenly
over the band in wheel order, marked as an estimate at its source.

**Test**, on a MAC 250 and a Robe ColorSpot 575 at full with an open gobo:

1. **One split each.** In the programmer, set the MAC's colour wheel to 72 (red and Blue 108): the
   beam is half red, half blue, with neither filling more than the other. Do the same on the Robe's
   first wheel at 35 (red and blue).
2. **Every split.** Run a Colour Cycle over each head on the wheel's own colours in wheel order,
   `between` Split at fade 0.5, a bar a colour: every split is half and half. Note any that is not, and
   the level that is, and correct the slot's `continuousLevel`.
3. **The ends.** Each wheel's first and last declared slot is full at its level (MAC 1 and 144, the
   Robe 0 and 127).

---

## `FU-MANUAL-RIG-SESSION-FIXES`

**What it proves**: the fifteen notes from the rig session of 2026-11-09 are fixed at the desk
([`venue-rig-fixes-plan.md`](completed/venue-rig-fixes-plan.md) §6).

**Why it is here**: QLab, Safari, a real blinder and a real Shehds are not in the tests; the Prompt
Book check was reproduced in Chromium on a cloud desk and fixed there, but not on the desk's own
screens.

**Test**, on the show from that evening, its venue's rig:

1. **OSC ranges.** In Install settings → OSC, give QLab's sender a range (`192.168.1.0/24`) and send
   a GO from QLab: the stack goes. The Received log names the sender and its own address.
2. **The address list.** Beside QLab, the OSC tab's address list shows the stack's and a busk pad's
   addresses; *Copy* on one pastes into a QLab network cue that works.
3. **Safari.** On the Show view in Safari, wheel over the header and past the end of a long cue list:
   the list scrolls, the page never does.
4. **Blinders.** A stack of blinder cues with follows reads no *Dark too briefly before a follow*,
   and the blinders still fade as programmed.
5. **Shehds W.** A Colour Cycle on the Shehds offers W in its colour editor, and the white lands on
   the bars.
6. **Renamed fixture.** In the show, rename a venue fixture from the Patch sheet: the new name shows
   in the programmer, the busk rig and the Stage view; the venue's own patch keeps its name.
7. **Prompt Book mid-show.** With *In production* off and the show running through a stack with
   follows, select a line of the script: the toolbar stays through a GO and a follow, the book does
   not move, *Anchor cue* anchors that line, and the book then goes to the live cue.

---

## `FU-MANUAL-RESTORE-S3`

**What it proves**: *bringing chosen records back from a snapshot* (snapshot-restore plan session 3)
— only what was ticked and what it needs comes back, as one change ⌘Z takes back.

**Why it is here**: the tests bring back a seeded cue; only a show that has lived for a week shows
whether *Also needed* lists what an operator expects, and whether the cue plays as it did.

**Test**, on a synced show with a snapshot from before a cue and the Look it layered were deleted:

1. **Choose.** In Project settings → Sync → History, open that snapshot's *Review and restore…*. Tick
   the cue alone and press *Bring back 1…*. *Also needed* lists its place in its stack, its rows and
   layers and the Look; nothing else.
2. **Bring back.** Press *Bring back n*. The toast says *Brought back n records*; the cue is in its stack
   at its old number, GOes as it did, and the Look is in the library. Every other change since that
   snapshot is still there, and the Sync tab shows unsnapshotted changes.
3. **Undo.** Press ⌘Z: the History sheet's top entry was *Brought back from …*, and the cue and the Look
   go again.

---

## `FU-MANUAL-RESTORE-S2`

**What it proves**: *the History panel restores a snapshot, says truly what it will change, and takes
it back* (snapshot-restore plan session 2).

**Why it is here**: the component tests draw the dialog over a mocked store; only a real show checks
that the review's groups name what an operator changed, and only a desk with its network off shows the
restore waiting for the next sync.

**Test**, on a show synced between two desks (A and B):

1. **Review.** On A, change a cue's colour, delete a cue and add a Look, then *Take snapshot*. In
   Project settings → Sync → History, open the row before it: *Review and restore…*. The counts are
   1 come back, 1 go, 1 change back (plus any you did not mean), each named in its group; the newest
   row's *Review and restore…* is off.
2. **Restore.** Add a note and press *Restore*. The toast says *Restored to …*, *pushed to the repo*;
   the History list's newest row is marked *Restore of …* and carries the note.
3. **Undo.** Press the toast's *Undo*: the review lists the same changes the other way round, and
   restoring it puts the cue's colour, the cue and the Look back as you had them.
4. **Offline.** Take A off the network and restore an older row: the review and the restore work, the
   toast's notes say the repository couldn't be reached, and with the network back *Sync now* pushes it;
   B takes it on its next sync.

---

## `FU-MANUAL-SURFACE-SETUP-S1`

**What it proves**: *The binding and its migration* (surface-setup plan session 1) — every binding on
the desk is in the new grammar (Does · On · How, at a control part), and what an operator notices of it
is only what the plan decided: a pan or tilt move writes the head's position, an encoder's push is a
binding of its own, and a flash is a percentage of each head's range.

**Why it is here**: the migration test runs over a frozen database and the OSC table test over the
dispatch; only the rig shows that an existing show's X-Touch still does what it did, that a Circle
really stops under a nudge, and that the device sends Layer B's MIDI the profile expects.

**Test**, on the dev desk upgraded from `main` with a show whose X-Touch is bound (strips, a GO on an
encoder push, a flash, a tempo encoder), the China 2-cell blinder and a mover patched, and QLab on the
allowlist:

1. **The upgrade.** Start the desk on the upgraded database: the log says how many bindings step 15
   translated and kept, and a `pre-surface-grammar` backup sits beside the database. Every bound fader,
   encoder and button does what it did before; the Surfaces view draws them as before.
2. **Pan beats a Circle.** Run a Circle on the mover, then turn an encoder bound to its pan: the mover
   stops circling and follows the encoder, its tilt where it was. Clear the programmer: the Circle comes
   back in phase.
3. **The push.** On a strip, press its encoder: nothing happens (it used to send the strip's attribute
   full). An encoder push bound to GO before the upgrade still GOs.
4. **Flash.** Cap a dimmer's range below full (a fixture whose dimmer slider ends below 255) and hold its
   flash: it sits at the cap, not past it.
5. **The blinder.** Bind an encoder to the blinder's colour on brightness and turn it: both cells move.
6. **QLab.** Fire the show's QLab Network cues — a GO, a Look on and off, `/grandmaster`, `/tempo/2`:
   each does what it did.
7. **Layer B.** Switch the device to Layer B with its own button and press a button bound on layer B
   only: it fires. The profile maps Layer A's MIDI only, so if it does not, note what the device sends.

---

## `FU-MANUAL-SURFACE-SETUP-S6`

**What it proves**: *Assign to surface…* (surface-setup plan session 6) — a record's own door onto a
control of the X-Touch, and the *Bound on* chip that names it.

**Why it is here**: the tests drive identify mode with a stubbed socket; only the X-Touch shows that a
touch while the sheet waits is captured and not fired, and that the chip follows a binding made
elsewhere.

**Test**, on the dev desk with the X-Touch Compact attached:

1. **Touch.** In the Show view, a stack row's ⋯ › *Assign to surface…*. Press a button on the desk: the
   stack does **not** GO; the sheet names the button and offers *GO*, *Replaces …* where it held
   something. Pick *A only*, *Assign*. Press it on Layer A: the stack GOes; on Layer B it does not.
2. **Bound on.** The stack row says *Bound on Button n · A*; its hover names the device and what it
   does; a click opens Settings › Surfaces on that button, viewing Layer A, the desk's layer unmoved.
3. **Elsewhere.** In Settings › Surfaces, bind another button to the same stack: the row's chip says
   *+1* without a reload.
4. **Push.** A palette's sheet › *Assign to surface…*, push an encoder: *Encoder n push*, *Palette*, on
   the selection. Assign; select heads and push it: the palette goes on.
5. **Remote.** Open the desk from the portal: the sheet asks for a click on the picture, and a click
   picks the control.

---

## `FU-MANUAL-SURFACE-SETUP-S5`

**What it proves**: *Jobs* (surface-setup plan session 5) — a region of the X-Touch bound by one job,
upgraded from strips, live where it follows something, and edited from the Jobs panel.

**Why it is here**: the tests derive bindings and feedback against a test show; only the X-Touch shows
motor faders staying put while a live job re-points them, and the upgrade on the operator's own database.

**Test**, on the dev desk with the X-Touch Compact attached:

1. **Upgrade.** Start the desk on a database that bound groups to strips. Settings › Surfaces › Jobs:
   *Strips 1–8* holds *Groups as channel strips* with the same groups in the same strips, a gap where a
   strip was empty, and every fader, select, encoder and flash works as it did. The log names the step
   and its backup.
2. **Heads.** Change the strips' job to *The selection, one head per strip*. Select three heads: faders
   1–3 move to their levels and 4–8 drop; select two others: the faders follow, and moving one picks up
   at its head's level.
3. **Busk page.** Put *The busk page that's showing* on *Buttons 9–16*. Press a busk page button on the
   desk: the row's LEDs follow the new page's pads, and a press presses the pad shown.
4. **Its own.** In the picture, select a fader the job fills: *From Groups as channel strips · item 2*.
   *Make this control its own*, then bind it to something else: it does that, and the inspector says
   *Bound by hand over* the job. Remove it: the job fills it again.
5. **Panel.** In the Jobs panel move an item up: the two strips swap their groups on the desk at once.
   Pick *Nothing*: the region binds nothing.

---

## `FU-MANUAL-SURFACE-SETUP-S4`

**What it proves**: *New functions* (surface-setup plan session 4) — the programmer's verbs from a
button, and Locate, Fan and FX speed on a named group or fixture, as an operator presses them.

**Why it is here**: the tests dispatch bindings against a test show; only the X-Touch shows the serial
lane's Record landing while the desk keeps running, and Blind held on a real button.

**Test**, on the dev desk with the X-Touch Compact attached, a stack *Act 1* and a group *Front* of
movers, bound from Settings › Surfaces:

1. **Record.** Bind *Record* on *Act 1* to a button. Raise two heads in the programmer and press it: a
   new cue appears at the end of Act 1, holding those values, and the programmer's source strip names it.
2. **Update.** Bind *Update* to a button. Change one head's level and press it: the recorded cue takes
   the change, and no cue is made. Clear the programmer and press it again: nothing changes, and the log
   says nothing is included.
3. **Blind.** Bind *Blind* with *While held*. Hold it: the programmer goes Blind and the button lights;
   let go: it comes back. Bind *Clear* with a 2 s fade and press it: the programmer clears over two
   seconds.
4. **Release.** Bind *Release* on *Front* and raise Front and another head: the press releases Front's
   heads and leaves the other.
5. **Named subjects.** Bind *Locate* on *Front*: a press locates Front alone, lit while it is. Bind a fan
   on *Front* to an encoder: turning it fans Front's heads in member order whatever is selected. Start a
   Wave on one fixture, bind *FX speed* on that fixture: turning it moves that Wave only.
6. **Encoder page.** Bind *Level on the encoder page* on *The selection* to an encoder outside the
   strips. Switch the encoder page to Colour: the encoder now moves the selection's colour, and its ring
   follows.

---

## `FU-MANUAL-SURFACE-SETUP-S3`

**What it proves**: *The served picture, and editors A and C* (surface-setup plan session 3) — a touch on
the desk names its control without firing it, viewing a layer switches nothing, and every binding is set
from one form in either editor, the picture and the table drawing what the desk serves.

**Why it is here**: the tests drive the router with synthetic MIDI and a jsdom page; only the X-Touch
shows that identify mode really swallows the press, and only a phone shows the table at its width.

**Test**, on the dev desk with the X-Touch Compact attached, a stack *Act 1* bound to GO on button 36,
and a group on strip 1:

1. **Identify.** Open Settings › Surfaces, click *Touch a control on the desk* and press button 36: the
   inspector opens on Button 36 showing *GO · Act 1*, and Act 1 does **not** GO. Press it again: it GOes.
   Click *Touch a control on the desk* and leave it 30 s: the banner goes.
2. **Layers.** Click *Layer B* in the header: the picture shows Layer B's bindings, the live state goes
   faint, and the X-Touch stays on Layer A. Press the X-Touch's own layer key: the dot moves to B.
3. **Editor A.** Click fader 1: it says *From strip 1*. Press *Make this control its own*: the fader keeps
   its label, now on the viewed layer only, and the strip's other controls still follow the strip. Give
   an encoder's push *Locate* on *The selection*: it shows *Writes to Local* and *Lit while the selection
   is located*.
4. **Editor C.** Open the *Table* view, select On over strips 1–4 and *Fill* with *Groups, in order*:
   four groups land in order, and a row that cannot take a group is named in the toast.
5. **Phone.** On a phone the page is the table alone, and a Does cell opens the same form.

---

## `FU-MANUAL-SURFACE-SETUP-S2`

**What it proves**: *Feedback* (surface-setup plan session 2) — a fader or ring shows what Local holds
over the cue layer, never an FX, park or a held flash; one jump rule takes or refuses every move; and each
attached device keeps its own layer, encoder page and flash LEDs.

**Why it is here**: the publisher's tests drive a recording controller; only the X-Touch shows what its
motors and rings really do with what they are sent, and two of the plan's assumptions are about the
hardware.

**Test**, on the dev desk with the X-Touch Compact attached, a dimmer on fader 1 and its encoder, a
Wave FX ready to run on that fixture, and (for step 7) a second X-Touch:

1. **Under a Local FX.** Set fader 1 at half, then start a Wave on the same fixture's dimmer from the
   programmer's *+ FX*: the stage pulses, the motor stays at half.
2. **Blind.** Turn Blind on and move fader 1 to full: the stage does not change, the motor stays at full
   when let go, and the ring follows it. Turn Blind off: the stage goes to full.
3. **A held flash.** Hold the fixture's flash button: the stage flashes, fader 1 does not move. Let go.
4. **The jump rule.** With encoder 1's ring at a value, flick the encoder fast from a different
   position the desk did not show it: the dimmer does not jump; the ring is shown its value again. A
   normal turn moves it.
5. **The ring.** Confirm the X-Touch **adopts a ring value it is sent** (turn after the desk moved the
   ring: the turn continues from the ring, not from where the encoder was) and note what byte darkens a
   ring (select a mixed selection on a selection-bound encoder): if `0` lights the first dot, change
   `ringOffValue`.
6. **A push LED.** Bind an encoder's push to a Look and press it: its LED lights and stays lit after
   release.
7. **Two devices.** With two X-Touches attached, switch one to Layer B: the other stays on Layer A.
   Hold a flash on one: only that one's LED lights.

---

## `FU-MANUAL-BUSK-STACK-S1`

**What it proves**: *Busk stacks and the running order* (busk-stack plan session 1) — a stack out of
the running order is never reached by the show's GO, releases itself at its end, and a stop fades.

**Why it is here**: the tests read fade weights off the cue layer; only the rig shows that a release
looks like a fade rather than a cut, and that the Show view's GO crosses where the operator expects.

**Test**, at the desk with a show of three stacks — *Act 1* (two cues), *Song* and *Act 2* — each cue
lighting something different:

1. **Out of the running order.** Open *Song*'s settings: switch *In the running order* off. *After the
   last cue* moves to *Release*. Save. On the Show view *Song* is listed after a *Busk* divider.
2. **The show's GO skips it.** Start the show and GO through *Act 1*: its last GO goes to *Act 2*, and
   the next-stack label beside GO read *→ Act 2*, never *Song*.
3. **Its own GO releases it.** Open *Song*'s tab, start it from its own controls and GO past its last
   cue: it reads stopped at once, and its light fades out over its release time (2 s) while *Act 2*
   stays up. Give its last cue a follow and start it again: the follow releases it the same way.
4. **A stop fades.** With *Act 2* live, stop the show from the header: its light fades over 2 s rather
   than snapping. Set its release time to 0 and stop it again: it snaps.

---

## `FU-MANUAL-BUSK-STACK-S4`

**What it proves**: *Surfaces* (busk-stack plan session 4) — a surface button on a stack pad shows
whether its song is running, and a stop from a button or from QLab fades as the screen's stop does.

**Why it is here**: the tests read the LED the publisher sends and the cue's fade weight; only the rig
shows the hardware's LED and the light fading.

**Test**, at the desk with an X-Touch attached and a busk stack *Song 3* (three cues, Release at the
end, a 3 s release time) on a busk page:

1. **The LED.** Bind a button to *Song 3*'s pad (`PressPad`) and another to *Song 3 — Stop*. The pad's
   button is dark. Press it: the song starts on Q1 and the button lights. Press again: Q2, still lit.
   Press past the last cue: the song releases, and the button goes dark at once while the light
   fades.
2. **Stop from a button.** Start the song from its pad, then press *Stop*: the light fades over 3 s,
   not at once, and the pad's button goes dark when the press lands.
3. **Stop from QLab.** Start the song, then send `/lighting7/stack/song-3/stop` from QLab: the same
   3 s fade.

---

## `FU-MANUAL-BUSK-STACK-S3`

**What it proves**: *Stack pads* (busk-stack plan session 3) — a pad that names a busk stack is that
stack's GO, a solo bank of songs is a selector, and a stack with pads does not slip back into the
running order unasked.

**Why it is here**: the tests read the stack's run state and the press's answer; only the rig shows the
pad's face following the stack through a song and a sibling's light fading rather than cutting.

**Test**, at the desk with two busk stacks, *Song 3* (three cues, Release at the end) and *Song 5* (two
cues, Release), each lighting something different:

1. **Placing.** In the busk view's edit mode, filter the library to *Stacks*: both songs are listed and
   *Act 1* is not. Drag both into one bank and make it solo. From *Song 3*'s settings, *Busk pages*
   places it on another page too.
2. **Stepping by taps.** Tap *Song 3*: it starts on Q1, the pad goes solid green and reads the live cue
   and the next. Tap again: Q2, with the fade drawn under the face. Tap past the last cue: the song
   releases over its release time and the pad reads *stopped* and *GO starts Q1 …*.
3. **Solo.** Start *Song 3*, then tap *Song 5*: *Song 3* fades out over its release time while *Song 5*
   comes up. Tap *Song 5* again: it advances, and nothing else moves. Hold *Song 5*: the menu offers GO,
   Back, Release and View, and no *Pick up*; *Release* fades it out.
4. **Back into the running order.** Open *Song 3*'s settings and switch *In the running order* on: Save
   asks first, naming both pages. *Take the pads off* saves it, and its pads are gone from both pages.

---

## `FU-MANUAL-BUSK-STACK-S2`

**What it proves**: *Over the show* (busk-stack plan session 2) — latest GO wins with busk stacks above
the show, and a replacing stack takes what its cue sets, intensity included, and hands it back.

**Why it is here**: the tests read the composed cue layer and an effect's weight; only the rig shows
that a replacing stack's release reads as a fade back to the kitchen rather than a cut, and that a chase
held back resumes in step rather than restarting.

**Test**, at the desk with *Act 1* live on Q14 *Kitchen, night* (the front wash at 80 %, a dimmer chase
on the movers) and two busk stacks: *Carabossy* (Replaces, Release at the end, release time 3 s; Q1 the
stage-left special green and the front wash and the movers' dimmers at 0, following into Q2 after 4 s)
and *Song* (Adds; a chase and a colour change on the front wash):

1. **Replaces.** Start *Carabossy*: the wash goes to 0 and the movers' chase stops painting at once.
   Its follow into Q2 keeps both there. When it releases, the wash fades back to 80 % over 3 s and the
   chase grows back in, in step with where it would have been.
2. **A GO underneath.** Start *Carabossy* again and GO *Act 1* to Q15 while she is up: nothing she sets
   moves; anything else Q15 changes shows at once, and the rest when she releases.
3. **Adds.** Start *Song*: its chase lifts the wash over the base look and never darkens it below 80 %;
   its colour wins over the kitchen's.
4. **Latest GO wins.** With *Act 1* and *Act 2* both live, GO *Act 1*: its colour wins wherever both set
   one, whichever stack was made first; a follow on *Act 2* does not take it back.

---

## `FU-MANUAL-RESTORE-S1`

**What it proves**: *an older snapshot comes back on a running show without a dip, reaches the other
desk, and goes away again* (snapshot-restore plan session 1).

**Why it is here**: the tests restore over bare repos and assert the hold on a mock rig; only the rig
shows the reload's crossfade, and only two desks on GitHub show the push and the pull.

**Test**, on a show synced between two desks (A and B), with a stack running on A and the rig lit:

1. **Pick a snapshot.** On A, `GET /api/rest/projects/{id}/sync/log` and choose a commit from before a
   change you can see on stage (a cue's colour, a deleted cue). `GET …/sync/restore/{sha}` lists it: the
   counts match what changed, and `live` is true.
2. **Restore.** `POST …/sync/restore {"sha": …, "token": …, "note": "rig check"}`. The rig crossfades
   to the old state and no channel dips to zero on the way; a cue that was live stays live. The answer's
   `sync.outcome` is `PUSHED` and its `before` names the commit to go back to.
3. **The other desk.** On B, *Sync now*: it fast-forwards, and B's show is the restored one. The History
   panel shows the restore as the newest commit, `Restored … from … UTC: rig check`.
4. **Undo.** On A, review and restore `before`'s sha: the change you picked is back, again without a
   dip, and B takes that too on its next sync.

---

## `FU-MANUAL-OSC-S3`

**What it proves**: *QLab reaches the desk over TCP, and a sender that asks is told what each
message did* (OSC plan session 3).

**Why it is here**: the tests frame SLIP and read replies over loopback; only QLab shows that its
TCP patch frames the way the desk reads and that its reply reaches whatever is listening for it.

**Test**, at the desk with QLab 5 on the show network and OSC enabled for it (`FU-MANUAL-OSC-S1`,
step 1), a show with a stack *Act 1*:

1. **TCP.** In QLab's Network patch set the protocol to TCP, same host and port. A Network cue
   sending `/lighting7/stack/act-1/cue/1/go` lands cue 1, and the OSC tab reads *Listening on UDP and
   TCP 8415*.
2. **Replies.** Tick *Replies* on QLab's sender and save. Watch QLab's OSC monitor (Window → OSC
   Monitor), or `oscdump` on the QLab machine for UDP: firing the cue again brings back
   `/lighting7/reply "/lighting7/stack/act-1/cue/1/go" "done" "GO TO 1 … · already live"`, and
   `/lighting7/stack/act-9/go` brings back `not_found`.
3. **Off.** Untick *Replies* and save: nothing comes back.

---

## `FU-MANUAL-OSC-S2`

**What it proves**: *QLab drives the masters, and the desk says what to send* (OSC plan session 2) —
a QLab fade sends the grand master as floats, an address copied from the desk works in QLab as
pasted, and a change that moves an address QLab has used is said on the desk.

**Why it is here**: the tests send OSC over loopback and read the desk; only QLab shows how often a
fade cue sends and whether the grand master follows it smoothly, that the clipboard carries an
address QLab takes, and that the warning reads well enough to act on mid-plot.

**Test**, at the desk with QLab 5 on the show network and OSC enabled for it (`FU-MANUAL-OSC-S1`,
step 1), a show with a stack *Act 1* holding cues 1 and 5:

1. **Grand master.** A QLab Network cue of type *OSC message*, `/lighting7/grandmaster`, set to fade
   its float from 1 to 0 over five seconds: the rig dims smoothly to nothing, the Grand Master panel
   follows, and the log's rows read *Grand master · n %*.
2. **Tempo.** `/lighting7/tempo/1 128` sets M1 to 128 BPM; `/lighting7/tempo/1 400` does nothing and
   its row is a *bad message*.
3. **Copy.** On the Show view, cue 5's ⋯ → *Copy OSC address* → *go*. Paste into a new QLab Network
   cue and fire it: cue 5 runs, first time. On the OSC tab, *Addresses* lists every address; filtering
   it for `cue/5` leaves cue 5's, and its copy button pastes the same address into QLab.
4. **The warning.** Renumber cue 5 to 6 on the desk: within a second every window toasts that
   `/lighting7/stack/act-1/cue/5/go` no longer works, and the OSC tab lists it under *Addresses that
   moved*.

---

## `FU-MANUAL-OSC-S1`

**What it proves**: *QLab drives the desk* (OSC plan session 1) — a QLab Network cue sends a fixed
`/lighting7/` address and the desk does what it names, once, however many times the cue is fired.

**Why it is here**: the tests send OSC over loopback and read the desk; only QLab on the show network
shows that its Network cues reach the listener as it sends them, that a repeat mid-fade moves nothing
on the rig, and that the log reads well enough at the desk.

**Test**, at the desk with QLab 5 on the show network, a show with a stack *Act 1* (cues 1 and 2,
cue 1 with a ten-second fade), a Look *Haze fill* and a busk page *Storm* whose first bank holds a
Look pad:

1. **Enable.** As an admin, Install Settings → OSC: *Enable*, add the QLab Mac by its IP as *QLab*,
   Save. The tab reads *Listening on UDP 8415*.
2. **GO TO.** A QLab Network cue (OSC message, the desk's IP, port 8415, UDP) sending
   `/lighting7/stack/act-1/cue/1/go`: cue 1 fades up and the log reads *Done · GO TO 1 … in Act 1*.
   Fire it again mid-fade: nothing on the rig moves and the row says *already live*.
3. **A Look.** `/lighting7/look/haze-fill/on`, then `/off`: the Look comes on whole and goes; each sent
   twice changes nothing the second time.
4. **A busk pad.** `/lighting7/busk/storm/1/1/press`: the Look pad's Look comes on, as a press on the
   pad would.
5. **A stranger.** From a second QLab machine not on the list, send the same cue: nothing happens, and
   *Refused senders* lists its IP with *Allow this sender*.
6. **An operator.** Signed in as an operator, the OSC tab shows the status and the log, and no settings.

---

## `FU-MANUAL-FX-SPEED-S4`

**What it proves**: *half, double and a speed fader* (fx-speed plan session 4) — ×½ and ×2 on a
master are tempo writes like a tap, and an *FX speed* control moves the selection's Local FX as the
Speed slider does.

**Why it is here**: the tests read the bank and the FX's cycles; only the rig shows a chase halving on
the beat, a fader picking up where the lead FX runs, and the X-Touch's ring following an FX the editor
moved.

**Test**, on the dev rig, two Local FX on the selection — a chase at ×1 and a pulse at ×1.5 — and an
X-Touch with `enc-1` bound to *Selection — FX speed*, and `fader-1` bound to it with the binding's
takeover set to *Pickup* (a motor fader on *Pickup*, the default, is driven: it takes a move within eight steps of what it shows, or while touched):

1. **×½ and ×2.** On the busk rail, ×½ on M2 mid-song: the chase halves and stays on the beat; ×2 puts
   it back. *Capture* M2, then ×2: the card still reads *Held* at the doubled tempo. Take a master to
   160: its ×2 greys out.
2. **The encoder.** Turn `enc-1` a detent at a time: both FX speed up a quarter of an octave each, the
   chase stopping at ×2, with no jump; the ring follows. Move the chase's Speed in the FX editor: the
   ring moves with it.
3. **The fader.** Hold `fader-1` at the bottom and move it up: nothing changes until it passes the
   chase's Speed, then both follow it, ×1 easy to land on, and moving back down past ×1 still drives
   them. Select a fixture with no Local FX: the encoder's ring goes dark and the fader moves nothing.

---

## `FU-MANUAL-FX-SPEED-S3`

**What it proves**: *the Speed slider* (fx-speed plan session 3) — a change of Speed keeps the FX's
place in its cycle, and a forever beat FX let go on a power of two glides back onto the beat.

**Why it is here**: `FxSpeedPhaseTest` reads the phase either side of a cycle change; only the rig
shows a chase not jumping under a dragged slider, and the glide landing on the music.

**Test**, on the dev rig, a chase (a Wave *Chase* on a group) on M2 at ×1, M2 set to 120, and the
chase open in the live FX editor from the fixture sheet's tray:

1. **No jump.** Drag the Speed slider slowly from ×1 to about ×3 and back: the chase speeds up and
   slows down from where it is, no head jumping ahead or back. The readout follows the drag
   (*1 bar · 2 s a cycle at 120 BPM* at ×1).
2. **Onto the beat.** Drag to about ×1.6 and hold a few bars, then let go on ×2 (the slider sticks
   there): within one cycle the chase lines up on the beat again, never running backwards. Set
   Direction to ↔ and repeat: it keeps bouncing the same way through the change.
3. **Runs.** Set Runs to ×4 and change Speed halfway through: the chase still ends after its fourth
   cycle and hands back.
4. **Tap holds the master.** TAP four times on the beat in the Speed section: the tempo field turns
   amber, and M2's card on the busk rail reads *Held* at the tapped tempo. *Release* on the card: the
   field is no longer amber.

---

## `FU-MANUAL-FX-SPEED-S2`

**What it proves**: *tempo in the programmer* (fx-speed plan session 2) — a held tempo runs over the
live tempo a GO gives a master, and Record is the way a tempo gets into a cue.

**Why it is here**: the tests read the bank's tempos; only the rig shows that a chase on a captured
master does not stutter when a cue that sets that master is GO'd, and that the rail's *Held* reads
right on the desk's screens.

**Test**, on the dev rig, a chase on M2 and a cue stack whose Q2 sets M2 to 90 in its *Tempo on GO*:

1. **Capture.** Tap M2 on the rail to about 128, then *Capture* on its card: the card reads *Held* in
   amber and the programmer's Tempo list shows M2 at the tapped tempo.
2. **A GO under a hold.** GO Q2: the chase keeps the tapped tempo. *Release* on the card: it drops to 90.
3. **Record.** Capture M2 again at a new tap, *Record → A new cue*: the new cue's *Tempo on GO* holds
   M2 at that tempo. Clear, then GO the new cue: M2 lands on it.
4. **Blind.** Blind, then set M2's tempo in the programmer's list: the rail shows the staged tempo
   beside the running one, and the chase does not move until Blind is left.

---

## `FU-MANUAL-FX-SPEED-S1`

**What it proves**: *Own tempo on the desk* (fx-speed plan session 1) — step 12 of the database's
migrations, and the importer, put a Seconds FX on Own tempo 120 at twice its cycle without changing
how fast it runs.

**Why it is here**: `OwnTempoMigrationTest` runs the step over a frozen database and
`OwnTempoEquivalenceTest` holds the output to the bit; only the dev desk's own database shows that
the show's real Looks came through and read right.

**Test**, on the dev rig:

1. **What was rewritten.** In the desk's log from its first start on session 1, each FX the step
   rewrote has an `Own tempo: <table> '<owner>': … on Seconds now runs on …` line (`look_fx`,
   `cue_ad_hoc_fx` or `palette_fx`), and a last line counts them and names the backup. A step that
   rewrote nothing logs nothing. If there is no `look_fx` line, import a show export made before
   session 1 (`formatVersion` below 49) that holds a Look with an FX on *Seconds*: the importer
   converts it the same way.
2. **The same rate.** Press a Look a `look_fx` line names, or the imported one, and time ten
   cycles: ten times the seconds it had. Its row in the Applied FX table reads *Own 120* and a
   Speed of 2 ÷ those seconds (one Timing cell, or Timing and Speed on a wide screen); *Edit…*
   opens it with the tempo chip on *Own*, the *Own tempo* field at 120 and a readout giving those
   seconds a cycle at 120 BPM. A 4 s pulse reads ×½ and *2 bars · 4 s a cycle at 120 BPM*, 40 s
   for ten.
3. **Its own clock.** Tap M1 on the rail to another tempo: that FX does not move. Change its Own
   tempo to 60 in the editor: it halves with its phase kept.
4. **A wall-clock FX.** A Candle or Fluorescent Flicker that was on Seconds is on Natural now, with
   no rate master: it flickers as it did, its Applied FX row's Timing reads *Natural*, and its
   editor says *Runs at its own pace*.

---

## `FU-MANUAL-PROGRAMMER-FIXES`

**What it proves**: *the programmer's four fixes* — programmer-fixes plan D1–D25, sessions 1–5
together: the add-FX picker is not closed by its own colour drag or by Lit dropping a row under it,
expansion is kept per window and a select request lands once, a cell click takes ⌘ and ⇧ (and the
*Add* latch on touch), and the value pop-ups show the live show's recent values.

**Why it is here**: the reported picker close was never reproduced (plan §1, item 4); the tests close
the paths they could find, and only the desk shows whether it still happens. Radix's outside press and
the sheet's focus outside never reach jsdom. The recents are a desk-wide list, so only two real
windows show one window's value reaching the other.

**Test**, on the dev rig, the desk's window and the tablet both on the programmer:

1. **The picker.** In the desk's window run `localStorage['lighting7.debug.fxPickerClose'] = '1'` in
   the console. Select a head, row C → *FX* → Colour Cycle, open a colour and drag its dot round,
   letting go inside the popover and then outside it; the same on a single-colour FX. Do it with
   **Lit on and Lit off**: the picker stays open every time. If it closes, copy the console's warning
   (it names the door) into the plan's §1 item 4 and promote a follow-up. Then, Lit on, run a dimmer
   Wave on the selected head with the picker open: the row, row C and the picker stay while the
   dimmer passes 0. Once this has passed, `lib/fxPickerCloseTrace.ts` is due to go (D25).
2. **Rows stay put.** Expand two multi-head bars, go to Show and back: both still expanded, nothing
   re-selected, the filter kept, Lit as left. Select one bar's element, press *Collapse all* (row B's
   glyph): every row folds but the one holding the selection. ⌥-click a fixture's chevron: every
   multi-head fixture opens.
3. **Cells with gaps.** ⌘-click three scattered colour cells on different heads and set one colour:
   exactly those three change on the rig. ⇧-click from one to another selects the rectangle. On the
   tablet turn on *Add* in the selection bar and tap the same three cells; set a colour; it lands on
   the three. Escape turns *Add* off.
4. **Recents.** Set a colour, a dimmer level and a position on the desk's window. On the tablet open a
   colour cell's pop-up: *Recent* shows the colour; the same for the level and position cells. Select
   three cells on the tablet and tap the recent colour: all three take it. Switch to another show and
   back: each show keeps its own list.

---

## `FU-MANUAL-SHOW-VIEW-FIXES`

**What it proves**: *the Show view's editing fixes* — show-view-fixes plan D1–D24, sessions 1–5
together: *Duplicate* keeps the place's follow, the editor pane is a per-window toggle and a marquee
keeps it still, Cue # is a cell column that renumbers over a batch, the pip arms, *In production*
decides whether a running show locks, and a selected block drags as one.

**Why it is here**: the tests run each against a mocked stack. Only a real stack running on the rig
shows a duplicated follower firing, the pane holding still through a long marquee, an arm taken
mid-show and the lock coming on as *In production* is switched.

**Test**, on a show with a stack of at least twenty cues, Q5 set to follow Q4:

1. **Duplicate.** Duplicate Q5 from its place in the stack: the copy lands at the end, unnumbered, and
   follows. GO into the cue before it: the copy's follower fires after its delay.
2. **The pane.** On the Table turn *Editor* off and on: the pane goes and comes back at its height,
   and a second window keeps its own choice. With it on, marquee down the bottom of the stack: the
   pane holds what it showed until release, then shows *n cues selected*.
3. **Cue #.** Select four Cue # cells and type 10: the form previews 10, 11, 12, 13; confirm and the
   four land in stack order. A decimal is refused with a reason. Clear one: it returns to auto.
4. **The pip.** With the show running and unlocked, click a later cue's pip: it is armed as the next
   GO, and no row is selected.
5. **In production.** In Settings › General turn *In production* off; run a stack: no lock, no amber,
   and the header reads *Not in production*. Switch it on while the stack runs: Show locks at once.
6. **Drag a block.** Select three cues, two adjacent and one apart, and drag one of them: the others
   dim and the row carries *+2*; drop it: the three land together in their order, still selected.

---

## `FU-MANUAL-UNDO`

**What it proves**: *undo and history* — undo plan sessions 1–6: the programmer's steps put back
every holder at the fade, the show's record journal names who changed what from where, an entry's
records come back exactly with what they set off, and every door (⌘Z, History, the X-Touch, Claude)
walks the same history.

**Why it is here**: the tests restore records against a seeded project and a mock rig. Only the rig
shows a Clear undone fading back with its FX mid-phase, a restore under a live cue asking first, and
two windows and Claude each named in History. This is the plan's §10.

**Test**, at the desk on Sleeping Beauty:

1. **Programmer.** Busk a Look, fan pan, Clear at 1 s. Undo: everything comes back over 1 s, the Look's
   FX mid-phase. Undo again: the fan is taken back.
2. **The store.** Export Sleeping Beauty before and after a session of edits and their undos; `diff -r`
   of the two exports is empty.
3. **The journal.** Edit a cue, a Look and a park from two windows and ask Claude to rename a group:
   History lists four entries with the right sources and windows.
4. **The cue side.** Delete Act 1 Q12 (it has a busk pad and a prompt-book anchor); Undo: Q12 is back
   in its place with its pad and anchor, and `/show/stacks/{id}` still opens. Edit *Warm wash* while
   Q11 is live; Undo asks to confirm and the stage moves over Q11's fade.
5. **The rest.** Re-address a Spot, then Undo while the show runs: the confirm names it and the rig
   follows.
6. **The controls.** ⌘Z across a Record and two programmer steps takes them in order; ⇧⌘Z brings them
   back; the X-Touch's Undo key does the same. Ask Claude to undo its own rename: `undo_changes` takes
   it, and refuses an entry another window made.

---

## `FU-MANUAL-PALETTE-REFERENCES-S4`

**What it proves**: *a Look follows a palette* — palette-references plan D16, D22 and D23: a Look
recorded from references keeps them, a palette tapped into a focused Look writes references there,
and *Copy the values* makes them literals without moving the rig.

**Why it is here**: the tests read rows and resolved values off a mock rig; only the rig shows that a
retune of the palette moves a Look layered in a live cue with no GO, and that hardening lands on the
bytes already on stage.

**Test**, on the dev rig, four movers and a per-fixture position palette *DSR Focus* holding all four:

1. **Record a Look.** Press *DSR Focus* on Spot 2 and Spot 3, set Spot 1 and Spot 4 by hand,
   *Record ▾ → A new Look* named *Act 1 Spots*. The Record line says two values are references and
   that *Copy the values on the Look sheet* makes them literals. Open the Look's sheet: Spot 2 and
   Spot 3 are teal *DSR Focus* chips with their positions, and the line says *2 values follow DSR
   Focus*. The Looks sheet's Contents reads *… · 2 follow a palette*, and a busk pad for the Look says
   *(2 follow a palette)*.
2. **It follows.** Layer *Act 1 Spots* in a live cue and retune *DSR Focus*'s Spot 2 row: Spot 2
   moves with no GO; Spot 1 does not.
3. **Into a focused Look.** Focus *Act 1 Spots* on the Stack tab, select Spot 1 and tap *DSR Focus*:
   Spot 1's cell turns teal and the Look sheet shows a third chip. Tap it again: Spot 1's reference
   comes out. ⌥click it: Spot 1 takes the palette's literal, not a reference.
4. **Copy the values.** On the Look sheet tap Spot 3's chip, *Copy the values…*: the question says
   *Copy 1 value?*; confirm. Spot 3's chip becomes its literal and nothing on stage moves; retune
   *DSR Focus* again and Spot 3 stays put while Spot 2 moves. In a cue holding a reference, *Copy the
   values…* in the Values tab with no selection copies every one, and the editor's Undo puts them
   back.

---

## `FU-MANUAL-PALETTE-REFERENCES-S1-S3`

**What it proves**: *a palette reference is a value* — palette-references plan sessions 1–3: a
`pal:` row resolves per head and follows the palette, a value palette's press writes references
rather than a layer, step 10 migrates an existing show's plain palette layers into references, and
the marks show where a value follows a palette. The plan's §6 asked one row per session; they share
a rig, so they are one check here, run before `FU-MANUAL-PALETTE-REFERENCES-S4`.

**Why it is here**: the tests resolve references on a mock rig and run the migration on a frozen
database. Only the rig shows a retune moving a live cue with no GO, and only the desk's own database
shows the migration moving nothing on stage.

**Test**, on the dev rig, four movers and a per-fixture position palette *DSR Focus* holding all four:

1. **Through MCP (S1).** Ask Claude to write a Look row as `pal:` *DSR Focus* on Spot 2
   (`update_look`), and layer the Look in a live cue. Retune *DSR Focus*'s Spot 2 row: Spot 2 moves
   with no GO.
2. **A press (S2).** Select Spot 1 and Spot 2 and press *DSR Focus*: the two take references (their
   cells read the palette), no layer is added to the programmer's Stack, and Spot 3 and Spot 4 do not
   move. Press again: the references come off.
3. **The migration (S2).** Before upgrading the desk to the build that carries step 10, note a show
   with a cue that layers a value palette plainly. After the upgrade, run that cue: nothing on stage
   moves against before, the cue's Values show `pal:` rows, the log names each cue converted, and
   `<db>.pre-palette-references-<utc>.db` is beside the database.
4. **The new palette and the marks (S3).** Focus four heads by hand and make them a per-fixture
   palette from the programmer's *New palette* sheet with *Use it on these heads* on: nothing on the
   rig moves, and the four cells take the teal edge and the palette's pill, and the source chip names
   it. Select two of them: the palette's chip reads *2 of 4*. Delete one head's row from
   the palette: that cell's pill turns dashed (unresolved) and keeps its value.

---

## `FU-MANUAL-CLOUD-P3`

**What it proves**: Lighting7 Cloud's P3 exit (cloud-p3 plan §6, UC-7 and UC-8). **Needs** the cloud's P3
deployed and the desk's session 5 (restore) merged.

**Test:**

1. **UC-7.** Switch the venue desk off: the owner is mailed within its offline threshold (default 10
   minutes), and its return clears the alert. Unplug one of its Art-Net controllers: the owner is
   mailed after that alert's threshold, and plugging it back clears it.
2. **UC-8, the restore drill.** Take last night's scheduled backup of the owner's main desk and restore
   it onto a fresh install (a spare machine or a VM): adopt it with *replaces* in the portal, confirm on
   the desk, restart. It opens the old desk's current show, its users sign in, the MCP URL in Claude
   reaches it, a synced project syncs, and the old machine, if still on, shows itself unadopted.
3. Record the time each step took here, beside the check.

---

## `FU-MANUAL-CLOUD-P3-S4`

**What it proves**: the desk makes and uploads off-site backups (cloud-p3 plan session 4, D5–D8) from a
real install. **Needs** the cloud's P3 session 4 deployed (`lighting7-cloud` `docs/plans/p3-plan.md`) and
the org's backups on.

**Test**, on the operator's main desk, adopted:

1. Install settings › Cloud › *Off-site backups*: *Back up now*. The section says *Making the backup…*,
   then *Uploading…* (with parts for an install over 64 MiB), then the last backup's time and size.
   Fades running throughout look exactly as before.
2. The portal lists the backup with the same size.
3. Turn *Back up to Lighting7 Cloud* on with *Every night at* a time a few minutes ahead, with a cue
   stack running. It waits (*Waiting for the show to go quiet…*); stop the stack and within 10 minutes
   it runs, and the portal lists it as a scheduled backup.
4. Record the archive's size here and in the plan's §4, beside the size of the data directory's
   `lighting7.db`, `prompt-scripts/` and `sync/`.

Record the date and anything that read differently here.

**When the desk quits**, on the same desk with *When the desk quits* on:

1. Make the rig safe and *Quit desk*. The quit screen says the desk is backing up, then that it
   quit with its backup uploaded; the portal lists it as a quit backup.
2. Start the desk, *Quit desk* again and press *Quit without waiting* while it uploads. The desk
   quits at once and the screen says the backup did not finish.
3. Start the desk. Within a minute the unfinished backup is uploaded, and the portal lists it as a quit
   backup with no second one beside it.

---

## `FU-MANUAL-CLOUD-P3-S3`

**What it proves**: the desk knows whether its Art-Net controllers answer (cloud-p3 plan session 3, D4),
on real nodes, which reply to 6454 rather than to the port that polled them.

**Test**, on the rig, with the show's universes each naming its node's unicast address:

1. Patches: within 15 s of the desk starting, each universe chip whose node is up carries a green dot.
2. Unplug one node's network. Within 40 s its universe's dot turns red; the others stay green. On an
   adopted desk, *What the desk sends* shows that universe `reachable: false` with a growing `lastReplyS`.
3. Plug it back in. Within 15 s the dot is green again, and the heartbeat says `reachable: true`.
4. Fades running throughout look exactly as before.
5. A universe left on broadcast (no address) shows no dot.

Record the date, the nodes' makes and anything that read differently here.

---

## `FU-MANUAL-CLOUD-P3-S2`

**What it proves**: the full heartbeat reaches the cloud from a real desk (cloud-p3 plan session 2, D2,
D3). **Needs** the cloud's P3 session 1 deployed (`lighting7-cloud` `docs/plans/p3-plan.md`).

**Test**, on an adopted desk running a show with Art-Net universes:

1. Within a minute, the portal's install page shows the show's name, each universe with its controller's
   address and a frame rate near the desk's (about 40/s), the disk's free space and the platform.
2. On the desk, Install settings › Cloud › *What the desk sends*: the JSON names the same project,
   universes and disk, and no cue, Look, palette, fixture or user name.
3. Switch to another project: within a heartbeat or two, both show the new one and its universes.
4. Make a synced project's sync fail (detach its network, or revoke its repo in the portal) and run
   *Sync now*: the install page shows sync failing since then, with its code; a good run clears it.

Record the date and anything that read differently here.

---

## `FU-MANUAL-CLOUD-P2`

**What it proves**: Lighting7 Cloud's phase P2 is done (cloud-p2 plan §6). **Needs** every session of
`docs/plans/completed/cloud-p2-plan.md` here and of `docs/plans/p2-plan.md` in `lighting7-cloud` merged and
deployed, and `FU-MANUAL-CLOUD-P2-MIGRATE` passed (2026-11-13).

**Test**:

1. Every project the owner synced with GitHub is on the cloud with its SHAs: `FU-MANUAL-CLOUD-P2-MIGRATE`'s
   record. *Passed 2026-11-13, as the operator recorded it (Validated).*
2. A show synced on two desks: change one cue on each with both off the network, bring both back, and
   resolve the conflict on the venue desk; the other desk takes the resolution on its next sync (UC-4).
3. A Claude Code cloud session imports a venue and a show on it from the cloud with
   `scripts/cloud-session.sh` (session 5's record, UC-10). *Passed 2026-11-13: TCH venue (v15, 15
   tags) and Sleeping Beauty pinned to it, imported by name through a proxy-injected token
   (cloud-p2 plan §6).*
4. A desk upgraded past session 6 has no `oauth_identities` table and its backup beside the database; a
   straggler still pointing at GitHub reads `GITHUB_RETIRED` and moves from its working tree.
5. `docs/sync-engineering.md` describes the cloud, not GitHub.

Record the date and anything that read differently here.

---

## `FU-MANUAL-CLOUD-P2-S3`

**What it proves**: a project reaches the cloud and another desk from the desk's own UI (cloud-p2 plan
session 3, D6). **Needs** the cloud's P2 sessions 1 and 2 deployed (`lighting7-cloud`
`docs/plans/p2-plan.md`), and `sync.access` on for the org with storage to spare.

**Test**, with two desks adopted into one org:

1. On desk A, make a new show, open its Sync tab and press *Sync to the cloud*. The toast names the repo,
   the panel reads *Synced to a Lighting7 Cloud repo* with the show's name (no URL), and the portal's
   Projects page lists it.
2. On desk B, *Projects* › *Import from the cloud*: the show is listed by name, a venue badged; pick it
   and import. On desk A, the same dialog lists it as *Already on this desk*.
3. Turn B's auto-sync interval up to an hour. Edit the show on A; within seconds B's activity log has the
   run that pulled it, well before its hour.
4. Disconnect the show on A, add a cue stack there, and press *Sync to the cloud* again: the toast says
   the cloud already had the repo, and the show holds A's new stack and B's history.
5. Publish a venue on A and *Sync to the cloud* it; a show on it synced after reads, on a fresh desk's
   import, `VENUE_MISSING` naming the venue's repo by its cloud name. Import the venue, then the show.
6. On a fresh desk, onboarding's projects step offers *Adopt this desk*; approve it in the portal, and
   the step lists the org's projects with venues badged. Importing a venue and a show on it brings the
   venue in first.
7. Unadopt desk B: its Sync tab offers *Adopt this desk to sync* and nothing else of the cloud, and
   *GitHub (legacy)* still opens GitHub's attach.

Record the date and anything that read differently here.

---

## `FU-MANUAL-CLOUD-P2-S2`

**What it proves**: an adopted desk syncs with a repo the cloud hosts (cloud-p2 plan session 2, D3–D5),
before any UI makes one: its own git token, a second desk pulling, and `sync.changed` bringing that
desk's auto-sync forward. **Needs** the cloud's P2 session 1 deployed (`lighting7-cloud`
`docs/plans/p2-plan.md`), and `sync.access` on for the org with storage to spare.

**Test**, with two desks adopted into one org:

1. Make a repo for a show from desk A's terminal, signed as the desk would (the Cloud tab cannot yet):
   there is no route for it until session 3, so make it on the cloud's side with the operator command,
   or with `CloudApi.createRepo` from a scratch test, and note its `url`.
2. On desk A, `PUT /api/rest/projects/{id}/sync/config {"repoUrl": "<url>", "autoSyncEnabled": true}`,
   then *Sync now*: the run reads `PUSHED`, and the portal's Projects page (once the cloud's session 3
   ships, else the cloud's log) shows the push from desk A's install.
3. On desk B, import it (`POST /api/rest/cloud-sync/import {"repoUrl": "<url>"}`) and turn its auto-sync
   on with a long interval (an hour).
4. Edit the show on A and *Sync now*. Within seconds B's activity log has the run that pulled it,
   well before its hour: `sync.changed` woke it.
5. With the cloud's app stopped, *Sync now* on A reads a transport failure and the show runs on; start
   it again and the next run pushes.

Record the date and anything that read differently here.

---

## `FU-MANUAL-CLOUD-P1-S5`

**What it proves**: the installers carry `lighting7-link` and the installed desk runs it (cloud-p1 plan
session 5, D10). The session ran from Linux, so `packageMac` and `packageWindows` were not run, and an
installed app's file modes and layout are the installer's.

**Test**, on a Mac (Apple silicon, and an Intel one if there is one) and on Windows:

1. Build and install the installer (`./gradlew packageMac`; the *Windows build* workflow for the MSI)
   and note its size against the last one built before this session; the workflow prints the MSI's and
   the sidecar's.
2. Adopt the desk and turn *Remote sessions* on. `GET /api/rest/install/cloud` answers `"link":
   "RUNNING"`, and the desk's log names the sidecar it started, the one for this machine
   (`lighting7-link-darwin-arm64`, `-darwin-amd64` or `-windows-amd64.exe`).
3. End the sidecar's process from Activity Monitor or Task Manager: `link` reads `RESTARTING`, then
   `RUNNING` again within a few seconds.
4. Quit the desk from its menu: no `lighting7-link` process is left running.

Record the date and the two installers' growth here and in the plan's §4.

---

## `FU-MANUAL-CLOUD-P1`

**What it proves**: the PRD's P1 exit (cloud-p1 plan §6): the desk is reached from anywhere through
Lighting7 Cloud alone — remote sessions and Claude both — with a desk role that only a link gives, every
way of taking access away closing it at once, and the show untouched by the sidecar or the cloud.

**Why it is here**: the desk's tests run against `FakeCloud` and a fake sidecar (R5); only the owner
can open a real desk from a real phone and connect a real Claude through the deployed cloud.

**Test**, once both P1 plans are merged and deployed:

1. **UC-2.** From a phone on 4G, open the venue desk from the portal and busk a look.
2. **UC-3.** Add the desk to Claude with its cloud URL and no tunnel, and ask Claude to patch a rig.
3. **UC-6.** Invite an operator by email from Users and approve the invite in the portal; they accept
   with their own cloud account and land on the desk as `OPERATOR`, unable to do what an operator
   cannot.
4. **Revocation.** Unlinking, disabling the user, removing their membership in the portal and ending
   the session each close an open remote session within 5 s.
5. **Off.** *Remote sessions* off refuses a new session and closes an open one; *Claude (MCP)* off
   refuses an MCP call while sessions still work; neither switch can be changed from a remote session.
6. **Gone.** The Remote access tab, `/oauth/*`, `/mcp` and the tunnel are absent, and a desk upgraded
   from a pre-P1 build keeps its policy switches and loses its grants.
7. **The show.** During a running fade, killing the sidecar and stopping the cloud's app change nothing
   visible on the rig.

When it passes, record the date here and in the plan's §6.

---

## `FU-MANUAL-CLOUD-P1A`

> **Passed 2026-11-06 but for the performance checks.** The owner reports the gate passed, and OQ-10
> answered: the shell stays in `cjcormack/lighting7-cloud`. **Still unrun:** step 2 (NFR-PERF-1's open
> times and the round-trip against a ping) and step 7 (a cached second visit under 2 s), deferred.

**What it proves**: the gate of the PRD's P1 (cloud-p1 plan §6, RISK-1): the desk's own SPA, served
through a service worker and a WebSocket shim over WebRTC, is usable from the cloud's portal. Sessions 5
to 9 of the desk's plan wait for it, and so does OQ-10.

**Why it is here**: the desk's tests run against `FakeCloud` and fake ports (R5); only the owner can
open a real desk through the deployed shell on real browsers and networks.

**Test**, once the desk plan's sessions 1 to 4 and the cloud plan's sessions 1 and 2 are merged and
deployed, with a desk running a hand-built sidecar (`cloud.link.binary`) and remote sessions turned on
through `PUT /install/cloud/remote` on the desk's own listener:

1. On desktop Chrome, Firefox and Safari and on iOS Safari, *Open* the desk from the portal: the SPA
   loads and is usable through the shell, its socket and REST both (busk a look, the Stage view, a cue
   GO), and the bar says *Direct*.
2. Twenty opens on each browser, timed to an interactive desk with cached assets, with the p50 and p95
   recorded against NFR-PERF-1 (under 3 s and 8 s); the round-trip time the bar shows on a direct path,
   against a ping between the same two machines (under 30 ms more).
3. A 100 MB prompt-book PDF uploads and opens.
4. With the shell's *relay only*, then on a network that blocks UDP, the bar says *Relayed*, the second
   time over TURN on 443, on every target browser.
5. The session outlives two token refreshes (25 minutes), and *End* in the portal closes it within 5 s;
   a reload after *End* does not get back in.
6. Ten minutes of fades and FX relayed, with the relay's bytes recorded.
7. A second visit loads in under 2 s from the asset cache (FR-RA-7).

When it passes, record the date, what was measured and OQ-10's answer (and OQ-11's, if the spike
settles it) here and in the plan's §6.

---

## `FU-MANUAL-CLOUD-P0`

> **Partly seen, 2026-11-05.** The cloud's own operator checks *Sign-up with passkeys* and *A desk
> online* passed against `https://lighting7.net`: a desk adopted from its Cloud tab showed *Online* in
> the portal, went *Offline* when quit, and, removed from the portal, said so on its tab (step 1 for
> one desk, step 3's second half). Step 5 holds: the cloud's CI is green on main at `0b100bd`, cross-tenant
> tests included. **Still unseen:** step 1 for each desk and by the QR, step 2 (the show through a
> cloud outage), step 3's unadopt from the desk, and step 4.

**What it proves**: the PRD's P0 exit (cloud-p0 plan §6): a desk is adopted into a cloud organisation,
stays connected to it, can leave it from either side, and runs its show exactly as before while the
cloud is down.

**Why it is here**: every desk test runs against `FakeCloud` (R5). Only the owner can watch a real desk
reach the deployed cloud.

**Test**, once both P0 plans' sessions are merged and the cloud is deployed:

1. **Adopt.** On each of the owner's desks, Install settings → Cloud → *Adopt this desk*, approve the
   code in the portal (typed, and once by the QR). The tab shows *Adopted by* the org and *Online*; the
   portal shows the desk Online, with its version and last seen.
2. **Cloud down.** During a running cue with a fade and an FX, stop the cloud's app: nothing visible
   changes on the rig, and the tab shows *Retrying in n s*. Start the app again: the desk is back
   *Online* within 30 s of its return.
3. **Unadopt.** From the desk, *Remove from cloud*: the portal shows it gone. Adopt it again, then
   remove it from the portal: the desk's tab shows the notice within a heartbeat.
4. **Off.** A desk set to `cloud.enabled = false` says *Turned off on this desk* and makes no connection,
   checked in the portal and the desk log.
5. **Tenancy.** The cloud plan's cross-tenant tests are green on its main.

---

## `FU-MANUAL-ARTNET-TRANSPORT`

**What it proves**: the desk's own ArtDMX sender (`dmx/ArtNetTransport.kt`, cloud-p0 plan session 2)
drives real nodes as artnet4j did, so dropping artnet4j for the MIT licence changed nothing on the
rig.

**Why it is here**: `ArtDmxGoldenTest` proves the new transport sends artnet4j's bytes, but only on
loopback. A real node, a real network interface and the real broadcast address are not in any test,
and neither is another program on the machine sharing port 6454.

**Test**, on the dev rig, with the rig's node or nodes powered and the desk on the build that carries
session 2:

1. **Broadcast.** A universe with no address set: bring a fixture on it up and down, run a chase on
   it. It follows with no flicker or hold, as before.
2. **Unicast.** Set that universe's address to the node's IP: the same, and the node's status page
   (or its LEDs) shows frames arriving from the desk at the universe's rate.
3. **Every universe.** With two or more universes patched, each node lights its own; a blackout and a
   restore reach all of them.
4. **Sharing 6454.** If a visualiser or second Art-Net program runs on the desk machine, it still sees
   the desk's output with the desk running, as it did with artnet4j. The desk log shows no
   "Art-Net port 6454 is unavailable" warning unless that program holds the port exclusively.
5. **A dropped network.** Pull the desk's network cable (or turn its Wi-Fi off) for ten seconds
   mid-chase, then restore it: output resumes by itself, and the log shows one "failed" warning and
   one "resumed" line per universe, not one per frame.

---

## `FU-MANUAL-MOVE-IN-DARK`

**What it proves**: *Move in dark* (`docs/plans/completed/move-in-dark-plan.md` §9) — dark heads moved
to the cue that lights them next, before its GO, and every screen that says so telling the truth.

**Why it is here**: the tests drive the planner, the watcher and the contributor against a mock
controller, and the screens against fixed frames; only movers on the rig show that a head arrives
before it is lit, and only the Stage view in the hall shows whether its rings land where the beams
come up.

**Test**, on the dev rig, a stack *MiD* with Move in dark on at its defaults (Early, 1 s, 2 s) and
three cues — Q1 Spot 1–4 lit at one position, Q2 them faded out, Q3 them lit at another position:

1. **The move.** GO Q1, then Q2. About a second after the spots go dark they move, and they are at
   Q3's position before GO; Q3 only brings them up. Turn the stack's Move in dark off mid-move:
   nothing moves in view.
2. **Every edge.** GO Q3 quickly after Q2's fade: the heads finish moving while their dimmers are
   still low. Press a busk pad that lights a moved head: it returns to the live position, then moves
   again once released. GO TO Q3 from Q1: the dark heads land at once.
3. **The cue's setting.** Set Q3 *Off*: its heads fade up while they move. Back on *Stack*, keep
   Spot 4 live in Q3's Cue tab: it flies in while the others are pre-set. Import a show exported
   before session 3 with a flagged row: its cue reads *Early*.
4. **The sheets.** The stack sheet's read-out, Q3's Cue tab and the Table's *Dark* column agree with
   what the rig does, including a follow set *too quick* (Q2 on a 0.5 s follow).
5. **The Stage view and the Timeline.** On Output with *Moves in dark* on, each dark spot draws its
   dashed line and a ring; the rings sit where the beams come up on Q3, the badge counts down while
   they travel and reads *☾ Q3* once set. *Moves in dark · Off*, Next GO and a `render_view` capture
   draw none. The Timeline's *Dark* column spans Q2 to Q3 for Early (from Q2 alone under Late), and a
   tap opens Q3's Cue tab at Move in dark.

---

## `FU-MANUAL-RECORD-LOOK-AS-LAYER`

**What it proves**: *a new Look used here as a layer* — `record-look`'s `asLayer`, the one call
behind *Record → A new Look* and the Stack tab's *Make layer*: nothing on the rig moves while the
busked values, FX and held scenery become the Look's layer.

**Why it is here**: the tests compare channel values and the FX instance id against a mock
controller; only the rig shows that a chase taken over by the layer carries on without a stutter,
and that the Stage view's moon does not flicker as the layer takes it.

**Test**, on the dev rig, Hex 1–4 at a busked level and colour, a Local chase on their dimmers and the
moon held in:

1. **Record → A new Look.** Select Hex 1–4, *Record ▾ → A new Look*, name it *Warm*, tick the chase,
   leave *Use it here as a programmer layer* ticked, Record. The rig does not move and the chase
   keeps its place in the cycle. The toast reads *… on here as a layer*. Stack: *Warm* on top, *Your
   values* holding nothing for Hex 1–4. FX: the chase is *Warm*'s. The moon stays in, and the
   Scenery tab shows it held by *Warm*.
2. **Into a cue.** *Record ▾ → A new cue*: the cue holds *Warm* as a layer, not Hex 1–4's rows.
   Edit *Warm*'s colour in the library and GO the cue: it shows the new colour.
3. **Make layer.** Busk Hex 5–8, pick *Colour* on the selection's pill, *Make layer* on *Your
   values*: the sheet is titled *Make a layer from your values*, opens on *Colour* and offers no
   Mode. Make it: the colour goes into the layer and the level stays in *Your values*. Deselect
   everything and open it again: *Make layer* stays disabled until heads are selected.
4. **Option off.** *A new Look* with the option unticked: the values stay in *Your values* and no
   layer is added.

---

## `FU-MANUAL-GROUP-ORDER-S2`

**What it proves**: *a show's order of a venue group* — group-order plan D5, D12, D14: a drag of a
venue group's members in a show is the show's order of it (`show_group_orders`), the venue's group and
every other show on it untouched; *Take venue's* gives it back; and an Update across a venue reorder
asks, keeping the show's order unless answered. Sessions 1 and 2 together.

**Why it is here**: the tests run each path on a seeded venue and a mocked sheet. Only the rig shows a
chase running the way the numbers say, and only a real publish under a running show shows the Update
review asking about it.

**Test**, on two shows on TCH venue, the first live, with a chase (a Wave in Normal order) on a venue
group, `front-wash`:

1. **Reorder.** Open the group sheet's *Members*, drag the last member to the top: the chase on the rig
   now starts there, and the list reads *Your order* with *Take venue's*. Patches' *Edit Group* sheet
   shows the same order, its name and members locked, its order draggable.
2. **The other show.** Switch to the second show: `front-wash` chases in the venue's order and reads no
   *Your order*. Switch back.
3. **Take it back.** *Take venue's*: the chase runs in the venue's order again and the mark goes.
4. **Update across a reorder.** Reorder `front-wash` in the show again. In the venue's draft, as an admin,
   reorder its `front-wash` and publish. In the show, *Review update*: *Kept — the venue changed
   underneath* lists *front-wash · Order* with both orders; update without answering, and the chase
   keeps the show's order. Repeat with *Take venue's* answered: the chase takes the venue's new order.

---

## `FU-MANUAL-SHOWSOUND-BEAMRING`

**What it proves**: *the four Show-Sound LEDBEAMRINGs on LX3 (heads 62–65) behave as the type says*,
and the Stage view's LED ring reads like the real one.

**Why it is here**: the type (`ShowSoundLedBeamRingFixture`) has no manual behind it — its channels
are a ChamSys head file a Show-Sound colleague wrote by hand (`SHOW-SOUND_LEDBEAMRING_14CHNEW.hed`) —
so several values are marked `// Estimate:` at their source: the gobo patterns but Flower, Stars and
Squares, the prism's eight facets, the pulse rate (0.5–2 Hz; the strobe's 1–13 Hz is the head file's),
the reset's 5 s hold, the 3° beam, the pan front at 180° (from the head file's locate, pan 86), and
the ring's colour band drawn white. The ring's chase rate (0.25–1.5 turns a second over the speed's
range) and drawing it beside the beam, untouched by the dimmer, are the view's guesses.

**Test**, on the rig with the four patched (universe 0, 310 / 352 / 366 / 380):

1. **Position and Locate**: Locate one head — it faces front, beam out of the head's face towards
   the stage. If it faces a quarter or half turn round, change `forwardDeg` (or drop it).
2. **Wheels**: step the colour wheel through its seven colours and each rotation band, the gobo wheel
   through its seven gobos and shakes, and the prism in, then rotating. Name the four unnamed gobos
   and correct the patterns; count the prism's facets.
3. **Strobe**: 0–3 open, 4–99 pulses, 100–200 strobes, 201–250 random, 251–255 open (the head file
   types it "Strobe F>S" but draws it open). Time each band's ends against the declared rates.
4. **Reset** from the *Commands* menu re-homes within its 5 s hold.
5. **The ring**: set *LED ring* to Colour and sweep 5–74 — note the colours it steps through, and
   whether the dimmer at 0 darkens it. Then Chase and Chase 2 at ring speed 0, 128 and 255: what each
   chase looks like, which way and how fast it runs. Compare with the Stage view at full detail.

Where a value is wrong, change it and its comment and drop the `Estimate:` marker; where the ring's
colour band holds several colours, split `RingFx.COLOUR` into one option per colour.

30 minutes.

## `FU-MANUAL-FX-LATEST`

**What it proves**: *a programmer value and a programmer Replace FX on one head go by whichever was set
later*, and the FX says where it is held back (hall-notes D1–D5).

**Why it is here**: `ProgrammerFxLatestTest` drives the four presses to the DMX value on synthetic ticks;
this is the same on a real head, through the programmer's own doors, with the FX view watched.

**Test**, on one colour head with nothing recorded on it:

1. Set Blue on it in the programmer. It is blue.
2. Start a Rainbow (Colour Cycle, Replace) on it. It runs the rainbow.
3. Set Red on it. It is red; the Rainbow's card reads *held back on 1 head by a later value*, and the FX
   table marks it *held back · 1*.
4. *Bring to front* on the card. The rainbow runs again and the mark goes.
5. Start a Pulse (Within) on its dimmer, then set its dimmer: the Pulse goes on riding on the new level.

10 minutes.

---

## `FU-MANUAL-INCLUDE-LIVE`

**What it proves**: *loading the current cue into the programmer does not move the stage*, and its FX
are the programmer's to edit (hall-notes D15, D16).

**Why it is here**: `IncludeAdoptionRouteTest` compares frames with flat FX, whose output is the same at
every phase; this is the same with FX that move, watched for a hitch.

**Test**, with a cue live that holds a dimmer row and a moving FX (a Wave under Add, and a Rainbow
under Replace on the same heads' colour):

1. Include it. Nothing on stage jumps or restarts; the FX view shows the FX as Local cards reading
   *from Q…*, not as read-only cue cards.
2. Change one FX's speed. The stage follows, and the source strip counts a change.
3. Clear. The FX go back to what the cue stores, without restarting, and the stage is the cue again.

10 minutes.

---

## `FU-MANUAL-UVFLOOD-PROGRAM`

**What it proves**: *what the UV Power Flood does with channel 3 at 0*, the value it sits at whenever
nothing holds its program.

**Why it is here**: the manual (EQLED029) gives channel 3 as 0–125 Auto and 126–255 Sound active,
with no band that leaves the unit under DMX, so `EquinoxUvPowerFloodFixture.Program` follows it
(`AUTO(0)`). The Hall did not test it (hall-notes plan, design record).

**Test**, on one unit patched as `equinox-uv-power-flood-8ch`, channel 3 at 0 and nothing else
running: raise the master; then drive one row down to 0 and back. If the unit answers the master and
the row, channel 3 at 0 is DMX control: rename `AUTO` to say so. If it runs a program of its own,
find the level (if any) that stops it, add it as an option, and say where the program rests in the
fixture's KDoc.

10 minutes.

---

## `FU-MANUAL-UVFLOOD-ROWS`

**What it proves**: *each row is a dimmer over 0–255*, and *the rows' rest at full is right*.

**Why it is here**: the manual's value column for channels 6–8 reads 000–009, 010–099, 100–129, which
belongs to another table; the type declares all four rows 0–255 (hall-notes plan §3). The rows rest
at full (`DmxSlider.rest`), so the master alone lights the unit.

**Test**, on one unit just patched, with nothing recorded on it: raise the master alone; all four rows
light at full. Then take each row in turn from 255 to 0 slowly and watch for steps, dead bands or a
level where it does anything but dim. Release a row from the programmer: it goes back to full.

10 minutes.

---

## `FU-MANUAL-BEAMRING-SPEED`

**What it proves**: *which way the LEDBEAMRING's pan/tilt speed channel runs*, so the type can say so
(moving-head FX plan D18).

**Why it is here**: every other mover with a speed channel declares its band's fastest and slowest DMX
ends from its manual (`@FixtureAttribute(speedFastest, speedSlowest)`, `docs/fixtures-engineering.md`
§"Travel and timing channels"). The Beam Ring has no manual, and its head file says only "Pan/tilt
speed", so `panTiltSpeed` declares none.

**Test**, on one head with the channel at 0, 128 and 255 in turn: Locate it, then move pan from 0 to
255 in one write and time the move. Then sweep the channel slowly at a fixed pan and tilt, watching for
a level that stops the head following (tracking off), blacks it out while it moves, or does anything
but change the speed.

Declare `speedFastest` / `speedSlowest` on `ShowSoundLedBeamRingFixture`'s `panTiltSpeed` as the band's
ends, drop the Beam Ring case from `TravelVocabularyTest` and `McpSetupToolsTest`'s
`list_fixture_types` speed test, and record the three move times in `FU-MANUAL-S8-TRAVEL`'s row.

10 minutes.

---

## `FU-MANUAL-VENUE-VISIT-R3-8`

**What it proves**: *into the cue editor* — venue-visit R3.8, apply-model plan session 8 (§3.6, D7):
in the cue editor a palette or a Look pressed from a value cell's bands or the Looks tab's picker
goes on as a layer of the **stored** cue — the programmer's press rule, applied by the desk to the
cue's layers — and nothing reaches the stage until the cue's next GO; a layer's timing and masters
are its settings popover's.

**Why it is here**: `CueLayerPressRouteTest` drives the route against mock controllers and the
frontend tests pin the requests and that no `programmer.*`, `channels.*` or `fx.*` frame leaves the
editor; nobody has watched a locked, running show's rig stay still under a press from the editor,
seen the next GO land the layers, or timed a layer's delay set from its popover.

**Test**, on the dev rig with a show running Q3 of *Act 1*, Q4 next, four hexes in a group, colour
palettes *Red* and *Blue*, a Look *Warm* on the hexes and a second master at a different tempo from
master 1:

1. **Locked.** Open Q4's card: its Values grid's cells are inert and the Looks tab's *+ Look* and *+
   Palette* are disabled, saying the show is locked.
2. **A palette on the cells.** Unlock. In Q4's Values grid select the four hexes' colour cells and
   open the editor: the popup draws the Palettes band with *Into Q4 · as a layer* and no *Save as
   palette…*. Press *Red*: the Looks tab lists a *Red* layer on Hex 1–4, its chip ringed — and the
   hexes on stage stay as Q3 has them (watch the rig and the Channels view). Select Hex 1–2 and press
   *Blue*: the Looks tab reads *Red* on Hex 3–4 and *Blue* on Hex 1–2. Press *Blue* again: it comes
   off. Undo from the toast puts the layers back as they were before that press.
3. **A Look from the picker.** In the Looks tab press *+ Look*, then *Warm* in the picker: a *Warm*
   layer is added and the picker stays open. Nothing on stage moves.
4. **A bare FX.** In a hex dimmer cell's popup press *+ FX…* and tap *Pulse*: Q4's FX tab
   lists a stored Pulse, and nothing on stage pulses. The cell's FX band then lists it, without
   opening it.
5. **Timing.** In the Looks tab open *Warm*'s settings (the *Mix* button on its row): set a delay of
   2000 ms and override its speed master to the second master; the row's timing badge reads the
   2 s delay, and reopening the popover shows the second master.
6. **GO.** Lock the show and GO into Q4: Blue on Hex 1–2, Red on Hex 3–4, the Pulse running — and
   *Warm* lands two seconds after the GO, its FX at the second master's tempo.

---

## `FU-MANUAL-VENUE-VISIT-ATT-3`

**What it proves**: *Attach to venue…*'s sheet — venue-visit Att.3, venue-attach plan session 3 — on
the screens it is used on, and a real attach through it.

**Why it is here**: the sheet was checked in a desktop browser and at phone width against a cloud desk
with no rig attached; a desk screen, the iPad's touch targets and a show running real cues were not.

**Test**, on a trial venue, with the two desk screens and the iPad:

1. **Desk screens.** On a show detached from the venue, open *Attach to venue…* from its card: the
   venue the show left is first and marked *Detached from here*, the line says *Using vN, the version
   … left*, and the review reads at the screen's width with the footer's *Attach* in reach.
2. **iPad.** Open it from the home's *No venue · Attach to venue…* line: every answer button (*Keep
   mine*, *Take venue's*, *Hide in this show*, an overlap's four) is a comfortable touch target, the
   review scrolls under the header and footer, and a press re-reads the review.
3. **End to end.** With the show running a cue, attach it at the installed version: the progress
   shows, the sheet closes on the show's home with *On <venue> vN*, and no channel moves. Then detach
   it again and attach at the older version: the sheet says it runs against that version, and it does.

---

## `FU-MANUAL-VENUE-VISIT-S12`

**What it proves**: *fan in and fan out* — venue-visit S12: the Fan's *About each position* moves each head from
its own position by its share of an amount, symmetric about the middle of the order, from every door
it has.

**Why it is here**: the tests drive the desk's resolve on seeded movers and the panel on a stubbed
desk; nothing has watched beams fan on a rig, felt the drag strip or turned a real encoder bound to
it.

**Test**, at the Commemoration Hall, with five movers focused on one spot downstage and lit:

1. **The programmer.** Select the five movers' Position cells, open row C's *Fan*, choose *About each position*
   and *Pan*, switch *Live* on and drag the strip right: the beams fan out about the spot, the middle
   mover still, the outer two moving furthest. Drag back to the middle: they meet on the spot again.
   Drag past the middle: the fan crosses. Close the popover and open it again: the amount reads 0, and
   a drag fans from where the heads now are.
2. **Both axes and a group.** Switch *Live* off, choose *Both*, set Pan 20 and Tilt 10 and press
   Apply. Select the movers'
   group alone and fan again: the fan runs in the group's member order as its sheet lists it, not rig
   order.
3. **Anchor.** With Live on, drag fast back and forth for several seconds, then let go at 0: every
   mover is back on the spot, none walked off it. Move one mover from its Position cell, then press
   *Re-read* and fan: the fan starts from the moved mover's new position.
4. **The busk tab and the cell.** On the busk view's Fan tab fan the selection's tilt; then on the
   programmer select the five movers' Position cells, open one and press *Fan…* (the waves icon after
   *Aim…*'s crosshair): row C's Fan popover opens on Position, in About each position, at 0.
5. **A Look layer.** Focus a Look layer holding positions for three of the movers and fan all five: the
   read-out says the fan starts from the layer's rows, two heads from the stage, the layer's draft takes the fanned values, and the
   stage follows only as the Look does.
6. **The encoder.** Bind an X-Touch encoder to *Selection — fan* on Pan (the library's *Fan pan*
   chip). With the movers selected, turn it: they fan out and back with the ring, the ring's centre LED
   at no fan. Select different movers: the ring returns to the centre, and the next turn fans the new
   selection from where it is.

---

## `FU-MANUAL-VENUE-VISIT-S13`

**What it proves**: *aim from the floor plan* — venue-visit S13: a click on the Stage view's Plan
aims the selected moving heads there, the Plan reaches the house, and the programmer's position
popup aims its heads.

**Why it is here**: the tests map a pointer to metres and send the request on stubs, and the cloud
check aimed one wall-mounted Orbit with its colour at black; nothing has watched real movers land on
the spot clicked.

**Test**, at the Commemoration Hall, with the movers lit and coloured:

1. **Downstage.** In the Stage view, click one mover and ⇧-click another, press *Aim on the plan*:
   the window goes to the Plan and shows the house. Click a spot downstage centre: both beams land there at head height,
   and a ring marks the spot.
2. **The house.** Click a spot in the stalls: the beams land on the audience at head height above
   the seats. Switch Height to *At Z*, type 3 and click a wall: they land 3 m up it. Esc stops.
3. **Skips.** Click a spot one of the movers cannot reach: the panel names it under the desk's
   reason, and the other lands.
4. **The programmer.** Open a mover's Position cell, press *Aim…*, type a point and Aim: the cell
   and the rig follow.

---

## `FU-MANUAL-VENUE-VISIT-R1-7`

**What it proves**: *the MCP cue tools* — venue-visit R1.7, cue model plan session 7: a model names a
cue's place by its number in the stack, shares a cue rather than copying it, and deletes one only
through the guard.

**Why it is here**: the tests call the tools directly; only a Claude client connected to the desk shows
a model reading `in:` lines, choosing the entry by number, and stopping at `CUE_IN_USE` to ask.

**Test**, on Sleeping Beauty, with Claude connected over MCP:

1. **Share.** Ask Claude to build an *Encore* stack whose second cue is Act 1's Q14, shared, not
   copied. The Show view lists Q14's cue in both stacks; `describe_rig` reads `in: Act 1 Q14, Encore Q2`.
   Change its fade in the cue editor: both places show the new fade.
2. **By number.** Ask Claude to stand by Encore Q2 and GO: the shared cue fires from Encore.
3. **Move.** Ask Claude to move an anchored Act 1 cue to Encore: its number and follow come with it,
   and the Prompt Book's anchor still opens it.
4. **Delete.** Put a cue on a busk pad and ask Claude to delete it: it names the pad and the entries
   and asks before forcing. Say yes: the pad and the entries go.

---

## `FU-MANUAL-VENUE-VISIT-R3-7`

**What it proves**: *the busk side sheets* — venue-visit R3.7, apply-model plan session 7 (§4.5,
D10): the busk sheet's tabs are Level · Colour · Position · Beam · Fan · FX · Speed · Show,
each family tab the per-attribute popup's body over the busk selection, and the FX tab starts a
library FX on the selection and splits off the selected heads of a running one.

**Why it is here**: the tests pin each tab's requests, the strip's classes and the split's wiring
against mocks, and the strip's widths were measured in headless Chromium with a Linux font; nobody
has pressed a tab on the busk screen, read the strip in Safari's own font at the sheet's floor, or
watched a split from the tab land on a running chase.

**Test**, on the dev rig with the busk view on a desk screen and on the iPad (portrait and landscape),
four hexes in a group, two movers with zoom and iris, a programmer pointed at a focused Look layer on
another window, an Intensity palette *Full*, a Beam palette *Wide* and a running chase on the hexes:

1. **The strip.** Drag the sheet to its narrowest: eight glyphs, the mode toggle and the fold chevron
   on one row with nothing clipped, each glyph naming its tab on hover. Widen it past 380: the open
   tab gains its word, and only that one.
2. **Level.** Select the hex group on the rig band, open Level: *Full* in the Palettes band lights the
   group's dimmers at full as a layer (the programmer's Stack table shows it, **not** the focused Look), the slider
   moves all four live, and *Save as palette…* opens on Intensity.
3. **Colour.** The picker at the top, then the Palettes band and the FX band at the foot; *+
   FX…* there starts a colour FX on the selection.
4. **Position.** Select the two movers, open Position: a drag on the pad moves both, each on its own
   range, the hollow dot marking the second; Pan and Tilt typed land at the programmer fade.
5. **Beam.** With the movers selected, a *Zoom · Iris* row: *Wide* is offered under Zoom and not
   under Iris; the level moves the attribute picked.
6. **The FX tab.** Select Hex 1–2 of the hexes the chase runs on, open FX: the chase's row,
   and a cue's FX on those heads drawn with no controls. Open the chase: *Hex 1–2 of Hex 1–4*.
   Drag Max — nothing moves — then *Apply to Hex 1–2*: they take it **at the phase they had**, Hex 3–4
   run on, no head jumps, and a second drag moves both Hex 1 and Hex 2. *+ FX…* with Hex 1–4
   selected starts one Pulse over them and takes them off the chase.
7. **The iPad.** Repeat 2, 4 and 6 in the overlay — the bottom sheet upright and the right-hand sheet
   in landscape: the overlay's *Sheet* button opens onto Colour, its strip carries every tab but Speed
   with no tab under the close cross, and each tab presses as on the desk.

---

## `FU-MANUAL-VENUE-VISIT-ATT-2`

**What it proves**: *Attach to venue…* — venue-visit Att.2, venue-attach plan session 2: Detach in
reverse, whose round trip changes nothing (P2).

**Why it is here**: `VenueAttachTest` composes the output of a fixed programmer state on mock
controllers; only the rig shows that a reload across the attach, with real cues live and real fades,
moves no channel.

**Test**, on a trial venue with a show running a cue (through *Attach to venue…*'s sheet, REST or
`attach_to_venue`):

1. **Round trip.** Detach the running show, then attach it back at the same version: no channel moves,
   and the Patch list, the hides and the parks are what they were before the detach.
2. **Behind.** Publish a version that re-addresses a unit the show drives, detach the show again and
   attach it at the older version while it runs: it keeps running (*Run against*), nothing blacks out,
   and it opens held the next time it is opened.

---

## `FU-MANUAL-VENUE-VISIT-R1-6`

**What it proves**: *Copy from another show* — venue-visit R1.6, cue model plan session 6: a cue
copied between two shows on one venue at different versions keeps its venue records by identity.

**Why it is here**: the tests and the cloud check ran on seeded data and a mock controller; only the
real hall shows the copy firing the real cannon and moving the real tabs.

**Test**, at the Commemoration Hall, with Christmas Concert 2026 current:

1. **Copy.** Cues → *Copy from another show…* → Panto 2027 → a cue with a cannon event and a tabs
   change → Act 1 → *Review*: nothing under *Will not resolve* for the cannon or the tabs.
2. **Fire.** Arm the desk, GO the copy: the hall's cannon fires and the tabs move.
3. **Loose.** Copy a second cue with *No stack*: it is under *Loose* in the Cues table.

---

## `FU-MANUAL-VENUE-VISIT-R1-5`

**What it proves**: *the Cues table* — venue-visit R1.5, cue model plan session 5: every cue once,
loose ones included, its places, live state and uses, and the action set over a selection.

**Why it is here**: the tests render the table over stubbed lists; only a running desk shows the live
dot following real holds, the lock while the show runs, and *Used by* naming real pads and bindings.

**Test**, on Sleeping Beauty:

1. **Loose.** Record a cue with *No stack*: it is under *Loose*. *Add to stack…* it into Act 1 and
   read its *In* chip.
2. **The dot.** GO Act 1 and press a cue's busk pad: the stack's cue reads an outline, the pressed
   one solid.
3. **The lock.** Start the show: the cells and actions ask to unlock, and *Blind edit* works.
4. **From a pad.** A loose cue's busk pad *View* lands on the table filtered to it.
5. **Delete.** Select two cues, one on a pad and one bound to an X-Touch button, and *Delete…*: the
   confirm lists the pad and the binding.

---

## `FU-MANUAL-VENUE-VISIT-R4-5`

**What it proves**: *a stack's FX amount* — venue-visit R4.5, effects plan session 5 (D10): a
runtime weight on the FX a stack's cues run, applied after the blend, moved from the Show view,
the phone runner and a MIDI fader.

**Why it is here**: the tests read weights off synthetic ticks; nothing has watched a half-amount stack
chase over a held level on real heads, or the X-Touch fader and its motor beside the slider.

**Test**, on Sleeping Beauty, a cue in Act 1 running a dimmer chase over a wash the cue itself holds
at 40 %:

1. **The slider.** GO the cue: Act 1's row on the Show view shows *FX amount* at 100 %. Drag it to 50 %:
   the chase runs halfway between 40 % and its own output. At 0 % the wash sits at 40 %.
2. **Only this stack.** Run an FX from a second stack's cue and busk one from a pad: both run whole
   while Act 1 sits at 50 %. Press Act 1's cue on a busk pad as well: under the loose hold its chase
   runs whole.
3. **Other doors.** Bind Act 1's *FX amount* target (`stackFxAmount`) to an X-Touch fader: the motor follows the slider
   and the fader moves it. On a phone the runner's row under the strip moves it too.
4. **Reload and switch.** At 50 %, pull Sleeping Beauty from its repo with a change waiting: it stays
   at 50 %. Switch to another show and back: it is at 100 %.

---

## `FU-MANUAL-VENUE-VISIT-R4-4`

**What it proves**: *fading FX by amount* — venue-visit R4.4, effects plan session 4 (D13, P4): a
cue's FX grow and shrink over its GO, an FX two cues share runs through, and the
programmer's press and release fade FX at the programmer fade.

**Why it is here**: the tests read envelopes off a test clock; only real heads show whether an
amount fade reads as a fade, and whether a continuing FX really never jumps.

**Test**, on Sleeping Beauty:

1. **A crossfade.** Q3 runs a Pulse chase, Q4 a Colour Cycle, both 3 s. GO from Q3 to Q4: the chase
   shrinks to nothing over 3 s while the cycle grows from nothing, and the chase leaves the FX list
   once it is gone.
2. **Continuing.** Layer one Look holding a Pulse on the group into both Q3 and Q4. GO from Q3: the
   Pulse runs on in phase, with no dip. (Two cues' own Pulses are two FX: one shrinks as the
   other grows.)
3. **FX-only and snaps.** GO from Q4 into a cue holding only an FX: it fades in over its
   time. A stack's first GO, a 0 s cue, a press of a cue pad and a stack stop snap.
4. **Back mid-fade.** GO from Q3 to Q4 and GO BACK halfway: Q3's chase grows back from where it stood.
5. **The programmer.** The press routes take a fade the client does not send yet
   (`FU-FX-PRESS-FADE-CLIENT`), so drive this one through the REST call: press an FX palette with
   `fadeMs: 2000` and watch it grow. Set the programmer fade to 2 s and Clear: it shrinks over 2 s.

---

## `FU-MANUAL-VENUE-VISIT-S16`

**What it proves**: *speed masters on a cue at the desk* — venue-visit S16, D20: a cue sets its
masters' tempo on every GO into it and every press of it, a tap wins until the next cue, and a
reload sets none.

**Why it is here**: the tests drive the GO paths against a test bank; only a desk shows the strip,
the beat dots and the running FX move with the tempo, the X-Touch's tempo encoder agreeing, and
a real sync pull leaving a tapped tempo alone mid-show.

**Test**, on Sleeping Beauty, with an FX running on M2 and one on M1:

1. **Authoring.** In a cue's Cue tab — on its card, in the cue sheet's pane, from the fixture
   sheet's *on Q12* and from a loose cue's sheet in the Cues table — add M2 at 96 and M1 at 140. Give the next cue M2 at 128. Lock the show: the tab
   reads both rows and offers nothing.
2. **GO, GO BACK, GO TO.** GO into the first cue: the strip reads M2 96 and M1 140 and the FX
   slow and speed to match. GO: M2 reads 128, M1 stays 140. GO BACK: M2 is 96 again. GO TO the second
   cue from a third: 128.
3. **A tap wins.** Tap M2 to about 110 on the strip and on the X-Touch: it holds through a GO into a
   cue that sets no master, and the next cue that sets M2 moves it.
4. **Shared and pressed.** *Add to stack…* the first cue into a second stack and GO it there while
   the first stack still holds it: M2 goes back to 96. Put the cue on a busk pad and press it: the
   same.
5. **Followers and a reload.** Make M3 follow M2 at ½ and pick it in a cue's master row (*+ Master* passes over a follower while
   another master is free): the GO goes, M3 keeps
   following, and the row says it is skipped. Tap M2, then pull Sleeping Beauty from its repo with a
   change waiting: the show carries across and M2 keeps the tap.

---

## `FU-MANUAL-TABLES-COLOURS-S5`

**What it proves**: *colour everywhere else at the desk* — tables-colours S5: a busk tile's 4px band,
a stage label's swatch, a DMX footprint's run edge and a surface label's band all name the fixture or
group they draw, a group's never a member's; *Bodies · By colour* tints the Stage view's housings per
window, a selected one still blue; and none of it fills a value cell or a ring.

**Why it is here**: the browser check ran on an isolated desk in a pane, at the pane's size and with
no rig in front of it. Only the desk's screens in a blacked-out room say whether a 4px band and a
tinted housing read at a glance, and whether cyan reads as a cue (plan §5: if it does, it becomes
magenta before any desk stores it).

**Test**, on a show on TCH venue, live, with half the rig and three groups coloured:

1. **The busk rig.** House lights out. On the busk view's rig band each coloured fixture tile and
   each coloured group tile carries its band across the top; a group tile is the group's colour
   though its members carry others; the live-colour bar is still at the bottom, and a selected red
   tile reads selected first.
2. **The Stage view, blacked out.** Labels on *All fixtures*: every coloured fixture's label carries
   its swatch. View › *Bodies · By colour*: the housings take their colours and a selected one is
   still the desk's blue; *Plain* puts them back. Watch the frame-rate readout across both: it does
   not move.
3. **A second screen.** On the desk screen, open the Screens sheet and set the hall screen's Stage
   row to *Bodies · By colour*: that window tints, the desk's own does not.
4. **Cyan against a cue.** Colour a row of fronts cyan and GO a cue: on the busk rig, the Stage view
   and the programmer, does a cyan band or label read as the cue's sky? Note it either way.
5. **Channels and the surface.** The DMX sheet's footprints start with an edge in their fixture's
   colour, an uncoloured one the neutral edge, and no ring changes. On the Surfaces view a fader on a
   coloured group shows the band over its label; the X-Touch's own scribble strip does not
   (`FU-SURFACE-SCRIBBLE-COLOUR`).
6. **A venue patch.** Recolour a venue head from the show: the tile, the label, the housing, the
   footprint and the surface label all take the show's colour.

---

## `FU-MANUAL-TABLES-COLOURS-S4`

**What it proves**: *colour in the tables at the desk* — tables-colours S4: the patch list's Colour
column sets a colour by key and popover, one request per marquee; the name mark reads on every list
on a real desk; *Colour from group* copies a group's colour; and a show recolours a venue patch and
takes the venue's back.

**Why it is here**: the tests run the gestures in jsdom, and the browser check ran on an isolated
desk in a pane. Only the desk's own screens, the iPad and a blacked-out room say whether ten swatches
and a 16 % wash read at a glance, and whether cyan reads as a cue (the plan's §5).

**Test**, on a show on TCH venue, live, on the desk's two screens and the iPad:

1. **Keymap.** On the Patch list, marquee down the Colour column over six heads and press `1` … `9`
   and `0` in turn: each lands on all six at once (one `PUT …/patches/placements` in the network
   panel); ⌫ clears them. Double-click a cell and pick from the popover; on the iPad it opens as a
   sheet and a tap picks.
2. **The name mark.** Colour a group's heads, then look at the programmer, Fixtures › List,
   Groups › List and the cue editor's Values grid on both screens and the iPad, in the dark room with
   the house lights out and again in light: each row's name carries the swatch and wash, no value
   cell takes the colour, and a selected row still reads selected first.
3. **Colour from group.** Give a group a colour in *Edit Group*, select its heads with one of them
   already coloured, press *Colour from group*: the rest take it and the toast names the one it left;
   ⌥-press: that one takes it too.
4. **A venue patch.** Press `6` on a venue head's Colour cell: it reads *Cyan · yours*, nothing is
   refused, and the venue's own patch list keeps its colour. Open it and press *Take venue's*: the
   venue's colour is back. The same through *Edit Group* on a venue group.
5. **Selecting.** ⌘K, *select red*: the red heads are the desk selection on both screens; with ⌥ held
   it reads *Add to selection* and adds them.

---

## `FU-MANUAL-TABLES-COLOURS-S3`

**What it proves**: *a show's recolour of its venue on the desk* — tables-colours S3 (D10): a colour
written through a show onto a venue patch or group is the show's own (`show_colours`), the venue's row
untouched; a venue colour change published under a running show is drawing only, so it holds nothing;
and clearing the recolour takes the venue's back. Session 3 is backend only, so the colour is read over
REST here; session 4 puts it on the screen.

**Why it is here**: the tests run each path on a seeded venue, a desk at a time. Only a real venue,
published from its own draft while a show on it runs, shows the venue's colour, the show's recolour and
the hold judgement agreeing across a publish — and a second desk pulling the show reading its
recolours.

**Test**, on a show on TCH venue, live, with the venue's draft open as an admin:

1. **Recolour.** `PUT /projects/{show}/patches/{venue patch}` `{"colour":"pink"}`: 200, `colour: pink`,
   `colourOwner: SHOW`; the venue's own patch list still reads its colour. The same with
   `{"colour":"pink","gelCode":"L106"}` is 409 `VENUE_OWNED`. `PUT …/patch-groups/{venue group}`
   `{"colour":"lime"}` recolours the group.
2. **Publish under it.** In the venue, set that patch's colour to `orange` and publish: the History
   draft said 1 change, 0 output; the show is *not* held (`venue.hold`), and after *Update* the show
   still reads `pink`, `SHOW`.
3. **Take it back.** `PUT` the patch with `{"colour":null}`: it reads `orange`, `colourOwner: VENUE`;
   the group likewise reads the venue's.
4. **Hide.** Recolour another venue patch, hide it in the show, bring it back: the recolour is back
   with it.
5. **Sync.** Sync the show and pull it on a second desk holding the venue: the recolours read there.
   Detach the show: each patch keeps the colour it was drawn in, and the show's `showColours/` folder
   is empty on the next sync.

---

## `FU-MANUAL-TABLES-COLOURS-S2`

**What it proves**: *the FX lens at the desk* — tables-colours S2: a Values cell an
FX drives carries a violet chip with the division, struck through with the reason where the
FX is held back, opening the live editor; an FX row selected rings its cells on Values; nothing
docks on the right; everything the old rail's lists offered is on the Stack and FX tables.

**Why it is here**: the tests run the lens over stubbed FX and provenance under jsdom, which lays
nothing out. Only a desk shows the chip agreeing with what the rig does —
above all the stomp, which the lens reads off provenance rather than being told — the chip clear of
the value in its corner on real cells, and the rings, which are this window's FX selection and no other
screen's.

**Test**, on Sleeping Beauty, the programmer holding a few palettes and Looks, a cue running an
FX on the front wash, and a busked Local FX:

1. **The lens.** On Values (Local), the wash's dimmer cells carry the cue FX's chip with its
   division; the busked FX's cells carry its own. Set the wash's dimmer in the programmer: the
   cue FX's chip is struck through, its tooltip *your value holds it back*, and the rig shows your
   value. Release it: the chip is whole and the FX paints again. Go Blind: the busked FX's
   chip reads *held · Blind*; leave Blind. Apply a Look layer with **stomp** over the wash's colour,
   above a palette layer running a colour FX: that FX's chip is struck through, *a layer
   above stomps it*. Set the cue's stack to FX amount 0: the chip is *not* struck through.
2. **The editor.** Click a chip: the live editor opens beside it on that FX; edit its amount — the
   rig follows. On a group row whose members run one FX over a selection, change one head only:
   the split edit splits it. On a cell two FX paint, the chip says `+1` and a click offers both.
   The click selects no cell and starts no marquee.
3. **Rings.** On FX select the cue's FX, switch to Values: the cells it paints are ringed violet,
   no others. Select another row and come back: the rings follow. Back on FX the row is still
   selected. Deselect: the rings go.
4. **Colour and Fan.** Nothing docks on the right at any width. Marquee four colour cells and
   press ⏎ (or Set): the cell's own popover opens, and a colour picked there lands on
   all four. Its *Fan…* opens row C's Fan with *From* set to that colour; a position cell's *Fan…*
   opens it in *About each position*. Select whole rows instead (⌘A): row C offers Fan beside
   Release, over every head. Across all of it the grid keeps its selection.
5. **Nothing was lost.** On Stack: a layer's settings popover (amount, blend, mask, stomp), *Detach*,
   *Pick up*, *Remove*, the enable toggle, a drag, *Make layer*, *+ Look or palette*, and a palette
   press that takes heads off another layer showing *lost … to …* in its Note — pressed on Values,
   then read on Stack. ⏎ on a layer and back to Stack: that layer's row is marked. Filter Stack to
   nothing: *No layers match the filter*, with *Your values* still listed. On FX: *Edit…*, *Pause*,
   *Save as palette…*, *Stop*, *+ FX*, *held · Blind*. Pick a Look up on Screen 2 and place it
   with *Place “…” here* under the programmer's tables, on Values. ⌘K *Apply FX → On the selection*
   opens *+ FX* on any table. Clear's tooltip still counts held scenery.
6. **Folds.** On a phone (393) the four tabs are glyphs with their counts on the corners, with
   two-digit counts too, and row B fits on every table; on the landscape phone (852×393) too.

---

## `FU-MANUAL-TABLES-COLOURS-S1`

**What it proves**: *the programmer's tables at the desk* — tables-colours S1: the applied tables
became the programmer's tabs, Values · Stack · FX · Scenery on row B. (Since S2 the rail is gone,
so where a step below says *the rail*, read *the tables*; S2's own checks are
`FU-MANUAL-TABLES-COLOURS-S2`.)

**Why it is here**: the tests mount one grid across a stubbed switch over stubbed state; only a desk
shows the selection surviving a real switch, a drag reordering the rig's layers, the folds on real
screens and the tables keeping up while another screen busks.

**Test**, on Sleeping Beauty, the programmer holding a few palettes, Looks, FX and a held piece
of scenery:

1. **The grid keeps its selection.** Select four hexes on Values, switch to Stack, FX and Scenery and
   back: the four are still selected, here and on the busk screen. On Stack, press ⌫: nothing on the
   rig changes.
2. **Stack.** *Your values* is on top, then every layer as the rail lists it, top first. Drag the
   bottom layer to the top: the rig changes as if dragged on the rail, and the rail follows. Pick the
   *Looks* chip: the grips go and the footer says why. ⏎ on a layer: Values, focused on that layer.
   *Make layer* on *Your values* makes one: the new Look on top, its values gone from *Your values*.
3. **FX and Scenery.** *+ FX* over the selection starts a Local FX, listed at once. Pause,
   *Edit…* and *Stop* act on it. On Scenery, move a held drape from its row's sliders and release it
   with its ×; the Stage view follows.
4. **Address and screens.** Sort FX by Home, filter *wash*, reload: the same tab and view. Put Screen 2
   on the Programmer from Screen 1's Screens sheet, set its *Table* to *Stack*: it switches. ⌘K's
   *Programmer › Scenery* opens that tab; an old `/programmer/applied?table=looks` link lands on Stack.
5. **Folds.** On the iPad (1180×820) the tabs keep their counts and the open one its word; at 768 the
   closed ones are glyph and count, and on a phone all four are, the count on the glyph's corner
   (S2), row B fitting, Lit and Columns as icons. On a landscape
   phone (852×393), off Values, row A keeps its own row.
6. **The rig.** Open the programmer on TCH Test, not on the rig, with `?table=stack`: *TCH Test isn't
   on the rig*, the address keeping its table.

---

## `FU-MANUAL-VENUE-VISIT-S14`

**Superseded by [`FU-MANUAL-TABLES-COLOURS-S1`](#fu-manual-tables-colours-s1)** (2026-10-18): the
route below is gone and its tables are the programmer's tabs; that procedure runs these checks
there.

**What it proves**: *the applied tables at the desk* — venue-visit S14: Applied FX, Applied Looks
and Applied Palettes read the live programmer as the rail does, their rows act through the rail's
actions, and the Screens sheet puts them on another window.

**Why it is here**: the tests compare the tables with the rail over stubbed state; only a desk shows
them keeping up while the programmer is busked from another screen, a spent Runs FX on a real palette
layer, and the folds on the iPad and a phone.

**Test**, on Sleeping Beauty, the programmer holding a few palettes, Looks and FX:

1. **Rows.** Open *Applied* under Programmer on Screen 2 with the programmer on Screen 1. Each table
   lists what the rail lists, in the rail's order and numbering. Press a busk pad and release one on
   Screen 1: the tables follow without a reload.
2. **What the desk reports.** An FX on a master reads *M2 · 96*; one on its Own tempo reads *Own 96* (once *Seconds*, fx-speed plan session 1).
   Turn Blind on: the programmer's FX read *held · Blind* and the others do not. Press an FX
   palette with *Runs* set to 3. When it has run its count, its Applied FX row and its Applied
   Palettes row both read *spent*.
3. **Actions.** From the tables: pause and resume an FX, *Edit…* it, *Stop* two at once; disable a
   Look layer, *Detach* it and nothing on stage moves; *Pick up* a palette and place it on Screen 1;
   ⏎ on a layer opens its settings. Each shows on the rail as if done there.
4. **Address.** Sort by Home, filter *wash*, pick the *Layers* chip, then reload: the same view.
   Switch to Looks and back: Applied FX is where it was left, scroll included.
5. **Screens.** From Screen 1's Screens sheet, put Screen 2 on *Applied*, then set its *Table* to
   *Palettes*: Screen 2 switches. ⌘K's *Applied Looks* opens that tab.
6. **Folds and the rig.** On the iPad (1180×820) Timing, Dynamics and Settings merge and nothing but
   Applied Palettes' Note needs a sideways scroll; on a phone the name column stays put while the
   rest scrolls. Open them on TCH Test, which is not on the rig: they draw *TCH Test isn't on the
   rig*, the address keeping its `?table=`.

---

## `FU-MANUAL-VENUE-VISIT-NAV-5`

**What it proves**: *a venue's home on a real desk* — venue-visit Nav.5, navigation plan session 5
(§5.2): the home reads the venue as History and the band do, an admin publishes and discards from it,
and the shows on the venue are opened and made current from it.

**Why it is here**: the tests pin the lines, the list and the actions against stubbed state; only a
desk shows the draft line moving as the venue is edited in another window, a *Sync now* against the
venue's real repo, a switch made from the list landing on the rig, and the home's folds on the iPad
and a phone.

**Test**, on TCH venue (v8), with Sleeping Beauty (on the rig, held) and TCH Test on v7:

1. **Version and draft.** As an admin the Version line reads *v8 · 14 Oct 2026* and the note,
   clamped to two lines with the whole of it on the hover; *History* opens the sheet the band opens.
   The Draft line reads *Draft: no changes* with *Publish v9…* refused (*Nothing to publish*). Re-address
   a patch in the Patch List: the line reads *Draft: 1 change (1 changes output)* and the band's chip
   *1 change since v8*, *Publish v9…* opens the Publish sheet, and *Discard* puts the patch back.
2. **Sync.** *Sync now* on the venue's line syncs its repo and toasts the versions it fetched.
3. **Shows.** The list reads Sleeping Beauty *on v7 · held* with the green dot and *Open* only, and
   TCH Test *on v7 · v8 published* with *Open* and *Make current*. *Make current* asks *Put TCH Test
   on the rig?*, naming its parks and the hold; *Open* goes to TCH Test's home.
4. **Operator.** Signed in as an operator, the home has the Version line without *History*, the
   shows, and no Draft, *Publish*, *Discard* or Sync line; the ⋮ and ⌘K offer *Make current* and
   *Settings*.
5. **⌘K.** Viewing the venue as an admin, ⌘K's Project group has *History* and *Publish v9…* with
   its reason, and each opens its sheet.
6. **Folds.** The home on the iPad in both orientations and on a phone: no page scrolls sideways,
   the band wraps under its sentence, each status line's buttons wrap under its words on a phone, and
   a show's buttons wrap under its name there.

---

## `FU-MANUAL-VENUE-VISIT-R3-6`

**What it proves**: *FX in the popup* — venue-visit R3.6, apply-model plan session 6 (§3.4,
§4.3, §4.5's split editor, §4.6, D5): a cell's popup carries its FX band below the editor, every
door that starts a library FX presses it as one Local FX over the selection, and the live
editor splits off the selected heads of a running FX without a head jumping.

**Why it is here**: the tests pin the requests, the offer and the split editor's arms against mocks;
nothing watched a split land on a running chase on the rig, or read the band's lit FX on the
iPad's bottom sheet.

**Test**, on the dev rig with the programmer on a desk screen and on the iPad (portrait), four hexes
in a group, two movers with zoom and a gobo wheel, an Amber Breathe FX palette and a Gobo walk
(Slot Steps) palette:

1. **The band.** Select Hex 1–4's Dimmer cells and open one: below the slider, *FX* with *+
   FX…*. Press *+ FX…*, tap Pulse: the four hexes pulse as **one** chase (one row on the
   FX tab's *All*), and the band lists Pulse, lit.
2. **Replacement.** Start Colour Cycle on Hex 1–4 from a colour cell's *+ FX…*, then select Hex 3–4
   only and start Rainbow Cycle from their colour cell: Hex 3–4 run the rainbow, Hex 1–2 keep cycling,
   and nothing else on the rig moves.
3. **The split.** With the Pulse from step 1 running, select Hex 1–2 and pick the Pulse's card on
   the FX tab's *Selection* (or click its chip on one of their Dimmer cells): the editor says *Hex
   1–2 of Hex 1–4*. (*All*'s *Edit…* selects all four heads first, and opens it with no *Apply to …*
   line.) Drag Max down — nothing on the rig moves — then
   press *Apply to Hex 1–2*: Hex 1–2 take the new Max **at the phase they had**, Hex 3–4 run on
   untouched, and no head jumps. Drag Max again: both Hex 1 and Hex 2 follow. Repeat on a per-head-timed
   chase and on a ping-pong one.
4. **Edit all.** Start a fresh Pulse on Hex 1–4, select Hex 1–2 and pick it on *Selection*: drag Max, then press
   *Edit all 4*: all four take the held change at once, and every later drag moves all four live.
5. **No split for a layer.** Press Amber Breathe on Hex 1–4, select Hex 1–2 and pick its FX on *Selection*: no
   *Apply to …* line; a change moves all four.
6. **Beam and settings.** Open a mover's Zoom cell: the band offers Zoom Wave (*+ FX…* opens
   on Beam with Zoom Wave in it) and no frost palette. Open its Gobo cell: an FX band with
   Gobo walk and no Palettes band; press it and the gobo steps.
7. **⌘K.** *Apply FX → On the selection* with Hex 1–2 selected and the pill on *Intensity*: the
   picker opens on the FX, a tap starts one FX over Hex 1–2, and a Colour FX tapped is
   refused in the desk's words (*… outside the selection's mask*).
8. **The iPad.** Repeat 1 and 3 on the iPad: the cell's bottom sheet shows the FX band's lit
   chip, a tap opens the editor as a bottom sheet with the split line, and *+ FX…* opens the
   FX as a bottom sheet.
9. **A focused Look.** Focus a Look layer, select two of its heads and start a Pulse from a Dimmer
   cell's *+ FX…*: close the picker and the Pulse is in the Look's FX, and no other running
   FX lost a head.

---

## `FU-MANUAL-VENUE-VISIT-R3-5`

**What it proves**: *the palette popup and the one picker* — venue-visit R3.5, apply-model plan
session 5 (§4.2, §4.3, §4.6, D4): the colour, level and position editors carry their family's palettes
round them in every form, a band press lands on the cell batch under the cell's family, and every
library door — `All · n`, a band's *All …*, the Stack table's *+ Look or palette* — is one picker that
presses onto the selection and stays open.

**Why it is here**: the tests pin the offer, the press and the sections against mocks; nothing
opened the bands on the iPad's bottom sheet, pressed from a picker over a cell popover and watched it
stay open, or saw the rig take a band press.

**Test**, on the dev rig with the programmer on a desk screen and on the iPad (portrait), Intensity,
Colour, Beam (one with a zoom row, one with a frost row) and Position palettes, and a Shehds:

1. **Level.** Select Hex 1–4's Dimmer cells and double-click one: above the slider, *Palettes ·
   Intensity · on Hex 1, Hex 2, Hex 3 +1* and the Intensity palettes, the last pressed first, two rows
   at most, with *All n*. Tap one: the four hexes take it as a layer and the chip lights; ⌥click
   another: values, no layer. *Save as palette…* in the footer opens the sheet on Intensity.
2. **Zoom.** Open a Zoom cell's editor on the movers: only the zoom palette is offered, not the frost
   one. A Gobo cell's editor has no Palettes band (R3.6 gives it an FX band).
3. **Colour.** Open a colour cell's popover on the desk: the band is above the picker (it was the
   phone's *Recent* alone). Select two Shehds zones' colour cells: the heads line names the zones by
   key, and a press colours those two zones only.
4. **The picker.** Press the band's *All*: the picker opens on that family over the popover. Press
   three palettes in a row: it stays open and each lands. Escape closes the picker, then the popover.
5. **Outside the mask.** Pick *Position* on row C's pill, open `All · n` on a rows selection: the
   colour palettes sit under *Outside the mask*, dimmed, *Colour — the selection is Position*.
6. **The Stack table.** With Hex 1–2 selected, press *+ Look or palette* → *Palette…* on the Stack table: the picker opens as a side sheet
   and a press lands on Hex 1–2. *+ Look* lists the Looks, one list with no *On its own fixtures*
   switch; press one and it lands whole, whatever is selected (absolute-looks plan D1).
7. **The iPad.** Repeat 1 and 4 on the iPad: the editor is a bottom sheet with the band above the
   slider, the chips take a finger, a hold opens the menu and never presses, and *All* opens the
   picker as a bottom sheet that stays open across presses.
8. **A focused Look.** Focus a Look layer and open a Dimmer cell: a teal *Into <Look>* line shows, no
   chip is lit, and a press writes the Look's draft with nothing on the rig moving.

---

## `FU-MANUAL-VENUE-VISIT-R3-4`

**What it proves**: *one mask* — venue-visit R3.4, apply-model plan session 4 (§4.4, D3): the
selection's family pill is the mask's picker on the programmer and on the busk view, every change a
`selection.setFamilies` that keeps the heads, and Include and Make layer open on that mask
without ever writing it back, while Record, Record Look and Update open on every attribute.

**Why it is here**: the tests drive the popover, the draft and each write against mocks; nothing
opened the popover on the desk's two screens and the iPad, watched the other screen's pill and
marquee follow, or pressed a palette under a mask picked this way.

**Test**, on the dev rig with the programmer on one screen and the busk view (Split) on the other,
both following the desk, and a Colour and a Position palette:

1. **Pick on busk.** Select Hex 1–4 on the rig band: the pill reads *All*. Open it, switch *All
   attributes* off (all four ticked, nothing changes), untick Intensity, Position and Beam: the pill
   reads *Colour* on both screens, and the programmer's rows stay selected.
2. **The mask holds.** Row C's strip offers only colour palettes now; tap the Colour palette: it
   lands on Hex 1–4. Press a Position palette's busk pad: refused, naming both families.
3. **Clear it.** Untick Colour too: nothing is written, the popover says *Pick at least one attribute.
   The selection stays Colour.* Switch *All attributes* on: both pills read *All*.
4. **Marquee and rows.** Drag a marquee over the Position column of Hex 1–2 on the programmer: both
   pills read *Position*, and the busk popover's draft follows. Click a row: both read *All*.
5. **Into a sheet.** Pick *Colour* on the programmer's pill, then open Include: it opens with Colour
   ticked. Tick Beam there: the pills still read *Colour*. Close and open Make layer: it opens on
   *Colour*. Record, Record Look and Update open on *All attributes*.
6. **On the iPad.** Open the pill in Pads focus and pick *Intensity*: the popover is reachable, the
   toggles take a finger, and the desk screens' pills follow.
7. **Unlinked.** Unlink the busk window and pick *Position* there: the programmer's pill stays as it
   was, and a press on that busk window carries Position.

---

## `FU-MANUAL-VENUE-VISIT-NAV-4`

**What it proves**: *a show's home and its one set of actions on a real desk* — venue-visit Nav.4,
navigation plan session 4 (§5.1, §6): the home's status block reads the rig as the banners and the
switcher do, and the Projects card, the home, the switcher and ⌘K offer one show the same actions.

**Why it is here**: the tests pin the lines and the action sets against stubbed state; only a desk
shows the held line beside a stage that is held, a *Sync now* against a real repo, the live cue
moving as a GO lands, and the home's folds on the iPad and a phone.

**Test**, on Sleeping Beauty (held behind TCH venue), TCH Test and a show whose venue version the
desk lacks:

1. **Held.** With Sleeping Beauty on the rig and held, its home's Venue line reads *On TCH venue v7 ·
   held* in red with *Review update*, *Run against v7…* and *Open venue*; *Run against* lifts the hold
   and the line turns amber with *Hold output*.
2. **Live and sync.** GO a cue: the Live line names it within a moment, and a busk cue pad's press
   adds it as *Loose*. *Sync now* on an admin's home
   syncs and the line's time resets; an operator's home has no Sync line.
3. **Sections.** The cards are the sidebar's rows less Desk, Show reads *2 stacks* and Cues *35*, each
   cue once, and on TCH Test (off the rig) the Programmer, Stage and Fixtures cards are
   muted with the hollow dot; one opens the *not on the rig* page.
4. **Actions.** TCH Test's ⋮ on its card, on its home and in ⌘K (viewing it) offer the same items;
   the switcher's row offers Open and Make current. On the show whose venue is missing,
   *Make current* is refused with its reason in all four, and nothing switches.
5. **Folds.** The home on the iPad in both orientations and on a phone: the header's *On the rig* or
   *Make current* and the ⋮ stay on screen, and each status line's buttons wrap under its words.

---

## `FU-MANUAL-VENUE-VISIT-R2-8`

**What it proves**: *the Stage view can draw the cue in edit, and drawing it sends nothing* —
venue-visit R2.8, show-cue-editing plan session 8 (D13, §3.7, §10): *Show on stage* points the
window's Stage view at a cue as it is stored, composed by the desk's preview, while the rig keeps
running what is live.

**Why it is here**: the tests read the preview's requests and the source's channels; only the rig and
the canvas show that what is drawn is Q7 and not Q1, that an edit lands on the canvas within a
moment, and that the beams on stage never move.

**Test**, on Sleeping Beauty (or a scratch copy), the show running:

1. **GO into Q1** of Act 1, so Q1 is live.
2. **Point the window at Q7.** In the Show view open Q7 and press *Show on stage* in its editor's
   header: the toggle lights. Open the Stage view in this window. Its View button reads *View · Cue
   in edit*, and its Source group says *Showing Q7 · … as stored*. **The canvas draws Q7's levels,
   colours and scenery**, the pieces moving as a GO into Q7 would move them, while **the rig stays on
   Q1**. The Positions plan under the header draws Q7 too.
3. **Edit Q7.** Back in the Show view, change a level on Q7's Values tab, then look at the Stage view
   again (or open Q7 over it, from the FX tray's *on Q7* or a piece's *Moves with*). The canvas has
   followed the edit, and the rig has not moved.
4. **Another cue.** Open Q9's editor and press its *Show on stage*: the window moves to Q9, and Q7's
   toggle goes dark. Press Q9's again: the window goes back to Output, drawing Q1 as the rig has it.
5. **A loose cue.** From the Cues table open a loose cue (or one in two stacks) and press *Show on
   stage*: it draws as a press would land it, above Q1.
6. **Another screen.** On the Screens sheet the window's row reads *Source · Cue in edit*; press
   *Output* there and the window goes back to Output, and *Cue in edit* leaves the row.

---

## `FU-MANUAL-VENUE-VISIT-R2-7`

**What it proves**: *Update stage is the one way a cue edit reaches a live stage* — venue-visit
R2.7, show-cue-editing plan session 7 (D4, D11, §3.5, §10): an edit to a live cue is marked and sends
nothing, and *Update stage* sends its rows over the cue's own fade and brings its FX in line.

**Why it is here**: the tests read the controller's fade and the engine's instances; only the rig
shows the fade on the cue's curve, an edited FX carrying on without a jump, and the chip on every
window clearing together.

**Test**, on Sleeping Beauty (or a scratch copy), the show running:

1. **GO into Q4.** Note its fade (the editor's header) — give it 3 s if it snaps.
2. **Edit its dimmer.** Unlock, open Q4, and on its Values tab set a dimmer it holds to a level well
   away from where it is. **Nothing moves on the rig.** *Edited since GO* appears on the card's
   header, on Q4's row in the table view, and on the phone card (a second window at phone width, Show
   tab or Show view).
3. **Update stage.** Press *Update stage…*: the confirm names Q4 and says *1 value change, over its
   3.0s fade*. Press *Update stage*: **the dimmer fades to the new level over three seconds**, on the
   cue's curve, and the chip goes on every window.
4. **An FX.** On Q4's FX tab change a running FX's amount, and remove another (or add one).
   *Update stage*: the edited FX carries on **in phase**, the removed one fades out, an added one
   fades in. No cannon fires and no scenery moves.
5. **Locked.** Edit Q4 again, lock the show, and press *Update stage…*: it asks to unlock and sends
   nothing.
6. **Its next GO.** Edit Q4 once more and leave it: GO out of Q4 and back into it — the edit lands
   and the chip goes.

---

## `FU-MANUAL-VENUE-VISIT-R2-6`

**What it proves**: *the Looks and FX tables write the stored cue and nothing else* — venue-visit
R2.6, show-cue-editing plan session 6 (D3, D17, P2, §10): a layer reordered or switched off and an
FX added in draft are stored, the rig does not move, and the cue's next GO lands them.

**Why it is here**: the tests read the wire for a pass over both tabs and pin each PATCH; only the
rig shows that a live cue edited this way leaves the stage alone until its next first hold, and that
GO then composes the new order and runs the new FX.

**Test**, on Sleeping Beauty (or a scratch copy), the show unlocked, Q1 live:

1. **Reorder and switch off.** Open Q1 in the cards view, Looks tab. Drag its bottom Look above the
   one over it, and press the eye on another to switch it off. Each saves (*Q1 · looks saved* with
   Undo). **Nothing moves on the rig.**
2. **A Pulse in draft.** On the Values tab select the Orbits' rows, then on the FX tab press *+
   FX* and tap Pulse: a Pulse row on the Orbits appears, at one bar. Tap Sine Wave: the row
   swaps. Tap Pulse again and press Done. **Nothing pulses on the rig.**
3. **GO.** GO out of Q1 and back into it (or GO from the cue before it): the Looks compose in the new
   order, the switched-off Look adds nothing, and the Orbits pulse.
4. **Open Look.** On the Looks tab press a Look's open glyph: the Looks library opens with that
   Look's sheet.
5. **Locked ⌫.** With the show locked, click in Q1's Looks tab and press ⌫, then the same on its FX
   tab: the *Unlock the show to edit?* question opens each time and the show does **not** go back a
   cue. The rows draw read-only and *+ Look*, *+ Palette* and *+ FX* are disabled.

---

## `FU-MANUAL-VENUE-VISIT-R2-5`

**What it proves**: *the Values grid writes the stored cue and nothing else* — venue-visit R2.5,
show-cue-editing plan session 5 (D2, D10, P2, §10): a typed value over a Look-won cell becomes an own
row, the rig does not move, and the cue's next GO lands it.

**Why it is here**: the tests read the wire for a full editing pass and pin the PATCH; only the rig
shows that a live cue edited this way leaves the stage alone until its next first hold, and that the
value GO lands is the one the grid drew.

**Test**, on Sleeping Beauty (or a scratch copy), the show unlocked, Q1 not live:

1. **Over a Look.** Open Q1 in the cards view, Values tab. The Orbits' Dimmer cells carry the Scrim
   Look's teal edge, its name on the hover. Select both, press Enter and type `80`: the cells take the
   blue edge, the hover says *overrides Scrim · opaque…*, and the header's save state goes *Unsaved*
   then *Saving… · Saved*, with a *Q1 · values saved* toast carrying Undo. **Nothing moves on the
   rig.**
2. **GO.** GO into Q1: the Orbits come up at 80 %, not at the Look's level.
3. **Locked ⌫.** The GO locked the show. Select one Orbit's Dimmer cell in Q1's grid and press ⌫:
   the *Unlock the show to edit?* question opens and the show does **not** go back a cue. Cancel it.
4. **⌫ and Undo.** Unlock the show (the header's padlock). With Q1 live, select one Orbit's cell and
   press ⌫: the cell goes back to the Look's teal and nothing moves on the rig. Press ⌘Z in the
   editor: the own row is back; GO into Q1 again and both are at 80 %.
5. **Two grids.** Unlocked, open Q2 too. Click a cell in Q1's grid, then one in Q2's: Q1's selection
   dims. ⌫ now acts on Q2 only; click back in Q1 and it is Q1's.

---

## `FU-MANUAL-VENUE-VISIT-R3-2`

**What it proves**: *Local FX follow the selection* — venue-visit R3.2, apply-model plan
session 2 (§3.4, D5): a bare library FX is one Local FX over the selection, a second FX
of its family takes the pressed heads off the first, and an edit for some of an FX's heads splits
them off at the phase they had.

**Why it is here**: `FxSplitTest` compares every channel tick for tick against a mock controller
on synthetic ticks, and the route tests read the instances. Nothing watched a split on real heads at
a real tempo, where a jump of one head out of a chase is what an operator would see.

**Test**, on Sleeping Beauty. Drive them from the doors R3.6 built — a cell's FX band or the
FX table's *+ FX* for the press, the live editor's *Apply to …* for the split — or with `curl` against
`http://localhost:8413/api/rest` (signed in; the bodies are in CLAUDE.md's FX REST endpoints), and
watch the stage and the programmer's FX list:

1. **The press.** `POST /projects/{id}/programmer/fx` with `Pulse` on `dimmer` over four hexes
   by fixture: one FX in the FX list, a four-step chase in the order sent, on the master tagged
   *intensity* if there is one. With `families: ["COLOUR"]` it is refused and nothing starts.
2. **Replacement.** Press `ColourCycle` on `rgbColour` over the four, then again over two of them:
   those two change to the new cycle, the other two carry on exactly where they were (no step back to
   the start), and the Pulse is untouched. Press it over all four: the first is gone.
3. **The split.** With the Pulse running, `PUT /fx/{id}` with `cycle` doubled and `targets`
   naming two of the hexes: those two slow down from where they were, the other two do not hitch,
   and the FX list shows four FX. The same `PUT` with every hex keeps the one FX.
4. **Per head and ping-pong.** Start a Pulse with `timing: "HEAD"` and `order:
   "PING_PONG"` over four, then split one head off with an `amount` edit: it keeps its place in the
   bounce and its step length, beside the three still running together.
5. **Refusals.** The split with `order` changed is refused, nothing moved; a split of a
   palette layer's FX is 409 `FX_SPLIT_LAYER_FX`.
6. **Clear and Record.** Record a cue with the split chase up: GO it after Clear and each head keeps its
   place in the chase. Clear takes every copy; a fixture's *Release* takes its own.

**Time**: 15 minutes.

---

## `FU-MANUAL-VENUE-VISIT-R2-4`

**What it proves**: *the cue editor and its two hosts on a real show* — venue-visit R2.4,
show-cue-editing plan session 4 (§4.1–4.3, §10): the card and the table's bottom pane are one editor,
the pane's height is the window's, the runner walks a twice-placed cue by entry, and the cue the FX
tray names opens in place.

**Why it is here**: the tests prove the writes, the store and the optimistic walk; only a browser on
the desk shows the pane's grip under a real pointer, a reload keeping it, and a GO through a real
stack landing where the cards say before the desk answers.

**Test**, on Sleeping Beauty (or a scratch copy), the show stopped and unlocked:

1. **Cards.** On Act 1, open Q4's card: the action strip, then the editor — *Act 1 · Q4*, follow,
   the name, fade and curve, the save state — and the six tabs. Rename Q4 in the header; *Saved*
   shows, and the collapsed row reads the new name.
2. **Table.** Switch to the table and select Q4's row: the pane under the sheet shows the same
   editor. Rename it again there; the sheet's Name cell follows. Select two rows: the pane keeps its
   height and reads *2 cues selected*; the stack header's *Editor* toggle hides it and shows it.
3. **Grip.** Drag the pane's grip up and down: it sticks at half the column and at its smallest, and
   nowhere else. Reload the window: the pane opens at the height left. Press the grip twice: back to
   half.
4. **A cue twice.** *Add to stack…* Q2 into Act 1 so Act 1 holds it twice. Start the show and GO
   through both places: each GO lights the right row the instant it is pressed, and the second Q2's
   GO goes on to the cue after *it*.
5. **On Q12.** With a cue's FX running on a fixture, open the fixture's sheet, the tray, and press
   *on Q…*: that cue's editor opens over the sheet; Escape returns to the sheet.

---

## `FU-MANUAL-VENUE-VISIT-NAV-3`

**What it proves**: *the switcher on a real desk* — venue-visit Nav.3, navigation plan session 3
(§4): the dot follows the rig, and the one confirmation says what a switch does before it does it.

**Why it is here**: the tests pin the words against stubbed state; only the rig shows that the parks
the confirmation counts are the channels that stay lit, and that the dot agrees with what the stage
is doing.

**Test**, on Sleeping Beauty (held behind TCH venue) and TCH Test:

1. **Held.** With Sleeping Beauty on the rig, the switcher's dot is amber and the pin chip reads
   *TCH venue v7 · held*; the tab title is *Sleeping Beauty · <desk name>*.
2. **Make rig safe.** Make the rig safe: the dot becomes a hollow ring until the blackout is
   released or undone.
3. **The confirmation.** From the switcher, ⌥Enter on TCH Test: the dialog counts TCH Test's parks
   and says it opens held. Put it on the rig: those channels hold their level and everything else
   goes dark.
4. **Back again.** Switch back to Sleeping Beauty while it is still made safe: the confirmation says
   it opens dark, and it does, with *Undo* on its banner.

---

## `FU-MANUAL-VENUE-VISIT-R3-3`

**What it proves**: *one press in the client* — venue-visit R3.3, apply-model plan session 3 (§4.1,
§4.2, §4.6): every palette door presses through `usePress`, a tap is a tracking layer, ⌥click is
*Apply as values*, a hold or right-click is the menu and never a press, and a focused Look takes a
press as values in its draft.

**Why it is here**: the tests pin each route against mocks; nothing pressed them on the desk's
screens, watched a finger's hold on the iPad, or looked at the stage while a layer was detached.

**Test**, on the dev rig with two colour palettes (Red, Blue) and a Look:

1. **Tap and replace.** Select Hex 1–4, tap Red on row C: one Red layer, the chip lit. Select Hex 3–4,
   tap Blue: Red's row reads *lost Hex 3–4 to Blue* and Hex 3–4 go blue on stage; the next press
   clears the note.
2. **⌥click and the menu.** ⌥click Red on Hex 1: literals in Local, no new layer. On the iPad, hold a
   chip: the menu opens (*Put on* or *Take off these heads*, *Apply as values*, *Pick up*, *Edit
   palette…*) and nothing changes on stage; *Edit palette…* opens that palette's editor.
3. **Detach.** On the Stack table, a layer's settings → *Detach*: the row goes, nothing on stage moves, the
   values read as Local and its FX keeps running in phase.
4. **Into a Look.** Focus a Look layer, tap Red: the Look's rows take Red on the selected heads and
   save; no programmer layer appears. Place a held Look on the programmer's stack from the hand there:
   refused, *Looks don't nest*.
5. **Unlinked.** Unlink a window, select something else in it, and place a held palette on the
   programmer's stack from the hand: it lands on that window's selection, not the desk's.

## `FU-MANUAL-VENUE-VISIT-R2-3`

**What it proves**: *the cue action set on a real show* — venue-visit R2.3, show-cue-editing plan
session 3 (§5, §10): the split button's Blind edit sends nothing to the stage while the show runs,
*← Show* returns to the entry the edit came from, the duplicate route appends, and the D8 confirm
names everything a delete takes.

**Why it is here**: the tests prove Blind goes on before the Include and that the desk holds an
included FX under Blind; only the rig shows that nothing on stage moved, and only a real show's
pads and stacks show the confirm reads right.

**Test**, on Sleeping Beauty (or a scratch copy), the show running and locked:

1. **Blind edit.** On Act 1, open Q4's card. The split button reads *Blind edit in programmer*, amber.
   Press it: the programmer opens, Blind is on, and nothing on stage moves — values or FX.
2. **← Show.** In the programmer's source box press *← Show*: Act 1 opens with Q4's card open.
3. **Duplicate.** Unlock, and *Duplicate* Q3: the copy, named for Q3's name with *(copy)* after it, is the last cue of Act 1, its
   card open, and every other cue keeps its number.
4. **Delete.** Put a cue on a busk pad, then *Delete…* it from its card: the confirm lists its entry
   and the pad's page (and any slot, anchor or binding). Delete; the pad's page redraws without it.

## `FU-MANUAL-VENUE-VISIT-R1-4`

**What it proves**: *one cue, several stacks, and delete as its own act* — venue-visit R1.4, cue model
plan session 4 (§3.6, §4, §9): `add-cue` shares a cue rather than moving it, *Remove from stack* never
deletes one, a stack delete leaves its cues, and deleting a cue in use is refused until forced.

**Why it is here**: the route tests prove each rule on a seeded rig; nothing ran them through the
Show view's cards and confirms against a real show, or watched the stage while the live entry went.

**Test**, on a scratch copy of a show with two stacks:

1. **Share.** On a card of stack A, ⋯ → *Add to stack…* → B (R2.3 put it under the action strip's ⋯). Both cards show *in 2 stacks*; rename the cue
   on one and read the new name on the other. Give it a number in B: A's number does not change.
2. **Remove the live entry.** GO stack A onto the shared cue, then *Remove from stack* on that card.
   Nothing on stage moves and A reads the next cue on deck; GO, and the following cue comes in.
3. **Delete a stack.** Delete B with *Also delete* left unticked: its cues are still in A, and those only B held read *Loose* in the Cues table.
   Delete a stack again with it ticked: the confirm lists the pads and slots of the cues it would take.
4. **Delete a cue in use.** Put a cue on a busk pad, then *Delete…* it from its card (R2.3's confirm,
   on the dry run): it names the stack entry and the pad; confirmed, both are gone and the pad's page
   redraws.

## `FU-MANUAL-VENUE-VISIT-R1-3`

**What it proves**: *a stack's list syncs entry by entry, across the bump and between desks* —
venue-visit R1.3, cue model plan session 3 (§3.9, §9): sync `formatVersion` 32 writes each place in a
stack as its own `cueStackEntries/{uuid}.json`, the number only when explicit, a double ordinal, and
reads a v31 repo's places from its cue files. `state/CueEntryUuidMigration.kt` names each cue's entry
after its cue at the first start, so two desks write the same file for the same place.

**Why it is here**: the tests run the bump, the two-desk insert and the number clash against a bare
repo on one machine. Nothing ran it over a real show's repo, with two desks that each already held the
show at v31 — the case the entry-uuid step exists for — nor checked the result on the rig.

**Test**, on a show with a repo that both desks already sync (a scratch copy of one is fine), both
desks on this build:

1. **Before.** On desk A, note two stacks' rows — number, name, follow, the markers — and screenshot
   a prompt-book page with anchors on it.
2. **Across the bump.** Sync on desk A. The commit rewrites every cue file and adds
   `cueStackEntries/`; on GitHub, a cue file has no `cueStackUuid`, an entry with an auto number has no
   `cueNumber`, and an entry file is named with its cue's uuid.
3. **Pull it on B.** Sync on desk B (which held the show at v31). It merges or fast-forwards with
   **no** conflicts, and every stack lists each cue once — not twice — with the same numbers, follows
   and markers as step 1; the anchors sit where they did. Sync both again: nothing to do on either.
4. **One gap, both desks.** Between the same two cues of one stack, insert a new cue on A and another
   on B, without syncing in between. Sync A, then B, then A. Both desks list both new cues, between the
   two, in the **same** order, and a third sync on each changes nothing.
5. **A drag is one file.** Drag a cue to another place in a stack on A and sync: the commit changes
   one `cueStackEntries/` file.
6. **Clean up.** Drop the scratch copy, or on a real show *Delete…* the two test cues from their
   cards (R2.3's confirm). *Remove from stack* alone leaves a cue loose, since R1.4.

---

## `FU-MANUAL-VENUE-VISIT-S8`

**What it proves**: *per-patch locate* — venue-visit plan S8 (D6, D17): a unit's stored pan and tilt,
read from what the desk is sending, is where Locate points it; everything else Locate does is
unchanged; on a venue it is the venue's and a show can make it its own as Focus.

**Why it is here**: the tests pin the bytes, the resolver and the writes. Whether a stored aim lands
on the same spot on the stage — fine channels and all — is the rig's to say.

**Test**, on the hall's rig with a MAC 250 (or the Robe) and the Slender Beam Bar Quad in 27-channel
mode patched:

1. **Set from current.** Focus the MAC on a mark with the programmer (fine aim included), select it
   on the programmer and choose *Set locate from current* from Locate's menu. Clear the programmer,
   press Locate: the head lands on the mark, open white at full. The patch sheet's Locate box reads
   its pan and tilt on the centre scale.
2. **A head of a bar.** Aim head 2 of the bar elsewhere, set its locate from the head's own row, then
   Locate the whole bar: head 2 lands on its point and the other three centre.
3. **Located while focused.** Locate the MAC, then nudge it with the programmer: Locate goes out on
   every window and the head stays where it was nudged, now the programmer's value. *Set locate from
   current*, clear the programmer and press Locate: the head lands on the nudged point.
4. **Clear.** *Clear locate* on the MAC: Locate centres it again.
5. **A show on a venue.** In the venue (as an admin) set the MAC's locate and publish; in a show on it,
   update, Locate: the venue's point. Set the show's own: the patch's Focus reads *This show*, the
   venue's draft is unchanged. *Clear locate* in the show: Locate centres it; *Take venue's* on Focus
   brings the venue's point back.

If a stored locate lands visibly off the spot it was set on, promote it to a `FU-` item in
`followups.md`.

10 minutes.

---

## `FU-MANUAL-VENUE-VISIT-R4-3`

**What it proves**: *one FX over a selection* — venue-visit R4.3, effects plan session 3 (D3):
an FX started on a hand selection is one instance spread over it in the order picked, as a
group's is, rather than heads running in unison.

**Why it is here**: the tests read the expansion's member order and phases off synthetic ticks
against a mock controller, and the round trips off exported files. Nothing in review watched a chase
walk across loose fixtures in the order they were marqueed, or a recorded one come back.

**Test**, on Sleeping Beauty, from the programmer:

1. **Loose fixtures.** Marquee eight loose pars' Dimmer cells and *+ FX* → Pulse: the FX tab's
   *All* shows one FX, its target *Par 1, Par 2 +6*, and the chase runs down the grid's order. Open it:
   *Across the heads*' ladder numbers eight heads 1 to 8.
2. **With a group.** Select those eight rows and a group of four below them: one chase, twelve
   steps, the group's members in the group's own order after the pars. Set Order to *Reverse*: it
   runs back from the group's last member.
3. **A head twice.** Add one of the group's members as its own row too: it runs once, at the group's
   place.
4. **Record and Include.** Record a cue: its card lists one FX *over* the twelve. Clear, GO the
   cue: the same chase. Include it into the programmer: one FX again, editable, and Update keeps
   an edit. Record a Look with the FX ticked: the Look sheet lists it over the selection.
5. **⌘K.** With the selection standing, ⌘K → *Apply FX* → *On the selection*: one FX over it.

**Time**: 10 minutes.

---

## `FU-MANUAL-VENUE-VISIT-R4-2`

**What it proves**: *the spread's shape* — venue-visit R4.2, effects plan session 2 (D4, D11, P2):
Spread, Wings, Segments and Parts shape what the Order gives, a step chase stays gap-free under them,
and the editor's head ladder (fx-settings plan D10) previews what the heads do.

**Why it is here**: the tests read offsets and bytes off synthetic ticks against a mock controller,
and pin the ladder to the desk through a shared vector. Nothing in review watched a ripple tighten,
two wings meet in the middle or a pixel bar chase in threes on real heads, or judged whether the
ladder reads as the stage does.

**Test**, on Sleeping Beauty, from the programmer and the busk view:

1. **Spread.** Busk a Pulse chase over a group of eight (*+ FX*), open *Across the heads*: *Chase* is
   lit, *Fit the cycle* chosen, and the ladder numbers the heads 1 to 8. *Free*, then drag Spread to
   50 %: the chase packs into half a cycle — a tighter ripple with a gap behind it — and the readout
   reads *0.06 cycle*, half the ⅛ it read before; at 200 % it runs over two cycles; at 0 % every head
   pulses together and the ladder numbers every head 1.
2. **Wings.** Set Wings to 2: the chase runs from both ends to the middle and the ladder mirrors
   (1 2 3 4 4 3 2 1). Choose *Centre out*: the Wings row goes, the line under the counts says *Centre
   out is two wings already*, and the FX runs centre out with no refusal.
3. **Segments and Parts.** On a pixel bar (twelve elements), Segments 3: the elements chase in threes, four
   steps, and the line says *neighbours move in threes*. Parts 2 instead: odd and even elements
   alternate. With Advanced's *One cycle for* on *Each head*, neither leaves a dark step.
4. **Runs.** The Timing strip's *Runs* chip at ×1 on the Spread 50 % chase: it ripples once and hands
   every head back, ending as the last head finishes rather than a cycle later.
5. **A palette and a cue.** *Save as palette…*: the palette's editor shows the same shape on eight
   notional heads (*Drawn on eight heads*). Record the busk into a cue and GO it: it runs with the same shape. Include it and
   change Parts in the editor, then Update: the cue keeps the change.

---

## `FU-MANUAL-VENUE-VISIT-R4-1`

**What it proves**: *Amount, Direction and Runs* — venue-visit R4.1, effects plan session 1 (D2, D5,
D9, P3): Amount weighs an FX over what is underneath after the blend, Direction runs each head's
cycle backward or bouncing, and an FX with Runs runs its count and hands each head back.

**Why it is here**: the tests drive synthetic ticks against a mock controller and read bytes. Nothing
in review watched a half-amount breathe, a backward cycle or a one-shot ripple on real heads, or judged
whether a weight that is linear in DMX reads as "half" to the eye.

**Test**, on Sleeping Beauty, from the busk view and the programmer:

1. **Amount over a level.** Hold a wash group at 40 % in the programmer and busk a Pulse on it (*+
   FX*, Replace). At Amount 100 % it runs between its low and high; drag Amount to 50 %: it runs
   halfway between 40 % and the pulse, and never drops below the level the way it would at half its
   own output. At 0 % the group sits at 40 %, and the fixture sheet's stack reads the Pulse as not on
   stage.
2. **An Around circle.** Hold a mover's position, busk a Circle (*Around*). Drag Amount to 50 %: the
   circle halves its radius about the held position, centred where it was.
3. **Direction.** Busk Colour Cycle (red · green · blue) on a group: Forward reads red → green →
   blue; press ← (Backward): blue → green → red; press ↔ (Bounce): it runs there and back. A chase
   over the group keeps its spread whichever way it runs.
4. **Runs.** Under Advanced, set *Runs* to 1 on a Pulse chase over a group of four: it ripples once,
   each head handing back to its level after its own pulse, and the FX leaves the FX list.
   Busk it again with Blind on and wait one cycle before Blind off: it is gone, not restarted.
5. **A palette and a cue.** Save the 50 % backward FX as a palette (*Save as palette…*): the pad's
   face reads *· ← · 50 %*. Record it into a cue, GO the cue: it runs at the same amount and direction.

---

## `FU-MANUAL-VENUE-VISIT-R1-2`

**What it proves**: *a cue is live while anything holds it* — venue-visit R1.2, cue model plan
session 2 (P3, D3, D10, D11): `fx/CueHolds.kt` keys a live cue by what holds it — a stack's entry or
a loose press — brings it on with its first hold and takes it off with its last, and composes it at
its highest hold's priority, a press above every stack.

**Why it is here**: `CueHoldsTest` drives the registry with two entries naming one cue, inserted
directly, against the mock controller. Nothing in review watched a real rig hold its state while one
of two stacks stepped off the cue, or read the two rings on a desk screen.

**Test**, on the desk, on a scratch copy of a show with two stacks. Before the cue model plan's
session 3 (sync `formatVersion` 32) the archive wrote a cue from one entry only, so a push dropped the
second and a pull deleted it; on a build with session 3 a repo may stay attached:

1. **One cue in two stacks.** On a card of the first stack, ⋯ → *Add to stack…* → the second (R1.4 shares
   a cue from the Show view): the cue is listed in both stacks, each card showing *in 2 stacks*. This
   step is also step 1 of [`FU-MANUAL-VENUE-VISIT-R1-4`](#fu-manual-venue-visit-r1-4), so the two run
   well together.
2. **GO both, step one on.** GO the first stack to the cue, then GO the second stack to its entry
   of the same cue. Nothing on the rig moves at the second GO — no fade, no events. Now step the
   first stack on to its next cue. **The cue's state stays** on the rig wherever the next cue does
   not set it; only stepping the second stack on too takes it off.
3. **A pad over a stack.** Put a cue on a busk page that sets a colour a running stack's live cue
   also sets. Press the pad: the pad's colour wins on the rig, and the pad reads **solid**. Press it
   again: the stack's colour comes back with nothing re-fired, and the pad goes dark.
4. **Outline.** With the stack running on the pad's own cue and the pad not pressed, the pad reads
   as an **outline**; pressing it turns it solid, and pressing again leaves the outline (the stack
   still holds it). A cue slot holding the same cue reads the same two ways.
5. **Clean up.** *Remove from stack* on the second stack's card, or drop the scratch copy.

---

## `FU-MANUAL-VENUE-VISIT-R1-1`

**What it proves**: *the list moves onto entries without moving anything an operator sees* —
venue-visit R1.1, cue model plan session 1 (D5, §9): `state/CueModelMigration.kt` turns each cue's
place in its stack into a `cue_stack_entries` row and each MARKER cue into a marker entry, re-points
the prompt book's anchors, and rebuilds `cues` and `prompt_book_anchors`.

**Why it is here**: `CueModelMigrationTest` runs it over a frozen copy of the old schema seeded with
the test fixture. Nothing in review ran it over the desk's own database — its real stacks, gaps in
sort orders, markers and a marked-up prompt book — and it runs once, at the first start, on the only
database there is.

**Test**, on a **copy** of the desk's database first (`database.path` in a scratch `local.conf`
pointing at the copy, the desk itself stopped or on another port):

1. **Before.** On the desk as it is, note for two or three real stacks (Sleeping Beauty's acts, one
   with a marker) each row's number, name and follow, and screenshot two prompt-book pages with
   anchors on them.
2. **Migrate the copy.** Start against the copy. The log says `Cue model migration: …` with the
   entry, marker and anchor counts, and `<copy>.pre-cue-model-<utc>.db` sits beside it.
3. **Same lists.** Every stack noted lists the same cues in the same order with the same numbers
   (auto numbers unchanged, explicit ones unchanged), the same follows, and its markers where they
   were. GO through a few cues; standby and GO TO work from the stack's table (Show › Table).
4. **Same book.** The prompt book's cue anchors sit where they did. A marker's anchor is kept but
   not drawn: since R1.4 the book reads anchors by entry, but lists only cue entries' anchors, and no
   session plans to draw a marker's. So check it on the copy instead: `sqlite3 <copy> "SELECT a.label, e.label FROM prompt_book_anchors a JOIN
   cue_stack_entries e ON e.id = a.entry_id WHERE e.kind = 'MARKER'"` lists each one against its
   marker. The log's dropped-anchor count should be 0 unless an anchor named a cue already gone.
5. **Once.** Stop and start again: no migration line, no second backup.
6. **Sync.** On a show with a repo, the Sync tab may list cue records whose `sortOrder` closed a gap
   (the archive now writes each cue's position); nothing else should change. Note what it lists.
   *(Superseded once R1.3 is on the desk: from `formatVersion` 32 the cue files carry no position and
   the first sync rewrites them all and adds `cueStackEntries/` — `FU-MANUAL-VENUE-VISIT-R1-3` checks
   that.)*
7. **The desk itself.** Then the same start on the real desk, keeping the backup file until the
   next show has run.

---

## `FU-MANUAL-VENUE-VISIT-R2-1`

**What it proves**: *Blind holds the programmer's FX* — venue-visit R2.1, show-cue-editing plan
session 1 (D7, §3.6): while the programmer is blind every programmer FX is held, phase kept, and
paints in step when Blind goes off; a cue's FX keep painting.

**Why it is here**: the tests drive synthetic ticks against a mock controller and read the stack and
provenance from the desk. Nothing in review watched a held pulse land back in step on real heads.

**Test**, on Sleeping Beauty, from the busk view and the programmer (session 1 of §10):

1. **Two pulses.** Select two heads apart (a pair of wash fixtures). Busk a Pulse on one — an FX
   palette pad, or the fixture sheet's *+ FX* — and GO a cue that runs a Pulse on the other, both
   on master 1. They pulse together.
2. **Blind on.** Turn Blind on from the programmer's action bar. The busked pulse stops on the rig;
   the cue's keeps pulsing. The busk band's `BLIND` pill, the Show glyph's dot and the app header's
   programmer chip say *values and FX held* on hover; the fixture sheet's FX tray and the
   programmer's FX table mark the busked Pulse *held · Blind*; its row's stack says *Blind holds
   it*.
3. **Blind off.** Turn Blind off. The busked pulse comes back in step with the cue's, not from the top
   of its cycle, growing from nothing over the programmer fade (R4.4); at a 0 s fade it paints at once.
4. **A Blind edit.** With Blind on, Include a cue that holds an FX (*Edit in programmer* after
   switching Blind on). Nothing moves on stage until Blind goes off.

---

## `FU-MANUAL-VENUE-VISIT-S7`

**What it proves**: *a group runs in the order its sheet shows*. In venue-visit plan S7, a drag in the
group sheet's *Members* view reorders the group's members, and the group's FX and a fan over
the group follow the new order.

**Why it is here**: the tests check the stored order, the steps the desk answers and the fan's
order. The drag itself was checked by hand in a browser against a seeded desk with no rig attached;
no committed test drags. Nobody has yet watched a chase on real heads change its direction after a
drag.

**Test**, on the hall's rig:

1. **Reorder.** Open a group of four or more heads (Groups → its row's details → *Members*) and drag
   the last member to the top. The numbers, the Groups list's member rows and Patches' *Edit Group*
   sheet all read the new order.
2. **A chase.** Start a Pulse on the group at *Normal*. It runs from the member you dragged to the
   top. *Runs as* Centre out reads the step each head fires on, and a Centre out Pulse fires those
   steps in that order.
3. **A fan.** Select the group alone, Fan Dimmer 0 → 100 % at *Normal*. The dragged member gets
   0 %. Add a fixture from outside the group to the selection: the fan follows the busk rig's order
   again.
4. **A venue's group.** In a show on the hall, a venue group's *Members* view drags, and the order it
   writes is the show's alone; `FU-MANUAL-GROUP-ORDER-S2` checks it.

If an FX runs in an order the sheet does not show, promote it to a `FU-` item in `followups.md`.

---

## `FU-MANUAL-VENUE-VISIT-S15`

**What it proves**: *an FX can run on its own cycle* — venue-visit plan S15 (D7, D16): an FX
on *Seconds* follows no master, and a new FX is one bar on the master tagged for its family.

**Why it is here**: the tests drive the engine's two loops by hand and render the editor in jsdom.
Nothing in review watched a breathe on a real rig hold its speed while the operator tapped the tempo,
or a desk's own masters stamp a new FX.

**Test**, on the hall's rig:

1. **Tag a master.** On Speed Masters give M2 the family *Intensity* at 90 BPM.
2. **A new FX.** On a fixture sheet press *+ FX* → Pulse: its chip reads `M2 · 90` and its
   cycle `1 bar`. A Colour Cycle on a colour head starts on M1 (none is tagged colour), also one bar.
3. **Onto Seconds.** Open the Pulse, pick *Seconds* on the chip: the cycle reads about `2.67 s` and
   the light does not jump. Tap M2 up to 150: the Seconds Pulse keeps its speed, a second Pulse on M2
   speeds up.
4. **Back.** Pick M2 again: the cycle reads in beats and does not jump. *Revert* puts it back as it
   opened.
5. **Fluorescent Flicker.** Start one, give its chip M2, then pick *Natural* (once *Seconds*): it is unscaled. Revert
   from M2 lands *Natural* again (the old `FU-FX-RATE-MASTER-CLEAR`).
6. **Record and run.** Record the Pulse on its own clock (*Own tempo* since fx-speed plan session 1) into a cue, clear,
   GO the cue: it runs on that tempo at the same speed. Include the cue: the editor reads *Own tempo*. Make an FX palette from it: the
   pad reads the Pulse with its tempo, `Own …`.
7. **The words.** Every chip on the busk pads, the fixture sheet and the programmer's FX table says the
   cycle as the editor's segment does (`½ beat`, `1 bar`), never `1/4`.

If a Seconds FX drifts with the tempo anywhere (a cue layer over it, a busk press), promote it to
a `FU-` item in `followups.md`.

15 minutes.

---

## `FU-MANUAL-VENUE-VISIT-S11`

**What it proves**: *position is centre-relative DMX* — venue-visit plan S11 (D3, P3): every surface
an operator types or reads position on shows `-128..127` with 0 at the centre of travel (DMX 128); a
generic palette means the same fraction of travel on every head; a palette stored in degrees keeps
resolving as angles and becomes centre-relative only when it is edited.

**Why it is here**: the tests pin the arithmetic and the strings. Whether 0 *is* the middle of each
real mover's travel, and whether "the same fraction" reads as the same place on two models, is the
rig's to say.

**Test**, on the hall's rig with a MAC 250 and a Shehds (or the Robe) patched:

1. **The centre.** Locate a mover with no stored locate (since S8 Locate goes to a unit's stored point
   when it has one): the programmer's Position cell, the fixture sheet's Position row
   and the cue value grid all read `0,0`; the Channels sheet reads 128 on pan and tilt.
2. **Typing.** In the cell, type pan `-20`, Enter: the head swings left of centre and Channels reads
   108. Type `-128` and `127`: the head reaches each end stop.
3. **A generic palette on two models.** Make a position palette at `-40 / +30` from the palette
   editor and press it on both movers: they land on the same bytes (88 / 158), each at the same
   share of its own travel. Record *New from selection* over them and it comes out *Generic*.
4. **An old palette.** Press a position palette saved before this session (a `deg:` row): it lands
   where it always did. Open it: the editor shows it on the new scale with *Saved in degrees*. Rename
   it and save: it still lands in the same place. Move its pan and save: it now reads centre-relative.
5. **Spread and FX.** A Position fan from `-16` to `+16` fans the selection about the centre; a
   Circle in *Absolute* shows its centre as `0` at DMX 128 and its radius in steps.
6. **Aim.** *Aim…* still appears on a mover and lands on the point; `aim_fixtures` with
   `saveAsPalette` makes a palette whose press puts the heads back on the aim.

If a mover's centre of travel is not DMX 128, or a model's travel is not the same share for the same
value, promote it to a `FU-` item in `followups.md`.

15 minutes.

---

## `FU-MANUAL-VENUE-VISIT-R2-2`

**What it proves**: *a cue's children keep their uuids* — venue-visit R2.2, show-cue-editing plan
session 2 (P3, §3.4): every cue write reconciles its layers, FX, rows and hooks by natural key
and keeps the uuid of each one it keeps, so a one-value edit is one changed record in sync.

**Why it is here**: the tests export a seeded project before and after a `PATCH` and compare the
two trees. Nothing in review ran an edit through a real show's working tree and its sync status.

**Test**, on Sleeping Beauty, on a desk with push on (or a pull-only desk reading the status alone):

1. **Clean.** *Sync now* until the Sync tab says there is nothing to push.
2. **One value.** Change one value of Act 1 Q1 through the API — `PATCH
   /api/rest/projects/{id}/cues/{cueId}` with its `attributeAssignments`, one value changed.
3. **One record.** The sync status lists **one** changed record, the
   `cueAttributeAssignments/{uuid}.json` of that row, and the working tree's diff touches that one file.
4. **The inline editor too.** Change Q1's fade from its card or the cue table: one changed record,
   `cues/{uuid}.json`, and no child file.

---

## `FU-MANUAL-VENUE-VISIT-S6`

**What it proves**: *the desk can be put to bed and woken again* — venue-visit plan S6 (D9, D13, D14,
D18, D19): *Make rig safe* lamps off every lamped unit, waits the holds out, blacks out and shows
*Ready to switch off* on every window; anything that sends output clears it; *Undo* strikes the lamps
one at a time once each can restrike; and *Quit desk* stops the app without the launcher bringing it
back.

**Why it is here**: the tests run holds on a mock controller and move a clock past a restrike. The
MAC 250's restrike (8 minutes) and spacing (5 s) are its manual's; the Robe's (5 minutes, 5 s) are
estimates, and only a real lamp says whether a strike at that time takes. Whether jpackage's
`lighting7.exe` wrapper stays quiet when its launcher exits 0 is a Windows box's to say.

**Test**, on the hall's rig, two windows open (the desk and an iPad):

1. **Make rig safe.** With a look up, open the Grand Master panel and press *Make rig safe…* → *Make
   rig safe*. Both windows show the run, then *Lamps off, cooling — safe to power down in 5:00*
   counting down, then green *Ready to switch off — n lamps off, blacked out*. The MACs and the Robe
   douse; the LED heads go dark; a parked channel holds. Note whether each fixture's fan has stopped,
   or its manual says mains may be cut, by the end of the count; if not, lengthen its lamp-off
   `coolDownMs` (5 minutes on both, an estimate).
2. **It lasts only while true.** Move a dimmer in the programmer: both banners turn amber (*not ready
   — output has changed*), the rig stays black. *Undo* asks first.
3. **Undo inside the restrike.** Press *Undo* straight away: the banner counts each lamp down (*MAC 1
   in 7:42 — restrike*). Leave it: each strikes in turn, 5 s apart, and the blackout lifts after the
   last. Note whether the Robe's strike at 5 minutes takes; if not, lengthen its `restrikeMs`.
4. **A bulk strike over a selection.** Select two MACs, *Lamps* → *Lamp on — Selection*: one strikes,
   the other 5 s later. *Lamps* → *Lamp off — Whole rig*, then open a MAC's *Commands* menu: *Lamp on*
   says *Still cooling — restrike in …*.
5. **Quit** (Windows install). Make the rig safe again, then *Quit desk…* from the banner: the window
   says *The desk has quit*, the tray icon goes, Task Manager shows no `lighting7` or launcher
   process, and no error dialog appears. Start it from the Start menu: it comes back, not blacked out.
6. **Never remote.** Over remote access as an admin, the user menu has no *Quit desk*.

If a strike at its declared restrike does not take, or the wrapper complains on a clean exit, promote
it to a `FU-` item in `followups.md`.

20 minutes, plus the restrike and cool-down waits.

---

## `FU-MANUAL-S9-WHITES`

**What it proves**: *the blinder is a colour head* — venue-visit plan S9 (D8): each element takes any
colour as the nearest mix of its warm and cold whites, its level folded in, and reads back as the
colour the two whites make; the whites' temperatures are estimates, 3000 K and 6500 K, because no
manual for the unit gives them.

**Why it is here**: the tests pin the model against itself and a mock controller. Nothing has put the
mix in front of the real LEDs, so neither the estimated temperatures nor the claim that the mix looks
like the colour asked for has been seen.

**Test**, on the hall's rig with the blinder up:

1. **The whites.** Put element 1 on warm white alone and element 2 on cold white alone, at full, beside a
   tungsten profile at full and a daylight source if there is one. If the warm reads clearly warmer or
   cooler than about 3000 K, or the cold than about 6500 K, note the values that would match and set
   them on `China2CellLedBlinderFixture.WHITE_MIX`.
2. **A palette.** Press a red palette on the whole blinder: both elements go to warm white at full. A
   white palette: both whites on, the cold one at full. A blue one: cold alone.
3. **The element.** In the programmer, open an element's Colour: it offers Warmth and Level, not an RGB
   picker. Drag Warmth from end to end; the element moves warm to cold and the Stage view follows.
4. **The sliders.** Set an element's warm and cold sliders by hand: its Colour cell shows that mix's
   temperature, and the grand master still dims the blinder through its master dimmer alone.

## `FU-MANUAL-VENUE-VISIT-S5`

**What it proves**: *the grand master is a fader for the whole rig* — venue-visit plan S5 (D5, D12):
a 0–100 % level applied at transmit to every dimmer and UV channel and, on a head with no dimmer, to
its colour mix; a strobe channel is cut only at 0, and a park and a fixture command's hold pass
through untouched.

**Why it is here**: the tests drive a mock controller and a recorded MIDI device. Nothing in review
put the level on a wire, in front of a real dimmerless LED bar, or under a motor fader.

**Test**, on the hall's rig with the X-Touch attached:

1. **A look at full.** Bring up a state with a MAC 250 or Robe (dimmer), the Kam Liteobar or a
   lightstrip (no dimmer), and a Shehds wash (master dimmer over its zones), all well up, one head
   strobing slowly.
2. **Half.** Open the header's Grand Master panel and drag it to 50 %: every head looks half as bright, the LED bar included,
   and the strobe keeps its speed. On the Channels sheet the dimmers and the bar's RGB read halved;
   the Shehds' zones do not (its master dimmer does).
3. **Out.** Press *Out*: the rig is dark, the strobe stops, a parked channel holds its level. A
   lamp-off or reset run now still completes.
4. **The fader.** Bind an X-Touch fader to *GM fader*. Move the panel's fader: the motor follows. Move
   the X-Touch: the panel follows. Touch it, move the panel, let go: the motor catches up. With the
   panel shut, the header chip still reads the level.
5. **It stays.** Leave GM at 70 %, switch to another project and back, then restart the desk: 70 %
   each time. Another desk importing the project starts at 100 %.

If a dimmerless type is scaled wrongly (a colour wheel moving, a zone dimmed twice), promote it to
a `FU-` item in `followups.md`.

15 minutes.

---

## `FU-MANUAL-VENUE-VISIT-S2`

**What it proves**: *the sidebar keeps one shape, and that shape suits the screens the desk runs
on* — venue-visit plan S2 (D4): the live views no longer start on the 64px rail, so the one state
defaults open everywhere. Chris chose open over the rail on 2026-10-15, knowing that at a 768–943px
window it leaves the Programmer under 704px of width.

**Why it is here**: PR review drove a real Chromium at 1440×900 from the programmer to the lists and
back, and through immersive; no tablet or narrow desk window was ever in front of it.

**Test**, on the desk's own screens and an iPad in portrait:

1. **Fresh.** In a browser that has never opened the desk, open the Programmer: the sidebar is open.
   On the iPad the Programmer's grid has under 704px — usable, or not?
2. **Collapse once.** Collapse the sidebar there, then visit Fixtures, Show, the Prompt Book, Busk
   and Install Settings: the rail on every one.
3. **Immersive.** On Busk, expand over the app and come back: the sidebar returns collapsed.
4. **An upgraded desk.** On the desk's own browser (which held the old two preferences), the
   sidebar comes up as the lists had it.

If step 1 reads wrong on the iPad, the call is between defaulting to the rail and auto-collapsing
below ~944px; promote it to a `FU-` item in `followups.md`.

10 minutes.

---

## `FU-MANUAL-SENTRY-RELEASE`

**What it proves**: *a release build is readable in Sentry and silent until asked* — Sentry plan D1
and D14 (`docs/observability-engineering.md` §"Release and source maps"): the release workflow
uploads the browser's source maps and sets the release's commits from inside `packageWindows`, the
MSI carries no `.map`, and a `RELEASE` install reports nothing until an admin opts in.

**Why it is here**: every Sentry session was checked on the dev desk, which is a `DEV` build that
reports by default and has no source-map upload. No release has been built since session 4 put the
upload in `windows-build.yml`, and the plugin fails the build on an upload or set-commits error.

**Before**: the `SENTRY_AUTH_TOKEN` repository secret is set, and the GitHub integration is
connected to the `lighting7` org in Sentry (set-commits needs it).

**Test**, on the first release:

1. **The build.** `windows-build.yml` goes green. In Sentry, the release `lighting7@<version>+<sha>`
   exists under `lighting7-react` with its commits listed, and Settings › Source Maps shows an
   artifact bundle for it.
2. **No maps shipped.** Unpack the MSI (or the installed `lighting7.jar`): no `*.map` under
   `static/`.
3. **Off by default.** Install on a clean Windows machine and use the desk for a few minutes:
   nothing arrives in either Sentry project. Install settings shows *Send diagnostics* off, and an
   operator cannot change it.
4. **On.** As an admin, turn it on. A desk run appears under `lighting7-kotlin`'s release health, and
   *Report a problem…* in the user menu sends a feedback with its replay. The release's first
   browser issue, whenever one comes, names the original source files rather than the bundle's.
5. **Offline.** Unplug the network, send another *Report a problem…*, plug it back in: it arrives
   (the desk's spool forwards it).

Where something fails, promote it to a `FU-` item in `followups.md`.

20 minutes, plus the build.

---

## `FU-MANUAL-SCRIM-S1`

**What it proves**: *a cloth's painting goes where its show goes* — scrim plan session 1
(`2729120d`): the images live in a per-machine store and travel as raw bytes at `sceneImages/` in a
show's repo (`formatVersion` 23), and a clone fills the new project's store through the importer.

**Why it is here**: the plan's §9 check for session 1
([`scrim-plan.md`](completed/scrim-plan.md) §9). PR #95 checked the element sheet in Chromium
against the running desk — upload, thumbnails, the aspect hint — and `ProjectRoundTripTest` carries
the fixture's images byte for byte; a second desk pulling the repo was never run.

**Test**, in a throwaway show with a repo attached:

1. **Paint.** On a drape, upload a PNG with transparency as the front paint and a JPEG as the back;
   on a flat, a front paint. The thumbnails show and the aspect hint reads right; *Transparent pixels
   cut holes* shows for the PNG.
2. **Sync.** *Sync now*. The repo has `sceneImages/` with exactly the three images, named by hash.
3. **A second desk.** On another desk (a cloud session from `scripts/cloud-session.sh` will do),
   import the repo: the element sheet shows the same thumbnails and the Stage view draws the cloths
   painted.
4. **Clone.** Clone the show on the first desk: the clone's cloths are painted.
5. **MCP.** From Claude, `upload_scene_image` a PNG and `set_scene` it onto a flat; `render_view`
   shows it painted.

Where something fails, promote it to a `FU-` item in `followups.md`.

20 minutes.

---

## `FU-MANUAL-VENUE-PARKS`

**What it proves**: *a hall's parks are the hall's, and a show's word on one is its own* — venue parks
(`docs/fixtures-engineering.md` §"Venue parks"): a park in a venue's draft reaches a show only through a
published version it is on, a show's re-park and release never touch the venue, and every transition
takes a parked channel from its old value to its new one without a frame at zero.

**Why it is here**: `VenueParksTest` asserts the layering, the hold and the no-zero switch on mock
controllers; a hard-powered fixture on a real dimmer is the rig's.

**It runs on a trial venue, never the Commemoration Hall** — a publish is a version every show sees.

1. **Park on the venue.** Open the trial venue as an admin; on the Channels page park the house-light
   dimmer at a safe level. As an operator the park is refused (*Only an admin can change a venue's
   parks*). Publish: History lists the park as an output change.
2. **Take it.** A show pinned before the publish opens held, the dimmer at its park through the hold;
   Update it. Open a second show on the same venue and switch between the two: the dimmer never dips.
3. **Re-park and release.** In one show park the dimmer at another level (the card's badge reads *P*,
   the hover *over the venue's*), then unpark it: it goes back to the venue's level. Unpark the venue's
   park (*Release for this show*): the dimmer holds where it was and the card shows the dashed release
   mark; *Restore the venue's park* takes it back. The venue's draft and the other show are untouched.

## `FU-MANUAL-VENUE-S7`

**What it proves**: *a second show in the hall starts from the Projects page, and a show can leave
its venue without its output moving* — venue plan session 7 (`174e5a1`): the Venues row, Create's
venue picker and stalls preset (D6), *Replace from preset*, and Detach (D9), which writes the
effective rig at the pin into the show's own rows with every uuid kept.

**Why it is here**: the plan's §9 check for session 7
([`venue-plan.md`](completed/venue-plan.md) §9). PR #110 drove the API and the UI with Playwright
against a seeded desk at 1280 px and 390 px, and `VenueDetachTest` loads a detached show and finds
the same fixtures; the hall's own stalls and a detached show's light on the rig are the desk's. Run
it after [`FU-MANUAL-VENUE-S4`](#fu-manual-venue-s4), on the real hall.

**Test**, on the desk, signed in as an admin, after the real extraction:

1. **The Projects page.** The Venues row carries the Commemoration Hall's card (its installed
   version, patches, universes, the shows on it); project 9's card wears the venue badge.
2. **Create the panto.** *Create Project*, venue *Commemoration Hall* (the picker names the installed
   version), stalls preset the hall's stalls layout. Open it: the Stage view draws the hall's rig,
   the Fixed balcony and the panto's own copy of the stalls; Project Settings › Stage lists that copy
   as the show's.
3. **Replace from preset.** Save a seat view in the panto's stalls, then *Replace from preset* on
   Project Settings › Stage: the stalls are a fresh copy and the seat view still sits in it.
4. **Detach a copy.** Clone project 9 and choose *Detach from venue…* on the clone's card (the
   confirm says how far behind it is, if it is). Make the clone current: on the DMX sheet and the nodes, every
   channel it drives is the channel project 9 drives, at the same level, for the same cue — a GO
   through the first few cues of a stack is enough. The Patch list shows every fixture as *This
   show*, the venue chip is gone, and the hall's History still lists project 9 but not the clone.
5. **Clean up.** Make project 9 current again (a card's *Delete* is disabled on the current
   project), then delete the clone and, if wanted, the panto.

Where something fails, promote it to a `FU-` item in `followups.md`.

20 minutes.

---

## `FU-MANUAL-VENUE-S6`

**What it proves**: *a show the hall has moved on from cannot drive the new patch by accident* —
venue plan session 6 (`c7fe1e7`): behind is judged per show, a show behind on output opens held
(`dmx/OutputHold.kt`, every controller sending zero — since the park-safety change, on every channel
but a parked one), *Run against* lifts the hold for
this desk run with the installed version's trigger and command channels kept idle, and Update moves
the pin and clears the hold.

**Why it is here**: the plan's §9 check for session 6
([`venue-plan.md`](completed/venue-plan.md) §9). PR #109 drove the held banner → *Run against* →
review → Update in Chromium, and `OutputHoldTest` / `VenueHoldTest` assert zeros on the wire with a
park standing through them and the reserved trigger channel idle — but a real node's output and the Twin Shot's channels
are the rig's.

**It runs on a trial venue, never the Commemoration Hall.** Its re-patch is a published version, and
versions are permanent: on the real hall it would leave project 9 opening held, and with the hall's
repo attached push the test as a tag. So it uses the trial [`FU-MANUAL-VENUE-S3`](#fu-manual-venue-s3)
step 1 makes — a standalone copy of project 9 (before the real extraction a clone, after it a clone
taken through *Detach from venue…*) extracted into *Trial hall*, with no repo attached — and one trial
serves this check and [`FU-MANUAL-VENUE-S5`](#fu-manual-venue-s5) run back to back.

**Test**, on the desk as an admin, with that trial in place, the DMX sheet open and **no tubes loaded
in the cannon**:

1. **Publish a re-patch.** In *Trial hall*'s draft, re-address one dimmer and the Twin Shot, and
   publish. History's diff names both as output changes.
2. **Open the older show.** Make the trial copy of project 9 current: it opens held. The banner says
   so, the header chip reads *Blind · venue*, and every channel on every node reads zero — park one
   channel at full: it goes out at full on the wire (a park gets through the hold). The Stage view still draws the show, and a GO moves the drawing but
   not the rig. Arm and fire are refused (`VENUE_HOLD`).
3. **Run against.** *Run against vN…* lists the moved addresses; confirm. The rig plays the show on its
   **old** patch (the dimmer at its old address), and the cannon's channels at the installed
   version's addresses stay idle on the DMX sheet whatever a cue does; arm and fire are still refused.
4. **Update.** *Review update* on the banner (or *Update venue to vN…* on the show's card): the
   review lists the re-addressed dimmer under the hall's changes. Update: the hold is gone, the
   dimmer answers at its new address, and the card's version matches the installed one.
5. **Clean up.** Make project 9 current (a card's *Delete* is disabled on the current project), then
   delete the trial's shows and *Trial hall* — it refuses with `VENUE_IN_USE` while a show pins it.

Where something fails, promote it to a `FU-` item in `followups.md`.

20 minutes.

---

## `FU-MANUAL-VENUE-S5`

**What it proves**: *a show makes a venue patch's facets its own without touching the hall* — venue
plan session 5 (`45afbef`): Address, Position, Focus and Media overrides (`show_overrides`), each
whole, laid over the pinned version by `RigScope.effective`, with drift when the hall later moves
the same facet.

**Why it is here**: the plan's §9 check for session 5
([`venue-plan.md`](completed/venue-plan.md) §9). PR #108 checked the facet cards, the chips and
*Keep mine* / *Take venue's* in headless Chromium on a seeded desk; that the venue's draft and every
other show on it stay untouched is the desk's. One correction to §9's wording: drift needs the venue
to change a facet the **show** overrides, so the panto's re-gel and the venue's must be on the same
unit's Media (step 4), not the venue re-gelling the mover the panto only moved.

**It runs on a trial venue, never the Commemoration Hall**, for
[`FU-MANUAL-VENUE-S6`](#fu-manual-venue-s6)'s reason: step 4 publishes a version, and versions are
permanent. The panto's own facets on the real hall are show work, not this check.

**Test**, on the desk as an admin:

1. **The trial.** [`FU-MANUAL-VENUE-S3`](#fu-manual-venue-s3) step 1's trial — a standalone copy of
   project 9 extracted into *Trial hall*, no repo attached — plus *Create Project* on *Trial hall*,
   named *Trial panto*. One trial serves this check and S6.
2. **Position.** In *Trial panto*, open a mover's sheet and switch Position to *This show*; hang it on
   a boom. The Patch list's chip lights. *Trial hall*'s draft count is unchanged, and the trial copy of
   project 9 still draws the mover where it was.
3. **Media.** In *Trial panto*, switch a generic's Media to *This show* and fit a different gel.
4. **Drift.** In *Trial hall*'s draft, re-gel that generic differently and publish. Open *Trial
   panto*: it is behind on drawing only (a banner, output live). *Review update* on the banner (or
   *Update venue to vN…* on its card), then Update: the generic's Media chip is amber with the drift
   note. *Keep mine* clears the note and the panto's gel stays; *Revert to venue* then puts the
   hall's gel back and the chip goes out.
5. **Clean up**, unless S6 follows: as [`FU-MANUAL-VENUE-S6`](#fu-manual-venue-s6) step 5.

Where something fails, promote it to a `FU-` item in `followups.md`.

20 minutes.

---

## `FU-MANUAL-VENUE-S4`

**What it proves**: *the Commemoration Hall leaves project 9 and travels as its own repo* — venue plan
session 4 (`39459ee`): `formatVersion` 24, the venue repo of tagged versions (`sync/VenueRepoSync.kt`),
`VENUE_MISSING` for a show whose pinned version a desk lacks, and `scripts/cloud-session.sh`
importing venue repos before the shows that pin them.

**Why it is here**: the plan's §9 check for session 4 ([`venue-plan.md`](completed/venue-plan.md) §9,
§6's P6). PR #107's live check published v1–v3 through a **bare** repo on a container desk: a second
desk's v4 made Publish answer `VENUE_VERSION_TAKEN`, a pull-only desk refused Publish, and
`VENUE_MISSING` answered for an absent version and for an absent venue. The hall's real GitHub repo,
the real extraction and a cloud session importing them are open. PR #107's description
carries the step-by-step runbook this follows. Run it after
[`FU-MANUAL-VENUE-S1`](#fu-manual-venue-s1) and [`FU-MANUAL-VENUE-S3`](#fu-manual-venue-s3).

**Test**, on the desk, as an admin:

1. **Before extracting.** Every desk that syncs project 9 runs this build (it will push v24 archives,
   which a v23 desk refuses). Make the balcony seating Fixed — the element form offers *Block* only in
   a venue, so set `params.block` to `FIXED` through `set_scene` or the element `PUT`; the stalls stay
   Preset. Make [`FU-MANUAL-STAGE-HALL-DATA`](#fu-manual-stage-hall-data)'s data fixes now if they are
   still open: after the extract they are venue edits, made in the draft and published.
2. **Extract.** *Extract a venue…* from project 9's menu, named *Commemoration Hall*; read the dry
   run's list, then extract. Project 9's card wears the badge; its output is unchanged on the nodes
   (as in [`FU-MANUAL-VENUE-S3`](#fu-manual-venue-s3) step 2).
3. **The repo.** Create the hall's repo (e.g. `cjcormack/lighting7-commemoration-hall`), attach it on
   the venue's Sync tab and *Sync now*: GitHub shows tag `v1` and `venueVersion.json`. Make a small
   drawing change in the draft and publish v2: the repo gains `v2: <note>` and tag `v2`. Sync project
   9 as usual; its `project.json` names `venueUuid`, `venueVersion` and the repo.
4. **A cloud session.** Start one with both repos attached and run `scripts/cloud-session.sh` with the
   show's repo named first and the hall's second: the script imports the hall first, then project 9,
   and project 9 loads the hall's rig at its pin. Importing the show alone on a fresh desk answers
   `VENUE_MISSING`, naming the hall and its repo.

Where something fails, promote it to a `FU-` item in `followups.md`.

45 minutes.

---

## `FU-MANUAL-VENUE-S3`

**What it proves**: *Extract moves the hall's rig into a venue without moving a single channel* —
venue plan session 3 (`59b2263`): `venue/VenueExtract.kt` moves the rig with every uuid kept, publishes
v1 and pins the show; the effective rig is the show's own rows plus the pinned version's, less its
hides; keys and names are one namespace.

**Why it is here**: the plan's §9 check for session 3 ([`venue-plan.md`](completed/venue-plan.md) §9,
P6: on a clone first). PR #106 extracted a seeded show into a *Commemoration Hall* in Chromium and with
curl — the hide and its return, `KEY_TAKEN_BY_VENUE` and `VENUE_OWNED` were seen there — and its
test compares the loaded rig before and after Extract; output on the real nodes from project 9's rig
is the desk's. Session 7 added the UI, so this no longer needs `/openapi`. Run it before
[`FU-MANUAL-VENUE-S4`](#fu-manual-venue-s4)'s real extraction.

**Test**, on the desk, as an admin (project 9 is *The Commemoration Hall* — see
[`FU-MANUAL-VENUE-S1`](#fu-manual-venue-s1)):

1. **Extract a clone.** Clone project 9; on the clone's card, *Extract a venue…* named *Trial hall*.
   Read the dry run (universes, patches, riggings, the seating it moves or copies), then extract.
2. **Same output.** With project 9 current, note every channel on every node for its base look and two
   or three cues; switch to the clone and GO the same cues: the same channels, at the same levels, on
   the same nodes.
3. **Hide.** In the clone's Patch list, open a venue dimmer's sheet and press *Hide in this show*: it
   leaves the rig and the Stage view; *Show in this show*, on its row in the hidden list under the
   Patch list, brings it back.
4. **Key clash.** Patch a fixture of the clone's own on a venue universe; give it a venue fixture's
   key: refused (`KEY_TAKEN_BY_VENUE`). Hide that venue fixture and the key is allowed.
5. **Clean up**, unless [`FU-MANUAL-VENUE-S5`](#fu-manual-venue-s5) or
   [`FU-MANUAL-VENUE-S6`](#fu-manual-venue-s6) follows on this trial. Make project 9 current (a
   card's *Delete* is disabled on the current project), delete the clone, then the trial venue
   (refused with `VENUE_IN_USE` while the clone pins it).

Where something fails, promote it to a `FU-` item in `followups.md`.

30 minutes.

---

## `FU-MANUAL-VENUE-S1`

**What it proves**: *the rig scope changed nothing for a standalone show* — venue plan session 1
(`a5f289b`) moved every project-scoped rig query (78 sites) behind `RigScope` and registered the
twelve links into venue-ownable tables in `VenueLinks`, as a pure refactor.

**Why it is here**: the plan's §9 check for session 1 ([`venue-plan.md`](completed/venue-plan.md) §9).
`RigScopeEquivalenceTest` proves the queries equal across `RichProjectFixture`; project 9 itself was
never run. Run it **before** [`FU-MANUAL-VENUE-S3`](#fu-manual-venue-s3) and
[`FU-MANUAL-VENUE-S4`](#fu-manual-venue-s4), while project 9 is still standalone.

The plan and its design record call the hall project 9 (*The Commemoration Hall*); several optics
entries below run "in project 15". Go by the name on the desk.

**Test**, on the desk with project 9 current:

1. **Loads.** The Patch list, the Stage view and `describe_rig` list every fixture, rigging, region and
   seating block they did; the nodes carry the same base look.
2. **Patches.** Add a fixture, move one to another rigging, delete the one added: each lands where it
   says, and a clashing key or head number is refused as before.
3. **Focuses.** *Aim at point* and *Focus here* on a Revolution behave as before.
4. **Syncs.** *Sync now* on project 9 pushes and pulls cleanly, with no changes it did not make.

Where something fails, promote it to a `FU-` item in `followups.md`.

15 minutes.

---

## `FU-MANUAL-SCRIM-ESTIMATES`

**What it proves**: *a gauze, a cut cloth and a day/night cloth look on the desk as they do on a
stage*, at the values the scrim plan's session 6 kept — sharkstooth `r` 0.30, bobbinet 0.15
(`SCRIM_THREAD_SHARE`), the threads' wrap 0.45 (`SCRIM_THREAD_WRAP`) and glow 0.18
(`SCRIM_THREAD_GLOW`), muslin's τ 0.45 (`MUSLIN_TRANSMITTANCE`) — and that the seat hint (D13) says
what the eye sees.

**Why it is here**: session 6 judged every one of them in `render_view` captures and a headless
browser, both on SwiftShader, in a cloud container with no GPU, no Safari and no iPad. The values were
kept because nothing there read wrong (`frontend/docs/stage-vis-engineering.md` §"Painted cloths",
the last bullet, says what each capture showed); a real GPU's blending and the desk's own exposure
are what a designer will look at, and they were never seen.

**Test**, in the Stage view on the operator's Mac (Safari, then Chrome) and on the iPad, Haze on. The
harness scenes' lanterns are on universe 1 and need a patch on that universe; write the channels on
the DMX sheet. Each scene replaces the project's scene in that window only and writes nothing to it
but its paint images, which the desk prunes after 7 days.

1. **The nets** — `/projects/<id>/stage?profileHarness=scrim`, sharkstooth stage right, bobbinet
   stage left. Channel 43 alone (a light grazing each gauze from its wing): both gauzes read as lit
   cloth and the doorways behind stay dark. 43 out, 42 in (the set's top light): the gauzes all but
   vanish, the bobbinet more than the sharkstooth. 41 alone (a flat front wash): the doorways read
   through both, through a veil. Orbit to the side of the house: the sharkstooth thickens to a veil
   well before the bobbinet does. 44 alone (a low light on each gauze's back): a soft glow, dimmer than
   43 makes. If a gauze reads too open or too dense, `r` is the value to move; too dull under 43, the
   wrap; too bright or too dark under 44, the glow.
2. **The cut cloth** — `?profileHarness=cutcloth`, 42 at full: shafts through the leaves' holes in
   the haze, stopping at the leaves; 41 alone: the leaves painted, their holes' shadows on the black
   behind.
3. **The day/night cloth** — `?profileHarness=daynight`, 41 alone: the day. 41 out, 42 at about 90:
   the night — the windows, a crescent moon and the stars, each tinted by the day's paint there (the
   moon warm, the stars blue). If the night is too faint or too bright against the day at the same
   level, τ is the value to move.
4. **The seat hint** — in a project with a sharkstooth drape about 10 m wide a metre upstage of the
   setting line and a seating block a few metres downstage, save a seat view at the end of the front
   row and one in the middle a few rows back. Open the viewpoint picker: the end seat's row says *<the
   gauze> reads near-solid from <seat> (open n %)*, the centre seat's says nothing. Sit in each: the
   caption says the same. Hide the gauze from its scenery popover: the hint goes.

Where something reads wrong, change the value with its GLSL twin and test (`scrimOpen.ts`,
`seeThrough.ts`), or promote it to a `FU-` item in `followups.md`.

30 minutes.

---

## `FU-MANUAL-FIXTURE-FX-SHEETS`

**What it proves**: *the fixture sheet answers Chris's six problems on the rig* — a row says who
drives it and what is held back underneath, × lets the value go, a typed value lands, an FX added
over a set position orbits it and is edited live, a head pick and a group's *All* write what they
say, the busk view's pad FX carry *edited* and Update palette, and a phone gets the sheet.

**Why it is here**: the fixture-fx-sheets plan's six sessions were driven in a browser
(`docs/plans/completed/fixture-fx-sheets-plan.md` §9 lists these five checks, one per session that changed
what an operator sees), but each needs real heads moving — an orbit around a set position, a Pulse
running in phase after ×, four pixels of a bar changing alone — and the last a real iPhone: Safari's
toolbar, the home indicator and the keyboard over the bottom sheet are the device's own. Session 6's
browser run (iPhone 13 emulation, 390×844 and 844×390) proved the tap, the three heights, the peek,
the tray's place, the landscape side form and the keyboard's bite against an emulated
`visualViewport`; the inset itself is 0 in an emulator.

**Test**, on the rig with Spot 3 (a mover), the 12-pixel bar, *Front wash*, a cue with a Pulse on a
dimmer, a position palette pad and a Circle FX-palette pad:

1. **Session 2 — the sheet.** Set Spot 3's position on the sheet: the row reads *Programmer*. Fire the
   cue with the Pulse and set that dimmer by hand: the row carries the amber dot, the chip's stack
   names the Pulse as held back, and × lets it run, in phase.
2. **Session 3 — the tray and the live editor.** Set a position, then add a Circle from the tray: it
   starts on the tap and orbits the set position. Drag its pan size: the rig follows with no restart.
   Revert snaps back.
3. **Session 4 — heads and groups.** Pick heads 1–4 of the 12-pixel bar and set a colour: only those
   four change. On *Front wash*'s *All*, Record writes a group row.
4. **Session 5 — the Busk and Programmer views.** Press the Circle pad after the position pad: it
   orbits. In the busk FX tab, widen it: *edited*. Press the pad off and on: the palette's size
   returns. Widen again and choose Update palette: the next press keeps it.
5. **Session 6 — the phone.** On an iPhone, tap a fixture in the Stage view: the bottom sheet opens at
   half with the tray above the home indicator. Drag the grabber to full and down to the peek (header
   and tray); tap another fixture through the peek and the sheet moves onto it; tap empty stage and it
   closes. Type a dimmer value: the sheet clears the keyboard and the page does not zoom. Turn the
   phone: the right-hand sheet. On the Mac, a card's ⤢ opens its pop-up and a group card's the group
   sheet.

Where something fails, promote it to a `FU-` item in `followups.md`.

30 minutes.

---

## `FU-MANUAL-SCENERY-DEVICES`

**What it proves**: *scenery is reachable and correct on every device the show is run from* — the
programmer's hands on a piece, Record, Include and Update, the Stage popover, the cue table's
Scenery column and the Prompt Book's margin glyph, its hover and an open card's *Scenery…* — with a
finger on an iPhone and an iPad as well as a pointer on the desk.

**Why it is here**: the scenery-programmer plan's five sessions were each driven in a browser at desk
(1440×900), iPad (1024×768) and phone (393×852) sizes (`docs/plans/completed/scenery-programmer-plan.md` §9), but
a resized desktop browser is not a device: Safari's toolbar eating the viewport, a finger's slop on
the `SceneryControl` slider, the bottom sheet over the on-screen keyboard while a time is typed, a tap
on the book's 12px glyph, and two devices editing one cue at once are the devices' own. Chris's
condition on the design was iPhone, iPad and desktop taken into account (D17).

**Test**, on the rig in a project with a drawn tab and a flown piece (*House tabs*, *Moon*, each with a
`travelS`), a stack *Act 1* of a few cues, a Prompt Book with anchors, the desk at the Mac and an iPad
and an iPhone signed in to it:

1. **Programmer, desk**: the programmer's Scenery table moves the tabs and flies the moon; Blind holds a move
   and the Stage view's Programmer source draws it staged; leaving Blind lands it; Clear flies it home.
2. **Programmer, iPad and iPhone**: the Scenery table reaches the same list; a row's sliders open as
   a popover on the iPad and a bottom sheet with finger-sized rows on the iPhone; drag the moon's slider by finger — it moves on the stage as it goes and lands on release.
3. **Record and Update**: fly the moon in, Record into a cue (*Record scenery too* ticked); Include it,
   move the tabs, Update; the Show view's cue card shows both rows, and in the Prompt Book the cue's
   margin glyph's hover lists both.
4. **Stage popover**: on the iPad, tap the moon in Orbit and Front — the popover opens beside it, and a
   finger pan orbits rather than opening it; on the iPhone it is a bottom sheet.
5. **Cue table, iPad**: Show → *Act 1* → Table, unlocked: the Scenery column reads each cue's changes
   (*House tabs → closed · 4 s*); tap a cue's cell and change its scenery in the popover, a time typed
   into the time field; the cell reads the change. Lock the show and tap again — it asks to unlock.
   *Stack settings…* opens the stack form with its set.
6. **Prompt Book, iPad (drawer)**: the `Blinds` glyph sits beside each marker whose cue moves scenery;
   tap it — the drawer slides in with that cue's card open. The rail carries no scenery: no line on
   the card, no *On GO* line, no dot on the *Cues* toggle. Start the show at a cue before one that
   moves scenery; GO, and the moves happen as step 5's Scenery column names them. Unlocked, the open
   card's *Scenery…* edits in place, and the glyph follows the edit within a second (it goes when the
   cue no longer moves anything).
7. **Prompt Book, desk and iPhone**: at the desk, hovering a glyph lists its cue's changes (*Scenery
   on GO: …*) and the docked rail shows no scenery; the iPhone's drawer as the iPad's, the glyph
   tappable by finger.
8. **Two devices**: edit Q2's scenery on the iPad's cue table while the desk shows the book — Q2's
   glyph and its hover on the desk update without a reload.

Where something fails, promote it to a `FU-` item in `followups.md`.

45 minutes.

---

## `FU-MANUAL-STAGE-LIGHT-BUDGET`

**What it proves**: *the room, lit, runs at a frame rate on the desk's own hardware*. Session 3 of
[`stage-view-plan.md`](completed/stage-view-plan.md) put every surface on one receiver shader that loops over
the live lights (cost: pixels × lights, capped by the **Light budget** on the View popover's Performance tab, default 64), and
gave the raymarched haze a governor that gives up march steps when a continuous run averages over
28 ms a frame (back up under 19 ms for 3 s). The plan's §10 fixed the rule and left the numbers to
be measured in Safari on the operator's Mac and an iPad.

**Why it is here**: the session could only measure Chromium on a software renderer (SwiftShader, no
GPU), which prices every pixel on the CPU and so says nothing about the budget's real cost. What it
did measure, on the Commemoration Hall built from `set_scene`'s `proscenium-hall` template plus a
set, at 1440×900 and DPR 1.5, orbiting continuously, the programmer in Blind with every dimmer at
full and the vis source on Output + Programmer (32 of 32 lights packed and lit):

| Chromium · SwiftShader | median frame | p95 |
|---|---|---|
| rig dark (0 lights) | 300 ms | 400 ms |
| whole rig lit, haze on | 683–750 ms | 0.97–1.22 s |
| whole rig lit, haze off | 717 ms | 1.18 s |

So on that renderer the lit surfaces cost ~400 ms a frame and the haze nothing measurable; the
governor stepped down to its last tier (it had first read every such frame as a pause — fixed in the
session, a gap now counts up to a second). None of these numbers is a GPU's.

**Test**: the hall scene (or the show's real one), the Stage view full screen on the desk Mac in
**Safari**, then the iPad, with the rig lit in Blind (never live output) and the source on Output +
Programmer. Turn on **Frame rate on the canvas** on the View popover's Performance tab: the chip in
the canvas's corner reads fps and ms a frame while the canvas draws, amber past the governor's 28 ms,
and the tab's live block reads the lights packed of lit and the haze tier (*full* at tier 0). That
replaces reading `data-lights` and `data-haze-tier` in the Web Inspector, which the container still
carries. The readout counts frames drawn, not GPU time, so Safari's Timelines → Rendering Frames
stays the cross-check if a number looks wrong.

1. Orbit continuously for ten seconds at each light budget, 32 · 64 · 128 · 256: note the readout's
   fps and ms, and whether Performance's Haze line leaves *full*.
2. Sit in *Row F centre* and repeat at the default budget: the seated view is most of the screen in
   lit surfaces.
3. Turn **Haze** off on the View tab and orbit again: the difference is the volume's cost.
4. Record the numbers here and, if the default budget or the governor's 28 / 19 ms thresholds
   (`scene/hazeGovernor.ts`) should move, move them in the same commit.

**Since session 6 every beam in the air is raymarched** (the cone shell an open beam used to be is
gone), so the haze's share of the frame is now every lit beam's, not only a gobo beam's — step 3
matters more than it did, and so does the governor's march size (12 steps, 8 above DPR 1;
`washConfig.ts`'s `VOLUMETRIC_STEPS`). The one measurement so far is the desktop app's Chromium pane on
the desk Mac with a GPU (not Safari), the Commemoration Hall at a full look with haze on, 58 of 58
lights packed, a 1606 × 2236 px canvas: an orbit drag at a 17–21 ms median frame, the governor at
tier 0 throughout. Safari and the iPad are still owed.

**Since fixture-optics session 4 gobos land on surfaces** too: every gobo light reads the gobo atlas
on every lit pixel it reaches, two layers for the Robe. On SwiftShader (Chromium, 2200 × 1500, haze
off, three gobo heads with pools over most of the canvas, one spinning) that was +8 % of a frame
against the same rig with the surface gobos off, and the frame change under it +2–3 % against
`main` — no reason to narrow it by default, and still no GPU's number. So:

5. With a gobo in every head that has one (the show's real gobos, or the MAC 250's and the Robe's) and
   one spinning, orbit at the default budget with Performance's **Gobos on surfaces** on *Every gobo
   light*, then on *Selected heads* with nothing selected: the difference is the gobo pass. If
   the budget runs short with it on, make *Selected heads* the default (`DEFAULT_GOBO_SURFACES`
   in `scene/sceneView.ts`) in the same commit, and say so here.

**Since stage-light session 3 boxes cast shadows on surfaces**: every lit fragment tests the segment
to its lamp against the light's list of colliders, capped per machine by **Box
shadows** on Performance (*64 a light*, the default; *16 a light*; *Off*; `scene/sceneView.ts`), and a
light that reaches more falls back to its landing planes. The Commemoration Hall packs 61 colliders;
its advance-bar spots carry 11 and 8, its balcony spot 49. The occlusion bench
(`/occlusion-bench.html` on the dev server, `frontend/src/components/stage3d/occlusionBench.ts`): one
wall under twelve lights at 1024 × 640, every pixel lit by every light, each list entry either
skipped on its bounding sphere or run through the box test (`?pass=1`), ms a frame:

| renderer | planes | list 16 skipped / tested | list 64 skipped / tested | an entry, skipped / tested |
|---|---|---|---|---|
| desk Mac, Chromium (ANGLE Metal, M3 Pro) | 0.97 | 2.68 / 5.36 | 7.7 / 18.5 | +0.106 / +0.27 |
| desk Mac, Safari (2026-10-06) | 0.9 | 2.6 / 5.3 | 7.5 / 18.2 | +0.10 / +0.27 |
| iPad, Safari (2026-10-06) | 5.1–5.4 | 15.3 / 34.9 | 46.7 / 123.8 | +0.65 / +1.86 |

SwiftShader was not measured: the agent's sandbox refuses Chromium's Mach ports. The iPad pays six
to seven times what the Mac does, which is why the cap is a setting rather than a constant. Still
owed:

6. In the hall at a full look (Blind), on the iPad, orbit at the default budget with **Box shadows**
   on each of its three settings, and note the frame rate on each. Set the iPad to the highest that
   holds, and if a default other than *Up to 64* should follow (`DEFAULT_BOX_SHADOWS`), change it in
   the same commit and say so here.

**Since stage-light session 4 a finish has lobes** — Oren–Nayar on matte finishes, a Charlie sheen on
velour, GGX on floors and paint — each per light per lit pixel, compiled in only where a finish
carries it. The occlusion bench times them on the same wall with every list empty, so only the finish
changes (`lobeCost` in its answer, ms a frame over plain Lambert; `?only=lobes` skips the box runs):

| renderer | Lambert | Oren–Nayar | sheen | GGX | velour (ON + sheen) | paint (ON + GGX) |
|---|---|---|---|---|---|---|
| desk Mac, Chromium (ANGLE Metal, M3 Pro; 2026-10-06, 60 frames) | 0.95 | +0.04 | +0.09 | +0.08 | +0.11 | +0.12 |
| iPad, Safari (2026-10-06, 60 frames) | 5.22 | +0.30 | +0.83 | +1.15 | +1.12 | +1.30 |

So on the Mac a two-lobe finish costs about one *skipped* box entry (+0.106), and on the iPad about
two (+0.65 each): under the three that would call for a per-browser fallback, so there is none. The
iPad pays about ten times the Mac per lobe where it pays five and a half for the Lambert frame; GGX
is its dearest lobe. If a fallback is ever wanted, the precedent is *Box shadows* in
`scene/sceneView.ts`, and the cheap one is Lambert for every finish. Still owed:

7. In Safari on the desk Mac, open `/occlusion-bench.html?only=lobes&frames=60` and add its
   `msPerFrame.lambert` and five `lobeCost` values to the table above.

**Since scrim plan session 3 the box test answers a share** — a net passes `open(θ)`, a cut cloth its
holes — through a third collider texel and a mask atlas (`frontend/docs/stage-vis-engineering.md`
§"Light lands through one surface shader"). On SwiftShader, `main` against the branch at 512 × 320
with twelve lights, an entry skipped on its sphere went from +14.5 to +24.5 ms a frame and one tested
from +21.8 to +32.1, because SwiftShader runs every branch's code masked; a GPU should pay the old
price for a box the segment misses. So:

8. On the desk Mac (Chromium and Safari) and the iPad, run `/occlusion-bench.html` and
   `?pass=1` again and add the rows to the table above beside the old ones, and once more with
   `?pass=1&scrims=1` (every entry a net the segment crosses). If the iPad's skipped entry has
   moved materially from +0.65, say so here, and whether *Box shadows*' default should follow.

**Since scrim plan session 5 the haze splits at a cloth**: the march keeps the eye's and the beam's
share of up to eight transmitting planes, gauzes and cut cloths, nearest the eye first
(`frontend/docs/stage-vis-engineering.md` §"The haze splits at a cloth"). On SwiftShader the haze's
own share of a frame rose from 47–115 ms to 195–465, and a scene with no cloth pays about 80 ms for
the code being in the program (the table under §"Budget" there) — a software renderer's price for
code it runs masked, which a GPU should not pay. The session's scene was two back lights 12 m
upstage, one through a sharkstooth gauze and one through a cut cloth 6 m upstage, with six full-width
gauzes added in their path for eight planes; build one like it in Blind (or the show's own gauzes).
So:

9. On the desk Mac in **Safari**, then the iPad, orbit continuously for ten seconds in each of: no
   cloth, one gauze in the beams, and eight transmitting cloths every beam crosses, with Haze on and
   then off, noting fps, ms and Performance's Haze tier for each — and the same no-cloth scene on
   `main` as it stood before session 5 (`5cea1e4`), so the no-cloth cost is measured on a GPU. If the
   iPad cannot hold a frame at the governor's last tier with eight crossed, lower `MAX_HAZE_PLANES`
   (`scene/hazePlanes.ts`) to 4 in the same commit — the list shrinks before the visuals do — and say
   so here. While there, look through the gauze square on and from the side of the house: the back
   light's haze behind it reads at about half square on and dimmer from the side, and shafts cross a
   cut cloth's holes and stop at its cloth.

70 minutes; all of it is the desk's.

---

## `FU-MANUAL-STAGE-HALL-DATA`

**What it proves**: *the Commemoration Hall's stored rig and scene describe the room the desk is
in*, so the Stage view, `render_view` and `aim_fixtures` all answer for the real hall. These are data
fixes on the desk, not code — the stage-view plan's P5 says they are the operator's to make.

**Why it is here**: session 6 of [`stage-view-plan.md`](completed/stage-view-plan.md) drew what the data says,
which made three things visible:

- **FOH Balcony** is a `PIPE` at 2.8 m with the two Source Four Revolutions hung under it at
  `basePitchDeg 180`, though they stand on the balcony front. `describe_rig`'s *Mounts:* line names
  them.
- **The Stage house** room (`set_scene`, `proscenium-hall`) is 3.6 m tall, but LX1–LX3 hang at
  4.0 m — above its ceiling. The ceiling is a surface a beam stops at, so the LX bars' pools never
  reach the stage, and since session 6 their haze is hidden behind it too (the beam hull is
  depth-tested again).
- The generic dimmers name no lantern yet, so each is drawn as its kind's default from session 7's
  library (a `PROFILE` a Source Four 19°, a `FRESNEL` a Cantata F, a `PAR` a Par 64 CP62). Naming
  the hall's real lanterns waits on the plan's §11 Q4 (`FU-LANTERN-LIBRARY-HALL`).
- Static lanterns now honour the documented pitch (0 level, +pitch down), where the view drew 0
  straight down. The Hall was entered level-is-zero; another show's statics left at 0 because they
  looked right under the old drawing will now throw level.

**Test**, on the desk (not a scratch copy):

1. Make **FOH Balcony** a `LEDGE` at the front ledge's height (about 1.9 m above the deck, y ≈
   −16.2 m), set both Revolutions to `basePitchDeg 0` with a height offset of 0 on it, and check
   `describe_rig` no longer lists them under *Mounts:*.
2. Raise the **Stage house** (or lower LX1–LX3) so the bars sit below its ceiling, then check in the
   Stage view that an LX3 unit's beam reaches the deck and its pool lands there.
3. Aim a Revolution at a point on the stage with *Aim at point* and check its beam goes through it.
4. Before session 9: no Look, cue or palette stores `output1` / `output2` on either Twin Shot.
5. Open each other show's Stage view and check its static lanterns point where its plot says; set
   `basePitchDeg` on any that were left at 0 to look hung.

20 minutes.

---

## `FU-MANUAL-S4REV-OPTICS`

**What it proves**: *the Source Four Revolution's definition describes the units in the hall*, so a
cue's frames, zoom, wheel and scroller draw on the Stage view as they land on the rig.

**Why it is here**: [`fixture-optics-plan.md`](completed/fixture-optics-plan.md) builds on ETC's manual
(7160M1200 Rev E) and the ChamSys capture. Neither states the values below, so each is an estimate
marked `// Estimate:` at its source (the plan's D15). The plan can be built before this runs; its
answers correct the annotations afterwards.

**Test**, on one FOH Balcony Revolution, from the desk with the unit's frames and wheel at Locate:

1. **Hardware.** Read the label: part 7160A1002 (pre-May 2007) or 7160A1017? Look in the front bay:
   blank, iris, static wheel or rotating wheel — and what is loaded in each slot? Read the scroller
   string's frames.
2. **Zoom.** DMX 0 and 255: which is wide? (ChamSys says 0.)
3. **Iris.** DMX 0 and 255: which is open? (ChamSys says 0.) Skip if the front bay has no iris.
4. **Frames.** For each of frames 1–4, take position to 255: which side of the beam does it cut
   (from the lens's point of view, with the head at pan/tilt home)? Does it reach the centre or
   cross it? Then take its rotation to 0 and to 255: which way does the edge turn, by about how
   much, and is 128 square?
   - **And on the wall** (fixture-optics session 2): aim the unit at the back wall with
     `aim_fixtures` (pan centre, tilt out positive, as the desk solves it) and take each frame to
     255. The Stage view draws frame 1 cutting the top of the pool, 2 the bottom, 3 the left, 4 the
     right (seen from the house), and rotation 255 bringing the edge down on the right. If the rig
     cuts them half a turn round (frame 1 at the bottom, 3 on the right), drop the half-turn
     (`MOVER_BLADE_SLOTS` in `frontend/src/components/stage3d/FixtureModel.tsx`); if two sides are
     swapped, change the frames' `blade`s in `Source4RevolutionFixture.kt`; if the edge turns the
     other way, swap the rotations' `degMin` / `degMax`.
5. **Media frame.** Sweep ch 6: at what value do the wings go in, and is there a band where they
   come out again?
6. **Wheel.** If a rotating wheel is fitted: in index mode, does the 16-bit range turn the image
   once (360°)? In rotate mode, which way is ">>" (14–26), seen from the lens?
7. **Pan and tilt.** From home, which way does increasing pan turn, and increasing tilt?
8. **Depth of field** (fixture-optics session 1). Focus the unit on the back wall with the Stage
   view's *Focus here*, then step focus one DMX value either side and 3 m either side (on the wall
   about 243 and 249): does the edge on the real wall go soft about as fast as the Stage view's
   does? If the real edge holds sharper, lower `DEPTH_OF_FIELD`'s profile values in
   `frontend/src/components/stage3d/bodies/archetype.ts` (or declare the Revolution's own
   `depthOfField`); if it goes soft sooner, raise them.

9. **Fitted media** (fixture-optics session 3). With the string from step 1 fitted in the patch
   sheet's Media box (a frame the venue changed fitted, the rest left stock), take the scroller to
   each fitted frame: does the Stage view's beam match the gel on the wall? The eight swatches the
   gel library took from the stock string — R05, R09, R54, R357, R36, R25, R88 and L-HT115 — are
   approximations (`estimate` in `gels.json`); correct a hex that reads wrong and drop its
   `estimate`. If the front bay holds a wheel, fit what step 1 found in its slots and check each
   lands open, as a pattern or as a colour. With a gel in the media frame's wings, sweep ch 6: the
   view multiplies that gel into the beam from 128 up (step 5's split).

Where an answer disagrees with the annotation, correct the annotation and its comment, and drop the
`Estimate:` marker. Step 1 answers the plan's §11 questions. Run the Revolution's half of
`FU-MANUAL-FOCUS-DIRECTION` in the same visit.

45 minutes.

---

## `FU-MANUAL-S5-LIBRARY-OPTICS`

**What it proves**: *the values the fixture optics plan's session 5 took on estimate describe the
units*, so a cue's colours and zoom draw on the Stage view as they land on the rig.

**Why it is here**: the session's D8 and D2 needed a colour for every COLOUR band and an angle for
every zoom step, and the manuals state only some of them. Each guess is marked `// Estimate:` at its
source (D15); this lists them. The plan's §9 desk check — a Varytec beam never black, the Robe
zooming in three steps, in project 15 — is the first two steps.

**Test**, on the rig, beside the Stage view (Front, haze off):

1. **Varytec Easymove XL 60** (`VarytecEasymoveXl60SpotFixture.Colour`). The manual names the seven
   positions only Color1..Color7. Take the wheel to each (DMX 20, 40, 60, 80, 95, 110, 123) and note
   the colour on the floor; correct each `colourPreview` and drop the estimate. The beam must never
   draw black, and a rainbow band (160, 225) must cycle through the wheel's colours.
2. **Robe ColorSpot 575 zoom** (`RobeColorSpot575Fixture.Zoom`, the DMX chart's bands). Take ch 16
   to 0, 40 and 80: the pool changes size three times, as the Stage view's does. Then 128, 170, 220
   (focus corrected): the same three sizes.
3. **Robe iris and frost past 179**: take each to 179, then 200: the view holds the smallest iris and
   full frost; on the rig 180–191 closes the iris and 180–189 is 100% frost, so they should agree up
   to the effect bands.
4. **IMG Stageline Wash-42 colour macros** (`ImgStageLineWash42LedFixture.ColourMacro`). The manual
   (p17) numbers the sixteen macros and names none. Step ch 11 through them and correct each
   `colourPreview`.
5. **Whex** (`WhexFixture.ProgramMode`). No manual to hand: program 1 is set to DMX 11, continuing
   the programs' spacing (61, 111, 161). Check 11 runs a program distinct from 111's.
6. **LED Lightbar 12 Pixel** (`LedLightbar12PixelFixture.ColorPreset.COLOR_28_SALMON_WHITE`): its
   preview was an eight-digit typo, set to `#FF3219` from its neighbours; check it on the bar.
7. **An animated band** on any wheel (a Robe or MAC 250 scroll band): the view cycles the wheel's
   own colours, about a second each. If the cycle reads too fast or too slow beside the real wheel,
   adjust `BAND_STEP_S` in `frontend/src/lib/colourBands.ts`.

Where an answer disagrees, correct the value and its comment, and drop the `Estimate:` marker.

30 minutes.

---

## `FU-MANUAL-S6-STROBE`

**What it proves**: *what each strobe channel's declared bands say matches what the unit does*, so a
closed shutter, a strobe and its rate read on the Stage view as they do on the rig.

**Why it is here**: the fixture optics plan's session 6 declares every STROBE channel's bands
(`@FixtureAttribute(strobe = […])`, `docs/fixtures-engineering.md` §"Beam vocabulary"), and of the
library's manuals only the Robe's states a rate ("strobe effect (1 - 10 flashes per second)"). Each
guess is marked `// Estimate:` at its source (D15); this lists them. The plan's §9 desk check — a MAC
250 at strobe 0 dark in the view, as on the rig, and a 20 Hz strobe drawn as a shimmer, not 20
flashes, in project 15 — is steps 1 and 6.

**Test**, on the rig, beside the Stage view (Front, haze off), each head up on its dimmer:

1. **Martin MAC 250** (`MartinMac250Fixture.Mode4Ch.strobe`, the manual's DMX protocol). Strobe at 0:
   dark on the rig and in the view. At 35: lit on both. Then the strobe band's ends, 50 and 72:
   count flashes over 10 s on the rig (the view draws 1–10 Hz, fast at 50 — an estimate); the pulses
   at 80 and 99 (0.5–2 Hz); and the random strobes at 130, 150 and 170 (8, 4 and 2 Hz).
2. **Robe ColorSpot 575** (`RobeColorSpot575Fixture.Mode2Ch.strobe`, the DMX chart). Strobe at 0
   dark, at 35 lit. The strobe band's 1–10 Hz is the manual's; check the pulses at 128–159 (0.5–2 Hz)
   and the random strobe at 192–223 (1–10 Hz).
3. **The LED strobes**, each at the bottom and top of its strobe band, counting flashes over 10 s
   (every one drawn at 1–20 Hz on estimate): the Fusion 100 (10, 245 — and 0–9 dark), the Orbit-70
   (16, 131 — and 0–7 dark, 140–231 pulses, 240–247 random), the Wash-42 (135, 239), the Varytec
   (1, 255), the Kam Liteobar (1, 255), the China blinder (11, 255), the Shehds LED19 (1, 255), the
   Fog Fury Jett (32, 95; its pulse at 96–159 and random at 160–255), the Equinox UV Power Flood (10,
   255 — and 0–9 steady).
4. **The heads with no manual to hand** — the Hex and the Whex (open below 10), the Scantastic (open at
   0 only), the Slender bar (open 0–7) and the LED Lightbar (open 0–1, its own random-strobe channel):
   check the bottom of each strobe band is where the view says it starts, and that the open band
   really is steady.
5. **The Fog Fury Jett's 0–31** is read as the strobe off (the LEDs steady), as its `fullOn()`
   writes 0. If the LEDs are dark there, it is `CLOSED` and `fullOnValue` needs moving.
6. **The view's flash rules** (`frontend/src/lib/strobeBands.ts`): any strobe at its fastest draws a
   steady shimmer, not flashes; a strobe at 3 Hz or under flashes once a cycle, about a tenth of a
   second. If the shimmer reads too dark or too bright beside the real strobe, adjust
   `SHIMMER_LEVEL` (an estimate); `SHIMMER_DEPTH` stays under 10%.

Where an answer disagrees, correct the band and its comment, and drop the `Estimate:` marker.

40 minutes.

---

## `FU-MANUAL-S7-COMMANDS`

**What it proves**: *each fixture command does on the rig what its manual says, held as long as the
desk holds it*, and nothing else reaches a reset.

**Why it is here**: the fixture optics plan's session 7 turns every reset and lamp control into a
fixture command (`docs/fixtures-engineering.md` §"@FixtureCommand"). Only three holds are stated —
the Revolution's three seconds (p15, held 3.5 with margin), the Robe's "at least 3 s" (held 4) and the MAC 250's lamp off
"> 5 seconds" (held 6) — and the rest are marked `// Estimate:` at their source (D15): the MAC 250's
reset and lamp on at 5 s, and every simple reset (Varytec, Shehds, Fusion, Orbit, Slender) at 5 s at
the level the old setting option sent. Two decisions wait on the rig too: whether the MAC 250 needs
its preconditions (CTC, static prism, open gobo) set for the hold, and whether closing the Robe's
shutter for its commands is harmless. The plan's §9 desk check — *Reset scroller* on a Revolution
holds 147–152 for its 3.5 s then drops, and the public listener refuses it — is steps 1 and 7.

**Test**, on the rig, each from the fixture panel's *Commands* menu (the DMX sheet open on the
universe beside it):

1. **Source Four Revolution** (ch 12, dedicated). *Reset scroller*: the DMX sheet shows 149 for 3.5 s,
   then 0 with no fade, and the scroller and lenses recalibrate. Then *Reset pan/tilt*, *Reset front
   module*, *Reset rear module* (the blades move) and *Reset fixture*, each re-homing what it names.
   A raw write to ch 12 from the DMX sheet does nothing.
2. **Robe ColorSpot 575** (ch 6, dedicated). *Lamp off*, wait out the cool-down, *Lamp on* — the lamp
   strikes; then each partial reset and *Total reset*. Each acts after the 4 s hold; if one never does,
   lengthen `HOLD_MS`. The shutter closes for each hold and reopens after.
3. **Martin MAC 250** (ch 1, shared with the strobe), with the menu's DMX reset and DMX lamp off
   **off** (PERS → dRES / dLOF, the factory default): *Reset* re-homes and *Lamp off* douses with the
   colour wheel, gobo and prism forced for the hold; *Lamp on* strikes. Then turn both menu settings
   on and repeat — they should act the same. A strobe row typed at 210 in a cue sends 0 (closed),
   never a reset.
4. **The simple resets** — Varytec Easymove (ch 11 at 255), Shehds LED19 (24 / 16 at 255), Fusion 100
   (motor mode at 251), Orbit-70 (program at 200), Slender bar 27ch (special function at 200): each
   head re-homes within its 5 s hold. If one needs longer, raise its `holdMs`; if it acts at once,
   shorten it.
5. **Busy and Blind**: a second command on a unit while one holds is refused (*running … for another
   … s*); with the programmer blind, a command is refused rather than sent.
6. **A project switch mid-hold** ends the hold at once: a dedicated channel drops to 0 and the panel
   says it was cut short.
7. **Remote**: from a remote session through Lighting7 Cloud, a command answers
   `REMOTE_COMMANDS_DISABLED`; Install settings → Cloud → Remote access → *Allow fixture commands* lifts it,
   and MCP's `run_fixture_command` follows the same switch.

Where a hold is wrong, change it and its comment and drop the `Estimate:` marker. Where a precondition
proves unneeded, it can stay — it costs nothing — but say so in the comment.

45 minutes.

---

## `FU-MANUAL-S8-TRAVEL`

**What it proves**: *the Stage view moves each head, wheel and scroller about as fast as the unit
does*, and the Revolution's timing channels stretch the families the manual says.

**Why it is here**: the fixture optics plan's session 8 eases the Stage view toward the DMX at each
type's speed (`@FixtureType.travel`, `docs/fixtures-engineering.md` §"Travel and timing channels").
Only the Robe's pan and tilt speeds are stated (157.27°/s and 108.95°/s); every other number is marked
`// Estimate:` at its source (D15) — the Revolution's 90°/s, 1.5 s beam and 2.5 s string; the MAC 250's
180°/150°/s, 0.5 s beam and 0.7 s colour; the Varytec's and Fusion's 180°/150°/s, 0.5 s and 0.6 s; the
Orbit's, Shehds' and IMG's pan and tilt (the Shehds' 0.8 s zoom); the Scantastic's 360°/s, 0.3 s and
0.4 s. And the movers' own **speed channels** are left unmodelled because no
manual gives their curve: the view draws those heads at full speed whatever the channel holds. The
plan's §9 desk check — *a Revolution with Colour Timing at 5 scrolls from frame 1 to 9 over 5 s,
through the frames between* — is step 2.

**Test**, on the rig in project 15, the Stage view open on a second screen at Output, a stopwatch (or
a phone's slow-motion video) on the unit:

1. **Revolution, untimed** (ch 9–11 at 0): pan from 0 to full and back, tilt likewise; move zoom,
   focus and iris end to end; scroll the string leader to trailer. Time each on the unit and in the
   view. Set `travel` to the unit's times — pan and tilt as degrees over seconds, the beam and the
   string as the end-to-end time in ms — and drop the `Estimate:` marker.
2. **Revolution, timed**: Colour Timing (ch 10) at 5, scroller from frame 1 (DMX 27) to frame 9 (174):
   the unit and the view each take 5 s and pass through frames 2–8. Then Focus Timing (ch 9) at 5 with
   a short and a long pan — both take 5 s on the unit (a duration, not a rate), as in the view. Beam
   Timing (ch 11) at 5 on a zoom move likewise. Then Focus Timing at 255: the head moves at its own
   speed (the manual's "console response option"), not over 255 s. If ETC's "focus" proves to time the
   lens rather than pan/tilt, swap ch 9's `TimingRole` and say so. Last, the case ETC warns against: Focus
   Timing at 5 and a 3 s **desk fade** on pan — note what the unit does. The view lands 5 s after the
   fade began and then follows at the head's speed (`STREAM_GAP_S`); if the unit does something else,
   record it here before changing the rule.
3. **Revolution, media frame**: with Colour Timing at 5, move the media frame in — the manual leaves it
   off every timing channel, so it should move at its own speed, as the view draws it.
4. **MAC 250** (speed channels ch 12 and 13 at 0, tracking): time a full pan, a full tilt, focus end to
   end, the colour wheel and the gobo wheel slot 1 → last. Then ch 12 at 3, 64, 128, 192 and 245 — time
   a full pan at each, which is the curve `FU-STAGE-VECTOR-SPEED` would model.
5. **Robe ColorSpot 575**: check the stated 157°/s and 109°/s against a full pan and tilt; time the
   colour wheels, the gobo wheels, the zoom's steps and the iris. Note which P.t.Mo. the menu is in, and
   time a full pan at ch 5 = 1, 64, 128, 255 in that mode.
6. **The small heads** (Varytec, Fusion, Orbit, Shehds, IMG, Scantastic): a full pan and
   tilt each, the wheels where they have them, the Shehds' zoom. Set each `travel` from them.

Where a speed is measured, change it and its comment and drop the `Estimate:` marker. Where a speed
channel's curve is measured, record the numbers in `FU-STAGE-VECTOR-SPEED`.

60 minutes.

---

## `FU-MANUAL-FOCUS-DIRECTION`

**What it proves**: *a focus channel's DMX runs the same way on the rig as in the Stage view*, so a
cue's recorded focus means the same distance on both.

**Why it is here**: each FOCUS slider declares a focus range (`@FixtureAttribute(focusNearM =,
focusFarM =)`, `docs/fixtures-engineering.md` §"@FixtureAttribute"), and `inverted` says DMX 0 is
far focus. Only the MAC 250's direction is published ("Infinity → 2 meters"). The Robe ColorSpot
575's `inverted = true` is inferred from Robe's later charts; the Source Four Revolution and the
Fusion 100 Spot MKII keep the default (DMX 0 near) because nothing says otherwise. A wrong one draws
the focus racking backwards, and no test can catch it.

**Test**, on the rig, for an LX3 Robe 575, an FOH Balcony Revolution and a Fusion 100 if one is
patched (each with a gobo in where it has one):

1. Point the head at a mark about 6 m away and bring it up.
2. Take focus to DMX 0, then to 255, and note which end puts the gobo or the edge sharp on a near
   surface (a hand or a flat a couple of metres from the lens) and which on the far one.
3. DMX 0 sharp near means not inverted; DMX 0 sharp far means inverted. Where that disagrees with
   the type's annotation, flip `inverted` on its focus slider and update its comment.

10 minutes.

---

## `FU-MANUAL-BUSK-CHROME`

**What it proves**: *the busk view runs a show from its side sheet, and any live view can shed the
app around it*. Three sessions of [`completed/busk-chrome-plan.md`](completed/busk-chrome-plan.md):
A took the `ShowBar` off the busk view in favour of a **Show** tab in the side sheet and merged the
rig band into one row (lighting-react `aa4e4c54`); A.5 made the pad row the top row in Pads, drew
the desk and page chips only while unlinked, and let the words return below the two-row floor
(`37ba7197`); B made **immersive** a per-window fact on all four live views and the `ShowHeader` a
40px chrome row (`aa4f2c24`). The blind pill and the Show glyph's dot followed (`89328ffa`).

**Why it is here**: each session was verified in the preview pane, one window at a time. Four
things could not be reached there. The fold's green cue number needs a GO on the dev rig. A.5 is a
two-screen layout by design. The pane refuses `requestFullscreen` even from a real click, and page
JS cannot drop the socket, so full screen and the *Offline* chip are pinned by unit tests only.
Everything is Chromium in the pane, and Safari is the desk browser. This entry is the plan's §9,
narrowed to what the pane could not do.

**Test**: the two desk screens at `http://localhost:8413/` (not the LAN name), one in Safari and
one in Chrome for step 6, and a stack you can GO without harm.

1. **A — the Show tab.** On `/busk` at about 1122×768 there is no bar under the header. Open the
   sheet's **Show** tab: it shows the live cue, and **GO** in its footer fires the next one. Fold
   the sheet: the Show glyph on the fold carries the live cue number in green, an em-dash with
   nothing on stage. *This number is the one part of A pinned by test only.* Toggle Blind on the
   programmer: the band shows an amber `BLIND` pill, and the Show glyph an amber dot, on the tab
   strip and on the fold.
2. **A — the band.** The band is one row in Split and Rig. Narrow the window: the verbs lose their
   words first, then the *Elements:* prefix and the Focus words, and the Elements control keeps its mode
   word (*All*, *Odd*…) throughout. The `RIG` label goes last, and below about 540px of band the
   row breaks into two at the one place, the verbs on the first line. On a phone the overlay sheet
   offers Colour · Fan · Show.
3. **A.5 — the two-screen pair.** Screen 1 in **Pads**, Screen 2 in **Split**. Screen 1 draws the
   pad row (`PADS`, the tabs, Fan… · Locate · Highlight, the summary) and **no rig row**. Select
   heads on Screen 2's tiles: Screen 1's summary names them, and its Locate and Highlight act on
   them. Neither screen draws a chip while both follow.
4. **A.5 — the chips.** Unlink Screen 2's page (its Screens row's Page picker, or ⌘K). Its
   `Page: This window` chip appears on the pad row, and a press on it follows the desk again. The
   same for the selection, through ⌘K's *Stop following the desk selection in this window*.
5. **B — immersive.** On each of Programmer, Show, Prompt Book and Busk, press the expand glyph at
   the end of the header: the sidebar and app header go, and come back on a second press. With
   immersive on, open the fixtures list from ⌘K: the app is drawn. Return to a live view: it is
   immersive again. Set immersive on the *other* screen from its Screens row (*Chrome · Immersive*)
   and from ⌘K (*Show <view> on <window> · Immersive*). From an immersive row, *Copy link* and open
   it in a new window: it arrives immersive.
6. **B — full screen and offline.** ⇧F on an immersive window, in Safari and in Chrome: full
   screen and immersive compose, and leaving one leaves the other alone. On Chrome Esc should reach
   the page rather than leaving full screen; on Safari it leaves, quietly. With the rig safe, take
   the desk away from a window (stop the desk, or drop the network on the iPad) while it is
   immersive: a red *Offline* chip appears on the header, and goes when the socket returns.

20 minutes; steps 1, 3 and 6 are the ones review could not reach.

---

## `FU-MANUAL-BUSK-PAGE-FOLLOW`

**What it proves**: *two screens can show different busk pages while sharing one selection*. The
desk still holds one showing page (`state/BuskPageState.kt`, unchanged by this work), but a window
may decline to be on it — `lib/buskPageFollow.ts` in the client, a per-tab flag beside the
selection's, with a chip of its own in the page strip. The flow it exists for is one sentence:
select the heads once, tap a colour palette on Screen 1's page, tap a position palette on Screen
2's page, and both land on the same heads.

**Why it is here**: everything observable in *one* window was verified in review — both chips, the
two flags staying independent, unlink keeping the page it was on, `?page=` on arrival, a desk page
frame moving a following window and not a local one, and both reload paths. The desktop app's
preview pane creates no child browsing context (proven three ways in multi-screen session 2.5), so
the genuinely two-window behaviour could not be reached. That, and the X-Touch step, is all that is
left.

**Test**: two browser windows on the desk, both at `http://localhost:8413/` (not the LAN name), plus
the X-Touch for step 4.

1. Open the busk view on both screens. Neither draws a page chip: following is the resting state
   (busk-chrome D18). Click a page tab on Screen 1; Screen 2 follows it. That is the desk fact
   still working, and it must not regress.
2. Unlink Screen 2's page: on its Screens row, pick the page it is already showing. Its dashed
   `Page: This window` chip appears, and it **stays on that page**. Now flip pages on Screen 1:
   Screen 2 does not move.
3. **The headline.** With Screen 2 still local, make a fixture selection on either screen. Neither
   screen draws a `Targets:` chip, so both still follow the desk selection and it is shared. Put a
   colour palette on Screen 1's page and a position palette on Screen 2's page, and press one on
   each. Both land on the same heads. This is the whole feature; if only this step is run, run this one.
4. Press the X-Touch's *next page* button. Screen 1 (following) moves; Screen 2 (local) does not.
   Both are correct.
5. Press Screen 2's `Page: This window` chip. The chip goes, and the window adopts Screen 1's page
   at once and sends nothing of its own — Screen 1 must not move.
6. Copy Screen 1's URL (it carries `?page=`) and open it in a third window. It arrives **local**, on
   that page. That is deliberate and is the launcher's mechanism; one click on the chip joins it to
   the desk. Worth seeing once so it is not reported as a bug later.

10 minutes; step 3 is the one that matters.

---

## `FU-MANUAL-MULTI-SCREEN-S4`

**What it proves**: *a record dragged off one screen's edge arrives on the next* — multi-screen plan
§5 S4 / §3.5's last paragraph. The gesture ends in the **hand** rather than going around it: the
source window hands the record in with `hand.pickUp`, cancels its own drag with a synthetic Escape,
and posts only the release point on a `BroadcastChannel('desk-drag')`; whichever window is under
that point claims it by hit-testing itself and **clicking** the `data-hand-target` under it. So what
this really checks is that one drag becomes a pick-up plus a place, and that a release nobody claims
loses nothing.

**Test**: two browser windows side by side on two monitors of the desk machine (Windows,
Chrome/Edge), same profile. **None of it can be covered in review**: the desktop app's preview pane
creates no child browsing context on any route, so two *windows* are the desk's to produce, and this
gesture has no one-window form at all.

**What one window already proved** (in review, on 614e03f6): the bounds test against a
two-monitor desktop written out as data, including a left-hand monitor's negative coordinates; the
screen→client conversion; that the gesture **does not arm at all with no peer window listening**,
and does once one answers the handshake; that leaving the bounds sends **exactly one** `hand.pickUp`
and dispatches a `pointercancel` at the document and **no key event at all**, that re-entering and
leaving again sends no second, and that a drag wholly inside sends nothing; that a pick-up which
never left the browser leaves the drag alone and is retried once per crossing rather than per move;
that a second pointer cannot move or end the first one's drag; that a cancelled pointer posts the
last *move* point rather than its own; that a browser without `BroadcastChannel` opens no channel
and changes nothing; and, driven from a second channel object in one page, the whole receiving path
— a release over a target places, one naming a record the hand does not hold does not, one over
nothing leaves the record held, one outside the viewport is not claimed, a record the hand moves on
to mid-resolve is refused, a disabled tile is not clicked, and a window never claims its own
release.

1. **The gesture itself.** On Screen 1 open the busk view, *Edit layout*, and drag a library palette
   row off the **right** edge. At the crossing the drag ends and the hand chip appears on **both**
   screens; on Screen 2 every bank that can take the record lights. Let go over one of those bands:
   the pad appends, the chip clears on both screens, and the Undo toast offers the inverse for ten
   seconds. Repeat leftwards, from Screen 2 to Screen 1 — `edgeSideFor` answers `left` as readily as
   `right`, and the left-hand monitor's negative coordinates are the half a wrong sign test would
   quietly break.
2. **A release nobody claims loses nothing.** Drag off the edge and let go over the desktop, or over
   another application's window, or back inside Screen 1. The chip must **stay**, with no toast and
   no error — the record is still in the hand and one tap on any lit band still places it. This is
   the gesture's whole safety property; a chip that clears here is a lost record.
3. **The Escape ladder is undisturbed.** After a hand-off, with the record held, press Escape on
   Screen 2 with nothing else open: the hand drops, as it always did. Then repeat step 1 and watch
   Screen 1's chip at the moment of the crossing — it must appear and **stay**, not appear and
   vanish. The synthetic Escape that cancels dnd-kit is marked default-prevented precisely so it is
   not read as the operator letting go, and this is the only place that can be seen.
4. **The other three targets.** Drag a **cue** row off the edge onto Screen 2's empty **cue slot**
   in the FX overlay; drag a **Look** or a **palette** onto the programmer's layer stack band with
   a selection standing there; and onto a cue's stack in `StackDetail`. The eligibility table is
   `lib/handTargets.ts`'s and is unchanged, so a cue lighting a layer stack is a defect in that
   table rather than in this gesture.
5. **Ordinary drags are untouched.** Within one window, drag a palette row onto a bank, a pad
   between banks, and a slot item between slots. No chip appears, nothing is picked up, and each
   lands exactly as it did before. Then drag off the edge with the desk's **socket down**: the drag
   must survive — it is not cancelled — and the only toast must be "that did not reach the rig".
6. **The seam, if anything above misbehaves.** The channel is one browser instance and profile:
   two profiles, a Chrome window beside a Safari one, or one window at `localhost` and one at the
   LAN name share no channel. There the gesture **does not arm at all** — the drag completes in its
   own window exactly as it always did, with no chip and no pick-up — which is step 5's behaviour
   rather than step 2's. Check the addresses before reporting step 1.
7. **Overlapping windows, if you ever arrange them that way.** Two windows *tiled* on two monitors
   cannot both contain the release point, and that is the only arrangement this gesture is designed
   for — but if two windows are stacked on one screen so that a point falls inside both, the record
   is placed **twice**, by decision (there is no arbitration). Worth one look if you ever drag
   between overlapping windows: two toasts is the expected reading, not a bug report.
8. **Safari, if the Mac desk is in play.** `screenToClient`'s chrome heuristic is arithmetic that
   was only ever measured on Chrome/Edge on Windows. Run step 1 between two Safari windows on the
   Mac: it fails *safe* (a point a few pixels out misses the band and the record stays in the hand),
   so the tell is a release that consistently lands nothing while the same gesture works in Chrome.

15–20 minutes. If a place lands on the wrong heads, that is the desk selection's business rather
than this gesture's — check `FU-MANUAL-MULTI-SCREEN-S1` first; if a band fails to appear at all,
check `FU-MANUAL-MULTI-SCREEN-S3` first, since that is the hand's own affordance and not the drag's.

---

## `FU-MANUAL-MULTI-SCREEN-S3`

**What it proves**: *a record picked up on one screen lands on the other* — multi-screen plan §5 S3
/ §3.5 / §9. The desk holds **one** record at a time: a palette, a Look or a cue, picked up on any
window and placed on any other. It is the cross-window move, chosen over a pointer drag because the
window that saw the press keeps the pointer for the whole gesture (D12). There is no `hand.place`
frame — a place is the placing window's own existing mutation followed by `hand.drop` — so what this
check is really testing is that four different mutations all end with the hand empty and the record
where it was dropped.

**Test**: two browser windows on the desk, plus the X-Touch for steps 5–6. **The two-window half
cannot be covered in review**, unlike `FU-MANUAL-MULTI-SCREEN-S2`, whose browser half a pair of
preview-pane tabs could stand in for: the desktop app's preview pane creates no child browsing
context on any route, so two *windows* — as opposed to two tabs of one — are genuinely the desk's to
produce, and every step that needs the ghost on a screen which did not pick the item up is the
desk's.

**What one window already proved** (2026-09-16, against the restarted desk on 5e261d1b): the wire
arrives and the chip draws its frozen face from the frame alone; *Pick up* from a library row's menu
and from a busk pad's hold menu, whose items are *Pick up* then *View*; the bank rings lighting for a
palette, a Look and a cue; a **bank place with Undo**, which removed the *appended* pad and left an
identically-named one already at the front of that bank alone; **Escape's ladder** — claimed by a
closing context menu, dropping only on a second press with nothing open; and the chip's ×. The
eligibility table was confirmed live in both directions: a cue lit six banks and neither layer
stack, a palette lit the programmer's. What remains below is the genuinely two-window half, the
MIDI half, the timeout, and the two gestures in step 6.

1. **Pick up and place on a bank.** On Screen 1, hold a busk pad and choose *Pick up*; the chip
   appears at the bottom of `<main>` on **both** screens, with the record's name, swatch and detail
   line — and the same face on the screen that did not pick it up, since it is drawn from the frame
   rather than fetched. On Screen 2, the busk banks that can take it light; tap one. The pad appends
   at the end of that bank, the chip clears on both screens, and the Undo toast offers the inverse
   for ten seconds — take it once and confirm the pad goes.
2. **The other three place targets**, each from the library row's *Pick up* rather than a pad:
   a **cue slot** — an **empty** one, which is a deliberate narrowing (a filled tile's press is
   live), so a lit ring on a filled tile is a defect rather than a pass. Both busk targets **do**
   offer themselves during *Edit layout*, drawn solid rather than dashed so they cannot be mistaken
   for a drop slot; a band that fails to appear there is the gate having crept back. A palette must
   be refused at a slot, exactly as dragging one is refused today; any Look is accepted. Then
   the
   **programmer's layer stack** with a selection standing on Screen 2,
   which lands on the desk selection and masks a palette to its own family; and a **cue's stack**
   from `StackDetail`. A cue in the hand may land only on a bank or a slot — the layer stack and a
   cue's stack must not light for one.
3. **Every way of letting go.** The chip's ×; Escape with nothing else claiming it (and Escape while
   a cell editor is open must reach the editor, not the hand — as must Escape while any dialog or
   popover is open); a second *Pick up*, which replaces rather than erroring. Note that the
   **programmer's layer place offers no Undo** and that is by decision (5e261d1b): the press
   answers no layer id and the stack is shared, so an inverse would be guessing which layer to remove.
   The other three places all offer one. Then the one that needs two screens: pick up on Screen 1, **place it**, and
   while the place is in flight pick up something else on Screen 2 — Screen 2's item must survive,
   because the placing window's drop names the record it placed. A bare drop would clear it, and
   that is the failure this step exists to catch.
4. **A record deleted while held.** Pick up a Look on Screen 1, delete that Look from the library on
   Screen 2: the chip must clear on **both** screens rather than sit there naming a row that has
   gone. Repeat once with a palette and once with a cue — three different list-changed listeners
   carry the reconcile, and only a real delete fires them. Then **edit** a held record's contents
   instead: the chip stays, with its face frozen as it was picked up.
5. **The MIDI pad pick-up.** Bind a button to *Pick up pad* naming a pad, and another to *Place in
   bank* naming a bank on a different page. Press the first: the chip appears on both screens
   reading *from Control surface*. Press the second: the pad appends to that bank and the chip
   clears. Press *Place in bank* again with an empty hand — nothing happens, and nothing is logged
   as an error. Then delete the bank and check the binding reads **missing busk bank** in the
   inspector rather than staying `Ok` — the backend answers `missingBank`, a **new
   `AssignmentHealth` variant**. Its arm landed in lighting-react's `healthDescriptor.ts` in
   5e261d1b, so the specific sentence is now the expected reading and the generic unknown-variant
   line is a **failure**, not the tolerable outcome this step once allowed for.
6. **Two gestures a single window cannot prove, both fixed in review and neither exercised.** On a
   **touchscreen**, hold the programmer's palette chip: it must open the chip's menu **once** and
   put nothing on (a hold never presses). Radix's `ContextMenuTrigger` arms a ~700ms touch
   long-press of its own beside the chip's 500ms hold, so the chip's menu is a `Popover`, which arms
   nothing; a second menu, or a layer, means that has regressed. Right-click on a mouse must open the
   same menu, *Pick up* in it. Then, with the desk **unreachable** (pull the network, or stop the
   desk on a rig that is not live), place onto the programmer's layer stack: the place is a press
   over REST now, so the hand must **stay held** and the only toast must be the request's failure.
   A success toast beside that error means the press's refusal is being read as a place again.
7. **The timeout.** Pick something up and leave it for five minutes without placing it: the chip
   clears itself on both screens. Worth pairing with a watch rather than guessing — the point is
   that nobody has to remember they are holding something.
8. **A project switch while held.** Pick up a palette, then switch project from either screen: the
   chip clears on both. The contrast is the Screens sheet beside it, which must **not** clear — a
   window outlives a project switch and the hand does not, and seeing the two behave differently in
   one gesture is the cheapest proof the scoping is right.

20–30 minutes. If step 2's layer-stack place lands on the wrong heads, that is the desk selection's
business rather than the hand's — check `FU-MANUAL-MULTI-SCREEN-S1` first.

---

## `FU-MANUAL-MULTI-SCREEN-S2`

**What it proves**: *windows have names, and one moves another* — multi-screen plan §5 S2 / §9.
The desk keeps a registry of every signed-in browser window, keyed by socket; a window announces
itself on every open and every change; and `windows.show` / `.rename` / `.fullscreen` are
broadcast so the named window acts. Full screen, installation and *Open on Display N* are
browser-platform features with three different support matrices, and the one rule underneath all
of them is that a desk screen must be opened at `http://localhost:8413/` — see
[`docs/desk-screens.md`](../desk-screens.md).

**Test**: two browser windows on the desk and an iPad. **Partly covered in review, 2026-09-16**,
with two tabs of the Chromium preview pane as two windows against the live desk (lighting-react's
session 2 commit — see its message). What that pass established, so the desk check need not repeat
it: both tabs announce with distinct names and ids (`?window=Screen%202` names the second and is
stripped); the Screens sheet on either lists both with *this window* on the right row; *Show Busk
on <other>* navigates the other tab and its row updates, both ways; a guarded sheet declines and
toasts; with the show running the move lands on `/show` **locked**; a rename from one tab changes
the other's user-menu label and row and survives that tab's reload; a selection made in the
renamed tab reaches the other's chip as *Desk · from <new name>* and follows a further rename with
no new write, so the match is by id; the *Return to full screen* banner is raised by a reload of a
flagged tab and by `{on:true}` from the other tab, and dismisses; ⌘K's *Screens* group lists the
commands; closing a tab drops its row within seconds. **Not** established there: the entered
full-screen state itself (the pane refuses `requestFullscreen`), so the exit glyph and Keyboard
Lock are still the desk's — and everything below that needs a tray item, an iPad, a second
display or Safari.

Steps as they stand — the fragments marked *(review)* are done, the rest open:

1. Launch both desk windows from the tray items: each announces as Screen 1 / Screen 2, chromeless,
   `http://localhost:8413/` (Chrome or Edge, whichever is installed). The Screens sheet on either
   lists both *(review: two tabs, both listed, `this window` on the right row)* plus the iPad once
   it opens the copied link.
2. From the iPad, *Show Busk on Screen 2*: Screen 2 navigates; the sheet's row updates. With a
   guarded sheet open on Screen 2, it declines and toasts. With the show running and Screen 2 on
   `/show`, the move lands locked. *(review: all three, tab to tab.)*
3. *Full screen* from the user menu on the iPad: Safari goes full screen with its overlay button;
   swipe down exits; *Add to Home Screen* on the copied link opens standalone.
4. On a desk window in a plain tab: *Full screen*, then Esc — with Keyboard Lock (Chrome), Esc
   clears the selection and the window stays full screen; reload → the *Return to full screen*
   banner *(review: the banner, from the flag and from `{on:true}`)*; one tap restores it.
5. *Open Busk on Display 2* from Screen 1 (permission prompt on first use): a new window opens on
   the other display named Screen 2 and announces; the registry shows three desk windows, **and the
   two rows carry distinct `windowId`s** — the Screens sheet badges *this window* on exactly one
   row on each screen, and a selection made on the new window reads on Screen 1's chip as
   *Desk · from Screen 2* rather than plain *Desk*. This is session 2.5's whole subject and the
   check the preview pane could not run: it creates no child browsing context on any route
   (`window.open` with or without `noopener`, a `target=_blank` click all navigate the current
   tab), so whether this route clones `sessionStorage` at all is still unobserved.
6. Rename the iPad from Screen 1: the iPad's chip and its `windows.state` row change; reload the
   iPad: the name survives (it came from the URL). *(review: tab to tab, including the reload and
   the other chip's `Desk · from <new name>`.)*
7. **Safari on the Mac.** *Full screen* from the menu: full screen; Esc leaves it (expected, no
   lock) and the selection is untouched. *Add to Dock* on `http://localhost:8413/?window=Screen%201`,
   then again with `Screen%202`: does Safari allow two, and does each launch carry its name? Green
   button on each: OS full screen, Esc clears the selection and stays full screen. The Screens
   sheet shows no *Open on Display* row. Record the answers against `FU-LAUNCHER-SCREEN-POSITION`.

Two extras worth doing while the windows are open, because they are the registry's own invariants
and no browser test covers them: **close** a desk window and watch its row leave the sheet on the
other two *(review: a closed tab's row left the other within seconds)* — there is no heartbeat, the
socket closing is the window closing — and **duplicate** a
tab, which copies its `sessionStorage` and so announces the same name: it must appear as a *second*
row and be separately addressable (plan D9). 20–30 minutes.

---

## `FU-MANUAL-MULTI-SCREEN-S1`

**What it proves**: *a marquee on one screen is a masked press on the other* — multi-screen plan
§5 S1 / §9, backend af3575a and the lighting-react session-1 commit. The desk selection is one
fact `{targets, families, source}`; a marquee publishes its rows and its attribute families with
the window's name; every palette press carries the pair it acts on and the desk masks or refuses it
on the **on** arm only, while a Look press ignores it (absolute-looks plan D3); the desk chip reads whose selection each window is showing and flips follow/local
per tab.

**Test**: two browser windows on the desk and an iPad, all following. Steps marked *browser-checked*
were run in the review of the frontend commit with two tabs of the desktop app's browser pane as
the two screens (review of 2026-09-16 — project Experiment, tabs named `Window 5b55` and `Screen 2`); the X-Touch and iPad halves are open, and so is step 3, rewritten for absolute-looks session 2.

1. Marquee three Colour cells on Screen 1. Screen 2's band lights the three heads and shows a
   Colour pill; the iPad's too; both chips read *Desk · from Screen 1*; Screen 1's reads *Desk*.
   *Browser-checked*, both windows; the iPad half open.
2. Press a colour palette pad on Screen 2. The three cells on Screen 1 ring *You* and the colour
   lands; nothing else moves. Press a position palette pad: Screen 2 toasts the refusal by name
   and the rig does not move. *Browser-checked* (Green landed on the three heads only; Fig 8 refused: *'Fig 8' is a Position template, and the selection is masked to Colour*).
3. Press a Look holding colour and position rows: both land on its own fixtures, with no toast and
   no mask badge on its layer in `LookStack` on Screen 1, since a Look press ignores the selection's
   mask. Set a Colour mask in that layer's popover: its position rows come off, and the next press
   takes the layer off whole. **Open**.
4. Tap a fourth head on the iPad's band: it joins under the Colour mask (Screen 1's marquee grows
   a row, the pill stays Colour). Press the X-Touch select button for a group: same. *Browser-checked* for the band half (a fourth head tapped on Screen 2's band joined under the mask; Screen 1's selection grew a row, the pill stayed Colour). **Open**: the iPad tap and the X-Touch select button.
5. Pick one head in the narrow-width picker: the mask clears (no pill anywhere). *Browser-checked* (Screen 2 at phone width; the pill cleared on both screens).
6. Click Screen 2's chip → *This window*, dashed. Marquee on Screen 1: Screen 2's band does not
   move. Press a pad on Screen 2: it lands on Screen 2's own heads. Record on Screen 2: the sheet
   scopes on Screen 2's rows. Click the chip again: Screen 2 adopts the desk's selection. *Browser-checked* for unlink, the isolated marquee, the press landing on Screen 2's own head, and re-link adopting. **Open**: Record on Screen 2 scoping on Screen 2's rows.
7. Reload Screen 2: it comes back following; the desk's selection and mask are intact. *Browser-checked*.

One note for the iPad and X-Touch halves: a window's name this session is `?window=` on its launch
URL or a minted `Window xxxx` in that tab's `sessionStorage`; the windows registry (session 2)
replaces it. 20 minutes with an X-Touch.

---

## `FU-MANUAL-DESK-S1`

**The Programmer as a place, at real widths** · from desk simplification Session 1, 2026-08-23

Session 1 is almost entirely in the category automated tests cannot judge. jsdom applies **no CSS**,
so every container query is invisible to it — and a *missing* `@container` ancestor is equally
invisible, which means the six switcher hosts converted here have no safety net at all.
`getBoundingClientRect` returns zeros, so the marquee's geometry is only covered where it was kept
pure. And one browser cannot show a stale second tab. Everything below is chosen for that gap.

**Widths.** Drag the window through 1240 → 1000 → 880 → 700 → 640 → 440 → 380, with the sidebar
expanded, collapsed, and with a side panel open. Nothing may be *deleted* — only re-arranged — and
GO must get **wider** as the bar narrows. Then the two ends of the master ladder: a one-master show
should be byte-for-byte the width it is today, and a four-master show must not crush the live-state
block (this one already failed once by eye, which is why the tile collapses on count as well as
width). Below 440 the meters chip's popover must reach every master with its own TAP.

**The programmer.** Busk, read the source strip, drag-select a block of colour cells, set them in
one gesture, Record — without meeting a tab or a tooltip. Confirm the floating scope chip **tracks
the cursor** (it is portalled out of the workspace precisely because a container makes itself the
containing block for `fixed`, so a regression here puts it ~150px adrift). Drag past one viewport of
rows and confirm the list auto-scrolls and keeps extending while the pointer is held still. Confirm
the popover's "Applying to N" agrees with what the rig does, and that a marquee crossing Colour and
Position writes **only** the colour. Finally, give the layer stack enough layers to overflow and
confirm the rail scrolls rather than running off the page.

**The source strip's honesty.** Include a cue, edit, then **reload mid-edit**. The strip must show
the cue's identity with **no change badge** and Update still enabled — never "in sync". That claim
is the one thing in this band that costs a cue if it is wrong.

**Master 1.** It is click-to-edit for the first time. Type, Escape, type, Enter — then open
`/speed-masters` and confirm the **stored** default did not move. Only the live tempo may change.

**Run, which must not regress.** Hard-reload Run on a wide window and watch for a flash of the
mobile layout. With eight stacks, scroll the tab strip, then change stack from a second tab and
confirm the strip scrolls to it. On a `QS1-3.2.10` stack, check a collapsed cue's note lines up
under the name at all three header arms. And confirm the card's new `contain: layout` has not
trapped a floating layer — every tooltip and popover inside a cue card should still escape it.

**If anything here fails**, promote it to a `FU-` item in [`followups.md`](followups.md) rather than
fixing inline — Session 2 is already the largest of the three.

## `FU-MANUAL-DESK-S2A`

**The programmer stack, composing on a rig** · from desk simplification Session 2a, 2026-08-23

Session 2a shipped on browser verification alone, and had two defects that a green suite called
working. The looks-and-layers arc before it found two more on a desk that no test had — a
provenance branch that never named the winning layer, and a layer frame that reached only the
acting tab. Both are in exactly this area, so assume the pattern holds.

**The composing pass.** Build three Looks and an FX inside one session. Retune a Look mid-scene
and watch the stage. Drag a layer while its FX is running and confirm the phase survives the
reorder. Record values *and* FX into one Look, then confirm a second tab sees the stack change
— and that the scope falls back when the focused layer goes away.

**The two only a rig can answer.**

1. **Is the layer-scope save cadence tolerable?** It is roughly two writes a second, so the rig
   **steps** rather than glides under a drag. If it is not tolerable, the answer is a bound-row
   preview channel, not a faster `PUT` — `LookPreviewRequest` is deferred-only, so it cannot carry
   this.
2. **Does landing in Local rather than on the cook read right at the desk?** Only an operator at
   the desk can judge where a busked value should appear.

Anything that fails becomes a `FU-` item in [`followups.md`](followups.md) rather than an inline
fix.

## `FU-MANUAL-DESK-S2B`

**The Run/Show merge and its edit lock** · from desk simplification Session 2b, 2026-08-23

2b is the half that can hurt a running show: it folded Run into Show behind an edit lock, which
moved show-critical playback into an authoring change. What made that acceptable is that the lock
is a pre-existing, proven mechanism rather than something invented here — this check is where that
claim gets tested on a rig.

**With the show running.** Try to drag a cue and fail. Press `L`, edit, press GO, and confirm it
re-locked itself. Leave it unlocked and idle, and watch the countdown re-lock it. Confirm the bar
offers no Blind press in either lock state — Blind is the programmer's action bar's since
`PD-BLIND-ON-PROGRAMMER`, and the bar only *reports* it through the programmer chip — and, from
`/programmer`, that pressing it there actually gates the rig.

**With the show stopped.** Confirm it is simply editable, with no lock chrome anywhere.

**On a phone.** Confirm it is locked and cannot be unlocked.

**The two-cursor rule.** Switch stacks from the tab strip while a cue fades. The fade must animate
*and* the marker must not jitter. This is the one that will be got wrong.

**The browse/arm split.** Browse to a sibling stack and confirm **GO still fires the live one** —
that guarantee is what makes off-playhead browsing safe at all. Then press *Make this stack live*
with a cue on stage: it must ask first, and the blip it warns about (`go-to` fires the target's
first cue before the desk darkens it) is worth watching for, since only a rig can show it.

The `cueEdit` check this list originally carried is retired: there is no client-side session to
open. That is a structural guarantee now rather than a behavioural one — the arm and its API module
are deleted.

## `FU-MANUAL-DESK-S3`

**Palettes resolving per head** · from desk simplification Session 3, 2026-08-23

Session 3 removed the fixture type from a palette and made resolution per head. That is the
conceptually interesting part of the desk-simplification arc and also where its cost is: the
resolution has to be right in the engine *and* visible in the editor, or it is worse than the
constraint it replaced. Almost all of that is only answerable on a rig, which is why this session
has more checks than the others.

1. **One colour palette across three colour types at once** — an RGBWA hex, a white-only head and
   the MAC 250's colour *wheel* — and each should read as the same colour. The wheel is the one to
   judge by eye: the editor's ΔE says how close the desk believes it got, and only the rig says
   whether that belief is right. A bad annotation lands as
   [`FU-TMPL-WHEEL-PREVIEWS`](followups.md#fu-tmpl-wheel-previews).
2. **Retune it and watch every tracking layer move**, in a cue and in the programmer's own stack.
   That is `republishForPaletteEdit`, and it is the touring feature.
3. **The two gestures are visibly different.** ⌥click (*Apply as values*), then retune — the
   busked values must *not* move. Tap, then retune — they must.
4. **A position palette in degrees across two ranges.** The Shehds tilts 0–270°, the MAC 250
   0–257°: the same degrees must land on different DMX, and a clamp must be reported in the panel
   *and* true on stage. (Since venue-visit S11 this is a palette **stored** in degrees, `deg:`, which
   still resolves this way; a new palette is centre-relative and lands the same DMX on both —
   [`FU-MANUAL-VENUE-VISIT-S11`](#fu-manual-venue-visit-s11).)
5. **The white/amber policy on a head that has both.** Extract should look brighter and cleaner
   than RGB-only at the same hue, which is the whole claim.
6. **A beam palette says out loud that it cannot carry a gobo** — the disabled rows with their
   reasons, rather than the attribute simply being absent.
7. **New from selection**, first on heads that agree, then on heads that differ: the first must come
   out *Generic*, the second *Per fixture*, and the toast says which.

New routes, classes or fields need a **restart** — the backend hot-swaps changed handler bodies but
not new surface area, and the desk may be driving a live rig. Ask the operator first.

## `FU-MANUAL-RUN-STATE-TWO-SESSIONS`

**Desk, tablet and MIDI surface agree on the show** · from server-owned Next, 2026-08-20

Standby and the cue-fade animation moved out of the browser and into `CueStackManager`, broadcast
as `cueRunStateChanged`. Integration tests cover the frame reaching a second socket and the
runner slice adopting it, but three things only a real session can show:

* **Timing.** The client animates from `fadeElapsedMs`, so a following session's fade should look
  like the desk's, not lag or jump. A phone on wifi is the interesting case.
* **The MIDI surface.** GO on the X-Touch goes through `advanceStack`, which now fires the armed
  standby. Arm cue 7 in the prompt book, press GO on the surface, and cue 7 should fire — the
  surface previously had no idea a cue was armed.
* **Auto-advance stepping once.** The client stopped calling the server when its countdown
  finishes (the backend's timer already advances and broadcasts). With three sessions open on an
  auto-advancing stack the show must step one cue per cue, not three. Pausing (open a cue-edit
  Live session, or the surface's Pause binding) should stop the countdown bar everywhere, not
  leave it completing into nothing.

**Test**: desk browser + phone + X-Touch on one show. Arm from each surface in turn and check the
NEXT pill on the others; GO from each and watch the fade animate everywhere; open a fourth session
mid-fade and confirm it joins part-way rather than replaying; then run an auto-advancing stack for
several cues with all sessions watching.

**If a session lags or double-steps**, the levers are in `useShowTransport` /
`applyServerRunState` — not in the backend, which sends one frame per transition, and one per stack-list write that can move the next, by design.

## `FU-MANUAL-EDITOR-INPROCESS`

**Script editor compiling while the rig is live** · from `FU-DIST-KCS-RETIRE`, 2026-08-18

The one property the retired compiler server actually provided beyond `/highlight` was **process
isolation**. Editor highlighting (every pause in typing) and completion (most keystrokes) used to
run in a separate JVM on port 8321; they now run in the JVM that drives DMX.

`ScriptEditorService` bounds this — one below-normal-priority daemon thread, superseded requests
dropped rather than queued, a 10 s response cap — but that caps *concurrency*, not cost. A compile
is 0.2–0.6 s of real work now competing for heap and CPU with the output loop, and no unit test can
speak to that.

**Test**: with a cue stack running and FX live on real fixtures, open the script editor and
type continuously for a minute in a GENERAL script — enough for many highlight and completion
round-trips. Watch for output stutter, dropped frames, or audible hesitation in moving-head motion.
Repeat with an FX_CALC script, whose template differs.

Also watch the **client** side now, which `FS-EDITOR-DEBOUNCE-DIRTY` changed (lighting-react
`a402981`): the editor reports every keystroke to React instead of one value per 500 ms of idle,
so the surrounding sheet re-renders per character where it used to coalesce. The compile and
completion traffic this check was written for is untouched — that still runs through the widget's
own debounce — so what to look for is local typing latency in the editor, not new server load.

**If it stutters**, levers in order of bluntness: raise the client-side debounce, drop autocomplete
on lower-powered desks, or gate the editor routes on the rig being idle. A second process is the
last resort — it's what this change removed.

## `FU-MANUAL-FX-TEMPLATE-COLOUR`

**A palette retune moves a running FX** · from the positional-palette removal, 2026-08-24

The positional colour list is gone and an FX's colour parameter names a **colour palette**
instead (`pal:{uuid}`). `PaletteColourSourceTest` covers the grammar, the fixture-free resolution
and the cache invalidation, but the payoff is a rig behaviour and the path is long: registry
invalidation → `PaletteRegistry.versionFor(refs)` → `TypedParams`'s colour caches → the next
tick's `calculate`. A stale cache looks exactly like "nothing happened".

**The check.** Create a generic colour palette on `/palettes`. Add a `ColourCycle` ad-hoc FX
whose `colours` mixes it with a literal, and confirm the chase runs those colours. Then **retune the
palette** and watch the running chase follow within a tick without re-firing anything.

Three things worth checking in the same sitting, each of which a single-FX retune cannot show:

1. **A programmer layer's FX follows too.** That path deliberately froze its colour source at
   include time (version pinned to `0L`) when the source was a palette; it is live now, and that is
   a behaviour change rather than a port.
2. **A mixed group degrades as documented, and this is the one to look hardest at.**
   `resolveColourGeneric` resolves as though the head were RGBW, so an RGBW/RGBWA head should match
   the same palette applied as a **layer**. An RGB-only head does *not* get the plain hex: the
   neutral has already been taken out of RGB and its white byte is dropped, so `#FF9D4A` arrives as
   `#B55300` — dimmer and more saturated. Confirm that is tolerable on the real rig. If it is not,
   the fix is one line (resolve `RGB_ONLY` in `resolveColourGeneric`) and it inverts which class of
   head is exact — worth deciding with lamps in front of you rather than from the arithmetic.
3. **The delete guard sees the reference.** Deleting a palette an FX parameter names should 409
   with an `fxReferenceCount`, not succeed and leave the chase running white. This is the one arm
   with no unit coverage of its JSON scan.
4. **A palette *list* change still reaches the chase** (sweep item C4, 2026-08-26). The colour
   version is now per palette uuid, so editing an *unrelated* palette must leave the chase
   running (that is the point), while creating, renaming or deleting one — which drops the whole
   cache — must still move it. The sharpest case: point a `colours` entry at a uuid that has no
   palette, confirm it runs white, then create a palette *with that uuid* (import or clone) and
   confirm the chase picks it up. Watch for a stutter in the same sitting: `invalidateAll` now
   re-reads every requested palette on the route thread *before* publishing the bump, so a list
   change on a palette-heavy show costs N transactions at once against a size-1 pool
   (`FU-TMPL-REWARM-BOUND` holds the bound if it bites).

**If it fails at step 1**, suspect the pre-warm: `prewarmPaletteColours` runs on the request thread
at every spawn site, and a missed one means the first resolve happens on the 50 Hz loop.

## `FU-MANUAL-PALETTE-TOURING`

> **Core case CLOSED on the rig, 2026-08-22** (looks-and-layers session 4). Against the live test
> desk on 8413: a bound Look on `freedom-par-hex`, a cue layering it, GO, then a `PUT` changing the
> Look's colour — the fixture's DMX output went `255,0,0` → `0,0,255` with no re-fire. The feature's
> whole payoff, seen for the first time outside a unit test. **Three extensions below are still
> unseen** and are what keeps this item open; if none of them matters to you, close it.

**A Look edit moves a live cue** · Programmer redesign Session 4, 2026-08-14 · re-scoped for Looks
2026-08-21

Session 4 was verified on a live rig for record, include, apply, cue-side badges and health, and
Make Hard at both levels. The behaviour that was **not** verified on stage was the point of the
feature: edit a Look while a cue depending on it is live and watch the output move without
re-firing. That is now done for a colour Look on a single head.

Republish-on-Look-edit is unit-covered (`LookRepublishTest`) but the path is long — `LookRegistry` invalidation →
version-counter re-check → `replaceCueAssignments` (which preserves the crossfade weights in `CueFades`, unlike
`setCueAssignments`) → the controller write. A stale cache or dropped republish looks exactly like
"nothing happened", indistinguishable from operator error unless someone is watching lamps.

**What remains untested**, all three of which a single-head colour edit cannot show:

1. **Two heads, so per-fixture resolution matters** — one Look resolving to a different value per
   head. Trivial for colour, load-bearing for position.
2. **A position Look on a moving head**, where the per-head difference is the whole point.
3. **Mid-crossfade**: edit a Look layered by the *incoming* cue while the fade runs and confirm it
   continues rather than snapping. That is the `CueFades` weights' preservation, and the reason the
   republish goes through `replaceCueAssignments` rather than `setCueAssignments`. This is the one
   worth actually doing — it is the longest path and the least likely to be right by accident.

The "both dependency paths" note is void: the `ref:` value grammar retired in session 4, so the
indexed FK query is the only path a cue can depend on a Look through.

## `FU-MANUAL-LAYER-PRECEDENCE`

> **Core case CLOSED on the rig, 2026-08-22** (looks-and-layers session 4). One cue, two layers on
> `freedom-par-hex` — Bright (dimmer 255) then Dim (dimmer 60): the fixture sat at **60**, not 255,
> so within-cue composition really is ordered override for intensity and not HTP max. Flipping the
> two layers' `sortOrder` and re-applying flipped the winner to 255. **The cross-cue, amount and
> blend-mode extensions below are still unseen.**

**Layered intensity is later-wins, not HTP** · Looks-and-layers Session 1, 2026-08-21

The named behaviour change of the cook step, and the one an operator could reasonably be surprised
by: **within one cue**, stacking a dim layer over a bright one really does dim, because within-cue
composition is strict ordered override for every attribute. Across cues, HTP still applies. Unit
tests pin both, but "does this feel right at the desk?" is not something a test answers.

**Done**: one cue, two layers on the same fixture — layer 1 dimmer 255, layer 2 dimmer 60. GO: the
fixture sat at 60, and reordering flipped it to 255.

**Still to do**, and the cross-cue half is the one that matters, because it is the *pairing* an
operator gets surprised by rather than either rule alone: a second cue also asserting dimmer 255 on
that fixture — with both cues live the fixture must go to 255, because cross-cue is still HTP. Then
set layer 2's amount to 0.5 and confirm 120 (mixing halfway from layer 1's 255... 127), and its
blend mode to MAX and confirm 255.

Also worth confirming on the rig: a layer whose Look runs a colour *FX* beats a later layer
setting colour statically, because FX sit above static values regardless of layer order. That
is the one place layer order does not govern, and the only cure is the layer's `stomp`.

**And now the cure itself**, since `FU-LOOK-STOMP-WITHIN-CUE` landed: set `stomp` on the later
(static) layer and confirm the FX below goes quiet while the static colour holds. Then clear it
and confirm the FX comes back **without restarting its phase** — that is the whole reason it
suppresses rather than removes, and a respawn would be visible as a hitch on a slow chase. Worth
doing on the rig rather than trusting `FxEnginePipelineTest`: the test asserts the instance survives
and paints again, not that the eye sees no step. Then repeat it on the **programmer** stack, where
the FX being suppressed sits in the priority band that is otherwise exempt from suppression.

## `FU-MANUAL-SPEED-MASTERS-RIG`

**Two masters driving one show** · **backend restart required first (new classes)** · Programmer
redesign Session 5, 2026-08-14

Session 5 shipped with a restart outstanding, so **no part of the speed-master bank has run against
the rig**. `SpeedMasterBankTest` pins the tick-interval arithmetic (the old `toLong()` truncation
ran 120 BPM at ~125, which with two masters is *relative* drift at 120:60 ⇒ 2.05:1) and
`SocketMessageWireFormatTest` pins the `speedMasters.*` wire format, but the single-engine-pass
composition — one `ControllerTransaction` per frame however many masters ticked — has only ever
been exercised by tests.

**Coordinate the restart with the user first; it may be driving a live rig.**

**Test**: restart → confirm the default bank seeds and the ShowBar masters strip reads and taps
master 1. Then put a position wave on master 2 at half master 1's BPM and a dimmer chase on
master 1, both on the same fixtures → confirm a visibly 2:1 ratio held over several minutes
(drift is what the deadline timer fixes and only shows up over time). Tap master 2 → only its
FX changes rate. Check the surviving master-1 entry points still land on master 1: script
`setBpm`/`tapTempo`, the AI `set_bpm` tool, and `PUT /project/{id}/speed-masters/{mid}` with a
`bpm` (which must retune the *live* clock, not just the stored default).

While there, check the per-master beat dots — every `BeatIndicator` pulses from the keyed
`speedMasters.beat` stream now, so the dot beside a master-2 FX should track master 2. Watch
the **master 1** dots in particular (the strip's M1 tile *and* the FX panel's): sweep item D2
moved them off `beatSync` onto the keyed stream, which needed master 1's real uuid resolved
client-side — a dot that stays an empty ring forever is that resolution failing. The local
interpolation is also load-bearing there for the first time: `beatSync` used to (accidentally)
arrive every beat, and the keyed stream genuinely throttles to every 16.

## `FU-MANUAL-UPDATE-APPLY`

**In-app update, end to end on Windows** · Windows in-app updates, 2026-08-17 ·
**Unblocked** — `FU-MANUAL-DIST-INSTALL` passed 2026-08-19, so there is now a confirmed-installing
build to upgrade from. This is the next one to run.

Everything from `POST /update/apply` onward is unautomatable: the marker protocol is round-tripped
in one JVM by `UpdateMarkerRoundTripTest` and the PowerShell command line is pinned by
`WindowsUpdateApplyTest`, but no test can observe a real launcher exiting, a UAC prompt, or
`msiexec` replacing files in `C:\Program Files`.

**Upgrade mechanics** — this is what proves the UpgradeCode fix worked:

1. Install `v1.1.0` on a clean VM. Note the install directory and **whether UAC prompted** — that
   answers per-machine vs per-user, a one-way door that must be settled before the first release.
2. Add/Remove Programs shows **one** `lighting7`.
3. Install `v1.1.1` by double-click → still **one** entry, version bumped, one Start-menu shortcut,
   `%APPDATA%\lighting7\` untouched (DB, `local.conf`, logs survive).
4. Repeat with `msiexec /i <msi> /qb /norestart /l*v %TEMP%\l7.log` — the exact command the apply
   flow issues. Confirm the behaviour **while the app is running**, and grep the log for
   `RemoveExistingProducts`.
5. Install `v1.1.0` over `v1.1.1` → expect a downgrade refusal, not a silent side-by-side.
6. Confirm a user-chosen install directory (`--win-dir-chooser`) is honoured across the upgrade.

**The in-app path**, in order: dev-build state → check with no release published (expect the
404/"nothing yet" state, not an error) → check with a release → download and verify →
**deliberately corrupt the staged MSI and confirm the launcher refuses it and keeps running** →
real apply → confirm the relaunch and the new reported version.

**Failure paths**: cancel the UAC prompt (expect exit 1602 recorded, desk back on the old version);
kill the wrapper mid-install; unplug the network mid-download (expect the `.part` gone, nothing
staged); fill the disk.

See [`docs/windows-updates.md`](../windows-updates.md).

## `FU-MANUAL-SCALER-PROJECT-SWITCH`

**Scaler state across project switches** · Control-surface Phase 9

Connect device → toggle **Blackout** on project A (confirm LED + stage) → switch to project B via
`/projects` → Blackout off on B (fresh holder) → switch back to A → Blackout still on, stage still
dark. Same for **Grand Master**. Verify a WS client open across the switch sees the correct
`surfaceScaler.state` payload at each switch and after toggling within the new project. A backend
restart no longer resets them — `FU-BE-SCALER-PERSISTENCE` landed in `7bcd109`, so confirm they
survive one.

## `FU-MANUAL-SUSPEND-PATH`

**Suspend-path sanity check** · Control-surface Phase 8

Run a script adding and removing 100 FX/sec while a MIDI fader runs at full 60 Hz on the same
attribute. Confirm no stage stutter, no WebSocket `channelState` lag, no coroutine leak on a thread
dump. No functional change expected — the suspend path delivers the same per-channel acks as the old
blocking path. Regression sanity check, not new validation.

## `FU-MANUAL-SURFACES-FLOW`

**End-to-end `/surfaces` flow** · Control-surface Phase 5

Connect the device → `/surfaces` shows it attached. Click **+** on a fader row, open MIDI Learn,
wiggle the physical fader → the binding appears. Switch banks via `BankSwitcher` → matrix rows
update. Validates the Phase 5 UI and Phase 3/4 wiring against real hardware edges (debounce,
device-side bank events, motor drive under load).

## `FU-MANUAL-DEAD-ASSIGNMENTS`

**Dead-assignment banner on a live rig** · Cue-authoring Phase 6, 2026-04-22

Backend logic for `DeadAssignmentsBanner` / `DeadPresetAssignmentsBanner` is stateless and
unit-covered; WS fan-out plus React rendering of dead markers after a fixture rename was never
validated end-to-end.

**Test**: rename a fixture in a patch, reload the cue editor, confirm dead markers appear on the
affected rows and Remove clears them. 10 minutes.

## `FU-MANUAL-CROSSFADE-C3`

**Crossfade smoothness and provenance after the republish rework** · Sweep item C3, 2026-08-26

C3 rebuilt what a crossfade frame recomputes: weight ticks now reuse the previous winner maps and
a cached FX-coverage set, and the composed state is published index-first. Unit tests cover
the composition values and the cache-invalidation edges; what they can't judge is the *feel* of a
long fade on real fixtures, or attribution in the live UI.

**Test**: run a 10 s+ crossfade between two full cues (dimmer + colour rows on every fixture) with
a handful of FX running. Confirm the fade reads as smooth (no stepping, no flicker on
FX-covered keys), pause/resume an FX mid-fade and confirm its keys hand over cleanly, and
at fade end check the provenance/Update views name the incoming cue — not the outgoing one — as
the owner of shared keys. 10 minutes.

---

## `FU-MANUAL-WALLCLOCK-RATE`

**Wall-clock FX with no rate master run unscaled** · Sweep item C6, 2026-08-26

`slotFor(null)` is slot 0 — master 1 — so a wall-clock FX with no rate master was being
scaled by master 1's `bpm / 120`. C6 gave `rateMasterSlot` a `NO_RATE_MASTER` sentinel, so it is
now genuinely unscaled. Both shipped wall-clock FX (`CandleFlicker`, `FluorescentFlicker`)
are STATEFUL and never read a phase, so nothing in-tree exercised the old behaviour — which is
also why this can only be judged on the rig, with an FX written for it.

**Test**: author a STANDARD + WALL_CLOCK `.fx.kts` definition (a slow colour fade over, say, 8 s)
and run it with no rate master assigned. Move master 1 from 120 to 200 BPM and back. The FX's
speed must not change. Then assign master 1 as its *rate* master and repeat: now it must speed up
and slow down with the fader. 10 minutes.

## `FU-MANUAL-RECONNECT-RESYNC`

**The reconnect resync heals a slept tab, and costs nothing visible** · frontend sweep
`FS-BUG-RECONNECT-RESYNC`, 2026-08-29

The client used to invalidate a hand-written 15-tag list on CLOSED→OPEN, under a comment claiming
"all REST caches"; twenty tags had no reconnect path at all. It now invalidates every tag but
`Auth`, derived from `REST_TAG_TYPES`, spread over waves of eight after a 250 ms debounce so the
burst doesn't land in one tick on a single-connection SQLite pool that is still warming up. The
timing is unit-tested against fake timers, but the numbers themselves are guesses: nothing in-tree
can say whether 250 ms + 150 ms per wave is imperceptible on a real reconnect, or whether the
serialisation it exists to avoid was ever going to bite.

**Test**: with a show running and the Programmer open on a busy rig, start the show from a
*second* browser, then sleep the laptop (or stop and restart lighting7) for a minute and wake it.
On reconnect the transport must agree with the other tab — GO live, no phantom grey-out — and the
fixtures table, all three stage views, the MIDI bindings page and the Updates tab must show current
data without a manual reload. Watch the network panel across the reconnect: requests should arrive
in small groups roughly 150 ms apart rather than all at once, the whole resync should be done
inside about a second, and there should be no visible stall in DMX output. Then pull the network
cable for two seconds and plug it back in — the flap must produce exactly one resync, not one per
transition. Repeat once signed in as an **operator** rather than an admin, which is the case where the
role-gated families must produce no requests at all. 15 minutes.

## `FU-MANUAL-WS-SINGLE-PARSE`

**No bridge lost a frame when the WebSocket parse moved into the connection** · frontend sweep
`FS-PERF-WS-SINGLE-PARSE` + `FS-WS-ERROR-ISOLATION`, 2026-08-29

Every inbound frame used to be `JSON.parse`d once per bridge — 24 of the ~27 parsed it
unconditionally and threw it away, against a `channelState` firehose running at up to ~40 frames/s
per universe on the thread that also paints the grid. The connection now parses each frame once and
hands every bridge the same object, and `notifyEvent` wraps each subscriber in its own try/catch so
one that throws can no longer starve the ones registered after it. Two of the bridges
(programmer, speed masters) lost hand-rolled substring pre-filters in the process, and the six
`handleOnMessage` bridges now take a parsed body rather than the raw event. This is a **code-read**
change: the parse count is arithmetic, not a measurement, and nothing in-tree exercises all
twenty-eight bridges against a real server.

**Test**: with the desk running and DMX moving (an FX on a group is enough), open the client and
work each WS-fed surface in turn, confirming each still updates live from a *second* browser rather
than only from its own actions — the fixtures grid and channel values, the universes list, the
Programmer (set a value, go Blind, watch provenance), the cue list and the show bar's live/next
cursor, prompt books, the patch and rigging pages, the stage regions and park views, the MIDI
`/surfaces` page (bank change and a learn), Cloud Sync (run a sync and watch the log stream), the
Updates tab, and the speed-master BPM readout including its beat indicator. Then restart lighting7
under the client and confirm every one of those recovers on the reconnect. Finally, watch the
browser console throughout: a `WebSocket: a message subscriber threw` line is the new isolation
firing and means a real bug to file, and no frame should ever be reported as unparseable. 20 minutes.

## `FU-MANUAL-SAVELOOK-INVALIDATION`

**A layer-scope drag no longer refetches the fixture list** · frontend sweep
`FS-PERF-SAVELOOK-INVALIDATION`, 2026-08-30

`saveLook` used to invalidate `Fixture` and `GroupList` on every PUT. `LookRowStore` writes a
rows-only body every 400 ms for the length of a layer-scope drag, so each tick refetched the
fixture list — 48 consumers client-side, a capability read per fixture server-side — and handed
every consumer a new array identity mid-drag. Those two tags are now sent only when the body writes
`fx`. The Look compatibility they once refreshed is gone (absolute-looks plan P7).
This is a **code-read** change: the saving is arithmetic over a request that is no longer sent, not
a measurement, and nothing in-tree drags a real grid against a real server.

**Test**: on a rig with enough patched fixtures to make the list expensive, focus a LOOK layer in
the Programmer and drag a value across several targeted heads for a few seconds. The grid must stay
responsive and the rows must not visibly rebuild under the drag; in the network panel the 400 ms
saves should appear with **no** accompanying `GET /fixtures` or `GET /groups`. Then rename a Look
and delete one; both must still refresh the library. 10 minutes.

---

## `FU-MANUAL-FADE-DISPATCH`

**Fades animate identically now that progress never passes through Redux** · frontend sweep
`FS-PERF-FADE-DISPATCH`, 2026-08-30

The fade/auto-advance animation used to dispatch `setFadeProgress`/`setAutoProgress` into the
runner slice once per rAF, re-rendering every `selectStackRunner` subscriber ~60×/s and putting
four deep-scanned slices in front of the dev invariant middleware per frame. The slice now stores
a write-once `(startMs, durationMs, cueId)` descriptor per animation and the drawing components
compute progress locally (`useAnimatedProgress`). This is a **code-read** change: jsdom's rAF is a
16 ms timer and no automated test watches a real fade draw, so smoothness and the timing seams are
asserted, not measured.

**Test**: run a stack with a long fade (5 s+) on `/show`. GO — the row's fade bar and the FADING
countdown must animate smoothly to completion, the done tick must appear exactly once, and an
auto-advance cue must count down and roll on as before. While the fade runs, open the same show on
a second browser/tablet: it must join mid-fade at the right point, not restart from 0. Press BACK
mid-fade (the bar must stop and the cursor return) and re-fire the live cue from another surface
(the fade must restart). Then the point of the change: with the Programmer grid on screen during a
long fade, the grid must feel no busier than the idle state — and in a dev build, a Performance
profile during a fade should show no `runner/setFadeProgress` dispatch storm. 10 minutes.

---

## `FU-MANUAL-FADE-SHOWBAR`

**The show-bar chrome sits out a fade; the FADING countdown still reads right** · frontend sweep
`FS-PERF-FADE-IN-SHOWBAR`, 2026-08-30

The bar used to take the remaining fade time as a per-frame prop, so every tile in it — the speed
masters included — reconciled ~60×/s for the whole of every fade, on every view that mounts the
bar. It now takes the fade's write-once descriptor, is memoized, and runs its own countdown off a
100 ms interval. This is a **code-read** change: no automated test watches a real countdown tick or
can see a reconcile storm, so the 10 Hz readout and the memo actually holding are asserted, not
measured.

**Test**: run a long fade (5 s+) on each of `/show`, `/programmer` and the Prompt Book. The amber
FADING badge must appear at once, count down smoothly in 0.1 s steps to the real fade length, and
vanish when the fade completes — no badge stuck on screen, none flickering. While it counts, the
speed-master tiles must stay live (beat indicator still pulsing, TAP still responsive) and a dev
Performance profile during the fade should show the bar's subtree rendering ~10×/s, not 60. On
`/programmer`, drag a slider mid-fade — the grid must feel no busier than idle. 10 minutes.

---

## `FU-MANUAL-PROGRAMMER-MEMO`

**Non-fade `/programmer` traffic no longer re-renders the whole grid subtree** · frontend sweep
`FS-PERF-PROGRAMMER-MEMO-BARRIER`, 2026-08-30

`ProgrammerBody` (the grid, action bar and scope band below the page's chrome) had no memo
barrier, so any re-render of `ProgrammerPage` — a `useProgrammerSummaryQuery` refresh, a project
refetch, anything upstream of the bar — reconciled the entire subtree even outside a fade. It is now
wrapped in `React.memo` on its one primitive prop (`projectId`), and (found in the
`FS-PERF-PROVENANCE-REFETCH` review) no longer holds a summary subscription of its own — the Revert
handler reads the include target at click time, because a subscription held by the barrier component
is a wake `memo` cannot block. This is a **code-read** change: no automated test watches a reconcile
storm, so the barrier holding is asserted (the grid-never-remounts test still passes), not measured.

**Test**: on `/programmer`, drive summary traffic that doesn't touch the grid — Include/Update/Record
from another surface — while a dev Performance profile is running. `ProgrammerBody` itself and the
grid/rail/scope-band subtree should not re-render on that traffic; the toolbar leaves that draw
summary state (`ProgrammerSourceStrip`, `ProgrammerActionBar`, the sheets host) legitimately do,
since they subscribe for what they render. After a Revert, the previously included cue must still
re-Include (the handler now reads the target at click time). Toggle Groups and switch the
Output/Local scope segment as before; the grid must still re-render (never remount) and behave
identically to before this change. 10 minutes.

---

## `FU-MANUAL-PROVENANCE-REFETCH`

**`programmerRevision` ends the crossfade refetch storm without stranding off-connection writes**
· frontend sweep `FS-PERF-PROVENANCE-REFETCH`, 2026-08-30

A crossfade's weight ticks republish `provenanceState` at ~20 Hz, and every frame made every tab
re-request `programmer.state` (~10 requests/s per tab for the whole fade). Each frame now carries
a monotonic `programmerRevision` that weight ticks don't bump, and the client refetches only when
it moved. This is a **code-read** change; the stranding risk (a skipped refetch that should have
fired) is exactly what only a rig can prove.

**Test**: run a long crossfade (≥10 s) with the browser's network/WS inspector open on the
programmer socket — during the fade there should be at most a couple of `programmer.state`
requests (fade start/end), not a steady ~10/s stream. Then, mid-fade, write a programmer value
from an off-connection source (a MIDI CC twist, or a second tab): the first tab's grid must show
the new value within ~a quarter second, both mid-fade and after the fade completes. Locate and a
palette apply mid-fade should behave the same. 10 minutes.

---

## `FU-MANUAL-MOBILE-SHEET-FADE`

**The phone cue-list sheet and the desktop cue-stack view stay smooth on a big stack**
· frontend sweep `FS-PERF-MOBILE-SHEET-FADE`, 2026-08-30

The phone runner's cue-list sheet used to prop-drill `fadeProgress`/`autoProgress` from `ShowPage`
into every rendered `MobileCueRow`, and each row recomputed `completedCueIds.includes(cue.id)` —
O(n) per row, so O(n²) over a 200-cue stack, on every fade frame, on a phone. Rows now read their
own fade/auto-advance via `useCueFade`/`useCueAutoProgress` (gated by `fadeStackId`, only truthy
for the active row), `MobileCueRow` is memoized, and the done-tick is a hoisted `Set`. The review
found the desktop cue-stack view (`StackDetail.tsx`) had the identical `completedCueIds.includes()`
cost, so that got the same `Set` hoist in this landing. This is a **code-read** change: no
automated test watches a reconcile storm or profiles a real device, so the mechanism is asserted,
not measured.

**Test**: on a project with a 100+ cue stack, open the phone runner (`/show` on a phone or a
narrow/touch-emulated viewport) and open the cue-list sheet mid-show with a dev Performance profile
running. Fire a GO with a multi-second fade: only the active row's fade/auto-advance chrome should
animate and re-render per frame, other rows must not flash or reconcile, and the done tick must
appear exactly once per completed cue. Tap a row to select a cue and confirm `onSelectCue` still
fires for the tapped row specifically (not the previously-active one). Then repeat the same big-stack
fade on desktop `/programmer`'s cue-stack panel and confirm the same smoothness. 10 minutes.

---

## `FU-MANUAL-PROMPTBOOK-FADE`

**A live cue's fade in Prompt Book animates without re-rendering every other cue in the show**
· frontend sweep `FS-PERF-PROMPTBOOK-FADE-DRILL`, 2026-08-30

`fadeProgress`/`fadeRemainMs` used to be prop-drilled from the page into every rendered
`PromptBookCueCard` in the whole show, ~60×/s during a fade. The live card now reads its own fade
via `useCueFade`, and the card is memoized against the page's own stable per-row callbacks, so a
fade frame re-renders only the one card that is actually fading. This is a **code-read** change:
no automated test watches a reconcile storm.

**Test**: open a multi-stack Prompt Book with several dozen cues expanded, open a dev Performance
profile, and fire a GO with a multi-second fade. Only the live (green) card's amber fade bar/badge
should animate and re-render per frame; other cards must not flash or reconcile. The fade bar must
still reach 100% and clear at the same moment the card drops out of "fading". Toggle a card's
expand/collapse and edit a cue name/number mid-fade to confirm the memoized card still responds to
its own prop changes. 10 minutes.

---

## `FU-MANUAL-CURSOR-OWNERSHIP`

**The transport's two reconcile effects became one, and the dead cache standby copy is gone**
· frontend sweep `FS-ARCH-CURSOR-OWNERSHIP`, 2026-08-30

`useShowTransport`'s two runner↔server reconcile effects merged into a single effect (same
change-detection semantics, one ref more), ShowPage now reads the server cursor through the
transport rather than hand-computing it, and the never-read `CueStack.standbyCueId` cache copy was
deleted. The pinned behaviours (deferred reorder mid-fade, GO/BACK not restarting a fade, the
two-cursor marker) are unit-tested, but the transport is the most live-desk-critical path in the
tree and the merge is exactly the kind of refactor whose subtle diffs only two real sessions show.

**Test**: two sessions on one show. Session A runs GOs with multi-second fades; session B follows.
Confirm B's marker, NEXT pill and done ticks track A through GO, BACK, re-arm (standby), a cue
reorder mid-fade, and "make live" onto another stack. Then background B's tab for a minute while A
advances several cues, foreground it, and confirm B converges on the right live/next cursors and
done ticks without a stuck fade or a spurious fade replay. On A, confirm its own GO never restarts
or stutters the fade it is drawing, and that a standby armed mid-fade survives the fade ending.
10 minutes.

---

## `FU-MANUAL-CODE-SPLITTING`

**Three route/component chunks now arrive after boot rather than in it**
· frontend sweep `FS-PERF-CODE-SPLITTING`, 2026-08-30

The app was one 4.0 MB entry chunk; it is now a 2.0 MB boot payload plus three lazily-fetched
chunks — Stage (`@react-three/*`), Prompt Book (`react-pdf`/pdfjs) and the Kotlin script editor
(`kotlin-playground`). (A fourth, the Lux chat panel, went with the in-app AI chat.) The split is measured from the
build output, not profiled, and the checks that matter are the ones a build can't make: that the
chunks actually load from the packaged installer's static resources, and that the fallbacks read as
"loading" rather than "broken" at desk latency.

**Test**: from a packaged install (not the Vite dev server), hard-reload the desk and confirm the
login screen paints noticeably sooner than before, then visit `/stage`, `/prompt-book`, a script in
`/scripts`, an FX editor in `/fx-library`, and a cue's trigger editor inside Show. Each
should show a brief spinner and then the real surface — never a blank pane, a console 404 on a
`/assets/*.js` chunk, or a stuck spinner. Repeat the Stage and Prompt Book visits with the desk's
network cable pulled, since these are the first assets the desk fetches *after* boot and a desk
runs offline: they are served by lighting7 itself from `src/main/resources/static/`, so they must
still arrive. 10 minutes.

---

## `FU-MANUAL-COLLAPSED-PANELS`

**A collapsed overview panel is gone, not merely flat** · from the frontend sweep's Layout cluster,
2026-08-30 (`FS-PERF-COLLAPSED-PANELS`, lighting-react `52660a6`)

Layout rendered all four overview panels on every route, with visibility switching only the CSS
grid rows — so on a live rig the mini-stage kept re-rendering its markers, the FX panel kept a
beat interval running and the cue-slot panel kept its queries and listeners alive behind a
zero-height container while the operator was on some unrelated page. Each panel is now a wrapper
plus a body, and the body unmounts once the collapse animation finishes. This is a code-read win,
not a profiled one, and the three things a build cannot check are the animation, the reopen, and
the drag.

**Test**: with a patched rig outputting and the programmer holding values, open all four overview
panels, then close each one and watch it *animate* shut rather than snap — the body is held for
200 ms precisely so it can. Reopen each immediately and confirm it comes back populated with no
spinner and no "No fixtures placed yet": the mini-stage should show live marker colours at once,
the FX panel a BPM and a beating dot rather than a dash. Then leave a panel closed for two
minutes and reopen it — past RTK Query's cache retention this one *may* show a brief spinner, which
is correct; what must not happen is an empty state where data exists. Navigate to `/users` with all
four closed and confirm the desk is quiet. Finally, with the cue-slot panel open and the Busk
view in *Edit layout*, start dragging a library row toward a slot and — without releasing — have a
second person click the cue-slot toggle in the toolbar; the drop must still land, not vanish
(lighting-react `6365894`). The panel's own long-press edit mode is gone: a slot's cross and its
drop targets now follow busk edit mode, so this is the gesture that reaches them. That last
step is the one genuinely open question in the cluster: the body is held mounted through the drag,
but the wrapper still collapses to zero height, and if dnd-kit re-measures droppable rects rather
than using the ones cached at drag start, the drop resolves to nothing anyway. If it does vanish,
the fix is to hold the wrapper open too, not just the body. 10 minutes.

---

## `FU-MANUAL-CUE-REPUBLISH-FRAME`

**A cue expanded on one client refreshes when another client retunes a Look it layers** · frontend
sweep `FS-BUG-CUE-TAG-STALE`, 2026-08-30

`GET /cues/{id}/cooked` is tagged `Cue`, and until now nothing invalidated `Cue` from any socket
frame — the two library CRUD signals deliberately don't fire for a contents edit, so a retune moved
the rig while a second tab's read-only grid held pre-edit values indefinitely on a healthy socket.
`republishForSourceEdit` now broadcasts `cuesRecomposed` naming every cue that layers the edited
record, and `store/cues.ts` invalidates exactly those ids. The backend half has an integration test
(`LookRepublishTest`); the client bridge and the two-tab behaviour do not, which is what this check
is for.

**Test**: two browsers on `/show`, same project. In A, expand a cue that layers a Look and note a
composed value. In B, retune that Look (change a colour and save). A's grid must show the new value
within a beat, with no reload — and the network panel should show one `GET /cues/{id}/cooked`, not
a refetch of the whole cue list. Repeat with the cue **dark** (never fired), which is the case the
frame is deliberately wider than the REST field of the same name to cover. Then repeat both with a
palette instead of a Look. Finally check the storm guard: with a Look library open in A, do a
handful of rapid saves in B and confirm A issues one cooked read per save, not a cue-cache-wide
refetch. 15 minutes.

---

## `FU-MANUAL-WS-SEND-DROPPED`

**What it proves**: every WebSocket write used to be `if (readyState === OPEN) ws.send(...)` with no
return value, so a programmer set, a Blind press, a blackout, a park, a TAP — all of them — were
discarded in silence for however long the reconnect backoff was sleeping (up to 30 s). The write
path now reports the drop as a toast, and the controls that promise an immediate rig change go
disabled while the socket is down. There is deliberately **no replay queue**: flushing a
minute-old blackout on reconnect would move the rig behind the operator's back.

**Test**: with the desk running and a browser on `/programmer`, pull the backend's network (or stop
the app) and watch the connection pill go red. Then, without reconnecting:

1. Drag a dimmer cell in the grid — the cell must not open at all (mouse *and* Tab-then-Enter), and
   the hover text should say the desk is unreachable. Confirm a cell that Output scope has already
   made read-only still says *its* reason, not the connection's.
2. Press Blind in the programmer's action bar (beside Clear — the bar has no Blind since
   `PD-BLIND-ON-PROGRAMMER`), and blackout / GM on `/settings/surfaces` — all three disabled, and
   Blind's hover text says the desk is unreachable.
3. On `/channels`, in Edit mode: the level sliders, the park/unpark affordances, Unpark All, and
   both "…at Value" buttons are refused, and the park tooltip and its context-menu item say the
   same thing.
4. TAP and the BPM readout in the show bar are disabled; a fixture-detail sheet's attribute sliders
   are read-only; a busking property pad takes no press.
5. Start MIDI Learn while offline — the dialog must show a reason rather than spinning forever.

Exactly one toast should have appeared across all of that (they share a sonner id). Then restore
the network: the pill goes green, every control comes back live, and **nothing queued fires** — the
rig must not suddenly blackout or move. Finally check the race the disable can't cover: begin a
drag with the desk up, pull the network mid-drag, and confirm the one toast and no stuck state.
15 minutes.

---

## `FU-MANUAL-CHANNEL-FANOUT`

**What it proves**: a multi-channel value subscription used to be woken once per changed channel per
33 ms batch, so a collapsed multi-head bar or a large group row reran its whole snapshot dozens of
times a frame to produce one render. Those wake-ups are now coalesced onto a microtask, one per
batch — which moves every multi-channel reader (the fixtures sheet's rows, the group cards, the
virtual dimmer, the stage views) from a synchronous notification to a deferred one. Single-channel
readers are unchanged and still synchronous. This is a code-read change with **no measurement**: the
risk is not the saving but a wake-up that stops arriving, and a value that silently stops tracking
the rig looks exactly like a rig that isn't moving.

The 3D stage is the case to watch hardest. `FixtureModel`'s `useLiveColour` writes **straight to the
scene**, deliberately outside React, so it has no reconciler to cover a missed wake-up; it now
coalesces too, which is where most of the saving is (a seven-channel colour beam was reapplying its
whole colour seven times a batch, per fixture). A microtask drains before paint, so a beam should
still change on the same frame it always did.

**Test**: with the desk running and DMX flowing, on `/fixtures`:

1. Run an FX on a group and watch a *collapsed* multi-head bar row and a group row. Both must track
   continuously — colour swatch, dimmer bar, the non-uniform indicator — with no visible stutter,
   staleness or lag against a single-fixture row beside them.
2. Expand the same bar and confirm the element rows and the parent agree.
3. Drag a group colour on a group card and confirm the swatch follows the drag at input rate, then
   settles on the value the sheet shows.
4. On the 3D stage, run a colour FX on an RGBW/A/UV fixture with a separate dimmer and watch
   the beam: hue and brightness must follow beat for beat, with no visible step or hold. Then pull
   the dimmer down and confirm the beam darkens without the hue shifting.
5. Open a stage view in Blind, change a colour in the programmer, and confirm the stage repaints —
   this is the derived `createProgrammerChannelSource` fan-out, a different notifier from the wire.
6. Leave a stage view and the sheet open side by side through a crossfade; they must not diverge,
   and neither may end the fade holding a value the rig has left.

Then the teardown case the coalescing has to get right: filter the list hard enough to unmount most
rows mid-FX, clear the filter, and confirm every returning row is live rather than frozen at its
last pre-unmount value. 15 minutes.

---

## `FU-MANUAL-MARQUEE-COUNT`

**What it proves**: `batchCountFor` used to recompute the marquee's "Applying to N" count from
scratch for every rendered cell on every pointer-move frame — an O(rows × columns) reduce over the
whole selection, repeated per visible cell. That count is now hoisted into one `useMemo` keyed on
the cell selection and the row list, so it's computed once per selection change rather than once
per cell per frame. This is a code-read change with **no measurement**: the risk is not the saving
but a count that goes stale or wrong, since the memo's correctness depends on `cellSelection` and
`rows` identity actually changing when the underlying selection does.

**Test**: with the desk running, on `/fixtures` with a large list (enough rows/columns to make the
old per-cell recompute visible as lag):

1. Drag a marquee across many rows and columns and confirm the drag itself stays smooth — no visible
   stutter or dropped frames while the selection grows.
2. Hover a cell inside the marquee and confirm the "Applying to N" popover shows the right count —
   the upper bound across every selected column, matching what a commit would actually write (a
   collapsed multi-head bar's cell counts its heads, not 1).
3. Extend or shrink the marquee (drag further, or click to clear and reselect) and confirm the count
   updates to match the new selection — it must not stick at a stale number from the previous drag.
4. Commit a write over the marquee (e.g. a colour drag) and confirm what actually lands matches what
   the popover promised.

10 minutes.

## `FU-MANUAL-CHANNEL-THROTTLE`

**The channel stream still settles on its final value with no idle timer running** · frontend sweep
`FS-WS-DEBOUNCE-TICK` + `FS-PERF-LITKEYS-ALLOC`, 2026-08-31

`debounceMapUpdates` was a `setInterval` that kept ticking until a tick found an empty batch; it is
now a throttle that remembers the last emit time and arms a `setTimeout` only while something is
pending, so no timer is alive when the rig is still. The risk is entirely at the *end* of a burst:
the last batch of a fade must still be delivered, not left in the pending map. `useLitFixtureKeys`
changed on the same 33 ms path — it now counts matches against its cached set and allocates a new
one only on divergence, so a fade that moves levels without lighting or darkening anything must
still return the identical set. Both are **code-read** changes; nothing here was measured.

**Test**: with the desk running and DMX moving:

1. Run a slow fade to a settled level (a cue with a long fade, or a fader move) and confirm the
   channel readouts on `/channels` and the fixtures grid land on the *exact* final value — not one
   batch short of it. Repeat a few times: an off-by-one-batch bug shows as a value that sticks a
   step below where the desk actually is, and only sometimes.
2. Blackout and confirm everything reads 0 rather than freezing at the last mid-fade value.
3. On `/fixtures`, switch the list to the "only lit" filter, then fade a group up from zero and back
   down. Rows must appear as fixtures cross above zero and disappear as they reach it, and the list
   must not flicker or reorder during the middle of the fade, when membership is unchanged.
4. With the filter still on, park a channel and unpark it, and confirm the row list follows.

10 minutes.

## `FU-MANUAL-PALETTE-COLD-OPEN`

**The first ⌘K of a session opens fully populated** · frontend sweep `FS-PERF-PALETTE-QUERIES`,
2026-08-31

The command palette is mounted on every route and used to hold six list subscriptions open while
closed — refetching and re-rendering on every fixture, group, park and channel-mapping
invalidation, on pages that show none of them. Those queries are now skipped until the palette is
first opened, latched so reopens stay instant. The flag is set in the same state batch as `open`,
so a warm cache should render immediately; what an operator session proves is the **cold** case,
where the palette is the first thing touched after a page load.

**Test**: with the desk running, hard-reload the client and — without visiting the fixtures, groups
or channels pages first — press ⌘K:

1. Confirm the Navigation, Actions and Projects groups are there, and that Fixtures & Groups
   populates (immediately, or within a blink of the fetch landing) rather than staying empty.
2. Type a fixture name and confirm it matches; select it and confirm it lands on the list view with
   the row selected.
3. Close and reopen the palette and confirm it is instant and complete this time.
4. Park a channel from `/channels`, then open the palette and confirm "View Parked Channels" shows
   the right count and "Go to Parked Channel..." lists it with its fixture name.

10 minutes.

## `FU-MANUAL-RENDER-IDENTITY`

**The newly-stabilised render inputs still track the desk** · frontend sweep
`FS-PERF-TRANSPORT-ALLOC` + `FS-PERF-LAYER-SIGNATURE`, 2026-08-31

Three per-render allocations became stable identities: `useShowTransport`'s cue signature and
`animCue` are memoized on the active stack, `ShowPage`'s `runnerDisplay` is memoized on its six
fields, and the programmer layer cache now short-circuits on array identity before stringifying.
Each is invisible when right and looks like a stuck display when wrong, and the transport pair sits
on the reset gate that owns a mid-fade cue reorder — the one place this hook has had a real defect.

**Test**: with the desk running and a stack of a dozen-plus cues:

1. GO and BACK several times and confirm the live/next cursors, the done ticks and the fade chrome
   all follow, including across a stack boundary.
2. Mid-fade, reorder cues (the out-of-order banner's "Fix Order" is the one-press way) and confirm
   the fade the operator is watching runs to completion rather than stopping dead, and that the
   cursors are correct once it lands.
3. Add and delete a cue while the stack is live, and confirm the runner re-cursors.
4. On a phone (or a narrow window), confirm the mobile runner's active/standby cue cards, the done
   ticks and the next-stack label update on GO.
5. On the busking pads, add and remove a Look layer and confirm the active ring follows, then edit a
   value inside a layered Look and confirm the ring does *not* churn on the provenance traffic.

15 minutes.

## `FU-MANUAL-FX-BADGE-COUNTS`

**The "N FX" badges count what the per-target endpoints counted** · frontend sweep
`FS-PERF-BPM-INVALIDATION`, 2026-08-31

`FxBadge` used to hold a `fx/fixture/{key}` or `groups/{name}/fx/active` subscription per card, so
one `fxChanged` broadcast fanned out to one GET per badge on screen. It now derives its count from
the rig-wide `fx/active` list every badge already shares. The count has to come out identical: for
a group, the FX targeting it; for a fixture, its own FX **plus** the group FX that
reach it through membership — the endpoint's `indirect` half, which the client now reconstructs
from the fixture DTO's `groups`. A hierarchical group is the interesting case, since a fixture can
be reached through a parent group it was never listed in directly. Freshness also moves: the badge
now refreshes on the `fxChanged` broadcast rather than on the acting client's own tag
invalidation. **Code-read** change; nothing here was measured.

**Test**: with the desk running, on `/fixtures` and the groups view:

1. Apply an FX directly to a fixture and confirm its card's badge appears and reads `1 FX`,
   promptly, on the tab that applied it *and* on a second tab.
2. Apply an FX to a group containing that fixture and confirm the fixture's badge goes to
   `2 FX` and the group card's badge reads `1 FX`.
3. If the rig has a group-of-groups, apply an FX to the *parent* group and confirm a member
   fixture of a child group counts it.
4. Pause the FX and confirm the badge drops to the muted variant without changing its count;
   resume and confirm it lights again.
5. Remove the FX and confirm both badges disappear rather than sticking at a stale count.

10 minutes.

---

## `FU-MANUAL-STAGE-BUFFER-UPLOADS`

**Only the emitter buffers a frame wrote get uploaded** · from frontend sweep
`FS-PERF-STAGE-BUFFER-UPLOADS`, 2026-08-31

`StageEmitters` used to flag all ~55 instanced attribute and matrix buffers dirty every frame; it
now flags only the groups its writers touched. **Code-read** change — nothing was measured on a
desk, and no frame time is claimed. `StageEmitters.test.ts` pins the mapping by diffing each
writer's actual byte changes against what the flush flagged, so a *dropped* bit fails the suite.
What the suite cannot see is a group whose writer is only reached by a rig shape no test builds,
which is what this check is for: the failure mode is not a slow frame, it is a fixture frozen on
last frame's geometry or colour.

**Test**: with the desk running, on the 3D stage view:

1. Fade a conventional up and down and confirm the beam cone, the floor pool and the lens all
   track continuously, with no step or stick partway.
2. Pan and tilt a mover through its full range, then zoom and focus it if it has those channels,
   and confirm the cone, the floor pool and any wall pool follow the head without lag or freeze.
3. Swing a gobo in and out (the beam should switch between the shell and the volumetric render),
   then a prism in and out, and confirm the extra lobes appear, spin, and *disappear* — a parked
   lobe left drawing is the signature of a missed matrix flag.
4. Run a fixture over a stage region and confirm the region-top cookies light and extinguish as the
   beam crosses them.
5. On a rig with a pixel bar: run a per-pixel chase and confirm every pixel's floor wash updates,
   then black the bar out and confirm the whole wash block clears rather than freezing lit.
6. On a rig with **no** pixel bar — the case this change exists for — confirm the stage renders
   normally and nothing stray appears on the floor.
7. Black out the whole rig and confirm every beam and pool goes, with no ghost left on screen.

15 minutes.

---

## `FU-MANUAL-SIGNATURE-CACHE`

**The programmer's per-key diff compares against cached signatures** · from frontend sweep
`FS-PERF-SIGNATURE-CACHE`, 2026-08-31

`programmerWsApi`'s `changedKeys` used to re-`JSON.stringify` *both* sides of every entry and
provenance diff, per key, per frame — at 10–20 Hz under load. `entries` and `provenance` are now
`signedMap`s, which carry each value's signature beside it, so a frame stringifies only what
arrived. **Code-read** change — nothing was measured on a desk, and no frame time is claimed.

The saving is not the risk; the cache going stale is. A signature left behind for a key whose value
has moved makes the diff call that key unchanged, and the cell keeps painting the old value until
something unrelated wakes it — a stale cell that looks perfectly fine. `signedMap` moves both maps in
every mutator so a caller cannot desync them, and four unit tests pin the three paths that write an
entry outside a state snapshot (the local echo, the single clear, clear-all) — each fails if its
maintenance is removed. What they cannot see is a real desk's interleaving of an operator's own
writes with off-connection ones.

**Test**: with the desk running and a second browser tab open on `/programmer`:

1. Drag a dimmer and a colour on the sheet and confirm both cells track the drag at input rate, then
   settle on the server's value ~100 ms later rather than sticking at the drag's last frame.
2. Drive the *same* attribute from the second tab (or a MIDI surface) and confirm the first tab's cell
   follows within a beat — this is the echo-then-disagreeing-snapshot case.
3. Clear one cell, then re-record it from the other tab, and confirm the cleared tab shows the value
   again rather than staying blank.
4. Press Clear All, then set the same attribute again, and confirm the cell repopulates.
5. Run a crossfade with the programmer active and confirm cells do **not** flicker or repaint during
   the fade — the revision gate and the content diff both still have to hold.
6. Change a cue's layer so a key's provenance moves between a Look layer and a palette layer, and
   confirm the cell's provenance badge renames rather than keeping the old layer.

10 minutes.

---

## `FU-MANUAL-CHANNEL-VALUE-HOOK`

**Raw channel values read their WS subscription instead of an RTK Query entry** · from frontend
sweep `FS-PERF-CHANNEL-CACHE-DISPATCH`, 2026-08-31

Every mounted raw-channel slider used to hold a `{universe, channelNo}`-keyed RTK Query cache entry
whose `onCacheEntryAdded` called `updateCachedData` on each `channelState` frame — a Redux dispatch,
reducer pass and subscriber scan per changed channel per frame, at up to 30 Hz, for a value nothing
outside the slider consumes. They now read `lightingApi.channels.subscribeToChannel` through
`useChannelValue`, a `useSyncExternalStore` hook beside the fixture-attribute readers. The per-channel
split, `channelsApi`'s 33 ms batching and the write path are all unchanged. **Code-read** change —
nothing was measured on a desk, and no frame time is claimed.

The risk is the usual one for this shape: not the saving but a value that quietly stops tracking.
Three surfaces read it, and one of them (the dialog) used to pass `skip` for an unparsed input,
which is now a `null` channel reading 0.

**Test**: with the desk running and DMX flowing:

1. On `/channels` for a live universe, scroll the grid and confirm every visible row's level tracks
   a running FX continuously, with no row frozen at an old value. Scroll away and back — the
   returning rows must be live, not stale (this is the virtualizer remounting subscriptions).
2. Drag a channel slider there and confirm the rig follows at input rate and the row settles on the
   value the desk reports, not on the drag's last frame.
3. Park a channel, confirm the row shows the parked value and stops following the show, then unpark
   in Edit mode and confirm it rejoins.
4. Open a fixture's detail sheet and confirm its per-channel sliders track and write the same way.
5. Open the channel dialog, type a partial channel number (so the input is not yet a valid channel)
   and confirm it reads 0 rather than showing a stale value from the previously-typed channel, then
   complete the number and confirm Current jumps to the live level.
6. Pull the network for a few seconds and reconnect; every row above must resume tracking without a
   refresh.

10 minutes.

---

## `FU-MANUAL-BEAT-PRUNE`

**Per-master beat subscribables are dropped when their last subscriber leaves** · from frontend
sweep `FS-CHROME-BEAT-MAP-PRUNE`, 2026-08-31

`speedMastersWsApi` pools one subscribable per master uuid for `speedMasters.beat`, and used to keep
every entry it ever created. On reconnect it re-requests a beat for each key in that map — which
meant asking the desk for beats for every master ever displayed in the tab, including indicators
unmounted long ago. Empty entries are now dropped, identity-checked so a repeated unsubscribe cannot
delete a key that has since been re-pooled for a live subscriber. Master 1's `''` pre-load key and
the reconnect re-request itself are unchanged — the re-request is load-bearing for phase recovery,
and only its membership narrows.

The pooling, the pruning and the identity check now live once in `createKeyedWsSubscribable`, and
`channelSource`'s `createFanOut` — the per-channel notifier behind every derived stage source — was
moved onto it in the same change. Its behaviour is meant to be identical (it had the same logic,
hand-rolled), but that puts the stage views in scope for this check as well as the beat indicators.

**Test**: with the desk running, a bank of at least two speed masters, and an FX on each:

1. Open a surface showing beat indicators for two masters (the speed-master panel, or an FX list
   with FX on different masters) and confirm both pulse at their own tempo.
2. Navigate away so one master's indicator unmounts, then back, and confirm it re-locks phase
   promptly rather than free-running — that is the re-pooled subscription re-requesting a beat.
3. Pull the network for a few seconds and reconnect. Every *mounted* indicator must re-lock within a
   beat or two; none may drift at the pre-drop tempo.
4. Retune a master with a tap while indicators for both are mounted and confirm only that master's
   indicator changes rate.
5. Then the shared fan-out: open a stage view in Blind, change a colour in the programmer, and
   confirm the stage repaints; navigate away from the stage and back and confirm it is live rather
   than frozen. Same for a Next GO preview. A missed wake-up here looks exactly like a rig that
   isn't moving.

10 minutes.

---

## `FU-MANUAL-PROMPTBOOK-RELOCK`

**One capture boundary replaces fifteen `noteEdit()` calls, and the rail's expansion moved onto the
shared hook** · from frontend sweep `FS-RES-PROMPTBOOK-GODPAGE`, 2026-08-31

The auto-relock idle timer used to be fed by fifteen hand-placed calls spread through the page and a
four-deep `onEditInteraction` prop chain. It is now fed once, by `onPointerDownCapture` /
`onKeyDownCapture` / `onInputCapture` on the page root — the same shape `ShowPage` uses at its body
boundary. The claim that needs a human is that **nothing that edits the book sits outside that
boundary**: the annotation sheet, the cut confirmation and the anchor picker are Radix portals, and
the reasoning that they are still covered rests on React propagating through the React tree rather
than the DOM tree. That is correct, and the tests pass, but a 2-minute idle timer tearing a half-typed
note off the screen mid-show is not a failure anyone wants to discover live.

In the same change the rail's card expansion moved onto the shared `useCueExpansion`, which brings
one deliberate behaviour change: a live card the operator collapsed used to spring back open when a
*different standby* was armed, and now stays shut until the playhead actually leaves that cue.

**Test**: with the desk running a show that has a prompt book and at least four cues:

1. Unlock the book mid-show. Confirm the amber ring and the countdown chrome appear.
2. Start a note on an annotation, and a cue rename in the rail, and in each case leave it sitting
   for over two minutes while typing occasionally. Neither may be torn down — the countdown must
   reset on every keystroke.
3. Repeat with the anchor picker open and with the cut-confirmation dialog open: interact, wait,
   confirm the countdown resets rather than running down behind the dialog.
4. If dictation is available on the tablet, dictate into a cue note for over two minutes without
   touching the keyboard. This is the `onInputCapture` arm and the only one no keystroke covers.
5. Then leave the book genuinely untouched for two minutes and confirm it *does* re-lock, with the
   10-second countdown visible first. A boundary that never stops firing is the opposite failure.
6. Expansion: collapse the live card, then arm a different standby. The live card must stay
   collapsed. Then GO, and confirm the new live and next cards open.
7. Open two non-live cards by hand, confirm both stay open together, then GO and confirm they close
   and only the new live/next pair is open.

15 minutes.

---

## `FU-MANUAL-BUSK-VIEW`

**The Busk view on a rig, and speed masters that route and follow** · from the busking view plan,
2026-09-01

All four sessions of the busking-view plan landed on automated evidence alone — `./gradlew
cleanTest test` and `npm run check` — and **not one of its desk checks was ever run**. The plan was
retired to `completed/` with that gap intact, and this is where it went. Two of the six checks need
two browsers, because the thing being proved is that two clients agree about a cursor.

The riskiest claims are the ones no test can reach: that a follower's clock, now *driven* by its
leader rather than free-running, retimes a live chase without restarting its phase; and that GO
from a busk stack card and GO from `/show` move one cursor rather than two.

**Test**: with the desk running, at least two speed masters, and a cue stack with several cues:

1. Set M2 to follow M1 at ½ with a movement chase running on M2. TAP a new tempo on M1: the chase
   rate must halve in step, with no visible phase restart. Both tabs' speed rails and ShowBar tiles
   must show the follower move (two browsers).
2. Busk a movement FX onto a selection with no explicit master. It must land on the
   `position`-family master; the configure sheet must show that master selected; retagging the
   FX's master afterwards must work.
3. TAP on a follower from a stale client → a structured refusal (`SPEED_MASTER_FOLLOWER`), tempo
   unmoved.
4. Interleave GO from a busk stack card and GO from `/show` → one cursor, both surfaces agreeing
   after every press (two browsers).
5. Put a cue on a busk page (edit the layout, drag it from the library into a bank). Press its pad
   → the cue fires and the pad ring goes live **without** the playhead moving; the Show view's
   cursor and its `OffPlayheadBanner` state must agree throughout, and GO on the ShowBar must be
   unaffected.
6. Export → import a project holding a follower and a family: the ratio, the family and the M1
   relationship must all survive the uuid remap.

20 minutes, 30 with the two-browser items.

---

## `FU-MANUAL-FX-TEMPLATE-PADS`

**A palette that holds an FX, end to end** · from the FX templates plan, 2026-09-02

All four sessions landed green, but an FX palette touches the busk pads, the programmer strip,
the cue editor, the delete guard and the sync round-trip, and the two apply gestures differ in a way
only a rig shows: **⌥click** (*Apply as values*) mints a detached programmer-band copy that never follows
the palette again, while a **tap** adds a palette layer that does. Nothing automated distinguishes "it ran"
from "it ran and stayed attached to the right thing".

**Test**: with the desk running and a Front Wash group of four heads:

1. Create *Amber Breathe* in *New palette*: family Colour, *Holds* · FX, a colour FX on the master
   tagged for Colour. It must appear under the Colour family chip on Palettes with the wave tile, and
   in the busk view's edit-mode library — the busk view does not lay palettes out by family, so put
   its pad on a page by hand.
2. Select Front Wash on Busk and press that pad → the FX runs on the four heads on M2's tempo.
   Press again → it stops. The presence dot must follow the layer stack, not the FX list.
3. Retune M2 → the running FX retimes. Then edit the palette's cycle: the *live*
   instance keeps its old cycle until the pad is re-pressed **or the programmer's stack next
   recooks for any reason** (a layer patch, a move, another pad) — which respawns it at the new
   cycle with its phase restarted (`FU-TMPL-FX-EDIT-NO-RETIME`, inherited from deferred Look
   FX; `completed/fixture-fx-sheets-plan.md` session 1 amendment), and a programmer-band copy minted by a strip ⌥click never
   follows the palette at all.
4. In the programmer, tap the chip with two heads selected, then Record → the cue holds a
   palette *layer*; GO on that cue runs the FX; the cue editor's layer panel shows tempo and
   amount overrides that work.
5. ⌥click the chip → *FX running* shows a `programmer band` row; *Save as palette…* on it creates a
   second palette with the same settings; Clear releases the copy.
6. Delete a palette that is both tracked by a cue and running on the programmer → the guard must
   name both, and *Delete anyway* must stop it everywhere.
7. Export → import a project holding an FX palette with a `pal:` colour parameter and a
   stamped master → the FX, the reference and the master survive the uuid remap. Clone the
   project → the same.
8. In *New palette*, choose Beam and *Holds* · FX: the FX list offers the beam built-ins (Zoom Wave,
   Iris Pulse, Frost Pulse, Focus Pull) and Slot Steps, and nothing that drives a level or a colour.
   A Beam FX palette saves and presses like any other.

20 minutes.

---

## `FU-MANUAL-BUSK-LAYOUT`

**The page the operator built, on a rig** · from the busk-layout plan §9, 2026-09-05

All four sessions landed on automated evidence alone — `./gradlew test` and `npm run check` — and
**none of these has been recorded as passed**. They are staged here rather than left in the plan
because that is what happened to the busking-view plan's checks, which sat unrun in a retired
document until they were moved to this file; a check nobody can find is not a check.

The claims no test can reach are the ones about *one press changing what a second press means*:
solo has a single meaning across three kinds of pad, and a cue pad releases layer siblings
wholesale because it has no targets to narrow by. Everything automated proves the route resolves
the right siblings; only a rig proves the light goes where the operator expected.

**Progress, 2026-09-05.** The first attempt at check 1 found three client-side bugs before a page
could be built: `+ Bank` and `+ Row` had never succeeded (a blank bank name the layout route
refuses), a bank drag resolved to a pad target and dropped nowhere, and columns did not stack at
narrow widths — check 7's premise. All three are fixed in lighting-react `ccee4be`, the plan's
session 5. Checks 1 and 7 need a re-run on the fixed build; 2–6 and 8 have not been attempted.

**Test**: with the desk running, a Front Wash group, two movers, and a cue stack with several cues:

1. **Build a page from empty.** Two rows, a column with one bank stacked under another, and one
   bank set to `COLUMN` flow. Reload the browser: the same page, the same shape, the same order.
2. **Solo across kinds.** One solo bank holding a position palette and a movement Look. Press the
   palette on the movers, then the Look with any selection → the Look lands whole on its own
   fixtures, the palette goes dark everywhere, and the Look's ring is full. Press the palette on
   the movers → the Look comes off whole. Nothing else on stage moves (absolute-looks plan P3).
3. **A cue in the same solo bank.** Pressing it turns both of the above off and lights the cue;
   pressing it again stops the cue and lights nothing. GO on the ShowBar must be unaffected
   throughout, and the Show view's cursor must not move — a cue pad is live without being the
   playhead.
4. **One record, two pads, two pages.** The same palette on a pad on each page: lit on both, and
   either one turns it off.
5. **A Look on a cue slot.** Drag it from the busk view's edit-mode palette into a slot; tap it on
   the Show view with *nothing selected* → it comes on whole, on its own fixtures, and lights the
   tile.
6. **A delete takes its pads.** Put one palette on three pads, check the library row says *on n
   pages* and the delete confirm names them, then delete it: the pads go, the pages still render,
   no 500.
7. **A narrow window.** Columns stack, nothing overlaps, nothing is unreachable.
8. **Placing a pad from elsewhere** (session 4). From a cue editor's Cue tab in the Show view, *Add to
   busk page* → a bank; the pad is at the **end** of that bank when you next open the page, without
   having entered edit mode. Repeat from the palette editor and the Look sheet. Then *Save as
   palette…* on a running FX with *Also add to* left as offered: the palette is created **and**
   the pad appears. Delete the offered bank first and repeat → the palette is still created and
   the failure is reported, not swallowed.

30 minutes, 40 with two browsers for the solo items.

---

## `FU-MANUAL-TEMPLATE-EMITTERS`

**An emitter set outright, on stage** · from the template-emitter work, 2026-09-09

White, amber and UV became palette rows of their own carrying a DMX byte, and a colour palette
that names one now refuses **as a whole** on a head that lacks it. Shipped as lighting7 `8919c29` /
lighting-react `cc6490e`.

**Most of this was already verified against the running desk, and is not worth repeating.** The
strip's emitter filter (a white-only bar is offered every other colour palette and not the UV one),
the resolves-to panel's three-way split, the whole-palette refusal's skip payload, the policy lock
and its restore, and the guarantee that a plain `extract` palette still reaches every colour head
including a wheel — all confirmed on 2026-09-09 through the UI and the apply/resolve routes. What no
part of that could reach is **light**: there is no DMX from the sandbox, so every check below was
verified only as far as the value the desk holds.

The claim worth a rig is the one the whole design rests on: an emitter is a **row**, not a field on
the colour, so it writes only its own channel. Read from a grid that is two numbers; on stage it is
the difference between a UV wash *over* an amber one and a UV wash that replaced it.

**Test**: with an RGBWA-UV hex, a white-only head (a 12-pixel bar) and a colour-wheel head patched:

1. **UV over a colour, not instead of it.** Busk an amber on the hex. Press a UV-only palette
   (one `uv` row). The amber must still be there, with UV added — *not* a dark violet head. This is
   the single check the feature exists for; if it fails, the row/field decision was wrong and that
   is a design finding, not a bug.
2. **The bytes are the emitters.** A palette with `white` 180, `amber` 200 and `uv` 255 on the hex
   should look like those three emitters at those levels — warm and bright, with UV — rather than an
   RGB approximation of them. Confirms the byte reaches the bundled slider rather than being folded
   into the mix.
3. **Explicit white against Extract.** On the hex, compare `#FF9D4A;policy=extract` with
   `#FF9D4A;policy=rgbonly` plus an explicit `white` row at the level Extract derives (74 for that
   hex — the resolves-to panel shows it as `#b55300;w74`). They should be indistinguishable. A
   visible difference means the explicit path and the derived path disagree about the same channel,
   which is exactly what the `rgbonly` refusal assumes they cannot do. Distinct from
   [`FU-MANUAL-DESK-S3`](#fu-manual-desk-s3) check 5, which compares Extract against RGB-only.
4. **A refusal is stillness.** Apply a palette holding RGB + white + UV to the hex *and* the
   white-only bar together. The hex changes; the bar must **not move at all**. A bar that takes the
   hex and drops the UV would look like an ordinary colour change, which is the failure mode the
   whole-palette rule exists to prevent and the one an operator would never think to report.
5. **Record and re-apply.** Busk a white and an amber on the hex — one through the colour picker,
   one on its own fader — then *New from selection*, then apply the result back to the same head. It
   should look the same. That exercises the per-emitter record heuristic, where a single flag once
   discarded the emitter that lived only inside the colour.
6. **A pixel bar.** Put a `white` row on a palette and apply it to the 48-channel bar, whose colour
   lives on its elements. It is omitted from the resolves-to panel entirely today, so the honest
   expectation is "nothing happens" — confirm that, and if the bar *does* light unevenly promote it
   to [`FU-FX-ELEMENT-BUNDLED-COLOUR`](followups.md#fu-fx-element-bundled-colour), which already
   covers elements dropping their bundled component.
7. **An FX follows it.** Point a colour FX's parameter at a palette holding a hex *and* an
   amber row (`pal:`), and watch the running FX on the hex. The amber must be in its output —
   the reference folds every colour-family row into one colour. Then retune the amber and watch it
   follow, which is [`FU-MANUAL-FX-TEMPLATE-COLOUR`](#fu-manual-fx-template-colour)'s mechanism over
   the new row type.

15 minutes; longer only if check 3 needs a camera to settle by eye.

---

## Validated

Passed on the rig, or retired unrun because the feature went away; the procedures are in this
file's git history if one is ever needed again.

| Item | Passed | Result |
|---|---|---|
| `FU-MANUAL-DIST-INSTALL` | 2026-08-19 | clean install on Mac + Windows; all four native payloads and editor completion good |
| `FU-MANUAL-AUTH-QR-SCAN` | 2026-08-19 | both QR flows resolved and completed from a real phone |
| `FU-MANUAL-CUEEDIT-HARDWARE` | — | retired unrun 2026-08-24: sweep item D1 removed `cueEdit.*`, so there is no cue to open for edit from a fader |
| `FU-MANUAL-TEMPLATE-GROUPS` | — | retired unrun 2026-09-04: busk-layout session 3 removed template groups, the library's operator-set order and the busk view's family columns, so every step tests something that no longer exists |
| `FU-MANUAL-MIDI-SURFACE` | 2026-09-07 | all nine checks pass on the X-Touch Compact or have no subject on it (check 4: every fader is motorised, so PICKUP needs a second profile); check 8 found two hot-plug bugs, fixed the same day (`3a1d87d`, `e401871`) and re-run with check 1; check 3 raised `FU-MIDI-SELECTION-COLOUR-RED-ONLY`. Per-check results in `completed/midi-surface-plan.md` §9 |
| `FU-MANUAL-MIDI-COLOUR-HUE` | 2026-09-07 | run the same day it was staged, on the X-Touch's `Sel · rgbColour` encoder over the two Freedom Par Hex in project 6, colours painted from a WS probe and the ring read back from `surfaceControls`. Steps 1–5 pass: a full sweep moves both heads together with the ring following; the session 5 red-trap (`#FF0000`/`#FFFF00`) darkens the ring within 80 ms and a small turn re-lights it; a dim blue stays at 200 through a turn (`200,0,9` at hue 127) and a pastel stays pale (`100,200,125`); grey `#787878` reads dark and a click lifts it to the floor (`120,93,90`), near-white `#FFFAFA` reads dark and its first click is `255,209,191`, black comes up `255,12,0`; blue beside `#00000C` stays lit at 85 and goes dark when the dim head turns red. Step 5's three-head order case needs a third colour head the rig lacks (unit-tested); step 6 (PICKUP) has no subject on an all-motor desk; step 7 (flash) had no colour flash bound. The 13-dot ring reading a hue was usable; the quarter-saturation floor is the one judgement left to the operator's eye |
| `FU-MANUAL-MIDI-COLOUR-AXES` | 2026-09-07 | run by the user on the restarted desk the day it was staged, X-Touch over the Freedom Par Hex in project 6, and reported passing; the fine trim's end-of-travel flip (one colour reading as fine 0 or 127) is the documented limit, in `PropertyChannelResolver`'s KDoc |
| `FU-MANUAL-DESK-SPACE` | 2026-09-10 | checks 1–4 pass in Safari/WebKit on a desk and a real iPhone — the rail overlays and remembers its width, the two apply gestures work and selection reads white against blue ownership, and the landscape phone shows six whole fixture rows (first fixture `y` 175.5 in WebKit against 169 in Chromium). Check 3's touch gestures and check 5's Blind both fail: the marquee has no touch story, ⌥-press has no touch equivalent, and Blind must be togglable on the programmer. Check 3's GO half has no subject — session 5 left this view with no `ShowBar`. None of §7's four follow-ups was asked for. Per-check results in `completed/programmer-space-plan.md` §6; the seventeen findings are in `completed/programmer-desk-findings.md` |
| `FU-MANUAL-DESK-FINDINGS` | 2026-09-11 | marked manually tested by the operator rather than staged as a check of its own. Covers the whole of [`completed/programmer-desk-findings.md`](completed/programmer-desk-findings.md) — the touch group on a real phone (a finger pans, a held one marquees, the template chip's hold tracks, the bar folds to its chips — `10b0c7c`), Blind as the programmer action bar's control with the three barred views reporting it (`a46fe1e`), the summoned speed-master panel (`80714da`), the two cell editors (`ec70f32`), the rail's sheet (`86a18fa`), one Record (`3ebaa8e`), the multi-head template cell (`813eb54`, `10b4d90`) and the two truncation fixes (`7b33420`, `fe36ee6`). There is no per-check record: the finding entries in that document are the account of what each change was, and the one successor is `FU-LOOK-ELEMENT-ROWS` |
| `FU-MANUAL-VENUE-S2` | 2026-10-11 | venue plan session 2's §9 check (`d93e174`), run whole in PR #105's review on a cloud desk (`scripts/cloud-session.sh`), in Chromium as an admin and as an operator: *Add venue* made an empty venue; patching into it and publishing v1 and v2 listed both in History, and Compare named the change; an operator saw the venue read-only, with no draft count, History or Publish. It needs no rig, so it was not re-run at the desk |
| `FU-MANUAL-SCRIM-S2` | 2026-10-09 | scrim plan session 2's §9 check (`6c6f4f85`), run whole in Chromium against the running desk in PR #96: a painted cloth from Orbit and seat F6, drawn tabs at open 0 / 0.4 / 0.8 / 1, painted velour following its pleats, flat muslin, *Full detail* going 2048 → 4096 live, cut-out holes, a missing image, and a `render_view` capture. How it reads on a real GPU is `FU-MANUAL-SCRIM-ESTIMATES` |
| `FU-MANUAL-SCRIM-S3` | 2026-10-09 | scrim plan session 3's §9 check (`14dcb7bd`), run whole in Chromium against the running desk in PR #97: a flat FOH lit the set through a gauze, a steep wash barely did, the wash's air ran past the gauze to the floor, and a cut cloth's wall and floor shadow followed its holes |
| `FU-MANUAL-SCRIM-S4` | 2026-10-10 | scrim plan session 4's §9 check (`324c3b99`), run whole in Playwright against the running desk and in `render_view` in PR #98: the reveal (the gauze solid under a front wash, gone with the scene lit behind), denser from the house side, a muslin day/night cloth front-lit and back-lit, and a cut cloth's holes |
| `FU-MANUAL-CLOUD-P2-MIGRATE` | 2026-11-13 | the operator confirmed every desk they run on a build with cloud-p2 session 4 and every GitHub-synced project moved to the cloud, session 6's Needs |
