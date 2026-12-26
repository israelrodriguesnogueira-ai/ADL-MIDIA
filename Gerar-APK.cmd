@echo off
setlocal
cd /d "%~dp0"
if not defined JAVA_HOME if exist "%ProgramFiles%\Android\Android Studio\jbr\bin\java.exe" set "JAVA_HOME=%ProgramFiles%\Android\Android Studio\jbr"
if not defined ANDROID_HOME set "ANDROID_HOME=%LOCALAPPDATA%\Android\Sdk"
if not exist "%JAVA_HOME%\bin\java.exe" goto missing
if not exist "%ANDROID_HOME%\platforms\android-35\android.jar" goto missing
set "BASE=%LOCALAPPDATA%\AION-Build"
if not exist "%BASE%" mkdir "%BASE%"
if errorlevel 1 goto failed
if not exist "%BASE%\gradle-8.11.1\bin\gradle.bat" (
powershell.exe -NoProfile -Command "$ErrorActionPreference='Stop'; $url='https://services.gradle.org/distributions/gradle-8.11.1-bin.zip'; $file=Join-Path $env:BASE 'gradle.zip'; $hash=(Invoke-RestMethod ($url+'.sha256')).Trim(); Invoke-WebRequest -UseBasicParsing $url -OutFile $file; if((Get-FileHash -Algorithm SHA256 $file).Hash -ne $hash){throw 'Falha de integridade'}; Expand-Archive -Path $file -DestinationPath $env:BASE -Force"
if errorlevel 1 goto failed
)
call "%BASE%\gradle-8.11.1\bin\gradle.bat" --no-daemon :app:assembleDebug
if errorlevel 1 goto failed
copy /Y "app\build\outputs\apk\debug\app-debug.apk" "AION.apk"
if errorlevel 1 goto failed
echo AION.apk gerado nesta pasta.
pause
exit /b 0
:missing
echo Instale Android Studio com SDK 35 antes de executar este arquivo.
:failed
echo APK nao gerado. Confira a mensagem acima.
pause
exit /b 1
