# Reads study-results\app-jar-inventory.csv and study-results\hec-artifact-ids.csv,
# classifies each jar as HEC or ThirdParty, and writes
# study-results\app-jar-classified.csv.
#
# Classification (in order):
#   1. ArtifactId match — jar filename starts with one of the HEC artifact IDs
#      (extracted from libs.versions.toml + settings.gradle + archiveBaseName
#      in HEC source repos). Authoritative source per user direction.
#   2. Manifest vendor — MANIFEST.MF Implementation-Vendor / Bundle-Vendor /
#      Specification-Vendor contains "HEC", "USACE", "Hydrologic Engineering
#      Center", or "Corps of Engineers". Catches HEC-built jars whose filename
#      doesn't match any current artifact.
#   3. Legacy filename patterns — small curated list for HEC names that aren't
#      in any current build file (renamed jars in install scripts, MetVue
#      NetBeans patches, etc.).
#   4. Otherwise ThirdParty.

param(
    [string]$InventoryCsv  = (Join-Path $PSScriptRoot '..\study-results\app-jar-inventory.csv'),
    [string]$ArtifactsCsv  = (Join-Path $PSScriptRoot '..\study-results\hec-artifact-ids.csv'),
    [string]$OutputCsv     = (Join-Path $PSScriptRoot '..\study-results\app-jar-classified.csv')
)

$ErrorActionPreference = "Stop"

Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem

# --- Build HEC artifact ID set (longest-first for match priority) -----------
$artifactIds = Import-Csv -LiteralPath $ArtifactsCsv | Select-Object -ExpandProperty ArtifactId | Sort-Object -Unique | Sort-Object Length -Descending
Write-Host ("HEC artifact IDs loaded: {0}" -f $artifactIds.Count)

# --- Legacy filename patterns (small curated fallback) ----------------------
# These cover HEC jars that are renamed at install time via gradle `rename {}`
# blocks, MetVue NetBeans platform patches, and a handful of un-versioned legacy names.
$legacyHecPatterns = @(
    '^S\d\d[A-Za-z]+Plugin',              # S15resSimPlugin, S25fiaPlugin, S30supplementalPlugin
    '^efpPlugin',                         # RTS Ensemble Forecast Plugin
    '_metvue\.jar$',                      # core_metvue, org-netbeans-*-metvue (HEC MetVue patches)
    '^msgSystem\.jar$',
    '^javaDocs\.jar$',
    '^rss\.jar$',
    '^rma\.jar$',
    '^hec\.jar$',
    '^heclib\.jar$',
    '^hms\.jar$',
    '^dssvueHelp\.jar$',
    '^hec[A-Z]',                          # hecData, hecClient, hecAdmin, hecRmi (camelCase HEC names)
    '^mil-army-usace-hec'                 # MetVue's mil-army-usace-hec-* (dash-as-dot notation)
)

# --- Manifest vendor patterns -----------------------------------------------
$hecVendorRegex = '(?i)(\bhec\b|hydrologic engineering center|u\.?s\.? army corps|usace|\bcorps of engineers\b|mil\.army\.usace\.hec)'

# --- Manifest reader --------------------------------------------------------
function Read-JarManifest {
    param([string]$JarPath)
    $vendorBlob = ""
    $title = ""
    try {
        $zip = [System.IO.Compression.ZipFile]::OpenRead($JarPath)
        try {
            $entry = $zip.Entries | Where-Object { $_.FullName -ieq 'META-INF/MANIFEST.MF' } | Select-Object -First 1
            if ($entry) {
                $stream = $entry.Open()
                $reader = New-Object System.IO.StreamReader($stream, [System.Text.Encoding]::UTF8)
                $text = $reader.ReadToEnd()
                $reader.Dispose()
                $stream.Dispose()
                # Join continuation lines
                $lines = $text -split "`r?`n"
                $joined = New-Object System.Collections.Generic.List[string]
                foreach ($ln in $lines) {
                    if ($ln.StartsWith(' ') -and $joined.Count -gt 0) {
                        $joined[$joined.Count - 1] = $joined[$joined.Count - 1] + $ln.Substring(1)
                    } else { [void]$joined.Add($ln) }
                }
                $iv = ""; $sv = ""; $bv = ""
                foreach ($ln in $joined) {
                    if ($ln -match '^Implementation-Vendor:\s*(.+)$') { $iv = $matches[1].Trim() }
                    elseif ($ln -match '^Specification-Vendor:\s*(.+)$') { $sv = $matches[1].Trim() }
                    elseif ($ln -match '^Bundle-Vendor:\s*(.+)$') { $bv = $matches[1].Trim() }
                    elseif ($ln -match '^Implementation-Title:\s*(.+)$') { $title = $matches[1].Trim() }
                }
                $vendorBlob = @($iv, $sv, $bv) -join " | "
            }
        } finally { $zip.Dispose() }
    } catch { }
    return [pscustomobject]@{ Vendor = $vendorBlob; Title = $title }
}

