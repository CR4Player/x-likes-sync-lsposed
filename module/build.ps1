# Build the X Likes Sync LSPosed module APK without Gradle/AGP.
#   aapt2 compile/link  ->  javac  ->  d8  ->  merge  ->  zipalign  ->  apksigner
#
# Usage:  pwsh -NoProfile -File build.ps1
# Output: dist\xlikessync-<version>.apk

$ErrorActionPreference = "Stop"

$rawModuleDir = $PSScriptRoot
$bt       = "C:\sbk\toolchain\sdk\build-tools\36.0.0"
$platform = "C:\sbk\toolchain\sdk\platforms\android-36\android.jar"
$localApi = Join-Path $rawModuleDir "libs\api-82.jar"
$apiJar   = if (Test-Path $localApi) { $localApi } else { "C:\sbk\xposed-api\api-82.jar" }

foreach ($p in @($bt, $platform, $apiJar)) {
    if (-not (Test-Path $p)) { throw "missing: $p" }
}

function Resolve-WorkingJdk {
    $candidates = @()
    if ($env:JAVA_HOME) { $candidates += $env:JAVA_HOME }
    $candidates += @(
        "C:\Users\hldin\.vscode\extensions\redhat.java-1.55.0-win32-x64\jre\21.0.11-win32-x86_64",
        "C:\tools\jdk-25\jdk-25.0.5.1+2",
        "C:\sbk\toolchain\jdk"
    )
    foreach ($cand in $candidates) {
        $javac = Join-Path $cand "bin\javac.exe"
        if (Test-Path $javac) {
            & $javac -version 2>$null | Out-Null
            if ($LASTEXITCODE -eq 0) {
                return $cand
            }
        }
    }
    throw "No working JDK found (tried JAVA_HOME, VSCode JDK 21, JDK 25, C:\sbk\toolchain\jdk)"
}

$jdk = Resolve-WorkingJdk
$env:JAVA_HOME = $jdk
$env:PATH = "$jdk\bin;$env:PATH"
Write-Host "Using JDK: $jdk" -ForegroundColor DarkGray

$substDrive = $null
$tempBt = $null
$moduleDir = $rawModuleDir

# aapt2 fails on non-ASCII paths; map a temporary ASCII drive letter when needed.
if ($rawModuleDir -match '[^\x00-\x7F]') {
    $usedDrives = (Get-PSDrive -PSProvider FileSystem).Name
    $candidate = [char[]]([char]'Z'..[char]'K') | Where-Object { $usedDrives -notcontains $_ } | Select-Object -First 1
    if (-not $candidate) { throw "No free drive letter for subst" }
    $substDrive = "${candidate}:"
    & subst $substDrive $rawModuleDir
    if ($LASTEXITCODE -ne 0) { throw "subst failed for $substDrive -> $rawModuleDir" }
    $moduleDir = "$substDrive\"
}

