import os from 'node:os';
import path from 'node:path';
import fs from 'node:fs';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const BRIDGE_ROOT = path.resolve(__dirname, '..');
const DEFAULT_WORKSPACE = path.resolve(BRIDGE_ROOT, '..');

export const BRIDGE_VERSION = '1.0.0';
export const PROTOCOL_VERSION = '1.0';
export const DEFAULT_PORT = 38472;
export const DEFAULT_HOST = '0.0.0.0';

const VIRTUAL_IFACE_RE = /(flclash|clash|mihomo|sing-?box|vethernet|wsl|hyper-v|vmware|virtualbox|vbox|docker|tailscale|zerotier|wireguard|tun\d*|tap\d*|utun|loopback|npcap)/i;

function isVirtualOrProxyAddress(iface, addr) {
  if (VIRTUAL_IFACE_RE.test(String(iface || ''))) return true;
  if (/^198\.1[89]\./.test(addr)) return true; // RFC 2544 / proxy TUN fake-ip range
  if (/^169\.254\./.test(addr)) return true; // link-local
  return false;
}

/**
 * Returns non-loopback IPv4 addresses sorted with real physical private LAN
 * interfaces first and virtual/proxy/VPN adapters deprioritized.
 */
export function getLanAddresses() {
  const nets = os.networkInterfaces();
  const addresses = [];
  for (const [iface, entries] of Object.entries(nets)) {
    if (!entries) continue;
    for (const info of entries) {
      if (info.family === 'IPv4' && !info.internal) {
        addresses.push({ iface, address: info.address });
      }
    }
  }
  const score = (item) => {
    const addr = item.address;
    const virtualPenalty = isVirtualOrProxyAddress(item.iface, addr) ? 10 : 0;
    let subnetScore = 3;
    if (addr.startsWith('192.168.')) subnetScore = 0;
    else if (addr.startsWith('10.')) subnetScore = 1;
    else if (/^172\.(1[6-9]|2\d|3[0-1])\./.test(addr)) subnetScore = 2;
    return virtualPenalty + subnetScore;
  };
  addresses.sort((a, b) => score(a) - score(b));
  return addresses;
}

/**
 * Resolves bridge runtime configuration from options and environment variables.
 */
