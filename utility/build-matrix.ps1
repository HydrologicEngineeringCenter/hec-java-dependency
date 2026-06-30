# Reads study-results\app-jar-classified.csv (with HEC artifact attribution) and
# writes two matrix CSVs:
#
#   1. hec-jars-by-app.csv         — rows = unique HEC jar FILENAME (with
#      version), columns = app, cell = "x" if present.
#   2. hec-libraries-by-app.csv    — rows = HEC LIBRARY KEY (artifact ID where
#      known; filename-with-version-stripped otherwise), columns = app,
#      cell = version string(s) present (semicolon-separated if multi-versioned).
#
# Both files sort by AppCount descending (jars used by the most apps float up).
# Output is written to study-results\ alongside the existing monolith-study CSVs.

param(
    [string]$ClassifiedCsv = (Join-Path $PSScriptRoot '..\study-results\app-jar-classified.csv'),
    [string]$ByJarOutput   = (Join-Path $PSScriptRoot '..\study-results\hec-jars-by-app.csv'),
    [string]$ByLibOutput   = (Join-Path $PSScriptRoot '..\study-results\hec-libraries-by-app.csv')
)

$ErrorActionPreference = "Stop"

$rows = Import-Csv -LiteralPath $ClassifiedCsv | Where-Object { $_.Category -eq 'HEC' }
Write-Host ("HEC rows: {0}" -f $rows.Count)

# Canonical app order to match input.csv
$apps = @('DssVue','MetVue','RTS','FIA','ResSim','OpenDCS','SSP','HMS','WAT')

# Sanity: any classified app not in this list?
$rowApps = $rows | Select-Object -ExpandProperty Application -Unique
foreach ($a in $rowApps) {
    if ($apps -notcontains $a) { Write-Warning "Unknown app in classified CSV: $a" }
}

# --- Matrix 1: by-jar (filename = row key) -------------------------------
$byJar = @{}
foreach ($r in $rows) {
    $name = $r.JarFileName
    if (-not $byJar.ContainsKey($name)) {
        $row = [ordered]@{ JarFileName = $name; MatchedArtifactId = $r.MatchedArtifactId }
        foreach ($a in $apps) { $row[$a] = "" }
        $row['AppCount'] = 0
        $byJar[$name] = $row
    }
    if (-not $byJar[$name][$r.Application]) {
        $byJar[$name][$r.Application] = "x"
        $byJar[$name]['AppCount']++
    }
}

# --- Matrix 2: by-library (artifact ID = row key when known) ------------
# When MatchedArtifactId is blank (manifest-vendor or legacy match), use the
# filename with the version stripped as the library key.
function Get-LibraryKey {
    param([string]$JarFileName, [string]$ArtifactId)
    if ($ArtifactId) { return $ArtifactId }
    $base = $JarFileName -replace '\.jar$',''
    # Strip trailing -<version> segments (digit or 'v\d' or 'SNAPSHOT' or 'main' or 'patch')
    while ($base -match '^(.+)-(v?\d[\w.+-]*|SNAPSHOT|main[\w.+-]*|patch[\w.+-]*|RC\d[\w.+-]*|rc\d[\w.+-]*|beta[\w.+-]*|alpha[\w.+-]*)$') {
        $base = $matches[1]
    }
    return $base
}

$byLib = @{}
foreach ($r in $rows) {
    $key = Get-LibraryKey -JarFileName $r.JarFileName -ArtifactId $r.MatchedArtifactId
    if (-not $byLib.ContainsKey($key)) {
        $row = [ordered]@{ LibraryKey = $key }
        foreach ($a in $apps) { $row[$a] = "" }
        $row['AppCount'] = 0
        $byLib[$key] = $row
    }
    # Cell holds the version string(s) — derive from filename (strip artifactId prefix and .jar)
    $version = $r.JarFileName -replace '\.jar$',''
    if ($r.MatchedArtifactId) {
        if ($version.Length -gt ($r.MatchedArtifactId.Length + 1) -and
            $version.Substring(0, $r.MatchedArtifactId.Length + 1) -eq ($r.MatchedArtifactId + '-')) {
            $version = $version.Substring($r.MatchedArtifactId.Length + 1)
        } elseif ($version -eq $r.MatchedArtifactId) {
            $version = "(unversioned)"
        }
    }
    # Append unique versions to cell, semicolon-separated
    $existing = $byLib[$key][$r.Application]
    if (-not $existing) {
        $byLib[$key][$r.Application] = $version
        $byLib[$key]['AppCount']++
    } elseif ($existing -notmatch "(^|;)$([regex]::Escape($version))($|;)") {
        $byLib[$key][$r.Application] = "$existing;$version"
    }
}

# --- Convert to objects & sort -------------------------------------------
$byJarList = $byJar.Values | ForEach-Object { [pscustomobject]$_ } |
    Sort-Object @{Expression='AppCount'; Descending=$true}, JarFileName
$byLibList = $byLib.Values | ForEach-Object { [pscustomobject]$_ } |
    Sort-Object @{Expression='AppCount'; Descending=$true}, LibraryKey

$byJarList | Export-Csv -LiteralPath $ByJarOutput -NoTypeInformation -Encoding UTF8
$byLibList | Export-Csv -LiteralPath $ByLibOutput -NoTypeInformation -Encoding UTF8

Write-Host ""
Write-Host ("Wrote {0} unique HEC jar filenames to {1}" -f $byJarList.Count, $ByJarOutput)
Write-Host ("Wrote {0} unique HEC libraries to {1}"     -f $byLibList.Count, $ByLibOutput)

Write-Host ""
Write-Host "=== Top 20 most widely-included HEC libraries ==="
$byLibList | Select-Object -First 20 | Format-Table LibraryKey, AppCount, DssVue, MetVue, RTS, FIA, ResSim, OpenDCS, SSP, HMS, WAT -AutoSize
