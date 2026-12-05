@echo off
setlocal EnableExtensions

set "SCRIPT_DIR=%~dp0"
if "%SCRIPT_DIR:~-1%"=="\" set "SCRIPT_DIR=%SCRIPT_DIR:~0,-1%"
for %%I in ("%SCRIPT_DIR%\..") do set "PARENT_DIR=%%~fI"

set "REPO_DIR="
if exist "%SCRIPT_DIR%\bridge\scripts\tunnelLauncher.js" set "REPO_DIR=%SCRIPT_DIR%"
if not defined REPO_DIR if defined SELLER_SHIELD_DIR if exist "%SELLER_SHIELD_DIR%\bridge\scripts\tunnelLauncher.js" set "REPO_DIR=%SELLER_SHIELD_DIR%"
if not defined REPO_DIR if exist "%PARENT_DIR%\bridge\scripts\tunnelLauncher.js" set "REPO_DIR=%PARENT_DIR%"
if not defined REPO_DIR if exist "%USERPROFILE%\Projects\Seller-Shield\bridge\scripts\tunnelLauncher.js" set "REPO_DIR=%USERPROFILE%\Projects\Seller-Shield"
if not defined REPO_DIR if exist "%USERPROFILE%\Seller-Shield\bridge\scripts\tunnelLauncher.js" set "REPO_DIR=%USERPROFILE%\Seller-Shield"

if not defined REPO_DIR goto :missing_repo

where node >nul 2>&1
if errorlevel 1 goto :missing_node

node "%REPO_DIR%\bridge\scripts\tunnelLauncher.js" %*
set "EXIT_CODE=%ERRORLEVEL%"
if not "%EXIT_CODE%"=="0" goto :maybe_pause
exit /b 0

:missing_repo
echo ERROR: Could not locate Seller-Shield repository ^(bridge\scripts\tunnelLauncher.js not found^). 1>&2
echo Run this script from the Seller-Shield folder or set SELLER_SHIELD_DIR=C:\path\to\Seller-Shield. 1>&2
set "EXIT_CODE=1"
goto :maybe_pause

:missing_node
echo ERROR: 'node' ^(Node.js 20+^) is not installed or not on PATH. 1>&2
echo Install Node.js 20+ with: winget install OpenJS.NodeJS.LTS 1>&2
echo Or download from: https://nodejs.org/ 1>&2
set "EXIT_CODE=1"
goto :maybe_pause

:maybe_pause
setlocal EnableDelayedExpansion
set "RAW_CMD=!cmdcmdline!"
set "STRIPPED_CMD=!RAW_CMD:"=!"
if /i not "!STRIPPED_CMD:/c =!"=="!STRIPPED_CMD!" if /i not "!STRIPPED_CMD:%~nx0=!"=="!STRIPPED_CMD!" pause
endlocal
exit /b %EXIT_CODE%
