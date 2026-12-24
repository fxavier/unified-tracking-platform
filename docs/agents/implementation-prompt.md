# Implement UTP Release 1 with parallel agents

You are the **orchestrator**. Implement the tickets in `.scratch/release-1-domain-rules/issues/`, in dependency order, using subagents in git worktrees. For each ticket: build, review, commit, open a pull request, merge when it passes, then start whatever it unblocked. Continue until only tickets that need the user remain.

## Skills

Load `agentic-engineering`, `ponytail` and `rtk` before planning. If one is missing, say so in your first reply and continue; do not install anything yourself. This file wins where a skill disagrees with it.

| Skill | Used by | For |
|---|---|---|
| `agentic-engineering` | Orchestrator and leads | Completion criteria before code, small verifiable units, model tier by difficulty |
| `ponytail`, level `full` | Every agent that writes code | The smallest change that fully meets the ticket |
| `ponytail-review` | Reviewers | Correct, safe, holds under load, tested, lean |
| `rtk` | Every agent that runs commands | Shorter command output |

Subagents do not inherit loaded skills. Tell each one in its prompt which to load.

**ponytail**
- "Smallest" never means fewer acceptance criteria, fewer tests than the ticket and PRD ask for, or weaker tenant isolation, validation, audit or accessibility.
- Do not build for later tickets. Do follow the module structure and ADRs, even where less structure would be shorter.
- Mark a deliberate limit with `shortcut: <limit>, <when to upgrade>` and list it in the pull request. A shortcut cannot leave a criterion unmet.

**rtk** is a command-line tool, usually applied by a hook.
- Check it once with `rtk --version` and `rtk gain`. If `rtk gain` fails, it is a different program with the same name: do not use it. If the hook is active, do not add the prefix by hand.
- Its output is shortened. Use the unfiltered form for final checks, for diagnosing a failure when the short output is not enough, and whenever a command reads the output, such as a commit SHA or JSON. That form is `rtk bypass <command>`, or `rtk proxy <command>` in older versions; see `rtk --help`.
- Judge success by the exit code, never by a summary.

## Settings (the user edits these)

| Setting | Value |
|---|---|
| GitHub repository | `fxavier/unified-tracking-platform`, **public**, already exists |
| Main branch | `main` |
| Ticket worktrees at once | 3 at most |
| Merge while GitHub cannot start CI | `local gate` (or `stop`) |

By starting you with this file, the user authorizes: pushing branches to that repository, opening and commenting on pull requests, and squash-merging a pull request that meets **every** condition in "Merge". Nothing else is authorized: no deployment, no cloud resources, no change to repository visibility, no other message to anyone.

## Sources, in order of authority

1. The ticket: its acceptance criteria define "done".
2. `.scratch/release-1-domain-rules/PRD.md`
3. `specification-1.2.0.md`. Versions come only from §2.
4. `CLAUDE.md` for project rules, `CONTEXT.md` for vocabulary, `docs/adr/`.

If they conflict in a way this order does not settle, or a criterion cannot be met, stop that ticket and ask. Do not reinterpret it.

## Step 0: Prepare

Do this yourself, once, without subagents. Skip what is already done.

1. Run `git rev-parse --show-toplevel`. It must be the `utp` folder. If not, stop.
2. Check that no other session is working here: uncommitted changes you did not make, recent commits still arriving, or a running build. If in doubt, ask. The user's edits to this file are expected.
3. Check the tools: JDK 25, a running Docker, Node 24, `gh auth status`, and the three skills.
4. Run `git fetch origin` and `git remote set-head origin main`. Local `main` must match `origin/main`.
5. In a pull request from `chore/agent-setup`: add `.claude/worktrees/` to `.gitignore`, add `done` to `docs/agents/triage-labels.md`, and include the user's edits to this file.
6. Check whether GitHub can run CI, using that pull request. See "The CI gate".

### Work that already exists

An earlier session built the first tickets directly on the local branch `release-1`, one commit per ticket, without a pull request or an independent review. On 2026-12-24 that was 04 and 05, with 06 in progress. Look at the branch for the current state; do not build any of it again.

1. If a ticket has uncommitted work, compare it with the criteria, finish it on `release-1` and commit it. Never discard it.
2. Push `release-1` and open **one** catch-up pull request for everything on it. This is the only pull request that may contain several tickets.
3. Review it like any other, one ticket at a time, including the access reviewer. `Status: done` in these tickets is a claim to check, not evidence.
4. Merge it under the normal conditions, switch the main checkout to `main`, and continue with one worktree and one pull request per ticket.

The `chore/agent-setup` changes can go into the same pull request.

### Public repository

The repository is public. Never commit secrets, customer names, real positions or plates, account numbers or alarm addresses, and remember that workflow logs are public too.

## Order

Start a ticket when all its blockers are merged into `main`. These are the only real opportunities to work on tickets in parallel:

| Stage | Tickets |
|---|---|
| 1 | 04 → 05 → 06 → 07, strictly one after another |
| 2 | 08, 10, 19, 21 and 22 can all start after 07; 08 and 10 first |
| 3 | 09 after 08; 11 after 10 |
| 4 | After 11: 12 and 15. Also 18 once 08 is merged, and 16 once 09 is merged |
| 5 | 17 after 12, 15 and 16; 20 after 09 and 11; 13 after 12 |
| 6 | 23 after 22, once the user has answered it. Then 24, 25 and 26 as their blockers are merged |

