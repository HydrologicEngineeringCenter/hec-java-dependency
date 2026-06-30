# Picks the top-15 most-shared HEC libraries (by AppCount in
# hec-libraries-by-app.csv) and uses jdeps to compute the inter-dependencies
# among them. For each target jar, jdeps -verbose:class is run with the other
# 14 jars on the classpath; each class-level dependency that resolves to one
# of the 14 is counted as an edge target -> dep-jar.
#
# Outputs:
#   study-results\top15-deps-edges.csv    — flat edge list with counts
#   study-results\top15-deps-matrix.csv   — adjacency matrix (rows = source, cols = target)

param(
    [int]$TopN              = 15,
    [string]$LibCsv         = (Join-Path $PSScriptRoot '..\study-results\hec-libraries-by-app.csv'),
    [string]$InventoryCsv   = (Join-Path $PSScriptRoot '..\study-results\app-jar-inventory.csv'),
    [string]$EdgeOutput     = $null,
    [string]$MatrixOutput   = $null,
    [string]$JdepsExe       = "C:\bin\jdk-21.0.8+9\bin\jdeps.exe"
)

if (-not $EdgeOutput)   { $EdgeOutput   = (Join-Path $PSScriptRoot "..\study-results\top$TopN-deps-edges.csv") }
if (-not $MatrixOutput) { $MatrixOutput = (Join-Path $PSScriptRoot "..\study-results\top$TopN-deps-matrix.csv") }

$ErrorActionPreference = "Stop"

# --- Pick top 15 by AppCount, alphabetical tie-break ----------------------
$lib = Import-Csv -LiteralPath $LibCsv
$top15 = $lib |
    Sort-Object @{Expression={[int]$_.AppCount}; Descending=$true}, LibraryKey |
    Select-Object -First $TopN |
    Select-Object -ExpandProperty LibraryKey

Write-Host "Top $TopN libraries:"
$top15 | ForEach-Object { Write-Host "  $_" }
Write-Host ""

# --- Find canonical jar file for each library (highest version across apps) -
# A library may have many jar paths across apps. Prefer the jar with the
# highest version (parsed from filename after artifactId prefix). Falls back
# to file size for jars without a version in the name.
$inv = Import-Csv -LiteralPath $InventoryCsv
$classified = Import-Csv -LiteralPath (Join-Path $PSScriptRoot '..\study-results\app-jar-classified.csv')

$pathToArtifact = @{}
foreach ($r in $classified) {
    if ($r.MatchedArtifactId) { $pathToArtifact[$r.JarFullPath] = $r.MatchedArtifactId }
}

function Get-VersionKey {
    param([string]$JarFileName, [string]$ArtifactId)
    $base = $JarFileName -replace '\.jar$',''
    if ($base.Length -le ($ArtifactId.Length + 1)) { return @() }
    $tail = $base.Substring($ArtifactId.Length + 1)
    # Parse the leading numeric.numeric... segments; returns array of ints
    if ($tail -match '^(\d+(?:\.\d+)*)') {
        return ($matches[1] -split '\.') | ForEach-Object { [int]$_ }
    }
    return @()
}

$canonicalJar = @{}
foreach ($lib in $top15) {
    $candidates = $inv | Where-Object { $pathToArtifact[$_.JarFullPath] -eq $lib }
    if ($candidates.Count -eq 0) {
        Write-Warning "No jar found for $lib"
        continue
    }
    $ranked = $candidates | ForEach-Object {
        $vk = Get-VersionKey -JarFileName $_.JarFileName -ArtifactId $lib
        [pscustomobject]@{
            Path       = $_.JarFullPath
            Name       = $_.JarFileName
            Size       = [long]$_.JarSizeBytes
            V0 = if ($vk.Count -ge 1) { $vk[0] } else { -1 }
            V1 = if ($vk.Count -ge 2) { $vk[1] } else { -1 }
            V2 = if ($vk.Count -ge 3) { $vk[2] } else { -1 }
            V3 = if ($vk.Count -ge 4) { $vk[3] } else { -1 }
        }
    } | Sort-Object @{Expression='V0';Descending=$true},
                    @{Expression='V1';Descending=$true},
                    @{Expression='V2';Descending=$true},
                    @{Expression='V3';Descending=$true},
                    @{Expression='Size';Descending=$true}
    $canonicalJar[$lib] = $ranked[0].Path
    Write-Host ("  {0,-25} -> {1}" -f $lib, $ranked[0].Name)
}
Write-Host ""

