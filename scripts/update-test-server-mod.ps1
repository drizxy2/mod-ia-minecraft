$ErrorActionPreference = 'Stop'

$projectRoot = Split-Path -Parent $PSScriptRoot
$serverRoot = Join-Path $projectRoot 'test-environment\neoforge-1.21.1-21.1.215'
$serverPropertiesPath = Join-Path $serverRoot 'server.properties'
$modsPath = Join-Path $serverRoot 'mods'
$sourceJar = Join-Path $projectRoot 'build\libs\minecraftaibridge-0.1.0.jar'
$destinationJar = Join-Path $modsPath 'minecraftaibridge-0.1.0.jar'

if (-not (Test-Path -LiteralPath $serverRoot)) {
    throw "NeoForge test server was not installed at: $serverRoot"
}
if (-not (Test-Path -LiteralPath $modsPath)) {
    throw "NeoForge test server mods folder was not found at: $modsPath"
}

$serverPort = 25565
if (Test-Path -LiteralPath $serverPropertiesPath) {
    $portSetting = Select-String -LiteralPath $serverPropertiesPath -Pattern '^server-port=(\d+)$' |
        Select-Object -First 1
    if ($portSetting) {
        $serverPort = [int]$portSetting.Matches[0].Groups[1].Value
    }
}

$listeners = Get-NetTCPConnection -State Listen -LocalPort $serverPort -ErrorAction SilentlyContinue
if ($listeners) {
    throw "A server is listening on port $serverPort. Stop the test server normally before replacing its mod JAR."
}

$gradleWrapper = Join-Path $projectRoot 'gradlew.bat'
Push-Location -LiteralPath $projectRoot
try {
    & $gradleWrapper build --no-daemon
    if ($LASTEXITCODE -ne 0) {
        throw "Gradle build failed with exit code $LASTEXITCODE"
    }
}
finally {
    Pop-Location
}
if (-not (Test-Path -LiteralPath $sourceJar)) {
    throw "The mod JAR was not created at: $sourceJar"
}

Copy-Item -LiteralPath $sourceJar -Destination $destinationJar -Force
$sourceHash = (Get-FileHash -LiteralPath $sourceJar -Algorithm SHA256).Hash
$destinationHash = (Get-FileHash -LiteralPath $destinationJar -Algorithm SHA256).Hash
if ($sourceHash -ne $destinationHash) {
    throw 'The installed test-server JAR does not match the built JAR.'
}

Write-Output 'Updated the isolated test server with the current mod build.'
