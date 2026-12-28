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
$script:OpenSslPath = $null
$script:CurlPath = $null
$script:Suffix = $null
$script:NetworkName = $null
$script:VolumeNames = [System.Collections.Generic.List[string]]::new()
$script:ContainerNames = [System.Collections.Generic.List[string]]::new()
$script:ImageNames = [System.Collections.Generic.List[string]]::new()
$script:TlsDirectory = $null

function Assert-TextContains {
    param(
        [Parameter(Mandatory)][string]$Text,
        [Parameter(Mandatory)][string]$Expected,
        [Parameter(Mandatory)][string]$Source
    )

    if (-not $Text.Contains($Expected, [System.StringComparison]::OrdinalIgnoreCase)) {
        throw "Expected '$Expected' in $Source."
    }
}

function Test-WorkshopAssets {
    $tokens = $null
    $parseErrors = $null
    [System.Management.Automation.Language.Parser]::ParseFile(
        $PSCommandPath,
        [ref]$tokens,
        [ref]$parseErrors) | Out-Null
    if ($parseErrors.Count -gt 0) {
        throw "TLS smoke script syntax is invalid: $($parseErrors[0].Message)"
    }

    foreach ($asset in @(
        'Containerfile',
        'config\pmd-ruleset.xml',
        'proto\src\main\proto\inventory.proto',
        'proto\src\main\proto\registry.proto',
        'registry\src\main\resources\application-tls.yml',
        'inventory-server\src\main\resources\application-tls.yml',
        'inventory-client\src\main\resources\application-tls.yml'
    )) {
        if (-not (Test-Path -LiteralPath (Join-Path $script:RepositoryRoot $asset) -PathType Leaf)) {
            throw "TLS drill asset is missing: $asset"
        }
    }

    $containerfile = [System.IO.File]::ReadAllText((Join-Path $script:RepositoryRoot 'Containerfile'))
    Assert-TextContains -Text $containerfile -Expected 'maven:3.9.16-eclipse-temurin-21-noble' -Source 'Containerfile'
    Assert-TextContains -Text $containerfile -Expected 'USER workshop' -Source 'Containerfile'
    Write-Output 'TLS smoke script syntax and application assets are valid.'
}

