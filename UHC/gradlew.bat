@echo off
setlocal
set GRADLE_VERSION=9.1.0
if "%GRADLE_USER_HOME%"=="" set GRADLE_USER_HOME=%USERPROFILE%\.gradle
set DIST=%GRADLE_USER_HOME%\uhc-wrapper\gradle-%GRADLE_VERSION%
if not exist "%DIST%\bin\gradle.bat" (
  if not exist "%GRADLE_USER_HOME%\uhc-wrapper" mkdir "%GRADLE_USER_HOME%\uhc-wrapper"
  powershell -NoProfile -ExecutionPolicy Bypass -Command "$ProgressPreference='SilentlyContinue'; Invoke-WebRequest 'https://services.gradle.org/distributions/gradle-%GRADLE_VERSION%-bin.zip' -OutFile '%GRADLE_USER_HOME%\uhc-wrapper\gradle.zip'; Expand-Archive -Force '%GRADLE_USER_HOME%\uhc-wrapper\gradle.zip' '%GRADLE_USER_HOME%\uhc-wrapper'"
)
call "%DIST%\bin\gradle.bat" %*
