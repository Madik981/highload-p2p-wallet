# Run from the repository root after starting the complete Compose project.
$ErrorActionPreference = 'Stop'
$port = if ($env:WALLET_PORT) { $env:WALLET_PORT } else { '8080' }
$api = "http://127.0.0.1:$port"
$null = Invoke-RestMethod "$api/auth/login" -Method Post -SessionVariable session -ContentType 'application/json' -Body '{"login":"demo5","password":"WalletDemo2026"}'
$key = [guid]::NewGuid().ToString()
$payload = '{"sender_id":5,"recipient_id":6,"amount_minor":11}'
try {
    docker compose stop kafka2 kafka3
    if ($LASTEXITCODE -ne 0) { throw 'Could not stop the two demo brokers' }
    $receipt = Invoke-RestMethod -WebSession $session "$api/transfers" -Method Post -ContentType 'application/json' -Body $payload -Headers @{'Idempotency-Key'=$key}
    if ($receipt.id -ne $key) { throw 'Unexpected transfer receipt' }
    $notice = Invoke-RestMethod -WebSession $session "$api/transfers/$key/notification"
    if ($notice.status -ne 'pending') { throw 'Expected a pending notification' }
    $deadline = [DateTime]::UtcNow.AddSeconds(25)
    do {
        $pending = docker compose exec -T relay-db psql -U postgres -d relay -Atc "SELECT count(*) FROM deliveries WHERE transfer_id = '$key' AND published_at IS NULL"
        if ($pending -eq '1') { break }
        Start-Sleep -Milliseconds 300
    } while ([DateTime]::UtcNow -lt $deadline)
    if ($LASTEXITCODE -ne 0 -or $pending -ne '1') { throw 'Expected one pending relay record' }
    Write-Output "Kafka quorum unavailable. Transfer $key committed; delivery pending."
} finally {
    docker compose start kafka2 kafka3
    if ($LASTEXITCODE -ne 0) { throw 'Could not restart demo brokers' }
}
$deadline = [DateTime]::UtcNow.AddSeconds(120)
do {
    $notice = Invoke-RestMethod -WebSession $session "$api/transfers/$key/notification"
    if ($notice.transfer_id -eq $key) {
        Write-Output "Delivered after recovery on partition $($notice.partition_id), offset $($notice.kafka_offset)."
        return
    }
    Start-Sleep -Seconds 1
} while ([DateTime]::UtcNow -lt $deadline)
throw "Delivery timed out for $key"
