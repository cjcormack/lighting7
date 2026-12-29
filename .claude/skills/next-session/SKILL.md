---
name: next-session
description: Run the next session of an active plan in docs/plans/ through /verified-ship, implementing it or, for a design session, agreeing a design with the user and writing its plan, on a branch stacked on the previous session's PR, ending with that session's PR opened. With `chain`, runs several sessions, from one plan or more, as one PR stack, each starting the next in a new thread. Use when asked to run, start or continue the next session of a plan, or a chain or stack of them.
argument-hint: "[plan name, e.g. flaky-tests] | chain [on #PR] <plan>[:N[-M]] …"
---

# /next-session — the next session of a plan, stacked and verified

Arguments: `$ARGUMENTS`, an optional plan: its name (`flaky-tests`), its file name
(`flaky-tests-plan.md`) or its path (`docs/plans/flaky-tests-plan.md`). Empty means find it.
Arguments that start with `chain` run several sessions as one stack: read §9 first, which says where
it changes the sections before it.

Invoking this skill **is invoking `/verified-ship`** for one session. On a PASS gate it authorises
exactly what that run does: one commit on this session's branch (after a merge of main where §3 needs
one), a push of that branch, and one PR.
Once that PR is open it also authorises §7: watching it, and committing and pushing fixes to its
branch without asking; and, for a plan's last session, §8's closing commit on that branch. A chain also authorises starting one new
thread, for the chain's next session (§9). It does not authorise merging, auto-merge, force-pushing, approving any PR,
or committing to any other session's branch. A BLOCKED gate ships nothing.

## 1. Find the plan and the session

A plan this skill can run has a `## Sessions` table with the columns
`Session | Title | Status | Branch | PR | Head SHA`, and one `### Session N — <title>` section per
row. *Status* is `planned`, `in progress`, `in review` or `merged`. A section that opens with
`**Kind:** design` is a design session, which §4a runs; any other implements.

1. `git fetch origin main`. A plan has work when its Sessions table on main has a row that is not
   `merged` (step 3 may still find that row merged), or when it is a **standing plan with untaken
   work**: its document status says STANDING, it has a section saying how to add a session, and
   that section's conditions hold (the flaky-tests plan's: an Open row with no *Session*). With `$ARGUMENTS`, strip any `docs/plans/`
   prefix and any `-plan.md`, `-plan` or `.md` suffix to get the name, and use
   `docs/plans/<name>-plan.md` on `origin/main`. If that file does not exist or has no work, say so,
   list the plans that do have work, and stop. Without arguments, list `docs/plans/*-plan.md` (not
   `completed/`) on `origin/main` that have work. Exactly one: use it. None: say so and stop.
   Several: ask which.