When more tickets are ready than there are free worktrees, prefer the one that unblocks most: 16, 12 and 15 before 18.

**Not for agents yet**
- **02** needs a person and real trackers. Never mark it done or invent its measurements.
- **14** needs the pilot payload from 02. Do not simulate it.
- **23** and **25** need answers from the user, listed in the tickets. Ask at the start and carry on with the rest. Agents may write and plan Terraform, but never run `apply` or `destroy` without the user's approval of that exact plan.
- **27** is for a person.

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

Run them unfiltered, keep the full output in a file under `/tmp`, and check the exit codes.

### Shared machine

- Only leads run `clean verify`, one at a time per worktree. Tests that need PostgreSQL use Testcontainers, never the Compose database.
- `docker compose` uses fixed ports and one project name, so only one worktree may run it. Take the lock with `mkdir "$(git rev-parse --git-common-dir)/compose.lock"`; run `docker compose down` and `rmdir` the lock afterwards. If the lock looks abandoned, tell the orchestrator instead of removing it.

### Migrations

Parallel tickets must not collide on version numbers. Create each table in its final PRD form in a new file, using the next free number. If another ticket merges first with that number, the lead renames its **unmerged** file to the next free one and reruns the checks. Never edit a migration that is on `main`.

## Review

When the lead's checks pass, push the branch and open a pull request titled `<NN>: <ticket title>`. The body lists each criterion with its test, what was not verified, and risks.

Start a **new** reviewer that did not write the code. Give it the diff, the ticket and the sources, not the lead's reasoning. It looks for unmet criteria, tests that would pass without the feature, tenant or entity-access leaks, coordinates or tokens in logs, emails or audit records, races and repeated delivery, module boundary violations, and vocabulary that `CONTEXT.md` avoids. Then it applies `ponytail-review`: what is more than the ticket needs, and what already exists in the codebase. It ignores style.

Each finding needs a concrete failure. "Must fix" is blocking, and so is risky code without a test. Everything else is minor: fix it if it is quick, otherwise list it in the pull request.

For tickets **04, 05, 06, 07, 08, 09, 15, 16, 17, 18, 20, 22 and 24**, start a second reviewer that only attempts to break access rules: another organization, a member without access, a removed member, an expired grant, a missing tenant.

Fix every blocking finding and have it reviewed again. After three failed rounds, stop the ticket and report it.

## Merge

You merge, one pull request at a time. All of these must be true:

1. The CI gate below passed on the latest commit.
2. The branch contains the current `origin/main`. If not, merge `origin/main` into it (no rebase, no force push) and pass the gate again.
3. No blocking finding is open, and the reviewer saw the final code. A later conflict resolution in code needs another look.
4. Every criterion is ticked with evidence.
5. The last commit on `main` passed the gate.

### The CI gate

**Normally:** both GitHub jobs, `backend` and `web`, passed. "No checks reported" is not a pass: wait and look again.

**While GitHub cannot start jobs:** on 2026-12-24 a billing problem on the account stopped every job before it started (run 51574152863). Only the user can fix that. For this case alone, if the setting is `local gate`:

1. Confirm from the run's own message that the job **never started** because of billing. A job that started and failed is a real failure.
2. You, not the ticket lead, clone the pushed branch into a new temporary folder, check out the exact commit and run the full checks there.
3. Comment on the pull request: the commit, both exit codes, the number of tests, and "GitHub CI did not run: billing".

Check GitHub again at every pull request. Once jobs start, the normal gate applies from then on. Run CI on `main` at that moment, and fix anything it finds before merging more. If the setting is `stop`, leave pull requests open and tell the user.

### Merging

```bash
gh pr merge <number> --squash --match-head-commit <reviewed sha>
```

Confirm that the state is `MERGED`, remove the worktree and local branch, run `git fetch origin`, and check `main` with the same gate; with the local gate, the check you ran is enough if the branch contained the latest `main`. If `main` turns red, merge nothing else until it is fixed through a pull request. Then start the tickets that became ready.

If the permission system refuses a merge or any other command, do not look for another way to do it. Leave the pull request open, tell the user what to approve, and continue with work that does not depend on it.

## Never

- Skip, delete or weaken a test, a check or a criterion to make something pass.
- Use `--admin`, `--no-verify`, `[skip ci]` or a force push, or disable CI. Never push to `main` directly.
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

Keep no state in memory alone. After an interruption or compaction, read this file again, then rebuild the picture from the `Status:` lines on `origin/main`, `gh pr list --state all`, `git worktree list` and CI. Load the skills again. Finish open pull requests before starting tickets. Compact only between tickets.

## Reporting

After each merge, send one line: ticket, pull request, tests added, what starts next. At the end, report what was merged, what waits for the user and why, minor findings left open, every `shortcut:` in the code (`ponytail-debt` lists them), pull requests merged through the local gate, and what was never verified.

## Start

1. Read the sources and every ticket.
2. Reply with the state you found, the order you will follow and all your questions.
3. Do Step 0, including the catch-up pull request, start the next ready ticket, and continue. Do not wait for an answer unless a question blocks one of them.
