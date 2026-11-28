import fs from 'node:fs';
import path from 'node:path';
import { createRelayServer } from './server.js';

function loadDotEnv(envFile = path.resolve(process.cwd(), '.env')) {
  if (!fs.existsSync(envFile)) return;
  const lines = fs.readFileSync(envFile, 'utf8').split(/\r?\n/);
  for (const line of lines) {
    const trimmed = line.trim();
    if (!trimmed || trimmed.startsWith('#')) continue;
    const eq = trimmed.indexOf('=');
    if (eq <= 0) continue;
    const key = trimmed.slice(0, eq).trim();
    let val = trimmed.slice(eq + 1).trim();
    if ((val.startsWith('"') && val.endsWith('"')) || (val.startsWith("'") && val.endsWith("'"))) {
      val = val.slice(1, -1);
    }
    if (process.env[key] === undefined) {
      process.env[key] = val;
    }
  }
}

async function main() {
  loadDotEnv();
  const relay = createRelayServer();
  const { host, port } = await relay.start();
  console.log('============================================================');
  console.log('  Antigravity Remote Relay Server');
  console.log('============================================================');
  console.log(`  Listen     : http://${host}:${port}`);
  console.log(`  Public URL : ${relay.publicUrl}`);
  console.log(`  Google SSO : ${process.env.GOOGLE_CLIENT_ID ? 'enabled' : 'disabled (set GOOGLE_CLIENT_ID & GOOGLE_CLIENT_SECRET in .env)'}`);
  console.log('============================================================');

  const shutdown = async () => {
    console.log('\nStopping Antigravity Relay...');
    await relay.stop();
    process.exit(0);
  };
  process.on('SIGINT', shutdown);
  process.on('SIGTERM', shutdown);
}

main().catch((err) => {
  console.error('Failed to start Antigravity Relay:', err);
  process.exit(1);
});
