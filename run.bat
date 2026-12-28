@echo off
setlocal EnableExtensions EnableDelayedExpansion
cd /d "%~dp0"
title Serein

rem Double-click to build Serein and put it on your phone over Wi-Fi.
rem It finds the phone by itself; the first time, it walks you through pairing.
rem Phones only: emulators are ignored.

set "PKG=com.serein.stats"
set "ACTIVITY=%PKG%/.ui.MainActivity"
set "APK=app\build\outputs\apk\debug\app-debug.apk"
set "DEVFILE=%~dp0.last-device.txt"
if not defined ANDROID_HOME if defined ANDROID_SDK_ROOT set "ANDROID_HOME=%ANDROID_SDK_ROOT%"
if not defined ANDROID_HOME set "ANDROID_HOME=%LOCALAPPDATA%\Android\Sdk"
set "PATH=%ANDROID_HOME%\platform-tools;%PATH%"
rem This adb backend finds phones with Wireless debugging on by itself (no IP:port typing).
set "ADB_MDNS_OPENSCREEN=1"

where adb >nul 2>nul
if errorlevel 1 (
    echo adb not found in %ANDROID_HOME%\platform-tools.
    echo Run setup.bat once first: it checks Java and the Android SDK.
    pause
    exit /b 1
)
adb start-server >nul 2>nul

call :deploy

:menu
echo.
echo ============================= Serein =============================
call :findphone
if defined PHONE (echo   Phone: !PHONE!) else (echo   Phone: not connected)
echo.
echo   1  Build and install again
echo   2  Connect phone over Wi-Fi (finds it by itself)
echo   3  Pair this laptop with the phone (first time only)
echo   4  Live logs (Serein only)
echo   0  Exit
echo.
set "CHOICE="
set /p "CHOICE=Choose: "
echo.
if "!CHOICE!"=="1" call :deploy
if "!CHOICE!"=="2" call :connect
if "!CHOICE!"=="3" call :pair
if "!CHOICE!"=="4" call :logs
if "!CHOICE!"=="0" exit /b 0
goto :menu


rem ------------------------------------------------------------------ deploy

:deploy
call :connect
if not defined PHONE (
    echo.
    set "ANSWER="
    set /p "ANSWER=Is this laptop new to the phone? Type Y to pair it now, or Enter for the menu: "
    if /i "!ANSWER!"=="Y" call :pair
)
if not defined PHONE exit /b 1
echo.
echo Building the latest code ...
call gradlew.bat assembleDebug
if errorlevel 1 (
    echo Build failed, see above.
    exit /b 1
)
rem The phone may have slept and dropped off the Wi-Fi during the build.
call :findphone
if not defined PHONE call :connect
if not defined PHONE exit /b 1
echo.
echo Installing on !PHONE! ...
adb -s !PHONE! install -r "%APK%"
if errorlevel 1 (
    echo.
    echo Install failed. "UPDATE_INCOMPATIBLE" means the Serein on the phone is signed with a
    echo different key, for example a release from GitHub. Only uninstalling it fixes that, and
    echo that deletes the history Serein has saved on the phone, so this script never does it.
    exit /b 1
)
adb -s !PHONE! shell am start -n %ACTIVITY% >nul
echo Done. Serein is open on your phone.
exit /b 0


rem ------------------------------------------------------------------ phone

rem Sets PHONE to the connected phone (the last one listed, if there are several), or clears it.
:findphone
set "PHONE="
for /f "skip=1 tokens=1,2" %%a in ('adb devices') do (
    set "S=%%a"
    if "%%b"=="device" if not "!S:~0,9!"=="emulator-" set "PHONE=%%a"
)
exit /b 0

:connect
call :findphone
if defined PHONE (
    echo Phone connected: !PHONE!
    exit /b 0
)
echo Looking for your phone on the Wi-Fi ...
echo Phone: Developer options ^> Wireless debugging must be ON, same Wi-Fi as this laptop.
for /l %%t in (1,1,6) do if not defined PHONE call :discover
if not defined PHONE if exist "%DEVFILE%" (
    set "LAST="
    set /p LAST=<"%DEVFILE%"
    if defined LAST (
        echo Not found automatically. Trying the last address !LAST! ...
        adb connect !LAST! >nul 2>nul
        call :findphone
    )
)
if defined PHONE (
    echo Phone connected: !PHONE!
    exit /b 0
)
echo.
echo Couldn't find the phone. Check:
echo   - Wireless debugging is ON and the phone is unlocked.
echo   - Phone and laptop are on the same Wi-Fi, not a guest network.
echo   - This laptop is paired with the phone: once, with "Pair" in the menu.
echo.
set "MANUAL="
set /p "MANUAL=Or type the IP:port shown under Wireless debugging (Enter to skip): "
if not defined MANUAL exit /b 1
adb connect !MANUAL!
call :findphone
if defined PHONE (
    >"%DEVFILE%" echo !MANUAL!
    echo Phone connected.
    exit /b 0
)
echo Still not connected.
exit /b 1

rem One look for phones announcing Wireless debugging; connects to the first that answers.
:discover
for /f "tokens=1,2,3" %%a in ('adb mdns services 2^>nul ^| findstr _adb-tls-connect') do if not defined PHONE call :tryaddress %%c
if not defined PHONE timeout /t 2 /nobreak >nul
exit /b 0

:tryaddress
adb connect %1 >nul 2>nul
call :findphone
if defined PHONE >"%DEVFILE%" echo %1
exit /b 0

:pair
echo On the phone: Developer options ^> Wireless debugging ^> "Pair device with pairing code".
echo Keep that dialog open.
echo.
echo Looking for the pairing dialog on the Wi-Fi ...
set "PADDR="
for /l %%t in (1,1,6) do if not defined PADDR call :findpairing
if defined PADDR (
    echo Found it at !PADDR!.
) else (
    set /p "PADDR=Not found. Type the IP:port shown in the pairing dialog: "
)
if not defined PADDR exit /b 1
set "PCODE="
set /p "PCODE=Type the 6-digit code from the dialog: "
if not defined PCODE exit /b 1
adb pair !PADDR! !PCODE!
if errorlevel 1 (
    echo Pairing failed. Open the dialog again for a fresh code and retry.
    exit /b 1
)
echo Paired. Connecting ...
timeout /t 2 /nobreak >nul
call :connect
exit /b %errorlevel%


:findpairing
for /f "tokens=1,2,3" %%a in ('adb mdns services 2^>nul ^| findstr _adb-tls-pairing') do if not defined PADDR set "PADDR=%%c"
if not defined PADDR timeout /t 2 /nobreak >nul
exit /b 0


rem ------------------------------------------------------------------ logs

:logs
call :findphone
if not defined PHONE (
    echo No phone connected. Use option 2 first.
    exit /b 1
)
set "APPPID="
for /f %%p in ('adb -s !PHONE! shell pidof %PKG% 2^>nul') do set "APPPID=%%p"
if not defined APPPID (
    echo Starting Serein ...
    adb -s !PHONE! shell am start -n %ACTIVITY% >nul
    timeout /t 3 /nobreak >nul
    for /f %%p in ('adb -s !PHONE! shell pidof %PKG% 2^>nul') do set "APPPID=%%p"
)
if not defined APPPID (
    echo Serein isn't running on the phone.
    exit /b 1
)
echo Serein logs. Press Ctrl+C to stop (answer N to come back to the menu).
echo If Serein restarts, pick this option again to follow the new process.
echo.
adb -s !PHONE! logcat -v color --pid=!APPPID!
exit /b 0
