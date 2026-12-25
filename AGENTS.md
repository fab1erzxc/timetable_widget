# Timetable Widget — Agent Map

Personal Android app + Jetpack Glance widget combining Final University (`sis.final.edu.tr`) and Sonline Pro (`api.sonline.su/v3`).

## Context Pointers

- **Domain vocabulary (always follow):** [CONTEXT.md](CONTEXT.md)
- **Architectural boundaries (no Compose in app, no Room, isolated attendance cache):** [docs/adr/](docs/adr/)
- **Current state, toolchain, Glance rules, release checklist (§11):** [docs/HANDOFF.md](docs/HANDOFF.md)
- **Backlog, deferred ideas, and rejected scope (§3):** [docs/future-work.md](docs/future-work.md)
- **Code-review judgement calls (for reviewers):** [CODING_STANDARDS.md](CODING_STANDARDS.md)

## Environment Gotchas (Windows / Worktrees / Gradle)

- **Worktree paths:** `git config core.longpaths true` is required on Windows; keep subagent `Role` names short (e.g. `Dev 07-01`) so worktree paths stay under `MAX_PATH`.
- **`local.properties` in worktrees:** `local.properties` is gitignored. Copy it from the main repo root into any new worktree before running Gradle.
- **Kotlin K2 incremental ICE:** If `:app:compileDebugKotlin` fails after a merge with `IllegalStateException: Source classes should be created separately before referencing`, run `.\gradlew.bat clean testDebugUnitTest assembleDebug`.

## Verification

```powershell
python -m unittest discover -s tools -p "test_*.py"
.\gradlew.bat testDebugUnitTest lintDebug assembleDebug --console=plain
```
