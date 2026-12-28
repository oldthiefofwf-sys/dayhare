# Makes the key Dayhare's release builds are signed with, OUTSIDE this repository: ..\.secrets\dayhare-keystore\ beside it.
# app/build.gradle.kts reads it from there; a clone without it still builds, and gets an unsigned APK.
#
#   powershell -ExecutionPolicy Bypass -File tools\make_release_key.ps1
#
# You choose the password here; it is not shown, and not put on a command line. It is saved in keystore.properties beside the
# key, because Gradle needs it at every build: only this Windows account may read that folder.
# Android knows an app by its key. Without this file AND its password no later version can be installed over an earlier one.
param([string]$Folder = (Join-Path $PSScriptRoot "..\..\.secrets\dayhare-keystore"))
$ErrorActionPreference = "Stop"

$Folder = [IO.Path]::GetFullPath($Folder)
$store = Join-Path $Folder "dayhare-release.p12"
if (Test-Path $Folder) { Write-Host "已经有签名密钥了，没有改动 / A key is already there, nothing was changed: $Folder"; exit 1 }

$keytool = @("$env:JAVA_HOME\bin\keytool.exe") + @(Get-ChildItem "C:\Program Files\Java\*\bin\keytool.exe", "C:\Program Files\Android\*\jbr\bin\keytool.exe" -ErrorAction SilentlyContinue | ForEach-Object { $_.FullName }) |
    Where-Object { Test-Path $_ } | Select-Object -First 1
if (-not $keytool) { Write-Host "找不到 keytool，请先装 JDK 17 或 21 / keytool not found: install JDK 17 or 21"; exit 1 }

function Read-Plain([string]$Prompt) {
    $secure = Read-Host -Prompt $Prompt -AsSecureString
    $p = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
    try { [Runtime.InteropServices.Marshal]::PtrToStringBSTR($p) } finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($p) }
}

Write-Host ""
Write-Host "给 Dayhare 的签名密钥设一个密码：至少 8 位，用字母、数字和英文符号，输入时只显示星号。"
Write-Host "Choose a password for Dayhare's signing key: 8 or more letters, digits and ASCII signs."
while ($true) {
    $pass = Read-Plain "密码 / Password"
    if ($pass -cnotmatch '^[\x21-\x7e]{8,}$') { Write-Host "太短，或者有空格、中文 / Too short, or it has a space or a letter outside ASCII"; continue }
    if ($pass -cne (Read-Plain "再输一遍 / Again")) { Write-Host "两次不一样，重新来 / They differ, once more"; continue }
    break
}

# Made elsewhere first, so that a failure leaves no half-made key where the build looks for one.
$new = "$Folder.new"
if (Test-Path $new) { Remove-Item -Recurse -Force $new }
New-Item -ItemType Directory -Force $new | Out-Null
$me = [Security.Principal.WindowsIdentity]::GetCurrent().User.Value
icacls $new /inheritance:r /grant:r "*${me}:(OI)(CI)F" "*S-1-5-18:(OI)(CI)F" | Out-Null
if ($LASTEXITCODE -ne 0) { throw "icacls failed" }

$env:DAYHARE_STORE_PASS = $pass
try {
    # The name in the certificate is public, in every APK: the app's, no person's.
    & $keytool -genkeypair -keystore (Join-Path $new "dayhare-release.p12") -storetype PKCS12 -alias dayhare -keyalg RSA -keysize 4096 -validity 36500 -dname "CN=Dayhare" "-storepass:env" DAYHARE_STORE_PASS
    if ($LASTEXITCODE -ne 0) { throw "keytool failed" }
} finally { Remove-Item Env:\DAYHARE_STORE_PASS }

$esc = $pass.Replace("\", "\\")   # the one sign java.util.Properties reads as something else inside a value
[IO.File]::WriteAllText((Join-Path $new "keystore.properties"), "storeFile=dayhare-release.p12`nstorePassword=$esc`nkeyAlias=dayhare`nkeyPassword=$esc`n", [Text.Encoding]::ASCII)
[IO.File]::WriteAllText((Join-Path $new "请备份这个文件夹.txt"), "这里是 Dayhare 的签名密钥和它的密码。`r`n把整个文件夹复制一份到别的地方（U 盘或密码管理器），不要发给别人，不要放进 GitHub。`r`n丢了它，以后的新版本就不能直接覆盖安装，只能卸载重装。`r`n", (New-Object Text.UTF8Encoding $true))
Rename-Item $new (Split-Path $Folder -Leaf)
$pass = $null; $esc = $null

Write-Host ""
Write-Host "密钥做好了 / The key is made: $store"
Write-Host "请把这个文件夹另外备份一份 / Keep a copy of that folder somewhere else."
