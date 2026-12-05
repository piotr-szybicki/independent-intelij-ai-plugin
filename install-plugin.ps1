$ErrorActionPreference = 'Stop'

Push-Location $PSScriptRoot
try {
    # Run static checks, including type-aware Detekt and duplicate-code detection.
    & "$PSScriptRoot\gradlew.bat" ktlintCheck detekt detektMain detektTest cpdCheck buildPlugin -x test
    if ($LASTEXITCODE -ne 0) {
        Write-Error "Gradle checks or plugin build failed (exit code $LASTEXITCODE). Plugin installation was skipped." -ErrorAction Continue
        exit $LASTEXITCODE
    }

    $settings = Get-Content -LiteralPath (Join-Path $PSScriptRoot 'settings.gradle.kts') -Raw
    $properties = Get-Content -LiteralPath (Join-Path $PSScriptRoot 'gradle.properties') -Raw
    $nameMatch = [regex]::Match($settings, '(?m)^\s*rootProject\.name\s*=\s*"([^"]+)"')
    $versionMatch = [regex]::Match($properties, '(?m)^\s*version\s*=\s*([^\s#]+)')
    if (-not $nameMatch.Success -or -not $versionMatch.Success) {
        throw 'Could not determine the plugin archive name from the Gradle settings and properties.'
    }
    $archiveName = '{0}-{1}.zip' -f $nameMatch.Groups[1].Value, $versionMatch.Groups[1].Value
    $archive = Join-Path (Join-Path $PSScriptRoot 'build\distributions') $archiveName
    if (-not (Test-Path -LiteralPath $archive -PathType Leaf)) {
        throw "Plugin archive not found: $archive"
    }
    if ([string]::IsNullOrWhiteSpace($env:APPDATA)) {
        throw 'APPDATA is not set; cannot find the JetBrains plugins directories.'
    }

    foreach ($ide in @('IntelliJIdea2026.2', 'PyCharm2026.2')) {
        $plugins = Join-Path $env:APPDATA "JetBrains\$ide\plugins"
        Expand-Archive -LiteralPath $archive -DestinationPath $plugins -Force
        Write-Host "Installed $archiveName in $ide."
    }
} catch {
    Write-Error $_ -ErrorAction Continue
    exit 1
} finally {
    Pop-Location
}
