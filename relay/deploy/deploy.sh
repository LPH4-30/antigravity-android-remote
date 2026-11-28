#!/usr/bin/env bash
set -euo pipefail

APP_DIR="/opt/antigravity-relay"
echo "==> Preparing $APP_DIR"
mkdir -p "$APP_DIR"
cp -r ./* "$APP_DIR/"
cd "$APP_DIR"

if [ ! -f .env ]; then
  cp .env.example .env
  echo "==> Created .env from .env.example (edit .env to add GOOGLE_CLIENT_ID / GOOGLE_CLIENT_SECRET)"
fi

echo "==> Installing Node dependencies"
npm install --omit=dev

echo "==> Creating systemd service antigravity-relay"
cat >/etc/systemd/system/antigravity-relay.service <<'EOF'
[Unit]
Description=Antigravity Remote Relay Server
After=network.target

[Service]
Type=simple
WorkingDirectory=/opt/antigravity-relay
ExecStart=/usr/bin/env node src/index.js
Restart=always
RestartSec=3
Environment=NODE_ENV=production

[Install]
WantedBy=multi-user.target
EOF

systemctl daemon-reload
systemctl enable --now antigravity-relay
systemctl status antigravity-relay --no-pager -l
