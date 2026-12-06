#Requires -Version 5.1
<#
One-time: creates Marquee's release signing key and stores it as GitHub Actions secrets,
so every CI build is signed with the same key and installs over the previous one.

  powershell -ExecutionPolicy Bypass -File scripts\setup-signing.ps1

Needs: gh (run `gh auth login` first) and keytool (any JDK 17+, or Android Studio's bundled JBR).
Back up %USERPROFILE%\.marquee — without that key, future builds can't update the installed app.
#>
param([string]$Repo = "RonimusPrime/marquee")

$ErrorActionPreference = "Stop"

function Invoke-Native([string]$exe, [string[]]$argList) {
    & $exe @argList
    if ($LASTEXITCODE -ne 0) { throw "$exe failed with exit code $LASTEXITCODE" }
}

$keytool = (Get-Command keytool -ErrorAction SilentlyContinue).Source
if (-not $keytool) {
    $jbr = "$env:ProgramFiles\Android\Android Studio\jbr\bin\keytool.exe"
    if (Test-Path $jbr) { $keytool = $jbr } else { throw "keytool not found. Install a JDK: winget install EclipseAdoptium.Temurin.17.JDK" }
}
if (-not (Get-Command gh -ErrorAction SilentlyContinue)) { throw "gh not found. Install it: winget install GitHub.cli" }

$dir = Join-Path $env:USERPROFILE ".marquee"
New-Item -ItemType Directory -Force -Path $dir | Out-Null
$ks = Join-Path $dir "marquee-release.jks"
$pwFile = Join-Path $dir "keystore-password.txt"
$alias = "marquee"

if (Test-Path $ks) {
    Write-Host "Reusing existing key at $ks"
    $pw = (Get-Content $pwFile -Raw).Trim()
} else {
    $bytes = New-Object byte[] 24
    [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
    $pw = [Convert]::ToBase64String($bytes) -replace '[^A-Za-z0-9]', 'x'
    Invoke-Native $keytool @("-genkeypair", "-v", "-keystore", $ks, "-alias", $alias, "-keyalg", "RSA", "-keysize", "4096",
        "-validity", "36500", "-storepass", $pw, "-keypass", $pw, "-dname", "CN=Marquee, O=Personal")
    Set-Content -Path $pwFile -Value $pw -NoNewline
    # Restrict both files to the current user.
    foreach ($f in @($ks, $pwFile)) {
        icacls $f /inheritance:r /grant:r "$($env:USERNAME):(R,W)" | Out-Null
    }
}

$b64 = [Convert]::ToBase64String([IO.File]::ReadAllBytes($ks))
$b64 | gh secret set MARQUEE_KEYSTORE_B64 --repo $Repo
if ($LASTEXITCODE -ne 0) { throw "gh secret set failed" }
foreach ($pair in @(@("MARQUEE_KEYSTORE_PASSWORD", $pw), @("MARQUEE_KEY_PASSWORD", $pw), @("MARQUEE_KEY_ALIAS", $alias))) {
    $pair[1] | gh secret set $pair[0] --repo $Repo
    if ($LASTEXITCODE -ne 0) { throw "gh secret set $($pair[0]) failed" }
}

Write-Host "Signing secrets set on $Repo. Start a signed build with:" -ForegroundColor Green
Write-Host "  gh workflow run build.yml --repo $Repo"
Write-Host "Back up $dir somewhere safe." -ForegroundColor Yellow
