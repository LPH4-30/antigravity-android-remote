import { AgyCliDriver, detectAgyCli } from './agyCliDriver.js';
import { DesktopApiDriver, detectDesktopApi } from './desktopApiDriver.js';
import { PythonSdkDriver, detectPythonSdk } from './pythonSdkDriver.js';
import { FallbackDriver } from './fallbackDriver.js';

/**
 * Creates the requested or best available Antigravity engine driver.
 *
 * Auto-selection priority:
 * 1. GEMINI_API_KEY set + google-antigravity Python SDK available -> `python-sdk`
 * 2. ANTIGRAVITY_LS_ADDRESS + ANTIGRAVITY_CSRF_TOKEN set -> `desktop-api`
 * 3. `agy` CLI available -> `agy-cli`
 * 4. Otherwise -> `local-fallback`
 */
export function createDriver(driverOption = 'auto', options = {}) {
  const mode = String(driverOption || 'auto').toLowerCase();
  const env = options.env || process.env;
  const detectPy = options.detectPythonSdkFn || detectPythonSdk;
  const detectDesktop = options.detectDesktopApiFn || detectDesktopApi;
  const detectAgy = options.detectAgyCliFn || detectAgyCli;

  if (mode === 'mock') {
    return new FallbackDriver({ mode: 'mock', stepDelayMs: 15 });
  }
  if (mode === 'fallback' || mode === 'local-fallback') {
    return new FallbackDriver({ mode: 'fallback' });
  }
  if (mode === 'desktop' || mode === 'desktop-api') {
    const desktopCfg = detectDesktop(env);
    if (desktopCfg) {
      return new DesktopApiDriver({
        ...desktopCfg,
        brainDir: options.brainDir,
      });
    }
    return new FallbackDriver({ mode: 'fallback' });
  }
  if (mode === 'agy' || mode === 'agy-cli') {
    const bin = detectAgy();
    if (bin) return new AgyCliDriver(bin);
    return new FallbackDriver({ mode: 'fallback' });
  }
  if (mode === 'python' || mode === 'python-sdk') {
    const py = detectPy();
    if (py) return new PythonSdkDriver(py);
    return new FallbackDriver({ mode: 'fallback' });
  }

  // auto-detect priority:
  // 1. GEMINI_API_KEY + python-sdk
  const hasGeminiKey = Boolean(String(env?.GEMINI_API_KEY || '').trim());
  if (hasGeminiKey) {
    const pySdk = detectPy();
    if (pySdk) return new PythonSdkDriver(pySdk);
  }

  // 2. Local Antigravity Desktop ConversationService
  const desktopCfg = detectDesktop(env);
  if (desktopCfg) {
    return new DesktopApiDriver({
      ...desktopCfg,
      brainDir: options.brainDir,
    });
  }

  // 3. agy CLI
  const agyBin = detectAgy();
  if (agyBin) return new AgyCliDriver(agyBin);

  // 4. local-fallback
  return new FallbackDriver({ mode: 'fallback' });
}
