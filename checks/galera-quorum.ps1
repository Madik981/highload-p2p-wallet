# Run from the project root. Only the three disposable leaders in this run are paused or removed.
$ErrorActionPreference = 'Stop'
$project = 'wallet-test-' + [guid]::NewGuid().ToString('N')
Write-Output "Disposable cluster: $project"

function Wait-WalletComponent([string]$state, [int]$size) {
    $deadline = [datetime]::UtcNow.AddSeconds(90)
    do {
        $status = docker compose -p $project exec -T leader1 mariadb -uwallet -pwallet_demo -Nse "SHOW GLOBAL STATUS WHERE Variable_name IN ('wsrep_cluster_status','wsrep_cluster_size','wsrep_ready')"
        if ($LASTEXITCODE -eq 0 -and ($status -match "wsrep_cluster_status\s+$state$") -and
            ($status -match "wsrep_cluster_size\s+$size$")) {
            Write-Output $status
            return
        }
        Start-Sleep -Seconds 1
    } while ([datetime]::UtcNow -lt $deadline)
    throw "Expected $state component of size $size"
}

# Always roll back the probe, including if an unexpected write succeeds.
$probe = 'START TRANSACTION; UPDATE accounts SET balance_minor=balance_minor-1 WHERE id=1; SELECT ROW_COUNT(); ROLLBACK'
function Test-WalletWrite {
    $rows = docker compose -p $project exec -T leader1 mariadb -uwallet -pwallet_demo wallet -Nse $probe
    if ($LASTEXITCODE -ne 0 -or $rows -ne '1') { throw 'Expected a working write in the primary component' }
}

try {
    docker compose -p $project up -d --wait --wait-timeout 160 leader1 leader2 leader3
    if ($LASTEXITCODE -ne 0) { throw 'Cannot start test cluster' }
    Wait-WalletComponent 'Primary' 3
    Test-WalletWrite
    try {
        docker compose -p $project pause leader2 leader3
        if ($LASTEXITCODE -ne 0) { throw 'Cannot isolate test leader' }
        Wait-WalletComponent 'non-Primary' 1
        $result = docker compose -p $project exec -T leader1 mariadb -uwallet -pwallet_demo wallet -Nse $probe 2>&1
        if ($LASTEXITCODE -eq 0 -or !($result -match 'WSREP|1047')) { throw "Expected a Galera rejection: $result" }
        Write-Output "PASS isolated leader rejected the write: $result"
    } finally {
        docker compose -p $project unpause leader2 leader3
    }
    Wait-WalletComponent 'Primary' 3
    Test-WalletWrite
    Write-Output 'PASS writes available again after recovery'
} finally {
    docker compose -p $project down --volumes
}
