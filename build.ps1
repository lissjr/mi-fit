$ErrorActionPreference = 'Stop'

$PROJ = $PSScriptRoot

if (-not $env:JAVA_HOME -and (Test-Path 'D:\Microsoft\jdk-21.0.8.9-hotspot')) {
    $env:JAVA_HOME = 'D:\Microsoft\jdk-21.0.8.9-hotspot'
}
if ($env:JAVA_HOME) {
    $env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
}

$gradleCmd = "$PROJ\gradlew.bat"
$localGradle = "$env:USERPROFILE\gradle-dist\gradle-8.14.3\bin\gradle.bat"
if (Test-Path -LiteralPath $localGradle) {
    $gradleCmd = $localGradle
}

& $gradleCmd :assembleDebug --console=plain
if ($LASTEXITCODE -ne 0) { throw 'Gradle build failed' }

$apk = Get-ChildItem -LiteralPath "$PROJ\gradle-build\outputs\apk\debug" -Filter *.apk |
       Sort-Object LastWriteTime -Descending | Select-Object -First 1
if (-not $apk) { throw 'Gradle output APK not found' }

$mani = [IO.File]::ReadAllText("$PROJ\AndroidManifest.xml")
$pkg = [regex]::Match($mani, 'package="([^"]+)"').Groups[1].Value
if (-not $pkg) { $pkg = 'com.hanxing.mifit' }
$ver = [regex]::Match($mani, 'android:versionName="([^"]+)"').Groups[1].Value
if (-not $ver) { $ver = 'debug' }

$named = "$PROJ\$($pkg)_$($ver).apk"
Copy-Item -LiteralPath $apk.FullName -Destination $named -Force
Get-Item -LiteralPath $named | Select-Object Name, Length
