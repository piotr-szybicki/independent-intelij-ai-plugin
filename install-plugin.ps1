& "$PSScriptRoot\gradlew.bat" buildPlugin
if ($LASTEXITCODE -eq 0) { Expand-Archive -LiteralPath "$PSScriptRoot\build\distributions\IntelliJ Platform Plugin Template-1.0.0.zip" -DestinationPath "$env:APPDATA\JetBrains\IntelliJIdea2026.2\plugins" -Force }
