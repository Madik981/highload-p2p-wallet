#requires -Version 7
# Run against the local demo stack. This creates one account and one demo credit.
$ErrorActionPreference = 'Stop'
$port = if ($env:WALLET_PORT) { $env:WALLET_PORT } else { '8080' }
$api = "http://127.0.0.1:$port"
$session = [Microsoft.PowerShell.Commands.WebRequestSession]::new()
$credentials = @{
    login = 'test_' + [guid]::NewGuid().ToString('N').Substring(0, 16)
    password = [guid]::NewGuid().ToString()
}

function Invoke-WalletCheck($path, $expected, $data = $null, $key = $null) {
    $params = @{ Uri = "$api/$path"; WebSession = $session; SkipHttpErrorCheck = $true }
    if ($null -ne $data) {
        $params.Method = 'POST'
        $params.ContentType = 'application/json'
        $params.Body = ConvertTo-Json $data
    }
    if ($key) { $params.Headers = @{ 'Idempotency-Key' = $key } }
    $response = Invoke-WebRequest @params
    if ($response.StatusCode -ne $expected) {
        throw "$path returned $($response.StatusCode), expected $expected"
    }
    if ($expected -lt 300 -and $response.Content) { $response.Content | ConvertFrom-Json }
}

Invoke-WalletCheck 'accounts/1' 401
$user = Invoke-WalletCheck 'auth/register' 201 $credentials
$id = $user.accountId
if (!$id -or (Invoke-WalletCheck "accounts/$id" 200).balance_minor -ne 0) { throw 'Invalid opening balance' }
Invoke-WalletCheck 'accounts/1' 403
Invoke-WalletCheck 'accounts/1/history' 403
$key = [guid]::NewGuid().ToString()
Invoke-WalletCheck 'accounts/1/top-ups' 403 @{ amount_minor=100 } $key
Invoke-WalletCheck 'transfers' 403 @{ sender_id=1; recipient_id=$id; amount_minor=100 } $key
$path = "accounts/$id/top-ups"
Invoke-WalletCheck $path 422 @{ amount_minor=0 } $key
Invoke-WalletCheck $path 422 @{ amount_minor=10000001 } $key
$receipt = Invoke-WalletCheck $path 201 @{ amount_minor=12525 } $key
$replay = Invoke-WalletCheck $path 200 @{ amount_minor=12525 } $key
Invoke-WalletCheck $path 409 @{ amount_minor=12526 } $key
if ($receipt.id -ne $key -or $replay.id -ne $key) { throw 'Receipt mismatch' }
Invoke-WalletCheck 'auth/logout' 204 @{}
Invoke-WalletCheck "accounts/$id" 401
Invoke-WalletCheck 'auth/register' 409 $credentials
Invoke-WalletCheck 'auth/login' 401 @{ login=$credentials.login; password='wrong-password' }
$null = Invoke-WalletCheck 'auth/login' 200 $credentials
if ((Invoke-WalletCheck "accounts/$id" 200).balance_minor -ne 12525) { throw 'Credit mismatch' }
Invoke-WalletCheck 'auth/logout' 204 @{}
Write-Output 'PASS registration, ownership, top-up limits, replay, logout and login'
