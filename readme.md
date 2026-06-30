# HEC Java Dependency Analyzer

Creates a report showing dependencies for HEC Java applications on `hec-monolith` JARs.

## Purpose

Helps the HEC team see which `hec-monolith` classes each HEC-managed application actually uses, so retirement and consolidation decisions can be made with evidence.

### Input

- [input.csv](input.csv) — installed application list (name, install dir, classpath, jar globs, exclusions).
- A canonical reference monolith — the `hec-monolith` jar from the HEC-DSSVue install.

### Output

- [monolith-study.csv](study-results/monolith-study.csv) — one row per monolith class, one column per application, cells hold `jdeps` reference counts. Sorted so the most-referenced classes float to the top.
- [monolith-study-unique-by-app.csv](study-results/monolith-study-unique-by-app.csv) — classes used by exactly one application.

### Limitations

- **Static bytecode analysis only** — reflection, dynamic loading, service loaders, and Jython are invisible. Zero hits is not proof of "unused."
- **Class-name matching, not jar identity** — older bundled monoliths, renamed, or shaded copies all match if the class name matches.
- **Inner / anonymous classes are dropped** (`$` in the name); counts are outer-class only.
- **Monolith-internal calls excluded** — caller and callee both in the monolith set don't count.
- **Only classes in the reference monolith are tracked** — anything removed from the current monolith won't appear.
- **Snapshot in time** — tied to the versions and paths in [input.csv](input.csv) at run time.

## Usage

```batch
go.bat
```

Edit `go.bat` when updating application versions or adding new applications.

## Analyzed Applications

| Application | Version |
|-------------|---------|
| HEC-DSSVue  | 4.0.12 |
| HEC-MetVue  | 3.4.1 |
| CWMS RTS    | 3.6.0.42-Beta |
| HEC-FIA     | 3.4.2 (bundled in HEC-RTS 3.6.0.42-Beta) |
| HEC-ResSim  | 4.1.0 |
| OpenDCS     | main |
| HEC-SSP     | 2.3.1-beta.1 |
| HEC-HMS     | 4.14-beta-1 |
| HEC-WAT     | 1.1.0.0 |

## Output

Results are written to `study-results\monolith-study.csv` with a column for each application.

## Prerequisites

- HEC applications installed in `C:\bin\`
- Gradle wrapper (`gradlew.bat`) in the project root

---

# HEC Install-Package Study

A second study answering a different question: **which HEC-created jars ship inside each app's install package?**

The jdeps study above (`monolith-study.csv`) shows which monolith *classes* an app references at runtime. This install-package study is a coarser-grained, statically-derived view: walk each install root, identify HEC-authored jars, and tabulate which apps bundle which jars.

## Output files

- [hec-jars-by-app.csv](study-results/hec-jars-by-app.csv) — one row per unique HEC jar filename (with version), one column per app, cell is `x` if present. 479 rows.
- [hec-libraries-by-app.csv](study-results/hec-libraries-by-app.csv) — one row per HEC library (versions collapsed to artifact ID), cell holds the version string(s) shipped by each app. 269 rows.

Both are sorted by `AppCount` descending so the most widely-shared jars float to the top.

## Pipeline

```powershell
# 1. Inventory: walk each app's install root recursively for *.jar
.\utility\jar-inventory.ps1

# 2. Build the authoritative HEC artifact-ID set from gradle source files
.\utility\extract-hec-artifacts.ps1

# 3. Classify each install jar HEC vs ThirdParty
.\utility\classify-jars.ps1

# 4. Build the matrix
.\utility\build-matrix.ps1
```

Intermediate artifacts:
- `study-results\app-jar-inventory.csv` — flat (App, JarFileName, JarFullPath, JarSizeBytes)
- `study-results\hec-artifact-ids.csv` — authoritative HEC artifact list
- `study-results\app-jar-classified.csv` — every install jar tagged HEC or ThirdParty

## HEC classification

A jar is HEC if one of:
1. Its filename matches a known HEC artifact ID (extracted from `libs.versions.toml`, `settings.gradle`, and `archiveBaseName` in `build.gradle` across all HEC source repos under `c:\project\code-study\`).
2. Its `META-INF/MANIFEST.MF` Implementation/Specification/Bundle-Vendor matches HEC, USACE, or "Hydrologic Engineering Center".
3. It matches a small curated legacy-pattern list (renamed install jars, MetVue NetBeans patches, un-versioned legacy names).

The authoritative source per user direction is "everything in the HEC section of `libs.versions.toml`" — meaning anything with a `mil.army.usace.hec.*` or `mil.army.wmist.*` group ID.

## Install roots

The "install root" for each app is broader than the `dir` field in [input.csv](input.csv) (which is tuned for jdeps classpath assembly). Walking the full tree picks up plugins that live outside the runtime classpath but still ship in the install:

| Application | Install Root                              |
|-------------|-------------------------------------------|
| DssVue      | C:\bin\HEC-DSSVue-4.0.12                  |
| MetVue      | C:\bin\HEC-MetVue_v350_Portable           |
| RTS         | C:\bin\HEC-RTS-3.6.0-RC01                 |
| FIA         | C:\bin\HEC-RTS-3.6.0-RC01\HEC-FIA         |
| ResSim      | C:\bin\HEC-ResSim-4.1.0                   |
| OpenDCS     | c:\bin\opendcs.main                       |
| SSP         | c:\bin\HEC-SSP-2.3.1-beta.1               |
| HMS         | C:\bin\HEC-HMS-4.14-beta-1                |
| WAT         | C:\bin\WAT-1.1.0.0                        |

Note: RTS and WAT bundle other HEC apps inside their install (HEC-FIA, HEC-HMS, HEC-ResSim, HEC-MetVue, HEC-RAS for RTS; HEC-FIA, HEC-HMS, HEC-ResSim for WAT) — these are counted under those parent rows.

## Limitations

- **Static inventory only** — counts jars in the install directory; doesn't tell you whether the app actually loads them.
- **Filename matching** — relies on artifact ID matching the published jar name. Jars renamed at install time (via gradle `rename { }`) need an additional source (`archiveBaseName` scan) or a legacy-pattern fallback.
- **Snapshot -- source updated daily** — tied to the installed versions in `C:\bin\` and the source repos in `C:\project\code-study\` at run time.
