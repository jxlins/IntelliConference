@echo off
chcp 65001 >nul
setlocal
cd /d "%~dp0"
set "PYTHONUTF8=1"

if exist ".venv\Scripts\python.exe" goto install_deps

echo 正在创建运行环境，首次运行需要几分钟...
where py >nul 2>nul
if not errorlevel 1 goto use_py_launcher
where python >nul 2>nul
if errorlevel 1 goto no_python
python -m venv .venv
goto venv_created

:use_py_launcher
py -3 -m venv .venv

:venv_created
if not exist ".venv\Scripts\python.exe" goto setup_failed

:install_deps
if exist ".venv\.deps-ready" goto run_app
echo 正在安装运行组件，请保持网络连接...
".venv\Scripts\python.exe" -m pip install --disable-pip-version-check -r requirements.txt
if not %errorlevel%==0 goto setup_failed
type nul > ".venv\.deps-ready"

:run_app
echo.
echo 邀请函生成器将在浏览器中打开。
echo 请保持此窗口运行；需要停止时按 Ctrl+C 或关闭窗口。
echo.
".venv\Scripts\python.exe" app.py --demo --db invitation.sqlite3 --open-browser
if not %errorlevel%==0 pause
exit /b

:no_python
echo 未检测到 Python。请先安装 Python 3.10 或更高版本，并勾选 Add Python to PATH。
pause
exit /b 1

:setup_failed
echo 运行环境创建失败，请检查网络、Python版本和磁盘空间。
pause
exit /b 1
