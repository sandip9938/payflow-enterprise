<#
.SYNOPSIS
    End-to-end smoke test against a running PayFlow Enterprise Docker Compose stack.
.DESCRIPTION
    Verifies health probes, OpenAPI docs endpoints, auth registration/login,
    account listing, and unauthenticated rejection on protected endpoints.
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
    "http://127.0.0.1:8084/actuator/health"
)
foreach ($url in $healthUrls) {
    $res = Invoke-RestMethod -Uri $url -Method Get -TimeoutSec 10
    if ($res.status -ne "UP") {
        throw "Health check failed for $url (status=$($res.status))"
    }
    Write-Host "    UP: $url"
}

Write-Host "==> 2. Checking OpenAPI /v3/api-docs endpoints..."
foreach ($port in 8081..8084) {
    $docUrl = "http://127.0.0.1:$port/v3/api-docs"
    $doc = Invoke-RestMethod -Uri $docUrl -Method Get -TimeoutSec 10
    if (-not $doc.openapi) {
        throw "OpenAPI spec missing openapi version at $docUrl"
    }
    Write-Host "    OK: $docUrl ($($doc.info.title))"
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

Write-Host "==> 4. Verifying authenticated account read..."
$headers = @{ Authorization = "Bearer $token" }
$accounts = Invoke-RestMethod -Uri "$Gateway/api/v1/accounts" -Method Get -Headers $headers
Write-Host "    Accounts returned: $($accounts.Count)"

Write-Host "==> 5. Verifying unauthenticated admin endpoint returns 401..."
try {
    Invoke-RestMethod -Uri "$Gateway/api/v1/admin/reconciliation/run" -Method Get | Out-Null
    throw "Expected 401 on unauthenticated reconciliation call"
} catch {
    $code = $_.Exception.Response.StatusCode.value__
    if ($code -ne 401) {
        throw "Expected HTTP 401 but got $code"
    }
    Write-Host "    Correctly rejected with HTTP 401"
}

Write-Host "ALL SMOKE CHECKS PASSED."
