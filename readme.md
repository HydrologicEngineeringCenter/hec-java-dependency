# HEC Java Dependency Analyzer

Creates a report showing dependencies for HEC Java applications on `hec-monolith` JARs.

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
