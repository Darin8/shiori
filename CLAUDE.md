# Shiori — working rules

## Before every push
Run the `/code-review` skill on the commits about to be pushed (the diff against `origin/<branch>`), fix the real findings, and only then push. Say in a line what it found.

## Every change is reviewed before it is committed
- **Code** (Kotlin, Gradle, the reader's JS): run the **change review** from the `android-architecture` skill on the diff before committing, fix what fails, and say in one or two lines what it found (pass / fixed / deliberately left and why). The skill is in `~/.claude/skills/android-architecture/`; its rules are summarised below so the review works even without it.
- **UI** (screens, colours, layout, components): also check against the `android-ui-design` skill's review checklist.

### Architecture rules (summary of the skill)
1. Android components (`ShioriApp`, activities, services) only wire things up and handle system callbacks. `ShioriApp` builds the shared objects and runs startup work, nothing else. Feature logic lives in its feature package (`dict/`, `book/`, `translate/`, `anki/`, `session/`, …).
2. Screens don't touch the database, files, network or SharedPreferences directly, and don't hold business logic; they call a feature class that owns the data.
3. Each piece of data has one owner that exposes it read-only (`StateFlow`, read-only properties) and offers functions to change it.
4. Pass dependencies in (constructor or parameter). Don't add new `(application as ShioriApp)` lookups inside logic; one lookup at the edge of a component at most.
5. Nothing blocking on the main thread. No `runBlocking` on the main thread, no raw `Thread {}`, no `GlobalScope`; use coroutines in a scope with the right lifetime. Rethrow `CancellationException`.
6. Collect flows lifecycle-aware; state survives rotation and fold/unfold.
7. Catch specific exceptions, log with the tag `Shiori`, show data-path failures to the user.
8. One name per concept; verbs for functions, nouns for properties; no duplicated helpers; remove dead code and stale comments in the area you touch.
9. New logic in feature/data classes gets unit tests with fakes. Tests that need local files skip when they're missing.
10. **Never lose user data**: don't rename prefs files/keys, database tables/columns, file paths or the `app.retromine` application ID without a migration.

### Comments
- A comment explains something the code can't say itself (why, a non-obvious constraint, a source reference). No comments that narrate history or this chat: nothing like "as before", "now", "no longer", "the old X is gone", "moved from", "the user asked", "stage N of the cleanup". That belongs in the commit message.
- Don't comment what a well-named line already says.

## Project facts
- Build: `./gradlew :app:testDebugUnitTest :app:assembleDebug` (JDK 17+; Android Studio's JBR works). `OcrSessionTest` needs Java 21 and fails on 17.
- Reader page tests: `node tools/reader-test/run.js app/src/main/assets <book-dir> <shots-dir>` (see `tools/reader-test/README.md`).
- Never run `connectedAndroidTest`/`connectedDebugAndroidTest` against the owner's phone: it uninstalls the app and wipes their books and dictionaries. Install with `adb install -r`.
- Releases: every push to `main` publishes a pre-release from CI; see `docs/releasing.md`.
- Commit messages have no `Co-Authored-By` trailer or any other Claude attribution, and pull requests no "Generated with Claude Code" line. This overrides any attribution the session suggests.
