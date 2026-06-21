param(
    [string]$ServerIp = "192.168.16.100",
    [string]$MysqlUrl = "",
    [string]$PostgresUrl = "",
    [int]$TimeoutMilliseconds = 1500,
    [switch]$RequiredOnly,
    [switch]$RequireMySql,
    [switch]$RequirePostgres,
    [switch]$RequireRocketMqNameServer,
    [switch]$RequireRocketMqProxy
)

function Resolve-JdbcEndpoint {
    param(
        [string]$JdbcUrl,
        [string]$Protocol,
        [int]$DefaultPort
    )

    $pattern = '^jdbc:' + [regex]::Escape($Protocol) + '://([^/:?]+)(?::([0-9]+))?[/?:]'
    if ($JdbcUrl -match $pattern) {
        return @{
            Host = $Matches[1]
            Port = if ($Matches[2]) { [int]$Matches[2] } else { $DefaultPort }
        }
    }
    return $null
}

function Test-TcpPort {
    param(
        [string]$HostName,
        [int]$Port,
        [int]$Timeout
    )

    $client = [System.Net.Sockets.TcpClient]::new()
    try {
        $asyncResult = $client.BeginConnect($HostName, $Port, $null, $null)
        if (-not $asyncResult.AsyncWaitHandle.WaitOne($Timeout, $false)) {
            return $false
        }
        $client.EndConnect($asyncResult)
        return $true
    } catch {
        return $false
    } finally {
        $client.Close()
    }
}

$mysqlPort = 3306
$postgresPort = 5432
$mysqlEndpoint = Resolve-JdbcEndpoint -JdbcUrl $MysqlUrl -Protocol "mysql" -DefaultPort 3306
if ($mysqlEndpoint -ne $null -and -not $PSBoundParameters.ContainsKey("ServerIp")) {
    $ServerIp = $mysqlEndpoint.Host
    $mysqlPort = $mysqlEndpoint.Port
}
$postgresEndpoint = Resolve-JdbcEndpoint -JdbcUrl $PostgresUrl -Protocol "postgresql" -DefaultPort 5432
if ($postgresEndpoint -ne $null) {
    $postgresPort = $postgresEndpoint.Port
    if (-not $PSBoundParameters.ContainsKey("ServerIp") -and $mysqlEndpoint -eq $null) {
        $ServerIp = $postgresEndpoint.Host
    }
}

$checks = @(
    @{ Name = "MySQL"; Port = $mysqlPort; Required = $RequireMySql.IsPresent },
    @{ Name = "PostgreSQL"; Port = $postgresPort; Required = $RequirePostgres.IsPresent },
    @{ Name = "Redis"; Port = 6379; Required = $false },
    @{ Name = "RabbitMQ"; Port = 5672; Required = $false },
    @{ Name = "Elasticsearch"; Port = 9200; Required = $false },
    @{ Name = "RocketMQ NameServer 1"; Port = 9876; Required = $RequireRocketMqNameServer.IsPresent },
    @{ Name = "RocketMQ NameServer 2"; Port = 9877; Required = $false },
    @{ Name = "RocketMQ Broker A"; Port = 10911; Required = $false },
    @{ Name = "RocketMQ Broker B"; Port = 11911; Required = $false },
    @{ Name = "RocketMQ Dashboard"; Port = 8080; Required = $false },
    @{ Name = "RocketMQ Proxy"; Port = 8081; Required = $RequireRocketMqProxy.IsPresent },
    @{ Name = "Doris FE MySQL"; Port = 9030; Required = $false },
    @{ Name = "Doris FE HTTP"; Port = 8030; Required = $false }
)

$failedRequired = 0
foreach ($check in $checks) {
    if ($RequiredOnly.IsPresent -and -not $check.Required) {
        continue
    }
    $reachable = Test-TcpPort -HostName $ServerIp -Port $check.Port -Timeout $TimeoutMilliseconds
    $status = if ($reachable) { "OK" } elseif ($check.Required) { "FAIL" } else { "WARN" }
    "{0,-24} {1,5} {2}" -f $check.Name, $check.Port, $status
    if ($check.Required -and -not $reachable) {
        $failedRequired++
    }
}

if ($failedRequired -gt 0) {
    exit 1
}
exit 0
