#!/bin/bash
# Sets up PayTrace on a new Ubuntu server. Paste this into the "user data" or "cloud config" box when creating it.
set -euo pipefail

# Your domain, for example paytrace.example.com. Leave it empty for a free address based on the server's IP.
DOMAIN=""

curl -fsSL https://get.docker.com | sh
git clone https://github.com/AkshayCu-Codes/paytrace.git /opt/paytrace
cd /opt/paytrace

if [ -z "$DOMAIN" ]; then
  DOMAIN="$(curl -4fsS https://api.ipify.org | tr . -).sslip.io"
fi
umask 077
printf 'SITE_ADDRESS=%s\nDB_PASSWORD=%s\n' "$DOMAIN" "$(openssl rand -hex 24)" > .env

docker compose up -d --build
echo "PayTrace is starting at https://$DOMAIN"