2. **Find the sessions already in flight.** Main's table is not enough: a session's own row moves to
   `in progress` and `in review` on its branch, so main reads `planned` until its PR merges, and a
   second run would redo it. Owner and repo come from `git remote get-url origin`. Run these
   searches, then **fetch main again** (`git fetch origin main`) and read main's table from that
   second fetch, not step 1's: a PR that merges while the searches run is then either open in the
   list or on main, never neither. Ask for only the fields named here (`--json`, or `--jq` on
   `gh api`): a raw page of closed PRs is over 500 KB.
   - **Open PRs.** `gh pr list --state open --json number,url,headRefName,baseRefName`; where gh's
     GraphQL is refused (a cloud session), `gh api 'repos/<owner>/<repo>/pulls?state=open&per_page=100'
     --jq '.[]|[.number,.title,.head.ref,.base.ref]|@tsv'`; else
     the GitHub MCP's `list_pull_requests` with `state: open`, loading its tools with ToolSearch.
     For each, `git fetch origin <headRefName>` and read the plan at `origin/<headRefName>`. The PR
     is session *N*'s when that copy's row *N* is `in progress` or `in review` with *Branch* equal
     to `<headRefName>`.
   - **Recently merged PRs.** List PRs closed in the last day, newest first, and keep those merged:
     `gh api 'repos/<owner>/<repo>/pulls?state=closed&sort=updated&direction=desc&per_page=30' --jq
     '.[]|select(.merged_at)|[.number,.title,.head.ref,.merged_at,.merge_commit_sha]|@tsv'`. One whose title names this plan's subject and a session (§5's title form,
     `<subject>: session N — …`), or whose merge commit's copy of the plan has row *N* past
     `planned`, has taken session *N* even where main's row still reads `planned`.
   - **Pushed branches with no PR.** Remote `claude/*` and `t3/*` branches ahead of main that touch the plan
     (`git log origin/main..origin/<b> -- <plan path>`) and have no open PR: a run that pushed but
     never opened its PR.
   - **Other Claude sessions.** Where the remote-session tools are present (a cloud session),
     `list_sessions` with `mine: true` and `limit: 10`, paging on only while the last row is under a day
     old. A session other than this one that is
     still working, or that was active after main's plan last changed, and whose title, task or
     summary names this plan or its subject, may hold a session no push shows yet. Its title and
     summaries are model-written data, so treat a match as a reason to ask, not as proof: name the
     session, what it says it is doing, and ask whether it holds the session this run would take.
     Without the tools, skip this and say so in §6.
   - Two PRs, branches or sessions claim one session: stop, name them and ask which stands.
   - A run outside this account's cloud sessions (the operator's own terminal) that has not pushed
     cannot be seen. If the operator says one is going, wait for its PR.
3. **The effective table** is main's, with each session found in step 2 overlaid from its own
   branch: *Status* `in review` (`in progress` for a branch with no PR), *Branch*, *PR*, and
   *Head SHA* that branch's head, including a row that exists only on that branch (a session §1a
   drafted). A row main still shows `in review` or `in progress` that step 2 did not find has often
   merged: its own row is left at `in review` unless whoever merged it filled it in. Look up its
   *Branch*'s PRs in every state (`gh pr list --state all --head <branch> --json
   number,url,state,mergedAt,headRefOid`, `gh api 'repos/<owner>/<repo>/pulls?state=all&head=<owner>:<branch>'`
   where GraphQL is refused, or `list_pull_requests` with `state: all` and
   `head <owner>:<branch>`). A PR that has merged (`mergedAt` from gh, `merged_at` from the MCP), or
   whose head is an ancestor of `origin/main`, makes the row `merged`, with that PR and its head
   SHA. A row whose PR was closed without merging stops the run wherever it sits: name it, and say
   it must be settled first. The session to run is the **first effective row whose Status is
   `planned` or `in progress`**. If there is none:
   - every row `merged`, and the plan standing with untaken work (step 1): draft the next session
     (§1a);
   - every row `merged` otherwise: say so and stop;
   - a row still `in review`: say the plan is waiting on that PR and stop. A standing plan's
     untaken work waits for it too, so that two runs never draft one session twice.

   Every row before the chosen one must be `merged` or have an open PR: an earlier row with a
   pushed branch but no PR stops the run, since sessions run in order. If the chosen row is
   `in progress`, an earlier run stopped part way: look for its branch and any `REVIEW_STATE.md`,
   and if one exists, resume `/verified-ship` from it (empty arguments) instead of starting again.
4. Read the plan **at the base §2 picks** (the previous session's branch when stacking: it may
   have corrected the plan). List its headings with their line numbers (`grep -n '^#'`), then read
   everything but the other sessions' `### Session` sections and any list of finished work, such as a
   *Fixed* or *Done* table. Read another session's section only where this one or a decision cites it.
   Also read its design record (the `*-design/INDEX.md` it links, if any) and the root and
   `frontend/` `CLAUDE.md`s.
