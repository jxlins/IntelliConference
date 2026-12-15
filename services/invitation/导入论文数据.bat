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

set "CSV_FILE=%~1"
if "%CSV_FILE%"=="" set /p "CSV_FILE=请输入CSV文件完整路径："
if not exist "%CSV_FILE%" (
  echo 找不到文件：%CSV_FILE%
  pause
  exit /b 1
)

".venv\Scripts\python.exe" manage_data.py --db invitation.sqlite3 import-papers "%CSV_FILE%"
pause
