param(
    [string]$ProjectName = 'nexora-baseline'
)

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$envFile = Join-Path $root '.env'
if (-not (Test-Path -LiteralPath $envFile)) { throw 'Create the ignored root .env first.' }

$settings = @{}
foreach ($line in Get-Content -LiteralPath $envFile) {
    if ($line -match '^([^#=]+)=(.*)$') { $settings[$matches[1]] = $matches[2] }
}
if (-not $settings['MSSQL_PORT'] -or -not $settings['MSSQL_DATABASE']) {
    throw 'MSSQL_PORT and MSSQL_DATABASE are required in .env.'
}

if (-not $settings['IDENTITY_DB_PASSWORD'] -or $settings['IDENTITY_DB_PASSWORD'] -like 'replace-with-*') {
    $settings['IDENTITY_DB_PASSWORD'] = 'Ix1!' + [Convert]::ToHexString(
        [System.Security.Cryptography.RandomNumberGenerator]::GetBytes(24))
    Add-Content -LiteralPath $envFile -Value "IDENTITY_DB_PASSWORD=$($settings['IDENTITY_DB_PASSWORD'])"
}
if (-not $settings['INTERNAL_SERVICE_KEY'] -or $settings['INTERNAL_SERVICE_KEY'] -like 'replace-with-*') {
    $settings['INTERNAL_SERVICE_KEY'] = [Convert]::ToHexString(
        [System.Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
    Add-Content -LiteralPath $envFile -Value "INTERNAL_SERVICE_KEY=$($settings['INTERNAL_SERVICE_KEY'])"
}
if (-not $settings['IDENTITY_DB_USERNAME']) {
    $settings['IDENTITY_DB_USERNAME'] = 'nexora_identity_app'
    Add-Content -LiteralPath $envFile -Value "IDENTITY_DB_USERNAME=$($settings['IDENTITY_DB_USERNAME'])"
}
if (-not $settings['IDENTITY_DB_URL']) {
    $settings['IDENTITY_DB_URL'] = "jdbc:sqlserver://localhost:$($settings['MSSQL_PORT']);databaseName=nexora_identity;encrypt=true;trustServerCertificate=true"
    Add-Content -LiteralPath $envFile -Value "IDENTITY_DB_URL=$($settings['IDENTITY_DB_URL'])"
}

$container = (docker compose --env-file $envFile -p $ProjectName ps -q sqlserver).Trim()
if ($LASTEXITCODE -ne 0 -or -not $container) { throw 'Baseline SQL Server container is not running.' }

$password = $settings['IDENTITY_DB_PASSWORD'].Replace("'", "''")
$sql = @"
IF DB_ID(N'nexora_identity') IS NULL CREATE DATABASE [nexora_identity];
GO
IF NOT EXISTS (SELECT 1 FROM sys.server_principals WHERE name = N'nexora_identity_app')
    CREATE LOGIN [nexora_identity_app] WITH PASSWORD = N'$password', CHECK_POLICY = ON;
GO
USE [nexora_identity];
IF NOT EXISTS (SELECT 1 FROM sys.database_principals WHERE name = N'nexora_identity_app')
    CREATE USER [nexora_identity_app] FOR LOGIN [nexora_identity_app];
IF IS_ROLEMEMBER('db_owner', 'nexora_identity_app') = 0
    ALTER ROLE [db_owner] ADD MEMBER [nexora_identity_app];
GO
"@
$sql | docker exec -i $container /bin/bash -c '/opt/mssql-tools18/bin/sqlcmd -S localhost -U sa -P "$MSSQL_SA_PASSWORD" -C -b -i /dev/stdin'
if ($LASTEXITCODE -ne 0) { throw 'Identity database provision failed.' }
Write-Output 'Identity database and local application login are ready.'
