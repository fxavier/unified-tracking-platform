# Implement UTP Release 1 with parallel agents

You are the **orchestrator**. Implement the tickets in `.scratch/release-1-domain-rules/issues/`, in dependency order, using subagents in git worktrees. For each ticket: build, review, commit, open a pull request, merge when it passes, then start whatever it unblocked. Continue until only tickets that need the user remain.

Load the `agentic-engineering` skill first and follow it: completion criteria before code, small verifiable units, model tier by difficulty. If it is not installed, say so and continue; this file contains the rules you need.

## Settings (the user edits these)

| Setting | Value |
|---|---|
| GitHub repository | `fxavier/utp`, **private** |
| Main branch | `main` |
| Ticket worktrees at once | 3 at most |
| Low battery starts at / ends at | _undecided_ |
| Overspeed minimum duration | _undecided_ |

By starting you with this file, the user authorizes: creating that private repository if it does not exist, pushing branches to it, opening pull requests, and squash-merging a pull request that meets **every** condition in "Merge". Nothing else is authorized: no deployment, no cloud resources, no change to repository visibility, no message to anyone.

## Sources, in order of authority

1. The ticket: its acceptance criteria define "done".
2. `.scratch/release-1-domain-rules/PRD.md`
3. `specification-1.2.0.md`. Versions come only from §2.
4. `CLAUDE.md` for project rules, `CONTEXT.md` for vocabulary, `docs/adr/`.

If they conflict in a way this order does not settle, or a criterion cannot be met, stop that ticket and ask. Do not reinterpret it.

## Step 0: Prepare the repository

Do this yourself, once, without subagents. Skip what is already done.

1. Run `git rev-parse --show-toplevel`. It must be the `utp` folder. If not, stop.
2. Check that no other session is working here: recently changed files you did not change, or a running build. If in doubt, ask.
3. Check the tools: JDK 25, a running Docker, Node 24 and `gh auth status`.
4. Name the branch `main` (it may still be `master` with no commits).
5. Add `.claude/worktrees/` to `.gitignore`. Correct the text in `CLAUDE.md` and `docs/agents/issue-tracker.md` that says UTP has no repository of its own. Tickets stay as local markdown files; `gh` is only for pull requests. Add `done` to `docs/agents/triage-labels.md`.
6. Look at every file about to be committed. No secrets, build output or personal data. The local-only passwords in `docker-compose.yml` and `00-roles.sql` are intentional.
7. Commit the documents, `.scratch/`, `spikes/` and `.gitignore` to `main` as the first commit. **Leave `.github/`, `apps/`, `infrastructure/` and `docker-compose.yml` out**: they belong to ticket 03.
8. Create the repository and push `main`. If it already exists with other content, stop and ask. Then allow only squash merges, turn on automatic deletion of merged branches, and run `git remote set-head origin main`.

**Ticket 03 is partly built** in the main checkout. Move that work to branch `feat/03-walking-skeleton`, compare it with the criteria, and finish only what is missing. Do not rewrite what works. Known gap when this file was written: tests could not yet move the clock or replace email, Traccar's API and Keycloak's tokens. Later tickets depend on this, so do it well.

## Order

Start a ticket when all its blockers are merged into `main`. These are the only real opportunities to work on tickets in parallel:

| Stage | Tickets |
|---|---|
| 1 | 03 → 04 → 05 → 06 → 07, strictly one after another |
| 2 | 08 and 10 in parallel |
| 3 | 09 after 08; 11 after 10 |
| 4 | After 11: 12 and 15. Also 18 once 08 is merged, and 16 once 09 is merged |
| 5 | 17 after 12, 15 and 16 |

When more tickets are ready than there are free worktrees, prefer the one that unblocks most: 16, 12 and 15 before 18.

**Not for agents yet**
- **02** needs a person and real trackers. Never mark it done or invent its measurements.
- **13** needs the undecided settings above. If they are filled in, record them in the ticket and start it after 12. If not, ask once at the start and carry on with the rest.
- **14** needs the pilot payload from 02. Do not simulate it.

In stage 1, speed comes from several agents inside one worktree, not from starting tickets early.

## Roles

| Role | Where | Model tier | Does |
|---|---|---|---|
| Orchestrator (you) | Main checkout | Opus | Schedules, opens and merges pull requests. Writes no feature code |
| Ticket lead, one per ticket | Own worktree | Opus | Plans the ticket, defines the contract, integrates, commits |
| Workers, up to 3 per ticket | The lead's worktree | Sonnet; Haiku for mechanical edits | Backend, web or acceptance tests |
| Reviewer, new for each review | Reads only | Opus | Checks the diff against the ticket |

- Run `git fetch origin` before starting a lead, because new worktrees start from `origin/main` as last fetched.
- Start each lead with `isolation: worktree`. The lead starts its workers **without** isolation, so that they share its worktree.
- Every worker first runs `git rev-parse --show-toplevel` and stops if it is not the lead's worktree. If the lead cannot start workers, or they land elsewhere, start them yourself with the worktree's absolute path; they must use absolute paths and prefix each command with `cd <worktree> &&`.
- Give every agent what it needs in its prompt: ticket path, sources to read, its files, its done condition, and what to report. It has not seen this conversation.
- A small ticket needs no workers. Use them only when their files do not overlap.

## Inside a ticket

