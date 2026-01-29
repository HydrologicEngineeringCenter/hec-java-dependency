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
| HEC-DSSVue  | 4.0.9 |
| HEC-MetVue  | 3.4.1 |
| CWMS RTS    | 3.5.0 |
| HEC-FIA     | 3.4.1 |
| HEC-ResSim  | 4.0 |
| OpenDCS     | 7.0.16-RC15 |
| HEC-HMS     | 4.13 |
| HEC-SSP     | 2.3.1-beta.1 |

## Output

Results are written to `c:\tmp\monolith-study.csv` with a column for each application.

## Prerequisites

- HEC applications installed in `C:\bin\`
- Gradle wrapper (`gradlew.bat`) in the project root
