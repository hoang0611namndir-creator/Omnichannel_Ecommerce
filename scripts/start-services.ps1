# =====================================================================
# Bật hạ tầng Docker + 6 service Spring Boot (chạy từ file jar đã build).
#   .\scripts\start-services.ps1            # bật tất cả
#   .\scripts\start-services.ps1 -Build     # build lại trước khi bật
#   .\scripts\start-services.ps1 -Stop      # tắt 6 service (hạ tầng Docker vẫn chạy)
# Biến môi trường bí mật (JWT_SECRET, MINIO_*, MOCK_WEBHOOK_SECRET) đọc từ .env — không ghi vào script.
# Log của từng service: thư mục logs\ ở gốc dự án.
# =====================================================================
param([switch]$Build, [switch]$Stop)

$Root = Split-Path -Parent $PSScriptRoot
Set-Location $Root
$Services = "gateway", "identity-service", "catalog-service", "order-inventory-service", "payment-service", "notification-service"

function Stop-OmniServices {
    Get-CimInstance Win32_Process -Filter "Name='java.exe'" |
        Where-Object { $_.CommandLine -match 'services\\.*\\target\\.*-0\.1\.0\.jar' } |
        ForEach-Object { Stop-Process -Id $_.ProcessId -Force; Write-Host "Đã tắt pid $($_.ProcessId)" }
}

if ($Stop) { Stop-OmniServices; return }

# 1. Docker
docker info *> $null
if ($LASTEXITCODE -ne 0) { Write-Host "Docker Desktop chưa chạy — hãy mở Docker Desktop rồi chạy lại." -ForegroundColor Red; return }
docker compose -f docker-compose.infra.yml up -d
if ($LASTEXITCODE -ne 0) { return }

# 2. Build (tùy chọn)
if ($Build) {
    .\mvnw.cmd -q -B clean package -DskipTests
    if ($LASTEXITCODE -ne 0) { Write-Host "Build lỗi" -ForegroundColor Red; return }
}

# 3. Nạp biến bí mật từ .env (chỉ các biến cần khi chạy ngoài Docker)
foreach ($k in "JWT_SECRET", "MINIO_ROOT_USER", "MINIO_ROOT_PASSWORD", "MOCK_WEBHOOK_SECRET", "MAIL_FROM",
               "PAYMENT_PROVIDER", "VNPAY_TMN_CODE", "VNPAY_HASH_SECRET", "VNPAY_PAY_URL", "VNPAY_API_URL",
               "VNPAY_RETURN_URL", "JWT_ACCESS_TTL", "JWT_REFRESH_TTL") {
    $line = Get-Content .env | Where-Object { $_ -match "^$k=" } | Select-Object -First 1
    if ($line) { Set-Item "env:$k" $line.Substring($k.Length + 1).Trim() }
}

# 4. Bật service (tắt bản cũ nếu còn chạy)
Stop-OmniServices
New-Item -ItemType Directory -Force logs | Out-Null
foreach ($s in $Services) {
    $jar = "services\$s\target\$s-0.1.0.jar"
    if (-not (Test-Path $jar)) { Write-Host "Chưa có $jar — chạy lại với -Build" -ForegroundColor Red; return }
    Start-Process java -ArgumentList "-Xmx320m", "-jar", $jar `
        -RedirectStandardOutput "logs\$s.log" -RedirectStandardError "logs\$s.err" -WindowStyle Hidden
}

# 5. Chờ health = UP
$ports = 8080..8085
Write-Host "Đang chờ 6 service khởi động..."
for ($i = 0; $i -lt 60; $i++) {
    Start-Sleep 3
    $up = @($ports | Where-Object { try { (Invoke-RestMethod "http://localhost:$_/actuator/health" -TimeoutSec 2).status -eq "UP" } catch { $false } })
    if ($up.Count -eq 6) { break }
}
foreach ($p in $ports) {
    try { Write-Host "$p : $((Invoke-RestMethod "http://localhost:$p/actuator/health" -TimeoutSec 2).status)" -ForegroundColor Green }
    catch { Write-Host "$p : DOWN (xem logs\)" -ForegroundColor Red }
}
Write-Host "Gateway: http://localhost:8080/api/v1  |  RabbitMQ: http://localhost:15672  |  MailHog: http://localhost:8025"
