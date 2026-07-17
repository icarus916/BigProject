[CmdletBinding()]
param()

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$envFile = Join-Path $root '.env'
$infrastructurePorts = @{
    LBN_DB_PORT     = 3306
    LBN_REDIS_PORT  = 6379
    LBN_RABBIT_PORT = 5672
}
if (Test-Path -LiteralPath $envFile) {
    foreach ($rawLine in Get-Content -LiteralPath $envFile -Encoding UTF8) {
        $line = $rawLine.Trim()
        if ($line -match '^(LBN_DB_PORT|LBN_REDIS_PORT|LBN_RABBIT_PORT)=(\d+)$') {
            $infrastructurePorts[$Matches[1]] = [int]$Matches[2]
        }
    }
}

function Test-TcpPort([int]$Port) {
    $client = New-Object System.Net.Sockets.TcpClient
    try {
        $async = $client.BeginConnect('127.0.0.1', $Port, $null, $null)
        if (-not $async.AsyncWaitHandle.WaitOne(700)) { return $false }
        $client.EndConnect($async)
        return $true
    } catch {
        return $false
    } finally {
        $client.Dispose()
    }
}

$services = @(
    @{ Name = 'Frontend'; Port = 5173 },
    @{ Name = 'Gateway'; Port = 8080 },
    @{ Name = 'User Service'; Port = 8081 },
    @{ Name = 'Post Service'; Port = 8082 },
    @{ Name = 'Recommend Service'; Port = 8083 },
    @{ Name = 'Chat Service'; Port = 8084 },
    @{ Name = 'Layer Sync'; Port = 9099 },
    @{ Name = 'MySQL'; Port = $infrastructurePorts.LBN_DB_PORT },
    @{ Name = 'Redis'; Port = $infrastructurePorts.LBN_REDIS_PORT },
    @{ Name = 'RabbitMQ'; Port = $infrastructurePorts.LBN_RABBIT_PORT },
    @{ Name = 'Nacos'; Port = 8848 }
)

$services | ForEach-Object {
    [PSCustomObject]@{
        Service = $_.Name
        Port = $_.Port
        Status = if (Test-TcpPort $_.Port) { 'RUNNING' } else { 'STOPPED' }
    }
} | Format-Table -AutoSize
