@echo off
where py >nul 2>&1
if errorlevel 1 (
    python "%~dp0FauxIQ.py" %*
) else (
    py -3 "%~dp0FauxIQ.py" %*
)
if errorlevel 1 pause
