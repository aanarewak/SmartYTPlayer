param(
    [int]$Version = 1
)
$ErrorActionPreference = "Stop"

$baseDir    = Split-Path -Parent $MyInvocation.MyCommand.Path
$srcFile    = Join-Path $baseDir "DynamicExtractor.java"
$outCls     = Join-Path $baseDir "dex_classes"
$outDir     = Join-Path $baseDir "dex_out"
$sdkDir     = "$env:LOCALAPPDATA\Android\Sdk"
$d8Bat      = "$sdkDir\build-tools\34.0.0\d8.bat"
$androidJar = "$sdkDir\platforms\android-34\android.jar"

if (-not (Test-Path $srcFile)) {
    throw "File tidak ditemukan: $srcFile"
}
if (Test-Path $outCls) { Remove-Item $outCls -Recurse -Force }
if (Test-Path $outDir) { Remove-Item $outDir -Recurse -Force }
New-Item -ItemType Directory -Force -Path $outCls, $outDir | Out-Null

javac --release 8 -cp $androidJar -d $outCls $srcFile
$classFiles = Get-ChildItem -Path $outCls -Recurse -Filter "*.class" | ForEach-Object { $_.FullName }

& $d8Bat --release --min-api 16 --lib $androidJar --output $outDir $classFiles

$dexName = "extractor_v$Version.dex"
$dexPath = Join-Path $baseDir $dexName
Move-Item (Join-Path $outDir "classes.dex") $dexPath -Force

$sha = (Get-FileHash -Path $dexPath -Algorithm SHA256).Hash.ToLower()
Write-Host "`nModul siap: $dexPath" -ForegroundColor Green
Write-Host "SHA-256   : $sha" -ForegroundColor Cyan
Write-Host "Upload ke GitHub Releases, lalu update version, dex_url, dan dex_sha256 di updates/module_version.json"