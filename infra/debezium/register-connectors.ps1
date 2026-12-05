param(
    [string]$ConnectUrl = "http://localhost:8086"
)

$connectors = @(
    "wallet-outbox-connector.json",
    "auction-outbox-connector.json",
    "auction-cdc-connector.json"
)

foreach ($file in $connectors) {
    $path = Join-Path $PSScriptRoot $file
    $json = Get-Content -Raw -Path $path | ConvertFrom-Json
    $name = $json.name
    $configBody = $json.config | ConvertTo-Json -Depth 10
    Write-Host "Registering Debezium connector $name at $ConnectUrl..."
    Invoke-RestMethod -Method Put -Uri "$ConnectUrl/connectors/$name/config" `
        -ContentType "application/json" -Body $configBody | Out-Null
}
Write-Host "All Debezium connectors registered."
