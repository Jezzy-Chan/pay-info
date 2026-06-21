param(
    [int]$Rows = 100000,
    [string]$MysqlUrl = "jdbc:mysql://192.168.16.100:3306/pay_info?useUnicode=true&characterEncoding=utf8&useSSL=false&serverTimezone=UTC&allowPublicKeyRetrieval=true&rewriteBatchedStatements=true",
    [string]$MysqlUsername = "root",
    [string]$MysqlPassword = "root_password",
    [string]$PostgresUrl = "jdbc:postgresql://192.168.16.100:5432/pay_info",
    [string]$PostgresUsername = "postgres",
    [string]$PostgresPassword = "postgres_password",
    [bool]$PostgresDualWriteEnabled = $true
)

$env:MYSQL_URL = $MysqlUrl
$env:MYSQL_USERNAME = $MysqlUsername
$env:MYSQL_PASSWORD = $MysqlPassword
$env:POSTGRES_URL = $PostgresUrl
$env:POSTGRES_USERNAME = $PostgresUsername
$env:POSTGRES_PASSWORD = $PostgresPassword
$env:POSTGRES_DUAL_WRITE_ENABLED = $PostgresDualWriteEnabled.ToString().ToLowerInvariant()

$connectivityArgs = @{
    MysqlUrl = $MysqlUrl
    PostgresUrl = $PostgresUrl
    RequireMySql = $true
    RequiredOnly = $true
}
if ($PostgresDualWriteEnabled) {
    $connectivityArgs.RequirePostgres = $true
}

& "$PSScriptRoot\test-server-connectivity.ps1" @connectivityArgs
if ($LASTEXITCODE -ne 0) {
    exit $LASTEXITCODE
}

mvn -q test `
    "-Dspring.profiles.active=server" `
    "-Dpayinfo.load.enabled=true" `
    "-Dpayinfo.load.rows=$Rows"

exit $LASTEXITCODE
