#!/bin/bash
set -euo pipefail
export SQLCMDPASSWORD="$MSSQL_SA_PASSWORD"
for owner in identity catalog ticket; do
  variable="${owner^^}_DB_PASSWORD"
  password="${!variable}"
  [[ "$password" =~ ^[A-Za-z0-9_-]{20,96}$ ]] || { echo "Invalid $variable format"; exit 1; }
  db="nexora_$owner"
  login="${db}_app"
  /opt/mssql-tools18/bin/sqlcmd -S sqlserver -U sa -C -b -l 10 -X -x <<SQL
IF DB_ID('$db') IS NULL CREATE DATABASE [$db];
GO
IF SUSER_ID('$login') IS NULL
    CREATE LOGIN [$login] WITH PASSWORD = '$password', DEFAULT_DATABASE = [$db];
GO
USE [$db];
IF USER_ID('$login') IS NULL CREATE USER [$login] FOR LOGIN [$login];
IF IS_ROLEMEMBER('db_owner', '$login') = 0 ALTER ROLE db_owner ADD MEMBER [$login];
GO
SQL
  SQLCMDPASSWORD="$password" /opt/mssql-tools18/bin/sqlcmd -S sqlserver -U "$login" -C -b -l 10 -d "$db" -Q 'SELECT 1' >/dev/null
  echo "Verified $db"
done
