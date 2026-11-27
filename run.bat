@echo off
cd /d "%~dp0"
javac -encoding UTF-8 -d out BloodBankServer.java Database.java
if errorlevel 1 goto end
java -cp "out;lib/*" BloodBankServer
:end
pause
