@echo off
rem Local demo: MySQL + build + server with demo data. Needs Docker, Java 21 and Node 22+.
cd /d "%~dp0"
docker compose up -d --wait || goto fail
if not exist node_modules call npm ci || goto fail
call npm run build || goto fail
cd server
call .\mvnw.cmd -q package -DskipTests || goto fail
set SEED=true
set STORAGE_DIR=../data
echo Member app: http://localhost:8180    Admin: http://localhost:8181    Stop: Ctrl+C
java -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -jar target/heartlink-server.jar && exit /b 0
:fail
echo Start failed. See the message above.
pause
exit /b 1
