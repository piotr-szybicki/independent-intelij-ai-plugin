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
    $pluginName = $nameMatch.Groups[1].Value
    $archiveName = '{0}-{1}.zip' -f $pluginName, $versionMatch.Groups[1].Value
    $archive = Join-Path (Join-Path $PSScriptRoot 'build\distributions') $archiveName
    if (-not (Test-Path -LiteralPath $archive -PathType Leaf)) {
        throw "Plugin archive not found: $archive"
    }
    if ([string]::IsNullOrWhiteSpace($env:APPDATA)) {
        throw 'APPDATA is not set; cannot find the JetBrains plugins directories.'
    }

    foreach ($ide in @('IntelliJIdea2026.2', 'PyCharm2026.2', 'RustRover2026.2')) {
        $plugins = Join-Path $env:APPDATA "JetBrains\$ide\plugins"
        $installedDir = Join-Path $plugins $pluginName
        if (Test-Path -LiteralPath $installedDir) {
            try {
                Remove-Item -LiteralPath $installedDir -Recurse -Force -ErrorAction Stop
            } catch {
                throw "Cannot remove existing plugin folder '$installedDir' (close $ide if it is running): $_"
            }
        }
        New-Item -ItemType Directory -Path $plugins -Force | Out-Null
        Expand-Archive -LiteralPath $archive -DestinationPath $plugins -Force
        Write-Host "Installed $archiveName in $ide."
    }
} catch {
    Write-Error $_ -ErrorAction Continue
    exit 1
} finally {
    Pop-Location
}