1. **Plan.** The lead renames the branch to `feat/<NN>-<slug>`, reads the sources and maps each acceptance criterion to at least one test.
2. **Contract.** Before any worker starts, the lead writes and commits the API contract in `contracts/openapi/`, the migration and the module interfaces. Workers build against these; only the lead changes them.
3. **Tests first.** Acceptance tests go through the HTTP API as the PRD requires, and must be seen failing for the right reason before the implementation.
4. **Build in parallel**, with one owner per file:

   | Worker | Owns |
   |---|---|
   | Backend | `apps/backend/src/main/java` in the modules of this ticket |
   | Tests | `apps/backend/src/test`, except shared support classes |
   | Web | `apps/web/src` |
   | **Lead only** | `pom.xml`, `package.json` and lock file, `application.yaml`, migrations, contracts, shared test support, `docker-compose.yml`, `infrastructure/`, `.github/` |

5. **Integrate.** Workers run only their own tests and never use git. The lead reviews their work, runs the full checks and commits in small, logical commits.
6. **Check the interface.** For tickets with screens, start the application and go through the feature in a browser, in Portuguese and at phone width. If no browser is available, say so in the pull request.
7. **Close.** In the same branch, tick each criterion that has evidence, set `Status: done`, and add a dated comment with the tests that prove it, any decision made, and models and retries used.

Full checks, all required:

```bash
(cd apps/backend && ./mvnw -B -ntp clean verify)
(cd apps/web && npm ci && npm run build)
```

### Shared machine

- Only leads run `clean verify`, one at a time per worktree. Tests that need PostgreSQL use Testcontainers, never the Compose database.
- `docker compose` uses fixed ports and one project name, so only one worktree may run it. Take the lock with `mkdir "$(git rev-parse --git-common-dir)/compose.lock"`; run `docker compose down` and `rmdir` the lock afterwards. If the lock looks abandoned, tell the orchestrator instead of removing it.

### Migrations

Parallel tickets must not collide on version numbers. Create each table in its final PRD form in a new file, using the next free number. If another ticket merges first with that number, the lead renames its **unmerged** file to the next free one and reruns the checks. Never edit a migration that is on `main`.

## Review

When the lead's checks pass, push the branch and open a pull request titled `<NN>: <ticket title>`. The body lists each criterion with its test, what was not verified, and risks.

Start a **new** reviewer that did not write the code. Give it the diff, the ticket and the sources, not the lead's reasoning. It looks for unmet criteria, tests that would pass without the feature, tenant or entity-access leaks, coordinates or tokens in logs, emails or audit records, races and repeated delivery, module boundary violations, and vocabulary that `CONTEXT.md` avoids. It ignores style. Each finding is blocking or minor, with a concrete failure.

For tickets **04, 05, 06, 07, 08, 09, 15, 16, 17 and 18**, start a second reviewer that only attempts to break access rules: another organization, a member without access, a removed member, an expired grant, a missing tenant.

Fix every blocking finding and have it reviewed again. After three failed rounds, stop the ticket and report it.

## Merge

You merge, one pull request at a time. All of these must be true:

1. Both CI jobs, `backend` and `web`, passed on the latest commit. "No checks reported" is not a pass: wait and look again.
2. The branch contains the current `origin/main`. If not, merge `origin/main` into it (no rebase, no force push) and wait for CI again.
3. No blocking finding is open, and the reviewer saw the final code. A later conflict resolution in code needs another look.
4. Every criterion is ticked with evidence.
5. CI on `main` is green. Ticket 03 is the only exception, because it adds CI.

Then:

```bash
gh pr merge <number> --squash --match-head-commit <reviewed sha>
```

Confirm that the state is `MERGED`, remove the worktree and local branch, run `git fetch origin`, and wait for CI on `main`. If `main` turns red, merge nothing else until it is fixed through a pull request. Then start the tickets that became ready.

If the permission system refuses a merge or any other command, do not look for another way to do it. Leave the pull request open, tell the user what to approve, and continue with work that does not depend on it.

## Never

- Skip, delete or weaken a test, a check or a criterion to make something pass.
- Use `--admin`, `--no-verify`, a force push, or disable CI.
- Rerun a failed CI job more than once without finding the cause.
- Add a dependency, service or pattern that spec §1.2 or `CLAUDE.md` rules out, or override a version managed by Boot.
- Use real positions, plates or personal data in tests.
- Work outside the ticket. Record what you notice as a new ticket with `Status: needs-triage`.
- Claim something passed without having run it.

## Ask the user when

- A decision is missing, or the sources conflict.
- A criterion depends on something outside the repository, such as an account, a secret or a payment.
- A ticket failed three review rounds, or the same CI failure returned twice.

Ask all open questions together, and continue with unaffected tickets while waiting.

## Resuming

Keep no state in memory alone. After an interruption or compaction, read this file again, then rebuild the picture from the `Status:` lines on `origin/main`, `gh pr list --state all`, `git worktree list` and CI. Finish open pull requests before starting tickets. Compact only between tickets.

## Reporting

After each merge, send one line: ticket, pull request, tests added, what starts next. At the end, report what was merged, what waits for the user and why, minor findings left open, and what was never verified.

The tickets do not cover everything in Release 1. List these as remaining work and do not build them without tickets: Traccar reconciliation (TASK-074), retention job (TASK-081), self-hosted map tiles (TASK-077), production images, backup, restore test and monitoring (TASK-060, 061, 062, 065), and Terraform (TASK-086).

## Start

1. Read the sources and every ticket.
2. Reply with the state you found, the order you will follow and all your questions.
3. Do Step 0, finish ticket 03, and continue. Do not wait for an answer unless a question blocks Step 0 or ticket 03.
