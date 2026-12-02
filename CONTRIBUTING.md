# Contributing to MetroMind

How work gets into this repository: what to run, how to name things and what a pull request must contain.

## Layout

| Path | What lives there |
|---|---|
| `backend/` | Java 21 + Spring Boot. Packages under `com.metromind`: `sim` (engine), `network`, `incident`, `kpi`, `replay`, `api`, `infra` |
| `backend/src/test/java/com/metromind/it` | Integration tests, start Postgres/Redis/Kafka in Docker |
| `frontend/` | Next.js + TypeScript dashboard. Component tests in `frontend/test` and next to components, browser tests in `frontend/e2e` |
| `docs/ROADMAP.md` | The backlog. Work top to bottom under "Next" |
| `docker-compose.yml` | Full stack: UI on :3000, API on :8080 |

## Checks

Run what CI runs (`.github/workflows/ci.yml`) before pushing. A pull request that fails any of these is not ready.

```bash
cd backend && mvn -B verify              # unit + API tests, then integration tests (needs Docker)
cd backend && mvn -B verify -DskipITs    # when Docker is not available; say so in the PR
cd frontend && npm ci && npm run lint && npm test && npm run build
cd frontend && npm run test:e2e          # after `mvn -B -DskipTests package` and `npm run build`
```

Only run the frontend checks when `frontend/` changed, and the backend checks when `backend/` changed.

## Rules

- **The engine is deterministic.** The same seed and inputs must give the same run. No wall-clock time, no unseeded `Random`, no iteration over unordered collections where order affects the result.
- **Every behaviour change has a test** that fails without the change. Never skip, disable or weaken an existing test to get green.
- **Docs follow the code.** If an endpoint, a request field or a visible behaviour changes, update the matching section of `README.md`. Tick the roadmap item in the same pull request that completes it.
- **One roadmap item per pull request.** Keep it reviewable (roughly under 600 changed lines). If an item is bigger, split it into sub-items in the roadmap first.
- Keep public API changes backwards compatible unless the roadmap item says otherwise.
- No secrets, tokens or `.env` files in commits. Do not change repository settings or CI secrets in a pull request.

## Branches and commits

- Branch: `feat/<short-name>`, `fix/<short-name>` or `chore/<short-name>`.
- Commits: [Conventional Commits](https://www.conventionalcommits.org/), imperative, English, header up to ~72 chars, scoped by area: `feat(sim): ...`, `fix(api): ...`, `test(incident): ...`, `docs(readme): ...`, `refactor(network): ...`.
- A few focused commits are fine when each makes sense on its own (model, logic, tests, docs). No empty, formatting-only or filler commits.
- Author: `muza <55026516+obsidiantide@users.noreply.github.com>`. No `Co-Authored-By` or other trailers.
- Pull requests are merged with **rebase**, so every commit lands on `main` as written.

## Pull requests

Title in Conventional Commits form. Body in English with three sections:

- **Summary**: what changed and why, which roadmap item it closes (`Closes #<issue>` when there is one).
- **Design**: how it works, the key decisions and trade-offs, in plain language.
- **Testing**: what the new tests cover and which commands were run.

A pull request is merged when CI is green and the latest review raises no open issues.

## Review checklist

Reviewers look for, in this order:

1. Correctness: off-by-one in time steps, wrong units (seconds vs minutes), null handling, concurrency in the live feed.
2. Determinism of the simulation (see above).
3. Tests that would actually catch a regression, not just exercise the code.
4. API and README in sync.
5. Security: input validation on REST and STOMP endpoints, no unbounded request sizes, dependencies without known vulnerabilities.
