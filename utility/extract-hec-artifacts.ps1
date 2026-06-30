# Builds the authoritative HEC-owned jar artifact list, using two sources:
#
#  1. Every gradle/libs.versions.toml under c:\project — extract `module = "groupId:artifactId"`
#     entries where groupId is HEC-owned (mil.army.usace.hec*, mil.army.wmist*,
#     mil.army.usace.hec.nf-framework*, mil.army.usace.hec.hecnf*, etc.).
#  2. Every settings.gradle in c:\project\code-study\hec-* — extract `include ':SubProject'`
#     entries (HEC's multi-module repos like hec-fia, hec-ressim define each jar as a
#     gradle subproject named after the jar; these are NOT in libs.versions.toml).
#
# Sources are merged. Output is the union: study-results\hec-artifact-ids.csv

param(
    # External scan root: all sibling HEC repos live under here. Override if yours differ.
    [string]$ProjectRoot = "c:\project",
    [string]$OutputCsv   = (Join-Path $PSScriptRoot '..\study-results\hec-artifact-ids.csv')
)

$ErrorActionPreference = "Stop"

$hecGroupRegex = '^(?:mil\.army\.usace\.hec(?:\.[\w.-]+)?|mil\.army\.wmist(?:\.[\w.-]+)?)$'

# Subgroups that ARE HEC by group ID but are republished upstream code, not
# HEC-authored. Excluded from the HEC artifact set so they classify as ThirdParty.
#   mil.army.usace.hec.swingx — HEC fork of org.swinglabs SwingX; jars contain
#       unmodified org.jdesktop.swingx.* classes and use the upstream module name.
$excludeHecSubgroups = @('mil.army.usace.hec.swingx')

# Subprojects (settings.gradle includes) under these source repos are also excluded.
$excludeRepoNames = @('swingx')

$entries = New-Object System.Collections.Generic.List[object]

# --- Source 1: libs.versions.toml ----------------------------------------
$tomlFiles = Get-ChildItem -Path $ProjectRoot -Recurse -Filter "libs.versions.toml" -File -ErrorAction SilentlyContinue
Write-Host ("Scanning {0} libs.versions.toml files" -f $tomlFiles.Count)

$modulePattern = "module\s*=\s*['""]([^:'""]+):([^'""]+)['""]"

foreach ($f in $tomlFiles) {
    $text = Get-Content -LiteralPath $f.FullName -Raw
    # No textual THIRD PARTY cutoff — the groupId filter below is the
    # authoritative HEC discriminator and the cutoff was over-restrictive
    # (TOMLs have a THIRD PARTY marker in BOTH [versions] and [libraries],
    # and the [versions] marker prematurely cut the file).
    $regex = [regex]::new($modulePattern, 'IgnoreCase')
    foreach ($m in $regex.Matches($text)) {
        $groupId    = $m.Groups[1].Value.Trim()
        $artifactId = $m.Groups[2].Value.Trim()
        if ($groupId -match $hecGroupRegex -and $excludeHecSubgroups -notcontains $groupId) {
            $entries.Add([pscustomobject]@{
                ArtifactId = $artifactId
                GroupId    = $groupId
                Source     = "toml:$($f.FullName)"
            }) | Out-Null
        }
    }
}

# --- Source 2: settings.gradle in hec-* repos -----------------------------
# Pattern: include(':SubName') or include ':SubName' (with or without parens, quotes)
# All immediate subdirs of c:\project\code-study are HEC source repos.
$hecRepoDirs = Get-ChildItem -Path "$ProjectRoot\code-study" -Directory -ErrorAction SilentlyContinue
Write-Host ("Scanning settings.gradle in {0} HEC repo dirs" -f $hecRepoDirs.Count)

# Matches: include 'Name', include ":Name", include('Name'), include(":Name") — colon optional.
$includeRegex = [regex]"include[\s(]+['""]:?([^'""\s):]+)['""]"

foreach ($d in $hecRepoDirs) {
    if ($excludeRepoNames -contains $d.Name) { continue }
    $sg = Join-Path $d.FullName 'settings.gradle'
    if (-not (Test-Path -LiteralPath $sg)) { continue }
    $text = Get-Content -LiteralPath $sg -Raw
    foreach ($m in $includeRegex.Matches($text)) {
        $subName = $m.Groups[1].Value.Trim()
        if (-not $subName) { continue }
        $entries.Add([pscustomobject]@{
            ArtifactId = $subName
            GroupId    = "(gradle-subproject:$($d.Name))"
            Source     = "settings:$sg"
        }) | Out-Null
    }
}

# --- Source 3: archiveBaseName in build.gradle (HEC-RTS plugins, etc.) ----
# Many HEC builds rename the published jar (e.g. RTS-Plugin-HMS publishes as
# S10hmsPlugin). These names appear in build.gradle as `archiveBaseName = "Name"`.
$archiveRegex = [regex]"archiveBaseName\s*=\s*['""]([^'""]+)['""]"
$buildGradles = Get-ChildItem -Path "$ProjectRoot\code-study" -Recurse -Filter "build.gradle" -File -ErrorAction SilentlyContinue |
    Where-Object {
        $relative = $_.FullName.Substring("$ProjectRoot\code-study\".Length).Replace('\','/')
        $repo = ($relative -split '/')[0]
        $excludeRepoNames -notcontains $repo
    }
Write-Host ("Scanning archiveBaseName in {0} build.gradle files" -f $buildGradles.Count)
foreach ($f in $buildGradles) {
    $text = Get-Content -LiteralPath $f.FullName -Raw
    foreach ($m in $archiveRegex.Matches($text)) {
        $name = $m.Groups[1].Value.Trim()
        if (-not $name) { continue }
        $entries.Add([pscustomobject]@{
            ArtifactId = $name
            GroupId    = "(archiveBaseName)"
            Source     = "build:$($f.FullName)"
        }) | Out-Null
    }
}

# --- Deduplicate by ArtifactId ---------------------------------------------
$grouped = $entries | Group-Object ArtifactId | ForEach-Object {
    $first = $_.Group | Select-Object -First 1
    $sources = ($_.Group | Select-Object -ExpandProperty Source -Unique) -join ' | '
    [pscustomobject]@{
        ArtifactId  = $first.ArtifactId
        GroupId     = $first.GroupId
        SourceCount = $_.Count
        Source      = $sources
    }
} | Sort-Object ArtifactId

$grouped | Export-Csv -LiteralPath $OutputCsv -NoTypeInformation -Encoding UTF8
Write-Host ("Total unique HEC artifact IDs: {0} (written to {1})" -f $grouped.Count, $OutputCsv)
