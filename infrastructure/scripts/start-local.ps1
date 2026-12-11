# Lightweight Local Startup Script (No Docker)
# Usage: .\infrastructure\scripts\start-local.ps1

$ErrorActionPreference = "Stop"
$env:JAVA_TOOL_OPTIONS = "-Xms128m -Xmx512m"

Write-Host "Starting LiveOps Backend on http://localhost:8080 (lightweight H2 PostgreSQL-mode)..."
Start-Process powershell -ArgumentList "-NoExit", "-Command", "cd D:\liveops\backend; .\mvnw.cmd spring-boot:run -o"

Write-Host "Starting LiveOps Frontend on http://127.0.0.1:5173..."
Start-Process powershell -ArgumentList "-NoExit", "-Command", "cd D:\liveops\frontend; npm run dev -- --host 127.0.0.1"
