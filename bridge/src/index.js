import { createBridgeServer } from './server.js';
import { getLanAddresses } from './config.js';
import { buildPairingUri, renderQrAscii } from './qr.js';

function parseCliOptions(argv = process.argv.slice(2)) {
  const options = {};
  for (let i = 0; i < argv.length; i++) {
    const arg = argv[i];
    if (arg === '--tunnel') {
      options.tunnelEnabled = true;
    } else if (arg === '--no-tunnel') {
      options.tunnelEnabled = false;
    } else if (arg === '--relay' && argv[i + 1]) {
      options.relayUrl = argv[++i];
    } else if (arg === '--host-token' && argv[i + 1]) {
      options.relayHostToken = argv[++i];
    } else if (arg === '--host-name' && argv[i + 1]) {
      options.relayHostName = argv[++i];
    }
  }
  return options;
}

async function printPairingInfo(bridge) {
  const lanAddrs = getLanAddresses();
  const primaryHost = lanAddrs[0]?.address || '127.0.0.1';
  const port = bridge.config.port;
  const code = bridge.authManager.getPairingCode();
  const tunnel = bridge.tunnelManager.getStatus();
  const relay = bridge.relayClient.getStatus();
  const remoteUrl = relay.publicUrl || tunnel.publicUrl || null;
  const uri = buildPairingUri(primaryHost, port, code, remoteUrl);
  const qrAscii = await renderQrAscii(uri);
  const engine = bridge.driver.getStatus();

  console.log('');
  console.log('============================================================');
  console.log('  Antigravity Desktop Companion Bridge');
  console.log('============================================================');
  console.log(`  Bind Address     : http://${bridge.config.host}:${port}`);
  if (lanAddrs.length > 0) {
    for (const item of lanAddrs) {
      console.log(`  LAN URL          : http://${item.address}:${port} (${item.iface})`);
    }
  } else {
    console.log(`  LAN URL          : http://127.0.0.1:${port}`);
  }
  if (relay.enabled) {
    if (relay.publicUrl) {
      console.log(`  Self-Host Relay  : ${relay.publicUrl} (${relay.status})`);
    } else {
      const detail = relay.error ? `${relay.status} - ${relay.error}` : relay.status;
      console.log(`  Self-Host Relay  : ${relay.relayUrl} (${detail})`);
    }
  }
  if (tunnel.enabled) {
    if (tunnel.publicUrl) {
      console.log(`  Remote HTTPS URL : ${tunnel.publicUrl} (${tunnel.mode} tunnel: ${tunnel.status})`);
    } else {
      const detail = tunnel.error ? `${tunnel.status} - ${tunnel.error}` : tunnel.status;
      console.log(`  Remote HTTPS URL : (unavailable: ${detail})`);
    }
  }
  console.log(`  Engine           : ${engine.driver} (${engine.ready ? 'ready' : 'not ready'})`);
  console.log(`  Workspaces       : ${bridge.config.workspaces.join(', ') || '(none)'}`);
  console.log('------------------------------------------------------------');
  console.log(`  One-Time Pairing Code : ${code} (valid for 15 minutes)`);
  console.log(`  Pairing URI           : ${uri}`);
  console.log('------------------------------------------------------------');
  console.log(qrAscii);
  console.log('  Press [r] + Enter to rotate pairing code, Ctrl+C to stop.');
  console.log('============================================================');
  console.log('');
}

async function main() {
  const cliOptions = parseCliOptions();
  const bridge = createBridgeServer(cliOptions);
  await bridge.start();

  if (bridge.relayClient.enabled) {
    console.log(`Connecting to self-hosted Relay (${bridge.relayClient.relayUrl})...`);
    await bridge.relayClient.waitForReady(6000);
  }
  if (bridge.tunnelManager.enabled) {
    console.log('Starting Cloudflare Tunnel (waiting up to 15s for public HTTPS URL)...');
    await bridge.tunnelManager.waitForUrl(15000);
  }

  await printPairingInfo(bridge);

  let lastPrintedUrl = bridge.tunnelManager.getStatus().publicUrl;
  bridge.tunnelManager.on('url', async (newUrl) => {
    if (newUrl && newUrl !== lastPrintedUrl) {
      lastPrintedUrl = newUrl;
      console.log(`\nCloudflare Tunnel URL updated: ${newUrl}`);
      await printPairingInfo(bridge);
    }
  });

  if (process.stdin.isTTY) {
    process.stdin.setEncoding('utf8');
    process.stdin.on('data', async (chunk) => {
      if (chunk.trim().toLowerCase() === 'r') {
        bridge.authManager.rotatePairingCode();
        await printPairingInfo(bridge);
      }
    });
  }

  let shuttingDown = false;
  const shutdown = async () => {
    if (shuttingDown) return;
    shuttingDown = true;
    console.log('\nShutting down Antigravity Bridge...');
    await bridge.stop();
    process.exit(0);
  };

  process.on('SIGINT', shutdown);
  process.on('SIGTERM', shutdown);
}

main().catch((err) => {
  console.error('Failed to start Antigravity Bridge:', err);
  process.exit(1);
});
