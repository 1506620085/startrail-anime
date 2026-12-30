[CmdletBinding()]
param(
  [Parameter(Mandatory)][ValidatePattern('^[a-zA-Z0-9][a-zA-Z0-9_.-]{0,63}$')][string]$Version,
  [ValidateSet('all','web','server')][string]$Component='all',
  [ValidateSet('linux/amd64','linux/arm64')][string]$Platform='linux/amd64',
  [switch]$SkipExport
)
$ErrorActionPreference='Stop'
function Invoke-StartrailDocker {
    & docker @args
    if ($LASTEXITCODE -ne 0) {throw "Docker command $($args[0]) failed"}
}
if ($Version -eq 'latest') {throw 'Use an immutable release tag.'}
Push-Location (Join-Path $PSScriptRoot '..')
try {
    $out=New-Item -ItemType Directory -Force -Path 'deploy/releases'
    foreach ($part in @('web','server')) {
        if ($Component -ne 'all' -and $part -ne $Component) {continue}
        $image="startrail-${part}:$Version"
        $name="startrail-$part-$Version.tar"
        $path=Join-Path $out.FullName $name
        if (!$SkipExport -and (Test-Path -LiteralPath $path)) {throw "Already exported $name"}
        Invoke-StartrailDocker build --platform $Platform --tag $image --file "deploy/$part.Dockerfile" .
        if (!$SkipExport) {
            Invoke-StartrailDocker image save --output "$path.partial" $image
            Move-Item -LiteralPath "$path.partial" -Destination $path
            $digest=(Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash.ToLowerInvariant()
            [IO.File]::WriteAllText("$path.sha256","$digest  $name`n",[Text.Encoding]::ASCII)
        }
    }
} finally {Pop-Location}
