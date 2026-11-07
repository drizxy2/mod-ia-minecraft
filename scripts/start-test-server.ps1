$ErrorActionPreference = 'Stop'

$projectRoot = Split-Path -Parent $PSScriptRoot
$serverRoot = Join-Path $projectRoot 'test-environment\neoforge-1.21.1-21.1.215'
$eulaPath = Join-Path $serverRoot 'eula.txt'
$argsPath = Join-Path $serverRoot 'libraries\net\neoforged\neoforge\21.1.215\win_args.txt'
$jvmArgsPath = Join-Path $serverRoot 'user_jvm_args.txt'
$serverJar = Join-Path $serverRoot 'libraries\net\neoforged\neoforge\21.1.215\neoforge-21.1.215-server.jar'

if (-not (Test-Path -LiteralPath $serverRoot)) {
    throw "NeoForge test server was not installed at: $serverRoot"
}
if (-not (Test-Path -LiteralPath $eulaPath)) {
    throw "Run the NeoForge server once to generate eula.txt, then review and accept the Minecraft EULA manually."
}
if ((Get-Content -LiteralPath $eulaPath -Raw) -notmatch '(?m)^eula=true\s*$') {
    throw "Minecraft EULA is not accepted. Review $eulaPath and set eula=true yourself only if you agree."
}
if (-not (Test-Path -LiteralPath $argsPath) -or -not (Test-Path -LiteralPath $jvmArgsPath)) {
    throw 'NeoForge server argument files are missing. Reinstall NeoForge into the isolated test folder.'
}
if (-not (Test-Path -LiteralPath $serverJar)) {
    throw 'NeoForge server JAR is missing. Reinstall NeoForge into the isolated test folder.'
}

$javaCandidates = @()
if ($env:JAVA_HOME) {
    $javaCandidates += Join-Path $env:JAVA_HOME 'bin\java.exe'
}
$javaCandidates += Get-Command java -ErrorAction SilentlyContinue | ForEach-Object Source
$gradleJdks = Join-Path $env:USERPROFILE '.gradle\jdks'
if (Test-Path -LiteralPath $gradleJdks) {
    $javaCandidates += Get-ChildItem -LiteralPath $gradleJdks -Directory | ForEach-Object {
        Join-Path $_.FullName 'bin\java.exe'
    }
}

$javaExe = $null
foreach ($candidate in ($javaCandidates | Select-Object -Unique)) {
    if (-not (Test-Path -LiteralPath $candidate)) {
        continue
    }
    $versionOutput = & $env:ComSpec /d /c "`"$candidate`" -version 2>&1" | Out-String
    if ($versionOutput -match 'version "21(?:\.|")') {
        $javaExe = $candidate
        break
    }
}
if (-not $javaExe) {
    throw 'Java 21 x64 was not found. Set JAVA_HOME to a Java 21 JDK before starting the test server.'
}

if (-not $env:MINECRAFT_BRIDGE_TOKEN) {
    Write-Warning 'MINECRAFT_BRIDGE_TOKEN is unset; Minecraft can start, but the MCP bridge will remain disabled.'
}

& (Join-Path $PSScriptRoot 'update-test-server-mod.ps1')

Push-Location -LiteralPath $serverRoot
try {
    & $javaExe '@user_jvm_args.txt' '@libraries\net\neoforged\neoforge\21.1.215\win_args.txt' '--nogui'
    if ($LASTEXITCODE -ne 0) {
        throw "NeoForge test server exited with code $LASTEXITCODE"
    }
}
finally {
    Pop-Location
}