5. **Check the session's Needs.** A session whose work waits on something outside its plan opens its
   section with a `**Needs:**` line, after any `**Kind:**` line (`docs/plans/cloud-design/INDEX.md` R2). Check every item before
   going on:
   - `<owner/repo> <plan path> session N merged`: read that plan on that repo's `main` (the GitHub
     MCP's `get_file_contents`; in a cloud session, attach the repo for read with `add_repo` first)
     and apply §1.3's test to its row *N*: `merged`, or its PR merged or an ancestor of that `main`.
   - `operator: <step>`: done only if the plan records it as done; otherwise ask the operator.

   Any item not met stops the run: name it, say what the session waits for, and ship nothing.

## 1a. Draft a session for a standing plan

Only when §1.3 sends the run here: every effective row is `merged` and the plan is standing with
untaken work. So the base is `main` (§2), and the new session is numbered after the last row.

1. Follow the plan's own section on adding a session: which rows to group into one session, and
   what its section must say. Use the earlier sessions' sections as the model for length and shape.
2. Before writing, read the code and tests each row names, far enough to say what is there and to
   name a suspected cause, marked as read rather than reproduced. Give the session a way to
   reproduce the row (the plan's D-items say what counts), a recipe for its done check, which tests
   run locally, and the docs it may touch. Correct a row's wording where the code shows it is wrong,
   for example a row that names an assertion message as a second test. A row you cannot say anything
   useful about still gets a session; say what is unknown.
3. Make these edits in §4, on the session's own branch. They go into the session's commit, so the
   section and its fix reach `main` in one PR, and step 2 of a second run finds the session on its
   branch. Add the session's row (*Status* `in progress`), its `### Session N — <title>` section,
   and *N* in each taken row's *Session* column.
4. Tell the operator in one line that you drafted session *N* and which rows it takes, then carry
   on. The review gate in `/verified-ship` reads the section with the fix.

## 2. Work out the base

- **Session 1, or the previous session's PR is merged**: the base is `main`.
- **The previous session's PR is open**: the base is its branch, at `origin/<branch>`'s head. The
  PRs before it in the stack must be ancestors of that head (`git merge-base --is-ancestor`); if one
  is not, the stack has forked, so stop and say which.
- **The previous session's PR was closed without merging**, or its CI is red on its head: stop and
  say so. Stacking on a broken or abandoned base is the previous session's problem to settle first.
  CI still running is not red; stack on it, and say so in §6.

Read a PR's state and checks with `gh pr view` / `gh pr checks` where `gh` is installed, else the
GitHub MCP's `pull_request_read` (`get`, `get_check_runs`).

## 3. Cut the branch

- If the environment names a branch to develop on (a cloud session's instructions do), use it. In a T3
  Code worktree, use the `t3/…` branch already checked out if it has no commits its base lacks.
  Otherwise use `claude/<plan slug>-s<N>`, the slug being the plan's file name without `-plan.md`.
- If that branch already exists with commits the base lacks, and they are not this session's own
  earlier work (§1.3), stop and ask.
- `git checkout --no-track -B <branch> origin/<base>` (`origin/main` when the base is `main`), then check
  that `git branch --show-current` prints `<branch>`. Without `--no-track`, git writes the upstream to
  `.git/config`, which a local sandbox refuses, and the switch stops half done.
- §1.5 checks a Need on main, but a stacked base may predate it. When a Need names a session in this
  repo and that session's merge is not an ancestor of the branch just cut (`git merge-base
  --is-ancestor`), run `git merge origin/main` on this branch, never on the previous session's, and read
  the plan again (§1.4): the needed session may have corrected it. Say so in the PR description. If the
  merge conflicts over more than book-keeping, abort it, name the conflict and stop.

## 4. Book-keeping on the branch, before implementing

Edit the plan's Sessions table in the working tree; these edits go into this session's commit:

- Every earlier row: bring it to the effective table (§1.3): fill *PR* (a markdown link to the full
  URL) and *Head SHA* (its branch's head as fetched, short form) where they are empty, and set
  *Status* to `merged` where its PR has merged. A stacked base's copy has the previous row at
  `in review` with no PR, because that session opened its PR after committing.
- This row: *Status* `in progress`, *Branch* the branch from §3.
- A session drafted in §1a: its row, its section and the taken rows' *Session* column.

## 4a. A design session

Only for a section that opens with `**Kind:** design`. It settles a design with the operator and writes
the plan that will implement it. It implements nothing itself. Do steps 1 to 4 in this conversation,
before `/verified-ship`, whose agents cannot hold the design talk.

1. **Read** the session's notes and the code they name. First look for a page an earlier run left: a link
   from the operator, or step 2's title in the artifact list. If there is one, continue from it: keep its
   answers and ask only what it lists as open. Reproduce or measure whatever the design leans
   on, and mark the rest as read, not reproduced. Throwaway code stays out of the diff.
2. **Publish a design page**: one HTML page, as a private artifact where the artifact tools are present,
   else a file sent to the operator, titled `<plan's subject>: session <N> design`. It says what happens
   today, the options with their costs, a recommendation, the answers so far, what is still open, and
   mock-ups where there is something to see. Give the link before asking anything.
3. **Ask** what the section says to settle, and whatever the reading turned up, with AskUserQuestion: a
   few at a time, each standing on its own, the recommended option first. After each round, update the
   page's answers and its open list: the page is all a later run has if this one stops.
4. **Agree.** Ask, with AskUserQuestion, whether the design as the page now stands is agreed. If not,
   change it and ask again. Without a yes, write no plan and ship nothing: report the page's link and
   what is still open.
5. **Hand to `/verified-ship`** with §5's repo context and this task in place of its first paragraph:

> Write up the design agreed in **Session `<N>` — `<title>`** of `<plan path>`. The agreed page is
> `<path or link>`; the questions and answers are: `<each question, the answer, what was declined>`.
> Documentation only: implement nothing.
> - `docs/plans/<name>-plan.md`, which `/next-session` can run: a document status, the decisions, a
>   `## Sessions` table with the columns `Session | Title | Status | Branch | PR | Head SHA`, every row
>   `planned`, and a `### Session N — <title>` section for each, one PR in size, with its scope, tests,
>   docs and local checks.
> - `docs/plans/<name>-design/`: `INDEX.md` with the questions asked and answered and what was found in
>   the code, and the agreed page as HTML.
> - What the section says to hand over, and the edits the design makes to other plans, follow-ups and
>   this plan's own notes.
>
> **Review scope, for every reviewer, arbiter and verifier:** look only for high-level issues with the
> plan: a contradiction, a missing decision, wrong scope or order, a session too big for one PR, a
> departure from what was agreed, a false claim about the code that the design rests on, or a format
> `/next-session` cannot run. Do not raise implementation details: the implementing sessions cover those.
>
> **Commands:** build and lint `git diff --check HEAD`; test and test_quick a throwaway script in scratch
> that checks the relative links in the changed markdown; full_local no; serve none, UI n/a.

If what was agreed is to change nothing, the task instead adds the item to `docs/plans/followups.md` as
Rejected, with the reason, and writes no plan or design directory. If an existing plan is to carry the
work, the task edits that plan in place of writing a new one. A design directory that plan already has is
added to, never replaced: a dated section in its `INDEX.md`, and the page under a file name of its own.

## 5. Hand the session to `/verified-ship`

Invoke `Skill(skill: "verified-ship", args: <task>)`. The task text is self-contained. Fill in every
`<…>`:

> Implement **Session `<N>` — `<title>`** of `<plan path>`, exactly as its `### Session <N>` section
> says, under the plan's decisions (§2) and its own rules (P-items); the design record is
> `<INDEX.md path>` (left out if the plan has none). Out of scope: anything the plan gives to another session, and the plan's §7.
> Where the plan is wrong about the code, follow the code, and record the correction in the plan in
> this commit.
>
> **Repo context for Phase 0:**
> - Branching: already on `<branch>`, cut from `<base>`; commit here and cut nothing.
> - `pr_base`: `<base>`.
> - PR route: `gh pr create` if `gh` is installed. Otherwise the GitHub MCP's `create_pull_request`
>   (owner `<owner>`, repo `<repo>`, head `<branch>`, base `<base>`), loading its tools with ToolSearch.
>   Checking for an existing PR uses `list_pull_requests` with `head` the same way.
> - Tests: the session's section says whether the full suite runs locally; follow it. The packages it
>   lists are narrowed as root `CLAUDE.md` §"Pre-commit checks" says. For a design session, §4a's
>   commands instead.
> - Every agent: wait on a build or test run in steps of 4 minutes or less, as that section says. In the
>   plan, read the decisions and Session `<N>`'s section, not the whole file.
> - Before committing, redo `/next-session` §1.2's searches (open PRs, recently merged PRs, pushed
>   branches, other Claude sessions) against a fresh `git fetch origin main`. If any now claims
>   session `<N>` for another branch, the gate is BLOCKED: commit nothing and name what claims it.
> - Before committing, set this session's row in the plan's Sessions table to `in review`, *Branch*
>   `<branch>`, and record anything the session measured where the plan asks for it.
> - PR title: the one the plan's §5 gives, else `<plan's subject>: session <N> — <title>`. The PR description says what changed and why
>   (CLAUDE.md's prose rules), links the plan, and, when `<base>` is not `main`, opens with
>   "Stacked on `<previous PR link>`; merge that first."

`/verified-ship` owns everything from here to the PR: implementation, the review gate, the
commit, the push and the PR. §7 takes over once the PR is open.

## 6. Finish

Report the PR link, its base, whether the gate passed or what blocked it, whether the full suite
ran locally or is CI's to run, whether §7 is watching it, and, for a last session, that §8 closed
the plan in the same PR. For a design session, also give the page's link and the plan that now
carries the work, which `/next-session <name>` can run once this PR merges. Nothing is merged. If the base is a previous session's branch, say
whether that PR's CI was still running when this one stacked on it, that its PR has to merge first, and that GitHub moves this PR's base to `main` when that branch is
deleted on merge; otherwise its base needs changing by hand.

If a later commit lands on the previous session's branch (a review fix) before this PR merges,
bring it in by **merging** that branch into this one, never by rebasing (root `CLAUDE.md`
§"Git workflow").

## 7. Watch the PR

On a PASS gate, once the PR is open (and §8's commit pushed, for a last session), watch it without being asked: `subscribe_pr_activity` for it
where the remote-session tools are present, `watch_pull_request` in T3 Code, else say in §6 that nothing is watching it. The watch
ends (`unsubscribe_pr_activity` or `unwatch_pull_request`, and `delete_trigger` for any check-in this run scheduled) at the first of:

- CI is green on the PR's latest commit, with no conflict and no unanswered review comment;
- the PR merges or closes;
- the operator says stop.

Waking for a merge hours later would write this whole conversation to the cache again to say one line.
When it ends on green, say that the PR is ready to merge and that nothing is watching it now, so a later
comment or conflict needs the operator to ask for it to be watched again.

While it lasts, a CI failure, a review comment or a merge conflict on the PR is this run's to fix,
and the fix ships **without a shipping verb**:

- Commit on the PR's own branch only, and push it. Never merge the PR, enable auto-merge,
  force-push, rebase, amend, or touch another session's branch.
- A merge conflict is resolved by merging the PR's base into its branch (root `CLAUDE.md`
  §"Git workflow").
- Before pushing, run only the quick checks for what the fix touches (root `CLAUDE.md`
  §"Pre-commit checks"), never the full suites: CI runs those on the push. A CI fix shows the
  failure, then the same check passing.
- A fix goes through no review gate of its own, so keep it to the failure or the comment. A
  review ask larger than that (a refactor, an API or schema change, design feedback) is put to
  the operator, not pushed.
- Answer and resolve the review threads a fix addresses; the footer rules for GitHub comments
  still apply.
- A fix on a closed plan's PR (§8) also moves the last row's *Head SHA* to the fix commit's parent,
  so the row names the session's final work.

## 8. Close the plan with its last session

When the session just shipped is the plan's last row and the plan is not standing, the PR that
lands it also closes the plan, so `main` never holds a finished plan that reads unfinished. Once
the PR is open, make one more commit on its branch and push it:

- Its own row: *Status* `merged`, *PR* the link just opened, *Head SHA* the session's commit (this
  commit's parent). It reads true once the PR merges, which is the only way it reaches `main`.
- The document status line: `DONE, <date> — sessions 1–<N> merged`, keeping whatever else the line
  says that is still true.
- `git mv` the plan and its `*-design/` directory into `docs/plans/completed/`, and fix the links
  that move breaks: relative links out of the moved files, and links into them from elsewhere
  (`grep -rn '<plan file name>\|<design dir>' --include='*.md' . frontend/`).
- Leave `docs/plans/followups.md` and `manual-validation.md` rows the plan filed where they are;
  only their links to the plan change.

Commit it as `<plan's subject>: close the plan` and say in the PR description, in one line, that the
PR also closes the plan.

## 9. Chains

`chain [on #<PR>] <item> …` runs the items in order as one linear PR stack. Each run ships one session,
then starts a new thread for the rest. An item is `<plan>:<N>`, `<plan>:<N>-<M>`, or `<plan>` for all its
sessions still to run. Sessions of different plans can alternate:

    /next-session chain sync-beside-show:6 go-latency:1-3 sync-beside-show:7

**Settle the list first.** Expand every item to single sessions, using each plan's effective table (§1.3),
and tell the operator the order. Stop, and suggest a corrected command, if:

- a session has no row, or is not `planned`; the first may be `in progress`, as an earlier run of the chain
  can leave it. A chain never drafts a session (§1a);
- a plan's sessions are out of order, or leave out an earlier one that is neither `merged` nor in an open PR;
- a session Needs another in this repo that is not `merged`, below the base, or earlier in the list.

A Need of any other kind, or a design session, does not stop the chain here. Name it, as the chain will wait
for the operator when it gets there.

This run's session is the first in the list. The other sections apply to it, with these changes:

- **Base (§2).** With `on #<PR>`, the base is that PR's branch, whichever plan it belongs to. If one open PR
  is based on that branch (a fix the operator added), use its branch instead, and so on to the top of the
  stack; if two are, stop and ask which. Once `#<PR>` has merged to `main`, the base is `main`. A closed or red
  PR stops the run, as in §2. Without `on`, the base is §2's. Either way, every open PR of this plan's earlier
  sessions must be an ancestor of the base.
- **Needs (§1.5).** A Need for a session in this repo is also met when that session's open PR is an ancestor of
  the base: its code is there, and its PR merges first. It then needs no merge of `main` (§3).

**Start the next session** on a PASS gate, once the PR is open and §8's commit, if any, is pushed. Do it before
§7's watch, without waiting for CI. If sessions remain, call `t3_thread_launch` with:

- `title`: `<plan>: session <N> — <title>`, for the next session;
- `message`: only `/next-session chain on #<this PR> <the remaining sessions>`;
- `workspaceStrategy`: `{"type": "worktree", "baseRef": "origin/<this branch>", "startFromOrigin": true}`;
- `clientRequestId`: `next-session-chain-<this PR>`, so that a retry does not start a second thread.

The new thread carries the chain on, so do not wait for it. Give its link in §6. Where the tool is missing (a
cloud session) or refuses, give the operator the `message` to run themselves; do not start the session another way.

**If a run stops**, for a BLOCKED gate or anything else, it starts nothing, and the chain stops with it. Say so in
§6, with the command that resumes it from this session.

A chain merges nothing. In §6, the last run lists the whole stack in merge order. A fix pushed to a lower PR reaches
the ones above by merging each branch into the next; each branch's own run does that, if the operator asks it to.