function Invoke-Engine {
    param(
        [Parameter(Mandatory)][string[]]$Arguments,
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

function Invoke-OpenSsl {
    param(
        [Parameter(Mandatory)][string[]]$Arguments,
        [switch]$AllowFailure
    )

    $output = ('' | & $script:OpenSslPath @Arguments 2>&1 | Out-String)
    $exitCode = $LASTEXITCODE
    if ($exitCode -ne 0 -and -not $AllowFailure) {
        throw "OpenSSL failed with exit code ${exitCode}: $output"
    }
    return [pscustomobject]@{
        ExitCode = $exitCode
        Output = $output
    }
}

function Invoke-Grpcurl {
    param(
        [Parameter(Mandatory)][string[]]$Arguments,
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

function New-Certificate {
    param(
        [Parameter(Mandatory)][string]$Name,
        [Parameter(Mandatory)][string[]]$Extensions
    )

    $keyPath = Join-Path $script:TlsDirectory "$Name.key"
    $requestPath = Join-Path $script:TlsDirectory "$Name.csr"
    $certificatePath = Join-Path $script:TlsDirectory "$Name.crt"
    $requestArguments = @(
        'req', '-new', '-newkey', 'rsa:2048', '-nodes',
        '-keyout', $keyPath,
        '-out', $requestPath,
        '-subj', "/CN=$Name"
    )
    foreach ($extension in $Extensions) {
        $requestArguments += @('-addext', $extension)
    }
    $null = Invoke-OpenSsl -Arguments $requestArguments
    $null = Invoke-OpenSsl -Arguments @(
        'x509', '-req', '-in', $requestPath,
        '-CA', (Join-Path $script:TlsDirectory 'ca.crt'),
        '-CAkey', (Join-Path $script:TlsDirectory 'ca.key'),
        '-CAcreateserial', '-out', $certificatePath,
        '-days', '1', '-copy_extensions', 'copy'
    )
}

function Start-DrillContainer {
    param(
        [Parameter(Mandatory)][string]$Name,
        [Parameter(Mandatory)][string]$Image,
        [Parameter(Mandatory)][string[]]$Arguments,
        [Parameter(Mandatory)][string[]]$CertificateFiles
    )

    $script:ContainerNames.Add($Name)
    $null = Invoke-Engine -Arguments (@('create', '--name', $Name, '--network', $script:NetworkName) + $Arguments + @($Image))
    foreach ($file in $CertificateFiles) {
        $source = Join-Path $script:TlsDirectory $file
        $destination = "${Name}:/tmp/$file"
        $null = Invoke-Engine -Arguments @('cp', $source, $destination)
    }
    $null = Invoke-Engine -Arguments @('start', $Name)
}

function Wait-ForReady {
    param(
        [Parameter(Mandatory)][string]$Uri,
        [Parameter(Mandatory)][string]$Service
    )

    $lastError = ''
    for ($attempt = 0; $attempt -lt 90; $attempt++) {
        try {
            $response = Invoke-WebRequest -Uri $Uri -TimeoutSec 3 -NoProxy
            if ([int]$response.StatusCode -eq 200) {
                Write-Output "$Service readiness probe is UP."
                return
            }
        } catch {
            $lastError = $_.Exception.Message
        }
        Start-Sleep -Seconds 2
    }
    throw "$Service did not become ready at $Uri. $lastError"
}

function New-TlsGrpcurlArguments {
    param(
        [Parameter(Mandatory)][string]$ProtoFile,
        [Parameter(Mandatory)][string]$MaximumTime,
        [switch]$MutualTls,
        [switch]$Untrusted
    )

    $caFile = if ($Untrusted) { 'other-ca.crt' } else { 'ca.crt' }
    $arguments = @(
        '-cacert', (Join-Path $script:TlsDirectory $caFile),
        '-import-path', $script:ProtoDirectory,
        '-proto', $ProtoFile,
        '-max-time', $MaximumTime
    )
    if ($MutualTls) {
        $arguments += @(
            '-cert', (Join-Path $script:TlsDirectory 'client.crt'),
            '-key', (Join-Path $script:TlsDirectory 'client.key')
        )
    }
    return $arguments
}

function Get-RegistrySnapshot {
    param([Parameter(Mandatory)][string]$MaximumTime, [switch]$MutualTls)

    $arguments = New-TlsGrpcurlArguments -ProtoFile 'registry.proto' -MaximumTime $MaximumTime -MutualTls:$MutualTls
    $arguments += @(
        '-d', '@', '127.0.0.1:19090',
        'com.workshop.grpc.registry.RegistryService/WatchEndpoints'
    )
    return Invoke-Grpcurl -Arguments $arguments -InputJson '{"service_name":"inventory"}' -AllowFailure
}

function Wait-ForEndpointPresence {
    param(
        [Parameter(Mandatory)][string]$InstanceId,
        [Parameter(Mandatory)][bool]$Present,
        [switch]$MutualTls
    )

    for ($attempt = 0; $attempt -lt 20; $attempt++) {
        $snapshot = Get-RegistrySnapshot -MaximumTime '2' -MutualTls:$MutualTls
        $found = $snapshot.Output -match [regex]::Escape($InstanceId)
        if ($found -eq $Present) {
            return
        }
        Start-Sleep -Seconds 1
    }
    $expectation = if ($Present) { 'appear' } else { 'be removed' }
    throw "Registry endpoint '$InstanceId' did not $expectation."
}

function Start-InventoryServer {
    param(
        [Parameter(Mandatory)][string]$Image,
        [Parameter(Mandatory)][bool]$MutualTls,
        [Parameter(Mandatory)][string]$VolumeName,
        [Parameter(Mandatory)][string]$Mode
    )

    $name = "tls-phase5-server-$Mode-$script:Suffix"
    $mutualValue = $MutualTls.ToString().ToLowerInvariant()
    $arguments = @(
        '--network-alias', 'inventory-server-0',
        '-p', '127.0.0.1:19091:9091',
        '-p', '127.0.0.1:18081:8081',
        '-v', "${VolumeName}:/data",
        '-e', 'SERVER_PORT=8081',
        '-e', 'GRPC_SERVER_PORT=9091',
        '-e', 'GRPC_INVENTORY_HOST=inventory-server-0',
        '-e', 'GRPC_INVENTORY_SHARD_ID=0',
        '-e', 'GRPC_INVENTORY_TOTAL_SHARDS=1',
        '-e', 'GRPC_INVENTORY_SERVICE_NAME=inventory',
        '-e', 'GRPC_INVENTORY_PERSISTENCE_ENABLED=true',
        '-e', 'GRPC_INVENTORY_PERSISTENCE_PATH=/data/inventory.properties',
        '-e', 'GRPC_INVENTORY_IDEMPOTENCY_RETENTION_MS=1800000',
        '-e', 'GRPC_REGISTRY_HOST=grpc-registry',
        '-e', 'GRPC_REGISTRY_PORT=9090',
        '-e', 'GRPC_TLS_SERVER_CERTIFICATE_CHAIN=/tmp/inventory.crt',
        '-e', 'GRPC_TLS_SERVER_PRIVATE_KEY=/tmp/inventory.key',
        '-e', 'GRPC_TLS_TRUST_CERTIFICATE=/tmp/ca.crt',
        '-e', "GRPC_TLS_SERVER_MUTUAL_TLS=$mutualValue",
        '-e', 'GRPC_REGISTRY_TLS_TRUST_CERTIFICATE=/tmp/ca.crt',
        '-e', "GRPC_REGISTRY_TLS_MUTUAL_TLS=$mutualValue",
        '-e', 'GRPC_TLS_REGISTRY_CLIENT_CERTIFICATE_CHAIN=/tmp/client.crt',
        '-e', 'GRPC_TLS_REGISTRY_CLIENT_PRIVATE_KEY=/tmp/client.key',
        '-e', 'SPRING_PROFILES_ACTIVE=tls',
        '-e', 'CHAOS_MONKEY_ENABLED=false'
    )
    Start-DrillContainer -Name $name -Image $Image -Arguments $arguments `
        -CertificateFiles @('ca.crt', 'inventory.crt', 'inventory.key', 'client.crt', 'client.key')
    return $name
}

function Test-TlsProtocol {
    param(
        [Parameter(Mandatory)][string]$Port,
        [Parameter(Mandatory)][string]$ServerName,
        [Parameter(Mandatory)][bool]$MutualTls
    )

    $clientCertificate = @()
    if ($MutualTls) {
        $clientCertificate = @(
            '-cert', (Join-Path $script:TlsDirectory 'client.crt'),
            '-key', (Join-Path $script:TlsDirectory 'client.key')
        )
    }
    $commonArguments = @(
        's_client', '-connect', "127.0.0.1:$Port",
        '-servername', $ServerName,
        '-alpn', 'h2',
        '-CAfile', (Join-Path $script:TlsDirectory 'ca.crt'),
        '-verify_return_error', '-brief'
    ) + $clientCertificate
    $tls13 = Invoke-OpenSsl -Arguments ($commonArguments + @('-tls1_3'))
    if ($tls13.ExitCode -ne 0 -or $tls13.Output -notmatch 'TLSv1\.3') {
        throw "TLS 1.3 negotiation failed for $ServerName`: $($tls13.Output)"
    }
    $tls12 = Invoke-OpenSsl -Arguments ($commonArguments + @('-tls1_2')) -AllowFailure
    if ($tls12.ExitCode -eq 0 -or $tls12.Output -notmatch 'alert|protocol|handshake') {
        throw "TLS 1.2 was not rejected by $ServerName`: $($tls12.Output)"
    }
    Write-Output "$ServerName negotiated TLS 1.3 and rejected TLS 1.2."
}

function Assert-ExpectedFailure {
    param(
        [Parameter(Mandatory)][string[]]$Arguments,
        [Parameter(Mandatory)][string]$InputJson,
        [Parameter(Mandatory)][string]$ExpectedText,
        [Parameter(Mandatory)][string]$Scenario
    )

    $result = Invoke-Grpcurl -Arguments $Arguments -InputJson $InputJson -AllowFailure
    if ($result.ExitCode -eq 0 -or $result.Output -notmatch $ExpectedText) {
        throw "$Scenario did not fail as expected: $($result.Output)"
    }
}

function Test-DashboardSnapshot {
    param([Parameter(Mandatory)][string]$Sku)

    for ($attempt = 0; $attempt -lt 5; $attempt++) {
        $output = & $script:CurlPath '-sS' '-N' '--max-time' '6' 'http://127.0.0.1:18085/events/inventory' 2>&1 | Out-String
        $exitCode = $LASTEXITCODE
        if ($output.Contains($Sku, [System.StringComparison]::Ordinal)) {
            return
        }
        if ($exitCode -ne 28 -and $exitCode -ne 0) {
            throw "Dashboard SSE request failed with exit code ${exitCode}: $output"
        }
    }
    throw "Dashboard did not publish the secured inventory snapshot for '$Sku'."
}

function Remove-DrillResources {
    if ([string]::IsNullOrWhiteSpace($script:EnginePath)) {
        return
    }
    foreach ($container in $script:ContainerNames) {
        $null = Invoke-Engine -Arguments @('rm', '--force', $container) -AllowFailure
    }
    $script:ContainerNames.Clear()
    if (-not [string]::IsNullOrWhiteSpace($script:NetworkName)) {
        $null = Invoke-Engine -Arguments @('network', 'rm', $script:NetworkName) -AllowFailure
    }
    foreach ($volume in $script:VolumeNames) {
        $null = Invoke-Engine -Arguments @('volume', 'rm', $volume) -AllowFailure
    }
    foreach ($image in $script:ImageNames) {
        $null = Invoke-Engine -Arguments @('rmi', '--force', $image) -AllowFailure
    }
    if (-not [string]::IsNullOrWhiteSpace($script:TlsDirectory) -and
        (Test-Path -LiteralPath $script:TlsDirectory)) {
        Remove-Item -LiteralPath $script:TlsDirectory -Recurse -Force
    }
}

if ($ValidateOnly) {
    Test-WorkshopAssets
    exit 0
}

$engineCommand = if ($Engine -eq 'auto') {
    $candidate = Get-Command 'docker' -ErrorAction SilentlyContinue
    if ($null -eq $candidate) {
        Get-Command 'podman' -ErrorAction SilentlyContinue
    } else {
        $candidate
    }
} else {
    Get-Command $Engine -ErrorAction SilentlyContinue
}
$enginePath = if ($null -ne $engineCommand) { $engineCommand.Source } else { $null }
if ([string]::IsNullOrWhiteSpace($enginePath) -and $Engine -in @('auto', 'podman')) {
    $podmanPath = Join-Path $env:LOCALAPPDATA 'Programs\Podman\podman.exe'
    if (Test-Path -LiteralPath $podmanPath -PathType Leaf) {
        $enginePath = $podmanPath
    }
}
if ([string]::IsNullOrWhiteSpace($enginePath)) {
    throw 'Install Docker or Podman, then rerun this script.'
}
$script:EnginePath = $enginePath
foreach ($tool in @('grpcurl', 'openssl', 'curl.exe')) {
    $command = Get-Command $tool -ErrorAction SilentlyContinue
    if ($null -eq $command) {
        throw "$tool must be installed on the host to run the TLS container drill."
    }
    switch ($tool) {
        'grpcurl' { $script:GrpcurlPath = $command.Source }
        'openssl' { $script:OpenSslPath = $command.Source }
        'curl.exe' { $script:CurlPath = $command.Source }
    }
}

foreach ($proto in @('inventory.proto', 'registry.proto')) {
    if (-not (Test-Path -LiteralPath (Join-Path $script:ProtoDirectory $proto) -PathType Leaf)) {
        throw "The checked-in gRPC contract is required: $proto"
    }
}

$script:Suffix = [guid]::NewGuid().ToString('N').Substring(0, 8)
$script:NetworkName = "grpc-workshop-tls-$script:Suffix"
$script:TlsDirectory = Join-Path $script:RepositoryRoot ".tls-drill-$script:Suffix"
$images = @{
    Registry = "localhost/grpc-inventory-registry:tls-$script:Suffix"
    Server = "localhost/grpc-inventory-server:tls-$script:Suffix"
    Client = "localhost/grpc-inventory-client:tls-$script:Suffix"
}

Push-Location $script:RepositoryRoot
try {
    New-Item -ItemType Directory -Path $script:TlsDirectory | Out-Null
    $null = Invoke-OpenSsl -Arguments @(
        'req', '-x509', '-newkey', 'rsa:2048', '-nodes',
        '-keyout', (Join-Path $script:TlsDirectory 'ca.key'),
        '-out', (Join-Path $script:TlsDirectory 'ca.crt'),
        '-days', '1', '-subj', '/CN=Phase Five TLS Drill CA'
    )
    New-Certificate -Name 'registry' -Extensions @(
        'subjectAltName=DNS:grpc-registry,DNS:localhost,IP:127.0.0.1',
        'extendedKeyUsage=serverAuth'
    )
    New-Certificate -Name 'inventory' -Extensions @(
        'subjectAltName=DNS:inventory,DNS:inventory-server-0,DNS:localhost,IP:127.0.0.1',
        'extendedKeyUsage=serverAuth'
    )
    New-Certificate -Name 'client' -Extensions @('extendedKeyUsage=clientAuth')
    $null = Invoke-OpenSsl -Arguments @(
        'req', '-x509', '-newkey', 'rsa:2048', '-nodes',
        '-keyout', (Join-Path $script:TlsDirectory 'other-ca.key'),
        '-out', (Join-Path $script:TlsDirectory 'other-ca.crt'),
        '-days', '1', '-subj', '/CN=Untrusted Phase Five Drill CA'
    )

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

    foreach ($mode in @('tls', 'mtls')) {
        $mutualTls = $mode -eq 'mtls'
        $mutualValue = $mutualTls.ToString().ToLowerInvariant()
        $volumeName = "grpc-workshop-data-$mode-$script:Suffix"
        $script:VolumeNames.Add($volumeName)
        $null = Invoke-Engine -Arguments @('volume', 'create', $volumeName)
        Write-Output "Starting isolated $mode container drill."

        $registryName = "tls-phase5-registry-$mode-$script:Suffix"
        $registryArguments = @(
            '--network-alias', 'grpc-registry',
            '-p', '127.0.0.1:19090:9090',
            '-p', '127.0.0.1:18080:8080',
            '-e', 'SPRING_PROFILES_ACTIVE=tls',
            '-e', 'GRPC_TLS_SERVER_CERTIFICATE_CHAIN=/tmp/registry.crt',
            '-e', 'GRPC_TLS_SERVER_PRIVATE_KEY=/tmp/registry.key',
            '-e', 'GRPC_TLS_TRUST_CERTIFICATE=/tmp/ca.crt',
            '-e', "GRPC_TLS_SERVER_MUTUAL_TLS=$mutualValue"
        )
        Start-DrillContainer -Name $registryName -Image $images.Registry -Arguments $registryArguments `
            -CertificateFiles @('ca.crt', 'registry.crt', 'registry.key')
        Wait-ForReady -Uri 'http://127.0.0.1:18080/actuator/health/readiness' -Service "$mode registry"

        $serverName = Start-InventoryServer -Image $images.Server -MutualTls $mutualTls `
            -VolumeName $volumeName -Mode $mode
        Wait-ForReady -Uri 'http://127.0.0.1:18081/actuator/health/readiness' -Service "$mode inventory shard"
        Wait-ForEndpointPresence -InstanceId 'inventory-0' -Present $true -MutualTls:$mutualTls

        $clientName = "tls-phase5-client-$mode-$script:Suffix"
        $clientArguments = @(
            '-p', '127.0.0.1:18085:8085',
            '-e', 'SERVER_PORT=8085',
            '-e', 'GRPC_REGISTRY_HOST=grpc-registry',
            '-e', 'GRPC_REGISTRY_PORT=9090',
            '-e', 'GRPC_CLIENT_TOTAL_SHARDS=1',
            '-e', 'SPRING_PROFILES_ACTIVE=tls',
            '-e', 'GRPC_TLS_TRUST_CERTIFICATE=/tmp/ca.crt',
            '-e', "GRPC_TLS_MUTUAL_TLS=$mutualValue"
        )
        $clientFiles = @('ca.crt')
        if ($mutualTls) {
            $clientArguments += @(
                '-e', 'GRPC_TLS_CLIENT_CERTIFICATE_CHAIN=/tmp/client.crt',
                '-e', 'GRPC_TLS_CLIENT_PRIVATE_KEY=/tmp/client.key'
            )
            $clientFiles += @('client.crt', 'client.key')
        }
        Start-DrillContainer -Name $clientName -Image $images.Client -Arguments $clientArguments `
            -CertificateFiles $clientFiles
        Wait-ForReady -Uri 'http://127.0.0.1:18085/actuator/health/readiness' -Service "$mode inventory client"

        Test-TlsProtocol -Port '19090' -ServerName 'localhost' -MutualTls $mutualTls
        Test-TlsProtocol -Port '19091' -ServerName 'inventory' -MutualTls $mutualTls

        $registryArguments = New-TlsGrpcurlArguments -ProtoFile 'registry.proto' -MaximumTime '3' -MutualTls:$mutualTls
        $watchArguments = $registryArguments + @(
            '-d', '@', '127.0.0.1:19090',
            'com.workshop.grpc.registry.RegistryService/WatchEndpoints'
        )
        $watch = Invoke-Grpcurl -Arguments $watchArguments -InputJson '{"service_name":"inventory"}' -AllowFailure
        Assert-TextContains -Text $watch.Output -Expected 'inventory-0' -Source "$mode registry WatchEndpoints stream"

        $sku = "phase5-secure-$mode"
        $inventoryArguments = New-TlsGrpcurlArguments -ProtoFile 'inventory.proto' -MaximumTime '10' -MutualTls:$mutualTls
        $createArguments = $inventoryArguments + @(
            '-authority', 'inventory', '-d', '@', '127.0.0.1:19091',
            'com.workshop.grpc.inventory.InventoryService/CreateProduct'
        )
        $createJson = "{`"idempotency_key`":`"$mode-create`",`"sku`":`"$sku`",`"name`":`"Secure drill item`",`"initial_quantity`":10}"
        $create = Invoke-Grpcurl -Arguments $createArguments -InputJson $createJson
        Assert-TextContains -Text $create.Output -Expected $sku -Source "$mode CreateProduct unary response"

        $replenishArguments = $inventoryArguments + @(
            '-emit-defaults', '-d', '@', '127.0.0.1:19091',
            'com.workshop.grpc.inventory.InventoryService/Replenish'
        )
        $replenishJson = "{`"idempotency_key`":`"$mode-replenish`",`"sku`":`"$sku`",`"quantity`":4}"
        $replenish = Invoke-Grpcurl -Arguments $replenishArguments -InputJson $replenishJson
        $replenishSummary = $replenish.Output | ConvertFrom-Json
        if ($replenishSummary.itemsProcessed -ne 1 -or $replenishSummary.totalUnitsAdded -ne 4) {
            throw "Unexpected $mode Replenish response: $($replenish.Output)"
        }

        $listArguments = $inventoryArguments + @(
            '-authority', 'inventory', '-d', "{`"sku_prefix`":`"$sku`"}", '127.0.0.1:19091',
            'com.workshop.grpc.inventory.InventoryService/ListProducts'
        )
        $list = Invoke-Grpcurl -Arguments $listArguments
        Assert-TextContains -Text $list.Output -Expected '"available": 14' -Source "$mode ListProducts stream"
        Test-DashboardSnapshot -Sku $sku

        $untrustedArguments = New-TlsGrpcurlArguments -ProtoFile 'inventory.proto' -MaximumTime '5' `
            -MutualTls:$mutualTls -Untrusted
        $untrustedArguments += @(
            '-authority', 'inventory', '-d', '@', '127.0.0.1:19091',
            'com.workshop.grpc.inventory.InventoryService/ListProducts'
        )
        Assert-ExpectedFailure -Arguments $untrustedArguments -InputJson '{}' `
            -ExpectedText 'certificate|unknown authority|x509' -Scenario "$mode untrusted CA check"

        if ($mutualTls) {
            $noCertificateInventory = New-TlsGrpcurlArguments -ProtoFile 'inventory.proto' -MaximumTime '5'
            $noCertificateInventory += @(
                '-authority', 'inventory', '-d', '@', '127.0.0.1:19091',
                'com.workshop.grpc.inventory.InventoryService/ListProducts'
            )
            Assert-ExpectedFailure -Arguments $noCertificateInventory -InputJson '{}' `
                -ExpectedText 'certificate|handshake|UNAVAILABLE|transport' -Scenario 'mTLS inventory client-certificate check'
            $noCertificateRegistry = New-TlsGrpcurlArguments -ProtoFile 'registry.proto' -MaximumTime '5'
            $noCertificateRegistry += @(
                '-d', '@', '127.0.0.1:19090',
                'com.workshop.grpc.registry.RegistryService/WatchEndpoints'
            )
            Assert-ExpectedFailure -Arguments $noCertificateRegistry -InputJson '{"service_name":"inventory"}' `
                -ExpectedText 'certificate|handshake|UNAVAILABLE|transport' -Scenario 'mTLS registry client-certificate check'
        }

        Write-Output "Stopping $mode inventory shard for a secure journal replay check."
        $null = Invoke-Engine -Arguments @('stop', '--time', '30', $serverName)
        $null = Invoke-Engine -Arguments @('rm', $serverName)
        $null = $script:ContainerNames.Remove($serverName)
        Wait-ForEndpointPresence -InstanceId 'inventory-0' -Present $false -MutualTls:$mutualTls

        $serverName = Start-InventoryServer -Image $images.Server -MutualTls $mutualTls `
            -VolumeName $volumeName -Mode $mode
        Wait-ForReady -Uri 'http://127.0.0.1:18081/actuator/health/readiness' -Service "$mode restarted inventory shard"
        Wait-ForEndpointPresence -InstanceId 'inventory-0' -Present $true -MutualTls:$mutualTls
        $retry = Invoke-Grpcurl -Arguments $replenishArguments -InputJson $replenishJson
        $retrySummary = $retry.Output | ConvertFrom-Json
        if ($retrySummary.itemsProcessed -ne 1 -or $retrySummary.totalUnitsAdded -ne 0) {
            throw "Unexpected $mode replayed Replenish response: $($retry.Output)"
        }
        $replayedList = Invoke-Grpcurl -Arguments $listArguments
        Assert-TextContains -Text $replayedList.Output -Expected '"available": 14' -Source "$mode replayed ListProducts stream"
        Write-Output "$mode TLS profile, RPC, trust validation, registration, dashboard, and journal replay checks passed."

        foreach ($container in @($script:ContainerNames.ToArray())) {
            if ($container -like "tls-phase5-*$mode-$script:Suffix") {
                $null = Invoke-Engine -Arguments @('rm', '--force', $container) -AllowFailure
                $null = $script:ContainerNames.Remove($container)
            }
        }
    }

    Write-Output 'TLS container drill passed for TLS 1.3 and mTLS, including negative trust/certificate checks and durable idempotent retry.'
} catch {
    Write-Output "TLS container drill failed: $_"
    foreach ($container in $script:ContainerNames) {
        Write-Output "Recent logs for $container"
        $null = Invoke-Engine -Arguments @('logs', '--tail', '100', $container) -AllowFailure
    }
    throw
} finally {
    Remove-DrillResources
    Pop-Location
}