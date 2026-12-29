# libs/ — legacy manual-pipeline dependencies (NOT used by Gradle)

**36 MB of the repository lives here, and no shipping build reads it.**

`app/build.gradle` declares every dependency by Maven coordinate
(`androidx.media3:media3-exoplayer:1.4.1`, `androidx.compose:*`, …) and
`settings.gradle` sets `RepositoriesMode.FAIL_ON_PROJECT_REPOS` with
`google()` + `mavenCentral()` only. There is **no `flatDir` repository and no
`fileTree(dir: 'libs')`** anywhere in the Gradle config, so nothing in the
Gradle build resolves a file from this folder.

The only readers are the retired manual pipeline:

| Reader | Line | Uses |
|---|---|---|
| `build-win.sh` | `LIBS=$ROOT/libs` | `javac -cp`, `d8`, `aapt2` inputs |
| `build-vm.sh` | `LIBS=$ROOT/libs` | same, on the Linux VM |

That pipeline was retired with the first Compose page (v1.108) and no longer
runs in CI; Gradle has been the single shipping route since v1.107
(`docs/GRADLE-EQUIVALENCE.md`).

## Why it is still here

`build-win.sh` is the owner's offline fallback and the source of the APK
size comparisons recorded in `docs/GRADLE-EQUIVALENCE.md`. Removing `libs/`
breaks that route silently, which is why the audit fix was to **document**
it rather than delete it.

## Two traps in here

1. **`kotlin-stdlib-1.7.10.jar` contradicts the build.** `build.gradle` uses
   the Kotlin 2.0.21 plugin. A contributor who copies a jar from this folder
   into a Gradle classpath gets a stdlib three major versions behind the
   compiler. Do not treat these files as the project's dependency set.
2. **Versions drift silently.** Nothing here is checked by
   `tools/gate.sh`, Dependabot or `./gradlew dependencyUpdates`, because the
   Gradle build never looks at it. Every version note in `README.md` refers to
   the Maven coordinates, not to these filenames.

## If you want to shrink the repo

Do it as its own decision, with the owner, and move the folder somewhere
retrievable (a release asset or a separate repo) rather than deleting it:
`build-win.sh` cannot be re-run without it. `docs/BUILD.md` must be updated in
the same change.
