@echo off
chcp 65001 >nul
cd /d "%~dp0"

where node >nul 2>nul
if errorlevel 1 (
  echo [!] 没有找到 Node.js，请先安装 Node 18 或更高版本：https://nodejs.org
  pause
  exit /b 1
)

if not exist config.json (
  if exist config.example.json copy config.example.json config.json >nul
)

echo 正在启动 简·音乐 …
start "" http://127.0.0.1:9123
node server.js
pause