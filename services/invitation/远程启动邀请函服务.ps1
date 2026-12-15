param(
    [string]$AllowedOrigins = "https://conference.example.com",
    [int]$Port = 8766,
    [string]$Database = "invitation.sqlite3"
)
$ErrorActionPreference = "Stop"
Set-Location $PSScriptRoot

if (-not (Test-Path ".venv\Scripts\python.exe")) {
    Write-Host "请先双击“启动邀请函生成器.bat”完成运行环境安装。" -ForegroundColor Yellow
    Read-Host "按回车退出"
    exit 1
}

$publicKey = Read-Host "请输入公开接口密钥 X-Invitation-Key"
$adminKey = Read-Host "请输入管理员密钥 X-Admin-Key"
if ([string]::IsNullOrWhiteSpace($publicKey) -or [string]::IsNullOrWhiteSpace($adminKey)) {
    throw "远程启动必须配置公开接口密钥和管理员密钥。"
}

$env:INVITATION_PUBLIC_API_KEY = $publicKey
$env:INVITATION_ADMIN_API_KEY = $adminKey
$env:INVITATION_ALLOWED_ORIGINS = $AllowedOrigins
$env:INVITATION_RATE_LIMIT = "30"
$env:PYTHONUTF8 = "1"

Write-Host "邀请函服务将监听 0.0.0.0:$Port" -ForegroundColor Green
Write-Host "允许的前端来源：$AllowedOrigins"
Write-Host "请通过 HTTPS 反向代理访问，不要直接暴露无加密的端口。"
& ".venv\Scripts\python.exe" app.py --host 0.0.0.0 --port $Port --db $Database
