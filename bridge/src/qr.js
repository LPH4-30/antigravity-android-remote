import qrcode from 'qrcode-terminal';

/**
 * Builds the standard Antigravity Remote Control pairing URI.
 * Optionally includes an active remote HTTPS URL for dual-endpoint pairing.
 */
export function buildPairingUri(host, port, code, remoteUrl = null) {
  const params = new URLSearchParams();
  params.set('host', String(host));
  params.set('port', String(port));
  if (remoteUrl && String(remoteUrl).trim()) {
    params.set('remote', String(remoteUrl).trim());
  }
  params.set('code', String(code));
  return `antigravity-remote://pair?${params.toString()}`;
}

/**
 * Renders an ASCII QR code string suitable for terminal output.
 */
export function renderQrAscii(text) {
  return new Promise((resolve) => {
    qrcode.generate(text, { small: true }, (output) => {
      resolve(output);
    });
  });
}
