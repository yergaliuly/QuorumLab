param([ValidateRange(1,65535)][int]$Port = 8787)
$ErrorActionPreference = 'Stop'
$origin = "http://127.0.0.1:$Port"
# Read-only host-side gate: a successful curl inside WSL does not prove Windows access.
$page = Invoke-WebRequest -UseBasicParsing -Uri "$origin/" -TimeoutSec 8
if ($page.StatusCode -ne 200 -or $page.Headers['Content-Type'] -notmatch '^text/html') {
    throw 'The dashboard did not return HTML200 from Windows'
}
$assets = [regex]::Matches($page.Content, '(?:src|href)="(/assets/[^"]+)"')
if ($assets.Count -lt 2) { throw 'Expected built JavaScript and CSS assets' }
foreach ($match in $assets) {
    $response = Invoke-WebRequest -UseBasicParsing -Uri ($origin + $match.Groups[1].Value) -TimeoutSec 8
    if ($response.StatusCode -ne 200) { throw 'A dashboard asset could not be loaded' }
}
$state = Invoke-RestMethod -Uri "$origin/api/state" -TimeoutSec 8
if ($null -eq $state.lab -or $null -eq $state.phase) { throw 'Invalid lab state response' }
[pscustomobject]@{
    origin = $origin
    html = 200
    assets = $assets.Count
    api = 200
    phase = $state.phase
    browserVisualAcceptance = 'Not tested by this script'
}
