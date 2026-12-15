@echo off
chcp 65001 >nul
setlocal
cd /d "%~dp0"
set "PYTHONUTF8=1"

if not exist ".venv\Scripts\python.exe" (
  echo 请先运行“启动邀请函生成器.bat”完成环境安装。
  pause
  exit /b 1
)

".venv\Scripts\python.exe" manage_data.py --db invitation.sqlite3 list
pause
