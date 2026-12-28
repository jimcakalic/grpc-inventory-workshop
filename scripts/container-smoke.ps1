#requires -Version 7.0
[CmdletBinding()]
param(
    [switch]$ValidateOnly,
    [ValidateSet('auto', 'docker', 'podman')]
    [string]$Engine = 'auto'
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false

$script:RepositoryRoot = Split-Path -Parent $PSScriptRoot
$script:ProtoDirectory = Join-Path $script:RepositoryRoot 'proto\src\main\proto'
$script:EnginePath = $null
$script:GrpcurlPath = $null
$script:NetworkName = $null
$script:VolumeName = $null
$script:ContainerNames = [System.Collections.Generic.List[string]]::new()
$script:ImageNames = [System.Collections.Generic.List[string]]::new()

function Assert-TextContains {
    param(
        [Parameter(Mandatory)]
        [string]$Text,
        [Parameter(Mandatory)]
        [string]$Expected,
        [Parameter(Mandatory)]
        [string]$Source
    )

    if (-not $Text.Contains($Expected, [System.StringComparison]::OrdinalIgnoreCase)) {
        throw "Expected '$Expected' in $Source."
    }
}

function Test-WorkshopAssets {
    $parserTokens = $null
    $parseErrors = $null
    [System.Management.Automation.Language.Parser]::ParseFile(
        $PSCommandPath,
        [ref]$parserTokens,
        [ref]$parseErrors) | Out-Null
    if ($parseErrors.Count -gt 0) {
        throw "Smoke script syntax is invalid: $($parseErrors[0].Message)"
    }

    foreach ($manifest in @('k8s\01-registry.yaml', 'k8s\02-servers.yaml', 'k8s\03-client.yaml')) {
        $manifestPath = Join-Path $script:RepositoryRoot $manifest
        if (-not (Test-Path -LiteralPath $manifestPath -PathType Leaf)) {
            throw "Kubernetes manifest is missing: $manifest"
        }
        $content = [System.IO.File]::ReadAllText($manifestPath)
        foreach ($probe in @('startupProbe:', 'livenessProbe:', 'readinessProbe:', '/actuator/health/readiness')) {
            Assert-TextContains -Text $content -Expected $probe -Source $manifest
        }
        Assert-TextContains -Text $content -Expected 'terminationGracePeriodSeconds:' -Source $manifest
    }

    $containerfile = [System.IO.File]::ReadAllText((Join-Path $script:RepositoryRoot 'Containerfile'))
    Assert-TextContains -Text $containerfile -Expected 'maven:3.9.16-eclipse-temurin-21-noble' -Source 'Containerfile'
    Assert-TextContains -Text $containerfile -Expected 'config/pmd-ruleset.xml' -Source 'Containerfile'
    Assert-TextContains -Text $containerfile -Expected 'USER workshop' -Source 'Containerfile'
    Write-Output 'Smoke script syntax and Kubernetes/container contracts are valid.'
}

function Invoke-Engine {
    param(
        [Parameter(Mandatory)]
        [string[]]$Arguments,
        [switch]$AllowFailure
    )

    $output = & $script:EnginePath @Arguments
    $exitCode = $LASTEXITCODE
    if ($exitCode -ne 0 -and -not $AllowFailure) {
        $output | Out-Host
        throw "$($script:EnginePath) $($Arguments -join ' ') failed with exit code $exitCode."
    }
    return $output
}

function Invoke-Grpcurl {
    param(
        [Parameter(Mandatory)]
        [string[]]$Arguments,
        [string]$InputJson,
        [switch]$AllowFailure
    )

    if ($null -eq $InputJson) {
        $output = (& $script:GrpcurlPath @Arguments 2>&1 | Out-String)
    } else {
        $output = ($InputJson | & $script:GrpcurlPath @Arguments 2>&1 | Out-String)
    }
    $exitCode = $LASTEXITCODE
    if ($exitCode -ne 0 -and -not $AllowFailure) {
        throw "grpcurl failed with exit code ${exitCode}: $output"
    }
    return [pscustomobject]@{
        ExitCode = $exitCode
        Output = $output
    }
}

function Get-HttpStatus {
    param([Parameter(Mandatory)][string]$Uri)

    try {
        $response = Invoke-WebRequest -Uri $Uri -TimeoutSec 3
        return [int]$response.StatusCode
    } catch {
        return 0
    }
}

function Wait-ForReady {
    param(
        [Parameter(Mandatory)]
        [string]$Uri,
        [Parameter(Mandatory)]
        [string]$Service
    )

    for ($attempt = 0; $attempt -lt 90; $attempt++) {
        if ((Get-HttpStatus -Uri $Uri) -eq 200) {
            Write-Output "$Service readiness probe is UP."
            return
        }
        Start-Sleep -Seconds 2
    }
    throw "$Service did not become ready at $Uri."
}

function New-BaseGrpcurlArguments {
    param(
        [Parameter(Mandatory)]
        [string]$ProtoFile,
        [Parameter(Mandatory)]
        [string]$MaximumTime
    )

    return @(
        '-plaintext',
        '-import-path', $script:ProtoDirectory,
        '-proto', $ProtoFile,
        '-max-time', $MaximumTime
    )
}

function Get-RegistrySnapshot {
    $arguments = New-BaseGrpcurlArguments -ProtoFile 'registry.proto' -MaximumTime '3'
    $arguments += @('-d', '{"service_name":"inventory"}', '127.0.0.1:19090',
        'com.workshop.grpc.registry.RegistryService/WatchEndpoints')
    $result = Invoke-Grpcurl -Arguments $arguments -AllowFailure
    return $result.Output
}

function Wait-ForEndpointPresence {
    param(
        [Parameter(Mandatory)]
        [string]$InstanceId,
        [Parameter(Mandatory)]
        [bool]$Present
    )

    for ($attempt = 0; $attempt -lt 20; $attempt++) {
        $snapshot = Get-RegistrySnapshot
        if ($snapshot -match '"serviceName"\s*:\s*"inventory"') {
            $found = $snapshot -match [regex]::Escape($InstanceId)
            if ($found -eq $Present) {
                return
            }
        }
        Start-Sleep -Seconds 1
    }
    $expectation = if ($Present) { 'appear' } else { 'be removed' }
    throw "Registry endpoint '$InstanceId' did not $expectation."
}

function Start-InventoryServer {
    param(
        [Parameter(Mandatory)]
        [int]$ShardId,
        [Parameter(Mandatory)]
        [string]$Image,
        [switch]$Persistent
    )

    $name = "phase5-server-$ShardId-$script:Suffix"
    $alias = "inventory-server-$ShardId"
    $grpcHostPort = 19091 + $ShardId
    $httpHostPort = 18081 + $ShardId
    $script:ContainerNames.Add($name)
    $arguments = @(
        'run', '-d', '--name', $name,
        '--network', $script:NetworkName,
        '--network-alias', $alias,
        '-p', "127.0.0.1:${grpcHostPort}:9091",
        '-p', "127.0.0.1:${httpHostPort}:8081",
        '-e', 'SERVER_PORT=8081',
        '-e', 'GRPC_SERVER_PORT=9091',
        '-e', "GRPC_INVENTORY_HOST=$alias",
        '-e', "GRPC_INVENTORY_SHARD_ID=$ShardId",
        '-e', 'GRPC_INVENTORY_TOTAL_SHARDS=3',
        '-e', 'GRPC_INVENTORY_SERVICE_NAME=inventory',
        '-e', 'GRPC_REGISTRY_HOST=grpc-registry',
        '-e', 'GRPC_REGISTRY_PORT=9090',
        '-e', 'CHAOS_MONKEY_ENABLED=false'
    )
    if ($ShardId -eq 0) {
        $arguments += @('-e', 'LOGGING_LEVEL_COM_WORKSHOP_TRANSPORT_TELEMETRY=DEBUG')
    }
    if ($Persistent) {
        $arguments += @(
            '-e', 'GRPC_INVENTORY_PERSISTENCE_ENABLED=true',
            '-e', 'GRPC_INVENTORY_PERSISTENCE_PATH=/data/inventory.properties',
            '-v', "$script:VolumeName`:/data"
        )
    }
    $arguments += $Image
    $null = Invoke-Engine -Arguments $arguments
    return $name
}

function Remove-SmokeResources {
    if ([string]::IsNullOrWhiteSpace($script:EnginePath)) {
        return
    }
    foreach ($container in $script:ContainerNames) {
        $null = Invoke-Engine -Arguments @('rm', '--force', $container) -AllowFailure
    }
    if (-not [string]::IsNullOrWhiteSpace($script:NetworkName)) {
        $null = Invoke-Engine -Arguments @('network', 'rm', $script:NetworkName) -AllowFailure
    }
    if (-not [string]::IsNullOrWhiteSpace($script:VolumeName)) {
        $null = Invoke-Engine -Arguments @('volume', 'rm', $script:VolumeName) -AllowFailure
    }
    foreach ($image in $script:ImageNames) {
        $null = Invoke-Engine -Arguments @('rmi', '--force', $image) -AllowFailure
    }
}

if ($ValidateOnly) {
    Test-WorkshopAssets
    exit 0
}

$engineCommand = if ($Engine -eq 'auto') {
    Get-Command 'docker' -ErrorAction SilentlyContinue
    if (-not $?) {
        Get-Command 'podman' -ErrorAction SilentlyContinue
    }
} else {
    Get-Command $Engine -ErrorAction SilentlyContinue
}
if ($null -eq $engineCommand) {
    throw 'Install Docker or Podman, then rerun this script.'
}
$script:EnginePath = $engineCommand.Source
$grpcurlCommand = Get-Command 'grpcurl' -ErrorAction SilentlyContinue
if ($null -eq $grpcurlCommand) {
    throw 'grpcurl must be installed on the host to run the container smoke drill.'
}
$script:GrpcurlPath = $grpcurlCommand.Source
if (-not (Test-Path -LiteralPath (Join-Path $script:ProtoDirectory 'inventory.proto')) -or
    -not (Test-Path -LiteralPath (Join-Path $script:ProtoDirectory 'registry.proto'))) {
    throw 'The checked-in gRPC proto contracts are required.'
}

$script:Suffix = [guid]::NewGuid().ToString('N').Substring(0, 8)
$script:NetworkName = "grpc-workshop-smoke-$script:Suffix"
$script:VolumeName = "grpc-workshop-data-$script:Suffix"
$images = @{
    Registry = "grpc-inventory-registry:phase5-$script:Suffix"
    Server = "grpc-inventory-server:phase5-$script:Suffix"
    Client = "grpc-inventory-client:phase5-$script:Suffix"
}

Push-Location $script:RepositoryRoot
try {
    foreach ($module in @('registry', 'inventory-server', 'inventory-client')) {
        $image = switch ($module) {
            'registry' { $images.Registry }
            'inventory-server' { $images.Server }
            'inventory-client' { $images.Client }
        }
        $script:ImageNames.Add($image)
        $null = Invoke-Engine -Arguments @(
            'build', '--file', 'Containerfile', '--build-arg', "MODULE_NAME=$module", '--tag', $image, '.'
        )
    }

    $null = Invoke-Engine -Arguments @('network', 'create', $script:NetworkName)
    $null = Invoke-Engine -Arguments @('volume', 'create', $script:VolumeName)

    $registryName = "phase5-registry-$script:Suffix"
    $script:ContainerNames.Add($registryName)
    $null = Invoke-Engine -Arguments @(
        'run', '-d', '--name', $registryName,
        '--network', $script:NetworkName,
        '--network-alias', 'grpc-registry',
        '-p', '127.0.0.1:19090:9090',
        '-p', '127.0.0.1:18080:8080',
        $images.Registry
    )
    Wait-ForReady -Uri 'http://localhost:18080/actuator/health/readiness' -Service 'registry'

    $servers = @()
    foreach ($shardId in 0..2) {
        $servers += Start-InventoryServer -ShardId $shardId -Image $images.Server -Persistent:($shardId -eq 0)
    }
    foreach ($shardId in 0..2) {
        Wait-ForReady -Uri "http://localhost:$((18081 + $shardId))/actuator/health/readiness" `
            -Service "inventory shard $shardId"
        Wait-ForEndpointPresence -InstanceId "inventory-$shardId" -Present $true
    }

    $clientName = "phase5-client-$script:Suffix"
    $script:ContainerNames.Add($clientName)
    $null = Invoke-Engine -Arguments @(
        'run', '-d', '--name', $clientName,
        '--network', $script:NetworkName,
        '-p', '127.0.0.1:18085:8085',
        '-e', 'SERVER_PORT=8085',
        '-e', 'GRPC_REGISTRY_HOST=grpc-registry',
        '-e', 'GRPC_REGISTRY_PORT=9090',
        '-e', 'GRPC_CLIENT_TOTAL_SHARDS=3',
        $images.Client
    )
    Wait-ForReady -Uri 'http://localhost:18085/actuator/health/readiness' -Service 'inventory client'

    $inventoryArguments = New-BaseGrpcurlArguments -ProtoFile 'inventory.proto' -MaximumTime '10'
    $createJson = '{"idempotency_key":"phase5-create","sku":"phase5-smoke-0","name":"Phase five smoke item","initial_quantity":10}'
    $createArguments = $inventoryArguments + @(
        '-H', 'correlation-id: phase5-smoke-create',
        '-H', 'traceparent: 00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01',
        '-H', 'tracestate: vendor=phase5',
        '-d', $createJson,
        '127.0.0.1:19091',
        'com.workshop.grpc.inventory.InventoryService/CreateProduct'
    )
    $createResponse = Invoke-Grpcurl -Arguments $createArguments
    Assert-TextContains -Text $createResponse.Output -Expected 'phase5-smoke-0' -Source 'CreateProduct response'

    $replenishJson = '{"idempotency_key":"phase5-replenish","sku":"phase5-smoke-0","quantity":4}'
    $replenishArguments = $inventoryArguments + @(
        '-H', 'correlation-id: phase5-smoke-replenish',
        '-emit-defaults',
        '-d', '@',
        '127.0.0.1:19091',
        'com.workshop.grpc.inventory.InventoryService/Replenish'
    )
    $replenishResponse = Invoke-Grpcurl -Arguments $replenishArguments -InputJson $replenishJson
    $replenishSummary = $replenishResponse.Output | ConvertFrom-Json
    if ($replenishSummary.itemsProcessed -ne 1 -or $replenishSummary.totalUnitsAdded -ne 4) {
        throw "Unexpected Replenish response: $($replenishResponse.Output)"
    }

    $listArguments = $inventoryArguments + @(
        '-H', 'correlation-id: phase5-smoke-list',
        '-d', '{"sku_prefix":"phase5-smoke"}',
        '127.0.0.1:19091',
        'com.workshop.grpc.inventory.InventoryService/ListProducts'
    )
    $listResponse = Invoke-Grpcurl -Arguments $listArguments
    Assert-TextContains -Text $listResponse.Output -Expected '"available": 14' -Source 'ListProducts response'

    $metricsResponse = Invoke-WebRequest -Uri 'http://localhost:18081/actuator/prometheus' -TimeoutSec 5
    Assert-TextContains -Text $metricsResponse.Content -Expected 'grpc_transport_rpc_calls' -Source 'inventory server Prometheus output'
    $serverLogs = Invoke-Engine -Arguments @('logs', $servers[0]) | Out-String
    Assert-TextContains -Text $serverLogs -Expected 'phase5-smoke-create' -Source 'server MDC logs'
    Assert-TextContains -Text $serverLogs -Expected '00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01' `
        -Source 'server traceparent MDC logs'

    Write-Output 'Stopping persistent shard 0; the lifecycle must drain, flush, and deregister it.'
    $null = Invoke-Engine -Arguments @('stop', '--time', '30', $servers[0])
    $null = Invoke-Engine -Arguments @('rm', $servers[0])
    $null = $script:ContainerNames.Remove($servers[0])
    Wait-ForEndpointPresence -InstanceId 'inventory-0' -Present $false

    $servers[0] = Start-InventoryServer -ShardId 0 -Image $images.Server -Persistent
    Wait-ForReady -Uri 'http://localhost:18081/actuator/health/readiness' -Service 'restarted inventory shard 0'
    Wait-ForEndpointPresence -InstanceId 'inventory-0' -Present $true

    $retryResponse = Invoke-Grpcurl -Arguments $replenishArguments -InputJson $replenishJson
    $retrySummary = $retryResponse.Output | ConvertFrom-Json
    if ($retrySummary.itemsProcessed -ne 1 -or $retrySummary.totalUnitsAdded -ne 0) {
        throw "Unexpected replayed Replenish response: $($retryResponse.Output)"
    }
    $replayedListResponse = Invoke-Grpcurl -Arguments $listArguments
    Assert-TextContains -Text $replayedListResponse.Output -Expected '"available": 14' -Source 'replayed ListProducts response'

    Write-Output 'Container smoke drill passed: registration, unary CreateProduct, client-streaming Replenish, server-streaming ListProducts, clean deregistration, snapshot replay, idempotent retry, readiness, and Prometheus metrics.'
} finally {
    Remove-SmokeResources
    Pop-Location
}