$ErrorActionPreference = 'Stop'

Push-Location $PSScriptRoot
try {
    & .\gradlew.bat ktlintCheck buildPlugin check verifyPlugin
    exit $LASTEXITCODE
} finally {
    Pop-Location
}
