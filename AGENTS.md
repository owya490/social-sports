# SPORTSHUB Agent Guide

## Writing Rules

Before you write any direct response to the user or any text in changes, follow these rules:

- Write in ASD-STE100 Simplified Technical English.
- Do not use techno-babble of any kind.
- Do not physicalize things.
- Always use the simplest phrase.
- Do not use synonymous phrases for variety.
- Use active voice.

AGENTS.md loaded

## MOST CRITICAL NOTES

- When working below a directory that contains an `AGENTS.md`, read it first.
- Defer to existing patterns. Stop and ask before introducing a new architecture or diverging from nearby code.
- Never push directly to `master`: application changes on `master` deploy both development and production functions. The deployment workflow excludes changes confined to the weekly operations skill, reports and guide, and to project docs under `docs/projects/`.
- Never deploy Firebase or Google Cloud functions without explicit operator approval.
- Never edit generated Hugo output under `frontend/public/blogs`, `frontend/public/docs`, `frontend/public/css`, `frontend/public/js`, or `frontend/public/tags`. Edit `sportshub-blogs-docs/` and run its integration script only when requested.
- Do not expose or commit `.env*`, Firebase service-account files, API keys, or other credentials.
- Create new worktrees with `./scripts/add-worktree.sh <worktree-path> <branch-name>` so approved ignored local files are copied safely. To prepare an existing worktree, run `./scripts/bootstrap-worktree-env.sh <source-worktree>` from its root. See `docs/WORKTREES.md`.

## Repository Overview

SPORTSHUB is a social-sports event discovery, booking, and organiser platform.

| Path | Purpose |
| --- | --- |
| `frontend/` | Next.js, React, TypeScript, Firebase client, and Jest tests |
| `functions/` | Python Firebase Functions and their tests |
| `functions/lib/functions/` | Primary Java Cloud Functions backend |
| `sportshub-blogs-docs/` | Hugo source copied into generated frontend public assets |
| `sportshub-cli/` | TypeScript CLI for SPORTSHUB operational workflows |
| `infrastructure/` | Infrastructure utilities |

See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) for boundaries and data flow.

## Terminology

- GAC: `GlobalAppController`, the central Java request dispatcher.

## Common Commands

Set the tool's working directory to the path shown; do not prepend `cd`. Create
the repository-root `.tmp/` when needed and tee long-running output there. From
`frontend/`, `functions/`, or `sportshub-cli/`, use `../.tmp/<name>.log`; from
`functions/lib/functions/`, use `../../../.tmp/<name>.log`.

| Area | Working directory | Command |
| --- | --- | --- |
| Frontend install | `frontend/` | `npm install` |
| Frontend lint | `frontend/` | `npm run lint` |
| Frontend tests | `frontend/` | `npm test -- --runInBand` |
| Frontend single test | `frontend/` | `npm test -- services/tests/eventsCrud.test.ts --runInBand` |
| Frontend build | `frontend/` | `npm run build` |
| Python environment | `functions/` | `python3.11 -m venv venv`, then `venv/bin/pip install -r requirements.txt` |
| Python tests | `functions/` | `venv/bin/python -m unittest discover -s tests` |
| Java verification | `functions/lib/functions/` | `mvn clean verify` |
| Java single test | `functions/lib/functions/` | `mvn -Dtest=RecurringEventsServiceTest test` |
| CLI build | `sportshub-cli/` | `npm run build` |

`.github/workflows/branch_ci.yml` runs frontend lint, tests, build, Java
verification, and the AI alert configuration tests. Java verification includes
inactive-event archival. Run the documented Python suite or CLI build locally
when changing those areas; branch CI does not cover the CLI.

## Local Prerequisites

- Node.js and npm for frontend and CLI work.
- Python 3.11. Create the gitignored `functions/venv/` and install `functions/requirements.txt` before running Python tests.
- Python tests currently initialize Firestore during import and require the untracked `functions/functions_key.json` plus the local environment configuration. Never create a fake credential or commit the real one.
- Java 17 and Maven for Java functions.
- Firebase and Google Cloud credentials are required only for approved deployments.
- Frontend build/runtime requires environment variables; never invent or commit credentials.

## Conventions And Critical Patterns

Read [docs/PATTERNS.md](docs/PATTERNS.md) before changing authentication,
payments, function endpoints, Firestore transactions, or shared frontend/backend
contracts.

## Project Context

Read the project doc before you change its area. Each doc says how to keep it
current. Remove a line when its project ships or stops.

- Pyng platform fees (parked; Pyng fulfilment, Stripe fees):
  [docs/projects/pyng-platform-fees.md](docs/projects/pyng-platform-fees.md)
- Recurring events rework (proposal; recurrence templates, recurring events
  cron, organiser calendar):
  [Confluence](https://owenyang.atlassian.net/wiki/spaces/SD/pages/623476739/MOGS+Recurring+Events+Rework).
  Keep it current, but get Brian's approval for each edit.

## Production Checks

- Oversold event or wrong vacancy: search the `socialsportsprod` logs for the
  event ID with `gcloud logging read`, and compare the vacancy changes with the
  code. Organiser hub edits go directly from the browser to Firestore, so the
  function logs do not show them.
- Use the Compass Digital Gmail account for `gcloud`, not a personal account.
  Find it with `gcloud auth list` and pass it with `--account`. If it is not
  there, ask the operator. Only read production data.

## Code Comments

- Write comments only for non-obvious current constraints, intent, or tradeoffs that help a future reader understand why the code is structured that way.
- Do not restate the code or document historical changes, previous implementations, or removed code unless that history is necessary to understand the current behavior.

## Bash And Tool Safety

- Avoid `&`, `$()`/backticks, brace expansion, and `\(` in jq format strings in agent Bash calls.
- Write temporary files to `.tmp/`, not `/tmp/`.
- Use `rg` or `rg --files` for searches. When `rtk` is installed, prefix shell
  commands with it unless filtering would hide required output.
- Use `--repo owya490/social-sports` on mutating `gh` commands that accept it.
  For `gh api` REST writes against this repo, use a
  `repos/owya490/social-sports/...` endpoint. For GraphQL writes, verify the
  target resource ID. `gh api` has no `--repo` flag.
- Fetch current external-resource state before proposing an update. Obtain explicit approval before creating or changing PRs, issues, comments, gists, or other external artifacts.

## Branch And PR Rules

- Branch from `master`; Brian-authored branches use `brian2w/<feature>`.
- Keep changes focused and include the relevant quality gates.
- Use `.github/pull_request_template.md`.
- Keep PR descriptions concise and outcome-focused: state why the change is needed, what changed, and only essential reviewer notes.
- Show the final diff and obtain approval before pushing or opening a PR.
- Never post review comments or address other people on GitHub without explicit approval.

## Landing The Plane

1. Re-read the request and inspect the complete diff.
2. Run focused tests, then the relevant area-level quality gates.
3. Run `git diff --check`.
4. Confirm no secrets, generated output, or unrelated changes are included.
5. Summarize verification and any skipped checks.
6. Obtain approval before external mutations.
7. When delivery is requested, push the feature branch and confirm the working tree is clean.
