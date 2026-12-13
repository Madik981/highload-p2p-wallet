# Run on the Compose demo stack, with no other writers.
$ErrorActionPreference = 'Stop'
$port = if ($env:WALLET_PORT) { $env:WALLET_PORT } else { '8080' }
$api = "http://127.0.0.1:$port"
$null = Invoke-RestMethod "$api/auth/login" -Method Post -SessionVariable session -ContentType 'application/json' -Body '{"login":"demo53","password":"WalletDemo2026"}'
$pair = @{ 'X-Wallet-Leader' = '2' }

foreach ($index in 1..3) {
    $status = docker compose exec -T "follower$index" mariadb -uroot -pfollower_demo -e 'SHOW SLAVE STATUS\G'
    if ($LASTEXITCODE -ne 0 -or !($status -match "Master_Host: leader$index$") -or
        !($status -match 'Slave_IO_Running: Yes') -or !($status -match 'Slave_SQL_Running: Yes')) {
        throw "Unexpected replication source or stopped channel for follower$index"
    }
    Write-Output "leader$index -> follower$index : IO and SQL running"
}

$id = [guid]::NewGuid().ToString()
$before = (Invoke-RestMethod -WebSession $session "$api/accounts/53" -Headers $pair).balance_minor
try {
    docker compose exec -T follower2 mariadb -uroot -pfollower_demo -e 'STOP SLAVE SQL_THREAD'
    if ($LASTEXITCODE -ne 0) { throw 'Could not pause follower2' }
    $headers = @{ 'X-Wallet-Leader' = '1'; 'Idempotency-Key' = $id }
    $body = '{"sender_id":53,"recipient_id":54,"amount_minor":1}'
    $receipt = Invoke-RestMethod -WebSession $session "$api/transfers" -Method Post -Headers $headers -Body $body -ContentType 'application/json'
    $balance = (Invoke-RestMethod -WebSession $session "$api/accounts/53" -Headers $pair).balance_minor
    $old = Invoke-RestMethod -WebSession $session "$api/accounts/53/history?limit=1" -Headers $pair
    if ($receipt.id -ne $id -or $balance -ne ($before - 1) -or $old.transfer_id -eq $id) {
        throw 'Expected committed debit on leader2 and stale history on follower2'
    }
    Write-Output "Debit $id visible on leader2 while follower2 still has the previous history"
} finally {
    docker compose exec -T follower2 mariadb -uroot -pfollower_demo -e 'START SLAVE SQL_THREAD'
    if ($LASTEXITCODE -ne 0) { throw 'Could not resume follower2' }
}
$deadline = [datetime]::UtcNow.AddSeconds(30)
do {
    $latest = Invoke-RestMethod -WebSession $session "$api/accounts/53/history?limit=1" -Headers $pair
    if ($latest.transfer_id -eq $id) {
        Write-Output 'PASS follower2 caught up with the write from leader1 via leader2'
        return
    }
    Start-Sleep -Milliseconds 250
} while ([datetime]::UtcNow -lt $deadline)
throw 'Follower did not catch up'