# --- ArtifactId match -------------------------------------------------------
# Tests whether a filename matches "<artifactId>(.jar OR -<version-like>...jar)".
# Uses longest-first iteration so hec-monolith-clientapp-only is preferred over hec-monolith.
function Test-ArtifactMatch {
    param([string]$JarFileName)
    $base = $JarFileName -replace '\.jar$',''
    foreach ($a in $artifactIds) {
        if ($base -eq $a) { return $a }
        if ($base.Length -gt ($a.Length + 1) -and $base.Substring(0, $a.Length + 1) -eq ($a + '-')) {
            $rest = $base.Substring($a.Length + 1)
            # Version-like suffix: starts with digit, 'v<digit>', 'main', or 'SNAPSHOT'
            if ($rest -match '^(?:v?\d|main\b|SNAPSHOT\b)') { return $a }
        }
    }
    return $null
}

function Test-LegacyHec {
    param([string]$JarFileName)
    foreach ($p in $legacyHecPatterns) {
        if ($JarFileName -match $p) { return $true }
    }
    return $false
}

function Get-JarClassification {
    param([string]$JarFileName, [string]$JarFullPath)

    $matchedId = Test-ArtifactMatch -JarFileName $JarFileName
    $manifest = Read-JarManifest -JarPath $JarFullPath
    $vendorBlob = $manifest.Vendor

    if ($matchedId) {
        return [pscustomobject]@{
            Category   = 'HEC'
            Reason     = "artifact:$matchedId"
            MatchedId  = $matchedId
            Vendor     = $vendorBlob
            Title      = $manifest.Title
        }
    }

    if ($vendorBlob -match $hecVendorRegex) {
        return [pscustomobject]@{
            Category   = 'HEC'
            Reason     = 'manifest-vendor'
            MatchedId  = ''
            Vendor     = $vendorBlob
            Title      = $manifest.Title
        }
    }

    if (Test-LegacyHec -JarFileName $JarFileName) {
        return [pscustomobject]@{
            Category   = 'HEC'
            Reason     = 'legacy-pattern'
            MatchedId  = ''
            Vendor     = $vendorBlob
            Title      = $manifest.Title
        }
    }

    return [pscustomobject]@{
        Category   = 'ThirdParty'
        Reason     = 'default'
        MatchedId  = ''
        Vendor     = $vendorBlob
        Title      = $manifest.Title
    }
}

# --- Main -------------------------------------------------------------------
$rows = Import-Csv -LiteralPath $InventoryCsv
$cache = @{}
$total = $rows.Count
$i = 0
$out = New-Object System.Collections.Generic.List[object]

foreach ($r in $rows) {
    $i++
    if (-not $cache.ContainsKey($r.JarFullPath)) {
        $cache[$r.JarFullPath] = Get-JarClassification -JarFileName $r.JarFileName -JarFullPath $r.JarFullPath
    }
    $c = $cache[$r.JarFullPath]
    $out.Add([pscustomobject]@{
        Application  = $r.Application
        JarFileName  = $r.JarFileName
        JarFullPath  = $r.JarFullPath
        JarSizeBytes = $r.JarSizeBytes
        Category     = $c.Category
        Reason       = $c.Reason
        MatchedArtifactId = $c.MatchedId
        Vendor       = $c.Vendor
        Title        = $c.Title
    }) | Out-Null

    if (($i % 500) -eq 0) { Write-Host ("  {0,4}/{1} classified" -f $i, $total) }
}

$out | Export-Csv -LiteralPath $OutputCsv -NoTypeInformation -Encoding UTF8
Write-Host ("Wrote {0} rows to {1}" -f $out.Count, $OutputCsv)
$out | Group-Object Category | Sort-Object Count -Descending | ForEach-Object {
    Write-Host ("  {0,-12} {1,5}" -f $_.Name, $_.Count)
}
$out | Group-Object Reason | Sort-Object Count -Descending | ForEach-Object {
    Write-Host ("  reason={0,-20}  {1,5}" -f $_.Name, $_.Count)
}
