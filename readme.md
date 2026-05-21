# HEC Java Dependency Analyzer

Creates a report showing dependencies for HEC Java applications on `hec-monolith` JARs.

## Purpose

Helps the HEC team see which `hec-monolith` classes each HEC-managed application actually uses, so retirement and consolidation decisions can be made with evidence.

### Input

- [input.csv](input.csv) — installed application list (name, install dir, classpath, jar globs, exclusions).
- A canonical reference monolith — the `hec-monolith` jar from the HEC-DSSVue install.

### Output

- [monolith-study.csv](monolith-study.csv) — one row per monolith class, one column per application, cells hold `jdeps` reference counts. Sorted so the most-referenced classes float to the top.
- [monolith-study-unique-by-app.csv](monolith-study-unique-by-app.csv) — classes used by exactly one application.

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

Results are written to `c:\tmp\monolith-study.csv` with a column for each application.

## Prerequisites

- HEC applications installed in `C:\bin\`
- Gradle wrapper (`gradlew.bat`) in the project root
