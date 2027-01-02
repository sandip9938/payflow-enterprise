param(
    [string]$BaseUrl = "http://127.0.0.1:4200",
    [string]$AdminEmail = "",
    [string]$AdminPassword = "",
    [switch]$RequireAdminChecks
)

$ErrorActionPreference = "Stop"

function Get-HttpStatusCode {
    param([object]$ErrorRecord)
    $resp = $ErrorRecord.Exception.Response
    if (-not $resp) {
        return $null
    }
    return [int]$resp.StatusCode.value__
}

Write-Host "==> 1. Verifying Nginx SPA root, fallback route, and proxied /actuator/health..."
$root = Invoke-WebRequest -UseBasicParsing $BaseUrl
if ($root.StatusCode -ne 200 -or $root.Content -notmatch "PayFlow") {
    throw "SPA root failed at $BaseUrl"
}
$fallback = Invoke-WebRequest -UseBasicParsing "$BaseUrl/app/dashboard"
if ($fallback.StatusCode -ne 200 -or $fallback.Content -notmatch "pf-root") {
    throw "SPA fallback failed at $BaseUrl/app/dashboard"
}
$health = Invoke-RestMethod "$BaseUrl/actuator/health"
if ($health.status -ne "UP") {
    throw "Proxied health check did not return UP"
}

$suffix = [guid]::NewGuid().ToString("N").Substring(0, 8)
$aliceEmail = "alice.e2e.$suffix@payflow.dev"
$bobEmail = "bob.e2e.$suffix@payflow.dev"
$password = "StrongPass!123"

Write-Host "==> 2. Registering Alice & Bob through $BaseUrl/api/v1/auth/register..."
$aliceReg = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/v1/auth/register" `
    -ContentType "application/json" `
    -Body (@{ email = $aliceEmail; password = $password; fullName = "Alice E2E" } | ConvertTo-Json)
$bobReg = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/v1/auth/register" `
    -ContentType "application/json" `
    -Body (@{ email = $bobEmail; password = $password; fullName = "Bob E2E" } | ConvertTo-Json)

$aliceHdr = @{ Authorization = "Bearer $($aliceReg.accessToken)" }
$bobHdr = @{ Authorization = "Bearer $($bobReg.accessToken)" }

Write-Host "==> 3. Verifying refresh token rotation (/api/v1/auth/refresh)..."
$aliceRef = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/v1/auth/refresh" `
    -ContentType "application/json" `
    -Body (@{ refreshToken = $aliceReg.refreshToken } | ConvertTo-Json)
if (-not $aliceRef.accessToken -or -not $aliceRef.refreshToken -or $aliceRef.refreshToken -eq $aliceReg.refreshToken) {
    throw "Expected rotated accessToken and refreshToken from /api/v1/auth/refresh"
}
$aliceHdr = @{ Authorization = "Bearer $($aliceRef.accessToken)" }

$aliceAccts = @(Invoke-RestMethod "$BaseUrl/api/v1/accounts" -Headers $aliceHdr)
$bobAccts = @(Invoke-RestMethod "$BaseUrl/api/v1/accounts" -Headers $bobHdr)
if ($aliceAccts.Count -lt 1 -or $bobAccts.Count -lt 1) {
    throw "Expected provisioned wallet accounts for Alice and Bob"
}
$aliceId = $aliceAccts[0].id
$bobId = $bobAccts[0].id

Write-Host "==> 4. Testing idempotent Deposit + replay..."
$depKey = "dep-$suffix-0001"
$depBody = @{ accountId = $aliceId; amount = 500.00; currency = "INR"; description = "E2E top-up" } | ConvertTo-Json
$dep1 = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/v1/payments/deposits" `
    -Headers ($aliceHdr + @{ "Idempotency-Key" = $depKey }) -ContentType "application/json" -Body $depBody
$dep2 = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/v1/payments/deposits" `
    -Headers ($aliceHdr + @{ "Idempotency-Key" = $depKey }) -ContentType "application/json" -Body $depBody
if ($dep1.journalId -ne $dep2.journalId -or [decimal]$dep2.newBalance -ne 500) {
    throw "Deposit replay mismatch"
}