try {
    $aapt2 = Join-Path $bt "aapt2.exe"
    $zipalign = Join-Path $bt "zipalign.exe"

    & $aapt2 version 2>$null | Out-Null
    if ($LASTEXITCODE -ne 0) {
        $tempBt = Join-Path $env:TEMP ("xlikes-bt-" + [guid]::NewGuid().ToString("N").Substring(0, 8))
        New-Item -ItemType Directory -Force -Path $tempBt | Out-Null
        Copy-Item (Join-Path $bt "aapt2.exe") (Join-Path $tempBt "aapt2.exe") -Force
        Copy-Item (Join-Path $bt "zipalign.exe") (Join-Path $tempBt "zipalign.exe") -Force
        $aapt2 = Join-Path $tempBt "aapt2.exe"
        $zipalign = Join-Path $tempBt "zipalign.exe"
        & $aapt2 version 2>$null | Out-Null
        if ($LASTEXITCODE -ne 0) { throw "aapt2 failed to run even from $tempBt (exit=$LASTEXITCODE)" }
    }

    $build = Join-Path $moduleDir "build"
    $dist  = Join-Path $moduleDir "dist"
    $resDir = Join-Path $moduleDir "res"
    $srcDir = Join-Path $moduleDir "java"
    $assets = Join-Path $moduleDir "assets"
    $manifest = Join-Path $moduleDir "AndroidManifest.xml"

    $manifestText = Get-Content $manifest -Raw
    if ($manifestText -match 'android:versionName="([^"]+)"') { $versionName = $Matches[1] } else { $versionName = "1.0.0" }

    Write-Host "=== cleaning ===" -ForegroundColor Cyan
    if (Test-Path $build) { Remove-Item $build -Recurse -Force }
    New-Item -ItemType Directory -Force -Path $build, (Join-Path $build "gen"), (Join-Path $build "classes"), (Join-Path $build "dex"), (Join-Path $build "stage"), $dist | Out-Null

    Write-Host "=== aapt2 compile ===" -ForegroundColor Cyan
    & $aapt2 compile --dir $resDir -o (Join-Path $build "res.zip")
    if ($LASTEXITCODE -ne 0) { throw "aapt2 compile failed" }

    Write-Host "=== aapt2 link ===" -ForegroundColor Cyan
    & $aapt2 link `
        -o (Join-Path $build "base.apk") `
        -I $platform `
        --manifest $manifest `
        --java (Join-Path $build "gen") `
        -A $assets `
        --min-sdk-version 32 `
        --target-sdk-version 36 `
        (Join-Path $build "res.zip")
    if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed" }

    Write-Host "=== javac ===" -ForegroundColor Cyan
    $sources = @()
    $sources += Get-ChildItem -Path $srcDir -Recurse -Filter *.java | ForEach-Object { $_.FullName }
    $sources += Get-ChildItem -Path (Join-Path $build "gen") -Recurse -Filter *.java | ForEach-Object { $_.FullName }
    $argFile = Join-Path $build "sources.txt"
    $sources | ForEach-Object { '"' + ($_ -replace '\\', '\\') + '"' } | Set-Content -Path $argFile -Encoding ASCII

    & (Join-Path $jdk "bin\javac.exe") `
        -source 8 -target 8 -Xlint:-options -nowarn `
        -encoding UTF-8 `
        -cp "$platform;$apiJar" `
        -d (Join-Path $build "classes") `
        "@$argFile"
    if ($LASTEXITCODE -ne 0) { throw "javac failed" }

    Write-Host "=== d8 ===" -ForegroundColor Cyan
    & (Join-Path $jdk "bin\jar.exe") --create --file (Join-Path $build "classes.jar") -C (Join-Path $build "classes") .
    if ($LASTEXITCODE -ne 0) { throw "jar failed" }

    & (Join-Path $jdk "bin\java.exe") -cp (Join-Path $bt "lib\d8.jar") com.android.tools.r8.D8 `
        --release --min-api 32 --lib $platform --output (Join-Path $build "dex") (Join-Path $build "classes.jar")
    if ($LASTEXITCODE -ne 0) { throw "d8 failed" }

    Write-Host "=== merge classes.dex ===" -ForegroundColor Cyan
    Copy-Item (Join-Path $build "dex\classes.dex") (Join-Path $build "stage\classes.dex") -Force
    & python (Join-Path $moduleDir "tools\merge.py") `
        (Join-Path $build "base.apk") `
        (Join-Path $build "unsigned.apk") `
        (Join-Path $build "stage\classes.dex")
    if ($LASTEXITCODE -ne 0) { throw "merge failed" }

    Write-Host "=== zipalign ===" -ForegroundColor Cyan
    & $zipalign -p -f 4 (Join-Path $build "unsigned.apk") (Join-Path $build "aligned.apk")
    if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }

    Write-Host "=== apksigner ===" -ForegroundColor Cyan
    $ksDir = Join-Path $moduleDir "keystore"
    $ks = Join-Path $ksDir "xlikes.jks"
    if (-not (Test-Path $ks)) {
        New-Item -ItemType Directory -Force -Path $ksDir | Out-Null
        & (Join-Path $jdk "bin\keytool.exe") -genkeypair -keystore $ks -alias xlikes `
            -keyalg RSA -keysize 2048 -validity 10000 `
            -storepass xlikes123 -keypass xlikes123 `
            -dname "CN=XLikesSync, O=Local, C=CN"
        if ($LASTEXITCODE -ne 0) { throw "keytool failed" }
    }

    $outApk = Join-Path $dist "xlikessync-$versionName.apk"
    & (Join-Path $jdk "bin\java.exe") -jar (Join-Path $bt "lib\apksigner.jar") sign `
        --ks $ks --ks-key-alias xlikes `
        --ks-pass pass:xlikes123 --key-pass pass:xlikes123 `
        --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true `
        --out $outApk (Join-Path $build "aligned.apk")
    if ($LASTEXITCODE -ne 0) { throw "apksigner failed" }

    & (Join-Path $jdk "bin\java.exe") -jar (Join-Path $bt "lib\apksigner.jar") verify --print-certs $outApk | Select-Object -First 4

    $rawOutApk = Join-Path $rawModuleDir "dist\xlikessync-$versionName.apk"
    $size = [math]::Round((Get-Item $rawOutApk).Length / 1KB, 1)
    Write-Host ""
    Write-Host "BUILD OK -> $rawOutApk ($size KB)" -ForegroundColor Green
} finally {
    if ($tempBt -and (Test-Path $tempBt)) {
        Remove-Item $tempBt -Recurse -Force -ErrorAction SilentlyContinue
    }
    if ($substDrive) {
        & subst $substDrive /D | Out-Null
    }
}
