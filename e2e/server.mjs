// 用打包好的程序启动一套独立的服务：单独的端口、单独的数据库（heartlink_e2e，每次重建）、临时的照片目录，不影响平时的演示数据。
import { execFileSync, spawn } from 'node:child_process';
import { existsSync, mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { sleep } from './browser.mjs';

const ROOT = path.join(import.meta.dirname, '..'), JAR = path.join(ROOT, 'server/target/heartlink-server.jar'), DB = 'heartlink_e2e';
const mysql = (sql, db = []) => execFileSync('docker', ['exec', '-e', 'MYSQL_PWD=heartlink_dev', 'heartlink-mysql', 'mysql', '-uroot', '-N', '--default-character-set=utf8mb4', ...db, '-e', sql], { encoding: 'utf8' }).trim();

/** 启动完成、演示数据写好以后返回。 */
export async function start(port = 8280, env = {}) {
  if (!existsSync(JAR)) throw new Error('没有找到打包好的程序，请先在 server 目录运行 .\\mvnw.cmd package -DskipTests');
  if (!existsSync(path.join(ROOT, 'web/dist/index.html'))) throw new Error('没有找到前端文件，请先运行 npm run build');
  mysql(`drop database if exists ${DB}`);
  const dir = mkdtempSync(path.join(tmpdir(), 'heartlink-data-')), web = `http://localhost:${port}`, admin = `http://localhost:${port + 1}`;
  const proc = spawn('java', ['-Dfile.encoding=UTF-8', '-Dstdout.encoding=UTF-8', '-XX:TieredStopAtLevel=1', '-jar', JAR], {
    cwd: path.join(ROOT, 'server'), stdio: ['ignore', 'pipe', 'pipe'],
    env: { ...process.env, SEED: 'true', PORT: String(port), ADMIN_PORT: String(port + 1), BASE_URL: web, ADMIN_URL: admin, STORAGE_DIR: dir, SEO_INDEX: 'true', RATE_LIMIT: '6000',
      DB_URL: `jdbc:mysql://127.0.0.1:3390/${DB}?createDatabaseIfNotExist=true&characterEncoding=UTF-8&connectionTimeZone=Asia/Tokyo&forceConnectionTimeZoneToSession=true&allowPublicKeyRetrieval=true&useSSL=false`, ...env },
  });
  let log = '', ended = false;
  proc.stdout.on('data', (d) => { log += d; });
  proc.stderr.on('data', (d) => { log += d; });
  proc.on('exit', () => { ended = true; });
  const stop = async () => { if (!ended) proc.kill(); for (let i = 0; i < 50 && !ended; i++) await sleep(100); rmSync(dir, { recursive: true, force: true }); };
  for (const end = Date.now() + 180_000; ;) {
    if (ended || Date.now() > end) { await stop(); throw new Error('服务没有启动：\n' + log.slice(-3000)); }
    try { if ((await fetch(web + '/api/health')).ok) break; } catch { /* 还没好 */ }
    await sleep(300);
  }
  return { web, admin, stop, log: () => log, sql: (q) => mysql(q, [DB]), errors: () => log.split('\n').filter((l) => / ERROR /.test(l)) };
}
