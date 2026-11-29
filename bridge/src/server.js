import http from 'node:http';
import { loadConfig } from './config.js';
import { AuthManager } from './auth.js';
import { WsHub } from './wsHub.js';
import { WorkspaceManager } from './workspaces.js';
import { DesktopMonitor } from './desktopMonitor.js';
import { UploadManager } from './uploadManager.js';
import { MetricsMonitor } from './metricsMonitor.js';
import { QuotaProvider } from './quotaProvider.js';
import { SwarmMonitor } from './swarmMonitor.js';
import { TunnelManager } from './tunnelManager.js';
import { RelayClient } from './relayClient.js';
import { SessionManager } from './sessionManager.js';
import { createDriver } from './drivers/index.js';
import { createHttpHandler } from './httpRouter.js';
import { getLanAddresses } from './config.js';

/**
 * Factory creating a fully wired Bridge server instance.
 * Supports ephemeral port 0 and isolated dataDir for automated testing.
 */
export function createBridgeServer(options = {}) {
  const config = loadConfig(options);
  const startedAt = Date.now();
  const authManager = new AuthManager(config.dataDir, {
    initialCode: options.initialCode,
    codeTtlMs: options.codeTtlMs,
    maxFailedAttempts: options.maxFailedAttempts,
    rateLimitWindowMs: options.rateLimitWindowMs,
    nowFn: options.nowFn,
  });
  const wsHub = new WsHub(authManager);
  const driver =
    options.driverInstance || createDriver(config.driver, { brainDir: config.brainDir });
  const workspaceManager = new WorkspaceManager(config.workspaces, {
    watch: config.watchWorkspaces,
    dataDir: config.dataDir,
    onWorkspaceChanged: (payload) => {
      wsHub.broadcast('workspace.changed', null, payload);
    },
  });

  const desktopMonitor = new DesktopMonitor(config.brainDir, {
    appStoragePath: config.appStoragePath,
    defaultWorkspacePath: workspaceManager.getDefaultWorkspace(),
    defaultProjectId: config.defaultProjectId,
    desktopApiAddress: config.desktopApiAddress,
    desktopApiCsrfToken: config.desktopApiCsrfToken,
    discoverProjects: config.discoverDesktopProjects,
    workspaceManager,
    fetchImpl: options.desktopFetchImpl,
    cacheTtlMs: options.desktopMetadataCacheTtlMs,
  });
  const uploadManager = new UploadManager(config.dataDir);
  const metricsMonitor = new MetricsMonitor({
    brainDir: config.brainDir,
    dataDir: config.dataDir,
  });
  const quotaProvider =
    options.quotaProvider ||
    new QuotaProvider({
      quotaFile: config.quotaFile,
      quotaUrl: config.quotaUrl,
      quotaCommand: config.quotaCommand,
      enableAgyCli: options.enableAgyCli ?? (config.driver !== 'mock' && !options.driverInstance),
      fetchImpl: options.quotaFetchImpl,
    });
  const swarmMonitor = new SwarmMonitor(config.brainDir);
  const tunnelManager =
    options.tunnelManager ||
    new TunnelManager({
      enabled: config.tunnelEnabled,
      localPort: config.port,
      token: config.tunnelToken,
      remotePublicUrl: config.remotePublicUrl,
      protocol: config.tunnelProtocol,
    });

  const getPrimaryLanUrl = () => {
    const lanAddrs = getLanAddresses();
    const primaryHost = lanAddrs[0]?.address || '127.0.0.1';
    return `http://${primaryHost}:${config.port}`;
  };

  const relayClient =
    options.relayClient ||
    new RelayClient({
      dataDir: config.dataDir,
      relayUrl: config.relayUrl,
      hostToken: config.relayHostToken,
      hostName: config.relayHostName || config.hostname,
      localPort: config.port,
      getLanUrl: getPrimaryLanUrl,
      getEngineName: () => driver.getStatus().driver,
      onMintToken: async (deviceName) => {
        const issued = authManager.issueTrustedToken(deviceName);
        const engineStatus = driver.getStatus();
        return {
          token: issued.token,
          deviceId: issued.deviceId,
          lanUrl: getPrimaryLanUrl(),
          serverInfo: {
            name: config.hostname,
            hostname: config.hostname,
            version: config.version,
            protocolVersion: config.protocolVersion,
            port: config.port,
            lanUrl: getPrimaryLanUrl(),
            remoteUrl: relayClient.getPublicUrl() || tunnelManager.getStatus().publicUrl || null,
            engine: {
              driver: engineStatus.driver,
              ready: engineStatus.ready,
            },
          },
        };
      },
    });

  const sessionManager = new SessionManager({
    dataDir: config.dataDir,
    driver,
    workspaceManager,
    desktopMonitor,
    uploadManager,
    wsHub,
  });

  const handler = createHttpHandler({
    config,
    authManager,
    workspaceManager,
    desktopMonitor,
    uploadManager,
    sessionManager,
    metricsMonitor,
    quotaProvider,
    swarmMonitor,
    tunnelManager,
    relayClient,
    driver,
    wsHub,
    startedAt,
  });

  const httpServer = http.createServer(handler);
  httpServer.on('upgrade', (req, socket, head) => {
    wsHub.handleUpgrade(req, socket, head);
  });

  return {
    config,
    authManager,
    wsHub,
    driver,
    workspaceManager,
    desktopMonitor,
    uploadManager,
    metricsMonitor,
    swarmMonitor,
    tunnelManager,
    relayClient,
    sessionManager,
    httpServer,

    async start() {
      await new Promise((resolve, reject) => {
        httpServer.once('error', reject);
        httpServer.listen(config.port, config.host, () => {
          httpServer.off('error', reject);
          const addr = httpServer.address();
          if (addr && typeof addr === 'object') {
            config.port = addr.port;
          }
          resolve();
        });
      });
      // Kick off non-blocking Desktop project discovery & delayed real-time quota warmup
      desktopMonitor.refreshDesktopMetadata().catch(() => {});
      if (quotaProvider.isConfigured()) {
        setTimeout(() => quotaProvider.warmup(), 1500).unref();
      }
      tunnelManager.setLocalPort(config.port);
      relayClient.setLocalPort(config.port);
      if (tunnelManager.enabled) {
        await tunnelManager.start();
      }
      if (relayClient.enabled) {
        await relayClient.start();
      }
      return { host: config.host, port: config.port };
    },

    async stop() {
      await relayClient.stop();
      await tunnelManager.stop();
      sessionManager.cancelAllRuns();
      workspaceManager.close();
      wsHub.close();
      await new Promise((resolve) => {
        httpServer.close(() => resolve());
      });
    },
  };
}
