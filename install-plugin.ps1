& "$PSScriptRoot\gradlew.bat" buildPlugin
if ($LASTEXITCODE -eq 0) {
    $archive = "$PSScriptRoot\build\distributions\IntelliJ Platform Plugin Template-1.0.0.zip"
    foreach ($ide in @('IntelliJIdea2026.2', 'PyCharm2026.2')) {
        $plugins = Join-Path $env:APPDATA "JetBrains\$ide\plugins"
        Expand-Archive -LiteralPath $archive -DestinationPath $plugins -Force
    }
}
