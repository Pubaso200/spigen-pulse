# Spigen Pulse — Windows 10/11 Installer (Developed by Asmit Upadhyay)
param(
    [switch]$SkipShortcut,
    [switch]$CheckOnly
)

$ErrorActionPreference = "Stop"
$AppDir = Split-Path -Parent $MyInvocation.MyCommand.Path

$Python = if (Get-Command py -ErrorAction SilentlyContinue) { "py" } elseif (Get-Command python -ErrorAction SilentlyContinue) { "python" } else { $null }
if (-not $Python) {
    Write-Error "Python 3.10+ is required. Install from https://www.python.org/downloads/ (check 'Add Python to PATH')."
    exit 1
}

if ($CheckOnly) {
    if ($Python -eq "py") { & py -3 "$AppDir\deps.py" } else { & python "$AppDir\deps.py" }
    exit $LASTEXITCODE
}

Write-Host "Installing Spigen Pulse Windows dependencies..." -ForegroundColor Cyan
$PipArgs = @("-m", "pip", "install", "--upgrade", "-r", "$AppDir\requirements-windows.txt")
if ($Python -eq "py") { & py -3 @PipArgs } else { & python @PipArgs }

if (-not $SkipShortcut) {
    $StartMenu = Join-Path $env:APPDATA "Microsoft\Windows\Start Menu\Programs\Spigen Pulse.lnk"
    $Wsh = New-Object -ComObject WScript.Shell
    $Sc = $Wsh.CreateShortcut($StartMenu)
    $Sc.TargetPath = "$AppDir\run-windows.bat"
    $Sc.WorkingDirectory = $AppDir
    if (Test-Path "$AppDir\icon.ico") { $Sc.IconLocation = "$AppDir\icon.ico" }
    $Sc.Description = "Spigen Pulse — Developed by Asmit Upadhyay"
    $Sc.Save()
    Write-Host "Created Start Menu shortcut: $StartMenu" -ForegroundColor Green
}

Write-Host "`nDone! Run '.\run-windows.bat' or launch 'Spigen Pulse' from the Start Menu." -ForegroundColor Green
