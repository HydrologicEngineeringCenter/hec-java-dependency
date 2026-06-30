# Enumerates EVERY jar under each HEC application's install ROOT and writes
# a flat (App, JarFileName, JarFullPath, JarSizeBytes) CSV.
#
# The "install root" per app is the directory you'd actually install into
# (the install ZIP's top-level directory). This is broader than input.csv's
# `dir` field (which is tuned for jdeps classpath assembly): walking the full
# tree picks up plugins that live OUTSIDE the runtime classpath dir but still
# ship in the install package — e.g. HEC-RTS\jar\ext\, WAT\apps\HEC-FIA\.

param(
    [string]$InputCsv  = (Join-Path $PSScriptRoot '..\input.csv'),
    [string]$OutputCsv = (Join-Path $PSScriptRoot '..\study-results\app-jar-inventory.csv')
)

$ErrorActionPreference = "Stop"

# App -> install root. Overrides input.csv's `dir` (which is narrower).
$installRoots = @{
    'DssVue'  = 'C:\bin\HEC-DSSVue-4.0.12'
    'MetVue'  = 'C:\bin\HEC-MetVue_v350_Portable'
    'RTS'     = 'C:\bin\HEC-RTS-3.6.0-RC01'
    'FIA'     = 'C:\bin\HEC-RTS-3.6.0-RC01\HEC-FIA'
    'ResSim'  = 'C:\bin\HEC-ResSim-4.1.0'
    'OpenDCS' = 'c:\bin\opendcs.main'
    'SSP'     = 'c:\bin\HEC-SSP-2.3.1-beta.1'
    'HMS'     = 'C:\bin\HEC-HMS-4.14-beta-1'
    'WAT'     = 'C:\bin\WAT-1.1.0.0'
}

$rows = Import-Csv -LiteralPath $InputCsv
$out  = New-Object System.Collections.Generic.List[object]

foreach ($r in $rows) {
    $app = $r.Application.Trim()
    if (-not $app) { continue }
    if (-not $installRoots.ContainsKey($app)) {
        Write-Warning ("{0}: no install root configured in jar-inventory.ps1" -f $app)
        continue
    }
    $root = $installRoots[$app]
    if (-not (Test-Path -LiteralPath $root -PathType Container)) {
        Write-Warning ("{0}: install root not found: {1}" -f $app, $root)
        continue
    }

    $jars = Get-ChildItem -LiteralPath $root -Recurse -File -Filter *.jar -ErrorAction SilentlyContinue
    Write-Host ("{0,-8} {1,5} jars under {2}" -f $app, $jars.Count, $root)

    foreach ($j in $jars) {
        $out.Add([pscustomobject]@{
            Application  = $app
            JarFileName  = $j.Name
            JarFullPath  = $j.FullName
            JarSizeBytes = $j.Length
        }) | Out-Null
    }
}

$out | Export-Csv -LiteralPath $OutputCsv -NoTypeInformation -Encoding UTF8
Write-Host ("Wrote {0} rows to {1}" -f $out.Count, $OutputCsv)
