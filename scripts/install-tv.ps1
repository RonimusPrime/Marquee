#Requires -Version 5.1
<#
Downloads the newest Marquee APK from GitHub Actions and installs it on a TV or phone over the network.

  powershell -ExecutionPolicy Bypass -File scripts\install-tv.ps1 -Device 192.168.1.50

On the TV: Settings → Device Preferences → About → press Build 7 times, then
Developer options → turn on Network/ADB debugging. Accept the prompt on the TV the first time.
Needs: gh (authenticated) and adb (winget install Google.PlatformTools).
#>
param(
    [Parameter(Mandatory = $true)][string]$Device,
    [string]$Repo = "RonimusPrime/marquee"
)
$ErrorActionPreference = "Stop"

$tmp = Join-Path $env:TEMP "marquee-apk"
Remove-Item -Recurse -Force $tmp -ErrorAction SilentlyContinue
gh run download --repo $Repo --name marquee-apk --dir $tmp
if ($LASTEXITCODE -ne 0) { throw "Couldn't download the APK. Has a build finished? (gh run list --repo $Repo)" }
$apk = Get-ChildItem $tmp -Filter *.apk | Select-Object -First 1
if (-not $apk) { throw "No APK in the downloaded artifact" }

$target = if ($Device -match ':\d+$') { $Device } else { "${Device}:5555" }
adb connect $target
adb -s $target install -r $apk.FullName
if ($LASTEXITCODE -ne 0) {
    Write-Host "Install failed. If it says INSTALL_FAILED_UPDATE_INCOMPATIBLE, the build was signed with a different key:" -ForegroundColor Yellow
    Write-Host "  adb -s $target uninstall com.ronimus.marquee   (this clears Marquee's settings and local progress)"
    exit 1
}
Write-Host "Installed $($apk.Name) on $target" -ForegroundColor Green
