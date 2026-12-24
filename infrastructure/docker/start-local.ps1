# Build from source on the host, then package the resulting artifacts in Docker.
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$previousMode = $env:BUILD_MODE
Push-Location $root
try {
    python -B infrastructure/docker/create_env.py
    if ($LASTEXITCODE -ne 0) { throw 'Stack configuration failed' }

    foreach ($module in 'identity-service','catalog-service','notification-service','ticket-service','api-gateway') {
        Push-Location "services/$module"
        try {
            .\mvnw.cmd -B "-Dmaven.test.skip=true" clean package
            if ($LASTEXITCODE -ne 0) { throw "Build failed in $module" }
        } finally { Pop-Location }
    }

    npm.cmd ci --prefer-offline --no-audit --no-fund --prefix frontend
    if ($LASTEXITCODE -ne 0) { throw 'Frontend dependency installation failed' }
    npm.cmd run build --prefix frontend
    if ($LASTEXITCODE -ne 0) { throw 'Frontend build failed' }

    $env:BUILD_MODE = 'local'
    docker compose --env-file .env.stack -f compose.stack.yaml up -d --build --wait --wait-timeout 600
    if ($LASTEXITCODE -ne 0) { throw 'Compose startup failed' }
    python -B tests/e2e/verify_stack.py
    if ($LASTEXITCODE -ne 0) { throw 'Stack verification failed' }
} finally {
    $env:BUILD_MODE = $previousMode
    Pop-Location
}
