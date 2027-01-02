<#
.SYNOPSIS
    End-to-end smoke test against a running PayFlow Enterprise Docker Compose stack.
.DESCRIPTION
    Verifies health probes across all 6 services, OpenAPI specs and Swagger UI,
    auth registration/login, non-empty wallet provisioning, and unauthenticated
    (401) + USER forbidden (403) routing on /api/v1/admin/reconciliation/run.
#>
param(
    [string]$Gateway = "http://127.0.0.1:8080"
)

$ErrorActionPreference = "Stop"

Write-Host "==> 1. Checking Actuator health probes..."
$healthUrls = @(
    "$Gateway/actuator/health",
    "http://127.0.0.1:8081/actuator/health",
    "http://127.0.0.1:8082/actuator/health",
    "http://127.0.0.1:8083/actuator/health",
    "http://127.0.0.1:8084/actuator/health",
    "http://127.0.0.1:8085/actuator/health"
)
foreach ($url in $healthUrls) {
    $res = Invoke-RestMethod -Uri $url -Method Get -TimeoutSec 10
    if ($res.status -ne "UP") {
        throw "Health check failed for $url (status=$($res.status))"
    }
    Write-Host "    UP: $url"
}

Write-Host "==> 2. Checking OpenAPI /v3/api-docs and Swagger UI endpoints..."
foreach ($port in 8081..8084) {
    $docUrl = "http://127.0.0.1:$port/v3/api-docs"
    $doc = Invoke-RestMethod -Uri $docUrl -Method Get -TimeoutSec 10
    if (-not $doc.openapi) {
        throw "OpenAPI spec missing openapi version at $docUrl"
    }
    Write-Host "    OK: $docUrl ($($doc.info.title))"

    $swaggerUrl = "http://127.0.0.1:$port/swagger-ui/index.html"
    $swaggerResp = Invoke-WebRequest -Uri $swaggerUrl -Method Get -TimeoutSec 10 -UseBasicParsing
    if ($swaggerResp.StatusCode -ne 200 -or -not ($swaggerResp.Content -match "swagger")) {
        throw "Swagger UI check failed at $swaggerUrl (status=$($swaggerResp.StatusCode))"
    }
    Write-Host "    OK: $swaggerUrl (HTTP 200)"
}

Write-Host "==> 3. Registering & logging in smoke-test user..."
$suffix = [Guid]::NewGuid().ToString("N").Substring(0, 8)
$email = "smoke-$suffix@payflow.dev"
$password = "SmokeTest!2027"
$regBody = @{ email = $email; password = $password; fullName = "Smoke Tester" } | ConvertTo-Json
$reg = Invoke-RestMethod -Uri "$Gateway/api/v1/auth/register" -Method Post -ContentType "application/json" -Body $regBody
if (-not $reg.user.id) {
    throw "Registration did not return user.id"
}
$loginBody = @{ email = $email; password = $password } | ConvertTo-Json
$login = Invoke-RestMethod -Uri "$Gateway/api/v1/auth/login" -Method Post -ContentType "application/json" -Body $loginBody
$token = $login.accessToken
if (-not $token) {
    throw "Login did not return accessToken"
}
Write-Host "    Logged in: $email"

Write-Host "==> 4. Verifying authenticated account read returns >= 1 provisioned wallet..."
$headers = @{ Authorization = "Bearer $token" }
$accounts = @(Invoke-RestMethod -Uri "$Gateway/api/v1/accounts" -Method Get -Headers $headers)
if ($accounts.Count -lt 1) {
    throw "Expected at least 1 provisioned wallet account for newly registered user, got $($accounts.Count)"
}
Write-Host "    Accounts returned: $($accounts.Count)"

Write-Host "==> 5. Verifying unauthenticated reconciliation returns 401..."
try {
    Invoke-RestMethod -Uri "$Gateway/api/v1/admin/reconciliation/run" -Method Get | Out-Null
    throw "Expected 401 on unauthenticated reconciliation call"
} catch {
    if (-not $_.Exception.Response) { throw }
    $code = [int]$_.Exception.Response.StatusCode
    if ($code -ne 401) {
        throw "Expected HTTP 401 on unauthenticated reconciliation call but got $code"
    }
    Write-Host "    Correctly rejected with HTTP 401"
}

Write-Host "==> 6. Verifying authenticated USER reconciliation routes to wallet-ledger-service and returns 403..."
try {
    Invoke-RestMethod -Uri "$Gateway/api/v1/admin/reconciliation/run" -Method Get -Headers $headers | Out-Null
    throw "Expected 403 on USER reconciliation call"
} catch {
    if (-not $_.Exception.Response) { throw }
    $code = [int]$_.Exception.Response.StatusCode
    if ($code -ne 403) {
        throw "Expected HTTP 403 on USER reconciliation call (proving gateway routes to wallet-ledger-service) but got $code"
    }
    Write-Host "    Correctly rejected with HTTP 403"
}

Write-Host "ALL SMOKE CHECKS PASSED."