# --- Run jdeps on each, with the other 14 on the classpath ----------------
$allJars = ($canonicalJar.Values) -join ';'
$edges = @{}   # key "src->dst" -> count of class-level edges

# Map filename (basename, no path) to library key, so we can resolve jdeps' "containing jar" output
$nameToLib = @{}
foreach ($k in $canonicalJar.Keys) {
    $nameToLib[(Split-Path -Leaf $canonicalJar[$k])] = $k
}

foreach ($srcLib in $top15) {
    if (-not $canonicalJar.Contains($srcLib)) { continue }
    $srcJar = $canonicalJar[$srcLib]
    Write-Host ("jdeps: {0}" -f $srcLib)
    # -verbose:class prints "source.class -> target.class    target-jar"
    $output = & $JdepsExe -verbose:class -cp $allJars $srcJar 2>&1
    foreach ($ln in $output) {
        # Expect lines like:
        #   srcClass -> destClass   target-jar
        # whitespace separated; first arrow column may be padded.
        if ($ln -notmatch '\->') { continue }
        $parts = ($ln -split '\s+') | Where-Object { $_ -ne '' }
        if ($parts.Count -lt 4) { continue }
        # parts[0]=src, parts[1]="->", parts[2]=dest, parts[3]=containing-jar-or-module
        $destJar = $parts[$parts.Count - 1]
        if ($destJar -eq 'not' -and $parts[$parts.Count - 2] -eq 'found') { continue }
        # destJar might be a full path (when classpath jar). Strip to leaf.
        $destLeaf = Split-Path -Leaf $destJar
        if (-not $nameToLib.ContainsKey($destLeaf)) { continue }
        $dstLib = $nameToLib[$destLeaf]
        if ($dstLib -eq $srcLib) { continue }  # self-references
        $key = "$srcLib->$dstLib"
        if ($edges.ContainsKey($key)) { $edges[$key]++ } else { $edges[$key] = 1 }
    }
}

# --- Edge list output ------------------------------------------------------
$edgeRows = $edges.GetEnumerator() | ForEach-Object {
    $parts = $_.Key -split '->'
    [pscustomobject]@{ Source = $parts[0]; Target = $parts[1]; ClassRefCount = $_.Value }
} | Sort-Object @{Expression='ClassRefCount'; Descending=$true}

$edgeRows | Export-Csv -LiteralPath $EdgeOutput -NoTypeInformation -Encoding UTF8
Write-Host ""
Write-Host ("Wrote {0} edges to {1}" -f $edgeRows.Count, $EdgeOutput)

# --- Adjacency matrix output ----------------------------------------------
$matrix = New-Object System.Collections.Generic.List[object]
foreach ($src in $top15) {
    $row = [ordered]@{ Source = $src }
    foreach ($dst in $top15) {
        if ($src -eq $dst) {
            $row[$dst] = '-'
        } else {
            $row[$dst] = if ($edges.ContainsKey("$src->$dst")) { $edges["$src->$dst"] } else { 0 }
        }
    }
    $matrix.Add([pscustomobject]$row) | Out-Null
}
$matrix | Export-Csv -LiteralPath $MatrixOutput -NoTypeInformation -Encoding UTF8
Write-Host ("Wrote {0}x{0} adjacency matrix to {1}" -f $top15.Count, $MatrixOutput)

# --- Console preview -------------------------------------------------------
Write-Host ""
Write-Host "=== Top 20 strongest edges ==="
$edgeRows | Select-Object -First 20 | Format-Table -AutoSize
