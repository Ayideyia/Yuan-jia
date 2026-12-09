# Yuanjia command-line build.
# No Gradle and no third-party libraries. Requires ANDROID_HOME, a JDK, and SDK build-tools.
# Usage: ./build.ps1
#        ./build.ps1 -Install
#        ./build.ps1 -Release
#        ./build.ps1 -Release -Install

param(
    [switch]$Install,
    [switch]$Release
)

$ErrorActionPreference = "Stop"
$Root = $PSScriptRoot
$Sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { $env:ANDROID_SDK_ROOT }
if (-not $Sdk) {
    throw "ANDROID_HOME is not set."
}

function Resolve-Tool([string]$Name) {
    $candidate = Join-Path $BuildTools $Name
    if (Test-Path $candidate) { return $candidate }
    $batch = Join-Path $BuildTools ($Name + ".bat")
    if (Test-Path $batch) { return $batch }
    throw "Missing $Name in $BuildTools"
}

$BuildToolsRoot = Join-Path $Sdk "build-tools"
$BuildTools = Get-ChildItem $BuildToolsRoot -Directory | Sort-Object Name -Descending | Select-Object -First 1 -ExpandProperty FullName
if (-not $BuildTools) {
    throw "No build-tools under $BuildToolsRoot"
}
$PlatformRoot = Join-Path $Sdk "platforms"
$Platform = Get-ChildItem $PlatformRoot -Directory -Filter "android-*" |
    Sort-Object { [int]($_.Name -replace '\D', '') } -Descending |
    Select-Object -First 1
if (-not $Platform) {
    throw "No platforms under $PlatformRoot"
}
$AndroidJar = Join-Path $Platform.FullName "android.jar"
$Api = [int]($Platform.Name -replace '\D', '')

$Aapt2 = Resolve-Tool "aapt2.exe"
$D8 = Resolve-Tool "d8"
$ZipAlign = Resolve-Tool "zipalign.exe"
$ApkSigner = Resolve-Tool "apksigner"

$Build = Join-Path $Root "build"
if (Test-Path $Build) {
    Remove-Item $Build -Recurse -Force
}
New-Item -ItemType Directory -Path $Build | Out-Null

Write-Host "sdk        $Sdk"
Write-Host "build-tools $BuildTools"
Write-Host "platform   $($Platform.Name)"

& $Aapt2 compile --dir (Join-Path $Root "app\res") -o (Join-Path $Build "res.zip")
if ($LASTEXITCODE -ne 0) { throw "aapt2 compile failed: $LASTEXITCODE" }

& $Aapt2 link `
    -o (Join-Path $Build "unsigned.apk") `
    -I $AndroidJar `
    --manifest (Join-Path $Root "app\AndroidManifest.xml") `
    --java (Join-Path $Build "gen") `
    --min-sdk-version 26 `
    --target-sdk-version 35 `
    --compile-sdk-version-code $Api `
    --compile-sdk-version-name "$Api" `
    -A (Join-Path $Root "app\assets") `
    (Join-Path $Build "res.zip")
if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed: $LASTEXITCODE" }

$Classes = Join-Path $Build "classes"
New-Item -ItemType Directory -Path $Classes | Out-Null
$Sources = @(Get-ChildItem -Recurse -Path (Join-Path $Root "app\src"), (Join-Path $Build "gen") -Filter *.java | ForEach-Object { $_.FullName })
& javac --release 17 -encoding UTF-8 -classpath $AndroidJar -d $Classes @Sources
if ($LASTEXITCODE -ne 0) { throw "javac failed: $LASTEXITCODE" }

$ClassFiles = @(Get-ChildItem -Recurse -Path $Classes -Filter *.class | ForEach-Object { $_.FullName })
$Dex = Join-Path $Build "dex"
New-Item -ItemType Directory -Path $Dex | Out-Null
$D8Mode = if ($Release) { "--release" } else { "--debug" }
Write-Host "dex        $D8Mode"
& $D8 $D8Mode --min-api 26 --lib $AndroidJar --output $Dex @ClassFiles
if ($LASTEXITCODE -ne 0) { throw "d8 failed: $LASTEXITCODE" }

Push-Location $Dex
try {
    & jar uf (Join-Path $Build "unsigned.apk") classes.dex
    if ($LASTEXITCODE -ne 0) { throw "jar failed: $LASTEXITCODE" }
} finally {
    Pop-Location
}

& $ZipAlign -f -p 4 (Join-Path $Build "unsigned.apk") (Join-Path $Build "aligned.apk")
if ($LASTEXITCODE -ne 0) { throw "zipalign failed: $LASTEXITCODE" }

if ($Release) {
    $Keystore = Join-Path $Root "release.keystore"
    $KeyAlias = "release"
    $KeyDname = "CN=Yuanjia,O=Yuanjia,C=US"
} else {
    $Keystore = Join-Path $Root "debug.keystore"
    $KeyAlias = "androiddebugkey"
    $KeyDname = "CN=Android Debug,O=Android,C=US"
}
if ($Release) {
    # Release signing password comes from the environment, never from the repo.
    $KeyPass = $env:RELEASE_KEYSTORE_PASSWORD
    if (-not $KeyPass) {
        throw "RELEASE_KEYSTORE_PASSWORD is not set."
    }
} else {
    $KeyPass = "android"
}
if (-not (Test-Path $Keystore)) {
    & keytool -genkeypair -keystore $Keystore -storepass $KeyPass -keypass $KeyPass -alias $KeyAlias -keyalg RSA -keysize 2048 -validity 10000 -dname $KeyDname
    if ($LASTEXITCODE -ne 0) { throw "keytool failed: $LASTEXITCODE" }
}
Write-Host "sign       $KeyAlias  $(Split-Path -Leaf $Keystore)"

$ApkName = if ($Release) { "yuanjia-release.apk" } else { "yuanjia-debug.apk" }
$Apk = Join-Path $Build $ApkName
& $ApkSigner sign --ks $Keystore --ks-pass "pass:$KeyPass" --key-pass "pass:$KeyPass" --ks-key-alias $KeyAlias --out $Apk (Join-Path $Build "aligned.apk")
if ($LASTEXITCODE -ne 0) { throw "apksigner failed: $LASTEXITCODE" }

$Size = (Get-Item $Apk).Length
Write-Host ("apk        {0}  ({1:N0} bytes)" -f $Apk, $Size)

if ($Install) {
    $Adb = Join-Path $Sdk "platform-tools\adb.exe"
    & $Adb install -r $Apk
    if ($LASTEXITCODE -ne 0) { throw "adb install failed: $LASTEXITCODE" }
}