export function loadConfig(overrides = {}) {
  const port = overrides.port ?? Number(process.env.BRIDGE_PORT ?? DEFAULT_PORT);
  const host = overrides.host ?? (process.env.BRIDGE_HOST || DEFAULT_HOST);
  const dataDir = overrides.dataDir ?? (process.env.BRIDGE_DATA_DIR || path.join(BRIDGE_ROOT, '.data'));
  const brainDir =
    overrides.brainDir ??
    (process.env.ANTIGRAVITY_BRAIN_DIR ||
      path.join(os.homedir(), '.gemini', 'antigravity', 'brain'));

  let workspaces = overrides.workspaces;
  if (!workspaces) {
    if (process.env.BRIDGE_WORKSPACES) {
      workspaces = process.env.BRIDGE_WORKSPACES.split(path.delimiter)
        .map((s) => s.trim())
        .filter(Boolean);
    } else {
      workspaces = [DEFAULT_WORKSPACE];
    }
  }

  // Deduplicate and resolve existing directories
  const seen = new Set();
  const resolvedWorkspaces = [];
  for (const ws of workspaces) {
    const abs = path.resolve(ws);
    const key = process.platform === 'win32' ? abs.toLowerCase() : abs;
    if (!seen.has(key) && fs.existsSync(abs) && fs.statSync(abs).isDirectory()) {
      seen.add(key);
      resolvedWorkspaces.push(abs);
    }
  }

  const driver = overrides.driver ?? (process.env.BRIDGE_DRIVER || 'auto');
  const watchWorkspaces = overrides.watchWorkspaces ?? true;
  const tunnelToken = overrides.tunnelToken ?? (process.env.CLOUDFLARE_TUNNEL_TOKEN || '');
  const envTunnel = String(process.env.ENABLE_TUNNEL || '').trim().toLowerCase();
  const tunnelEnabled =
    overrides.tunnelEnabled ??
    (envTunnel === '1' || envTunnel === 'true' || Boolean(String(tunnelToken).trim()));
  const remotePublicUrl = overrides.remotePublicUrl ?? (process.env.REMOTE_PUBLIC_URL || '');
  const tunnelProtocol = overrides.tunnelProtocol ?? (process.env.CLOUDFLARE_TUNNEL_PROTOCOL || 'http2');
  const relayUrl = overrides.relayUrl ?? (process.env.RELAY_URL || '');
  const relayHostToken = overrides.relayHostToken ?? (process.env.RELAY_HOST_TOKEN || '');
  const relayHostName = overrides.relayHostName ?? (process.env.RELAY_HOST_NAME || '');

  const defaultAppStoragePath = process.env.APPDATA
    ? path.join(process.env.APPDATA, 'Antigravity', 'app_storage.json')
    : path.join(os.homedir(), 'AppData', 'Roaming', 'Antigravity', 'app_storage.json');
  const appStoragePath =
    overrides.appStoragePath !== undefined
      ? overrides.appStoragePath
      : process.env.ANTIGRAVITY_APP_STORAGE_PATH || defaultAppStoragePath;
  const defaultProjectId =
    overrides.defaultProjectId !== undefined
      ? overrides.defaultProjectId || null
      : String(process.env.ANTIGRAVITY_PROJECT_ID || '').trim() || null;
  const desktopApiAddress =
    overrides.desktopApiAddress !== undefined
      ? String(overrides.desktopApiAddress || '').trim()
      : String(process.env.ANTIGRAVITY_LS_ADDRESS || '').trim();
  const desktopApiCsrfToken =
    overrides.desktopApiCsrfToken !== undefined
      ? String(overrides.desktopApiCsrfToken || '').trim()
      : String(process.env.ANTIGRAVITY_CSRF_TOKEN || '').trim();
  const discoverDesktopProjects =
    overrides.discoverDesktopProjects !== undefined
      ? Boolean(overrides.discoverDesktopProjects)
      : overrides.appStoragePath !== undefined || overrides.desktopApiAddress !== undefined
        ? true
        : !(overrides.workspaces && overrides.driver === 'mock');

  const quotaFile =
    overrides.quotaFile !== undefined
      ? String(overrides.quotaFile || '').trim()
      : String(process.env.BRIDGE_QUOTA_FILE || '').trim();
  const quotaUrl =
    overrides.quotaUrl !== undefined
      ? String(overrides.quotaUrl || '').trim()
      : String(process.env.BRIDGE_QUOTA_URL || '').trim();
  const quotaCommand =
    overrides.quotaCommand !== undefined
      ? String(overrides.quotaCommand || '').trim()
      : String(process.env.BRIDGE_QUOTA_COMMAND || '').trim();

  return {
    port,
    host,
    dataDir,
    brainDir,
    appStoragePath,
    defaultProjectId,
    desktopApiAddress,
    desktopApiCsrfToken,
    discoverDesktopProjects,
    workspaces: resolvedWorkspaces,
    driver,
    watchWorkspaces,
    quotaFile,
    quotaUrl,
    quotaCommand,
    tunnelEnabled: Boolean(tunnelEnabled),
    tunnelToken: String(tunnelToken).trim(),
    remotePublicUrl: String(remotePublicUrl).trim(),
    tunnelProtocol: String(tunnelProtocol).trim(),
    relayUrl: String(relayUrl).trim(),
    relayHostToken: String(relayHostToken).trim(),
    relayHostName: String(relayHostName).trim(),
    hostname: os.hostname(),
    version: BRIDGE_VERSION,
    protocolVersion: PROTOCOL_VERSION,
  };
}
