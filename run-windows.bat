@echo off
setlocal EnableExtensions EnableDelayedExpansion
cd /d "%~dp0"
title Serein for Windows

rem Double-click to build Serein for this computer, install it and open it.
rem Run it again to update: the history in %LOCALAPPDATA%\Serein is never touched.

set "APP=%LOCALAPPDATA%\Programs\Serein"
set "BUILT=desktop\build\compose\binaries\main\app\Serein"
set "LINK=%APPDATA%\Microsoft\Windows\Start Menu\Programs\Serein.lnk"

rem Building the program needs a full JDK 17, with jpackage in it.
call :findjdk
if not defined JDK (
    echo Serein needs JDK 17 to build. Install it with this, then run this file again:
    echo   winget install EclipseAdoptium.Temurin.17.JDK
    pause
    exit /b 1
)
set "JAVA_HOME=!JDK!"
echo Using the JDK in !JDK!

echo Building Serein ...
call "%~dp0gradlew.bat" -p desktop test createDistributable
if errorlevel 1 (
    echo.
    echo Build failed, see above. The installed Serein was left as it is.
    pause
    exit /b 1
)

rem Serein works without this. It only adds the time per website.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0desktop\browser\build.ps1" -Out "%~dp0%BUILT%" -Driftlog "%~dp0..\Driftlog"
if errorlevel 1 echo Couldn't build the part that shows websites. The rest of Serein isn't affected.

if exist "%APP%\Serein.exe" (
    echo Closing the Serein that's running ...
    start "" /wait "%APP%\Serein.exe" --quit
    ping -n 5 127.0.0.1 >nul
)
rem Browsers keep this one open. Driftlog starts it again by itself.
taskkill /f /im SereinBrowser.exe >nul 2>nul
echo Installing to %APP% ...
robocopy "%BUILT%" "%APP%" /MIR /R:5 /W:2 /NFL /NDL /NJH /NJS /NP >nul
if errorlevel 8 (
    echo.
    echo Couldn't replace the old version. Quit Serein from its icon by the clock and run this again.
    pause
    exit /b 1
)
powershell -NoProfile -Command "$s=(New-Object -ComObject WScript.Shell).CreateShortcut($env:LINK); $s.TargetPath=$env:APP+'\Serein.exe'; $s.Save()"
if exist "%APP%\com.serein.stats.json" for %%b in ("Google\Chrome" "Microsoft\Edge" "BraveSoftware\Brave-Browser") do (
    reg add "HKCU\Software\%%~b\NativeMessagingHosts\com.serein.stats" /ve /d "%APP%\com.serein.stats.json" /f >nul
)

start "" "%APP%\Serein.exe"
echo.
echo Done. Serein is open, and records from its icon by the clock.
echo Closing its window doesn't stop it. It's in the Start menu too.
pause
exit /b 0


rem Sets JDK to JAVA_HOME, or else to the first JDK found in the usual places.
:findjdk
set "JDK="
if defined JAVA_HOME call :tryjdk "%JAVA_HOME%"
for /f "delims=" %%j in ('where javac 2^>nul') do if not defined JDK call :tryjdk "%%~dpj.."
for %%r in ("%ProgramFiles%\Eclipse Adoptium" "%ProgramFiles%\Java" "%ProgramFiles%\Microsoft" "%ProgramFiles%\Zulu" "%ProgramFiles%\Amazon Corretto" "%USERPROFILE%\.jdks") do (
    if exist "%%~r" for /d %%d in ("%%~r\*") do if not defined JDK call :tryjdk "%%~fd"
)
exit /b 0

rem The Gradle in this project runs on JDK 17 to 20. A JDK without jpackage can't make a program.
:tryjdk
if not exist "%~f1\bin\jpackage.exe" exit /b 0
if not exist "%~f1\release" exit /b 0
findstr /r /c:"JAVA_VERSION=.1[789]" /c:"JAVA_VERSION=.20" "%~f1\release" >nul || exit /b 0
set "JDK=%~f1"
exit /b 0