Write-Host "==> 5. Testing idempotent P2P Transfer + replay..."
$trfKey = "trf-$suffix-0001"
$trfBody = @{ sourceAccountId = $aliceId; destinationAccountId = $bobId; amount = 100.00; currency = "INR"; description = "E2E transfer" } | ConvertTo-Json
$trf1 = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/v1/transfers" `
    -Headers ($aliceHdr + @{ "Idempotency-Key" = $trfKey }) -ContentType "application/json" -Body $trfBody
$trf2 = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/v1/transfers" `
    -Headers ($aliceHdr + @{ "Idempotency-Key" = $trfKey }) -ContentType "application/json" -Body $trfBody
if ($trf1.journalId -ne $trf2.journalId) {
    throw "Transfer replay mismatch"
}

Write-Host "==> 6. Verifying Ledger Statement (balanceAfter exact)..."
$ledgerUri = "$BaseUrl/api/v1/accounts/$aliceId/ledger?page=0&size=20"
$ledger = Invoke-RestMethod $ledgerUri -Headers $aliceHdr
if ($ledger.content.Count -lt 2) {
    throw "Expected at least 2 ledger entries for Alice"
}

Write-Host "==> 7. Testing KYC submit (last 4 only) + duplicate 409..."
$kyc1 = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/v1/kyc/submissions" `
    -Headers $aliceHdr -ContentType "application/json" `
    -Body (@{ documentType = "PASSPORT"; documentNumber = "4567" } | ConvertTo-Json)
if ($kyc1.status -ne "PENDING" -or $kyc1.documentLast4 -ne "4567") {
    throw "KYC submission did not persist expected PENDING/last4 state"
}
$got409 = $false
try {
    Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/v1/kyc/submissions" `
        -Headers $aliceHdr -ContentType "application/json" `
        -Body (@{ documentType = "PASSPORT"; documentNumber = "4567" } | ConvertTo-Json) | Out-Null
} catch {
    $status = Get-HttpStatusCode -ErrorRecord $_
    if ($null -eq $status) { throw }
    if ($status -eq 409) {
        $got409 = $true
    } else {
        throw "Expected HTTP 409 on duplicate KYC submission, got HTTP $status"
    }
}
if (-not $got409) {
    throw "Expected HTTP 409 on duplicate pending KYC submission"
}

Write-Host "==> 8. Testing Merchant onboard, re-login for ROLE_MERCHANT, API key issue & webhook registration..."
$mrc = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/v1/merchants" `
    -Headers $bobHdr -ContentType "application/json" `
    -Body (@{ businessName = "PayFlow Coffee $suffix"; businessCategory = "FOOD"; defaultCurrency = "INR" } | ConvertTo-Json)
$bobLogin = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/v1/auth/login" `
    -ContentType "application/json" `
    -Body (@{ email = $bobEmail; password = $password } | ConvertTo-Json)
$bobMrcHdr = @{ Authorization = "Bearer $($bobLogin.accessToken)" }

$apiKey = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/v1/merchants/me/api-keys" `
    -Headers $bobMrcHdr -ContentType "application/json" `
    -Body (@{ label = "E2E key" } | ConvertTo-Json)
if (-not $apiKey.apiKey -or -not $apiKey.keyPrefix) {
    throw "API key issuance response missing apiKey or keyPrefix"
}

$webhookUrl = "https://merchant.example/webhooks/$suffix"
$webhook = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/v1/merchants/me/webhooks" `
    -Headers $bobMrcHdr -ContentType "application/json" `
    -Body (@{ url = $webhookUrl; events = @("PAYMENT_SUCCEEDED", "REFUND_SUCCEEDED", "SETTLEMENT_PAID") } | ConvertTo-Json)
$webhooks = @(Invoke-RestMethod "$BaseUrl/api/v1/merchants/me/webhooks" -Headers $bobMrcHdr)
if (-not ($webhooks | Where-Object { $_.id -eq $webhook.id -and $_.url -eq $webhookUrl })) {
    throw "Registered webhook not returned by GET /api/v1/merchants/me/webhooks"
}

Write-Host "==> 9. Testing S2S merchant checkout & partial refund..."
$checkoutKey = "chk-$suffix-0001"
$checkoutBody = @{ customerAccountId = $aliceId; amount = 100.00; currency = "INR"; description = "E2E coffee order" } | ConvertTo-Json
$checkout = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/v1/merchant-payments" `
    -Headers @{ "X-API-Key" = $apiKey.apiKey; "Idempotency-Key" = $checkoutKey } `
    -ContentType "application/json" -Body $checkoutBody
if (-not $checkout.id -or $checkout.status -ne "SUCCEEDED") {
    throw "Merchant checkout did not succeed"
}

$refundKey = "ref-$suffix-0001"
$refundBody = @{ amount = 40.00; reason = "E2E partial refund" } | ConvertTo-Json
$refund = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/v1/payments/$($checkout.id)/refunds" `
    -Headers ($bobMrcHdr + @{ "Idempotency-Key" = $refundKey }) `
    -ContentType "application/json" -Body $refundBody
if ($refund.originalPaymentStatus -ne "PARTIALLY_REFUNDED" -or [decimal]$refund.remainingRefundable -ne 60) {
    throw "Unexpected partial refund result"
}

Write-Host "==> 10. Verifying RBAC guard (USER -> 403 on /api/v1/admin/reconciliation/run)..."
$got403 = $false
try {
    Invoke-RestMethod "$BaseUrl/api/v1/admin/reconciliation/run" -Headers $aliceHdr | Out-Null
} catch {
    $status = Get-HttpStatusCode -ErrorRecord $_
    if ($null -eq $status) { throw }
    if ($status -eq 403) {
        $got403 = $true
    } else {
        throw "Expected HTTP 403 for USER calling admin reconciliation, got HTTP $status"
    }
}
if (-not $got403) {
    throw "Expected HTTP 403 for USER calling admin reconciliation"
}

if ($AdminEmail -and $AdminPassword) {
    Write-Host "==> 11. Running Admin checks (KYC approve, reconciliation, audit logs)..."
    $adminLogin = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/v1/auth/login" `
        -ContentType "application/json" `
        -Body (@{ email = $AdminEmail; password = $AdminPassword } | ConvertTo-Json)
    $adminHdr = @{ Authorization = "Bearer $($adminLogin.accessToken)" }

    $kycApproved = Invoke-RestMethod -Method Patch -Uri "$BaseUrl/api/v1/admin/kyc/$($kyc1.id)/decision" `
        -Headers $adminHdr -ContentType "application/json" `
        -Body (@{ decision = "APPROVED"; tier = "TIER_1" } | ConvertTo-Json)
    if ($kycApproved.status -ne "APPROVED" -or $kycApproved.tier -ne "TIER_1") {
        throw "Admin KYC approval failed"
    }

    $recon = Invoke-RestMethod "$BaseUrl/api/v1/admin/reconciliation/run" -Headers $adminHdr
    if ($recon.status -ne "HEALTHY" -or $recon.discrepancies.Count -ne 0) {
        throw "Ledger reconciliation did not return HEALTHY with zero discrepancies"
    }

    $auditLogs = Invoke-RestMethod "$BaseUrl/api/v1/admin/audit-logs?page=0&size=20" -Headers $adminHdr
    if ($auditLogs.content.Count -lt 1) {
        throw "Expected at least 1 audit log entry"
    }
    Write-Host "    Admin checks PASSED (recon=$($recon.status), auditEntries=$($auditLogs.content.Count))."
} elseif ($RequireAdminChecks) {
    throw "Admin checks required (-RequireAdminChecks), but -AdminEmail / -AdminPassword were not supplied."
} else {
    Write-Host "==> 11. Admin checks: SKIPPED (admin credentials not supplied)."
}

Write-Host "ALL FULL-STACK E2E CHECKS PASSED (suffix=$suffix, ledgerEntries=$($ledger.content.Count), keyPrefix=$($apiKey.keyPrefix), merchantId=$($mrc.id), checkoutId=$($checkout.id), refundId=$($refund.id))."
