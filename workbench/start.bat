@echo off
chcp 65001 >nul
setlocal
cd /d "%~dp0"
set "PYTHONUTF8=1"
set "PY="
if defined NB_PYTHON if exist "%NB_PYTHON%" set "PY=%NB_PYTHON%"
if not defined PY (
  where py >nul 2>nul
  if not errorlevel 1 set "PY=py -3"
)
if not defined PY (
  where python >nul 2>nul
  if not errorlevel 1 set "PY=python"
)
if not defined PY (
  echo 未找到 Python 3.8+。请安装 Python，或设置 NB_PYTHON 指向 python.exe。
  pause
  exit /b 1
)
%PY% "%~dp0server.py" --open %*
if errorlevel 1 pause
endlocal
