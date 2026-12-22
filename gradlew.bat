@echo off
setlocal
set GRADLE_VERSION=8.13
set BASE_DIR=%USERPROFILE%\.gradle\f-album-bootstrap
set GRADLE_HOME=%BASE_DIR%\gradle-%GRADLE_VERSION%
set ZIP_FILE=%BASE_DIR%\gradle-%GRADLE_VERSION%-bin.zip

if not exist "%GRADLE_HOME%\bin\gradle.bat" (
    if not exist "%BASE_DIR%" mkdir "%BASE_DIR%"
    echo Downloading Gradle %GRADLE_VERSION%...
    powershell -NoProfile -ExecutionPolicy Bypass -Command "$ProgressPreference='SilentlyContinue'; Invoke-WebRequest 'https://services.gradle.org/distributions/gradle-%GRADLE_VERSION%-bin.zip' -OutFile '%ZIP_FILE%'"
    if errorlevel 1 exit /b 1
    tar -xf "%ZIP_FILE%" -C "%BASE_DIR%"
    if errorlevel 1 exit /b 1
    del "%ZIP_FILE%"
)

call "%GRADLE_HOME%\bin\gradle.bat" %*
endlocal
