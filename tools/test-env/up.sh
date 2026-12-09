#!/bin/sh
# Starts the Docker test servers. Generates a throw-away self-signed certificate and an SSH key
# pair on first run (both git-ignored). Usage: tools/test-env/up.sh
set -eu
cd "$(dirname "$0")"
mkdir -p certs keys
if [ ! -f certs/server.crt ]; then
  openssl req -x509 -newkey rsa:2048 -nodes -days 30 -subj "/CN=files-test-server" \
    -addext "subjectAltName=DNS:localhost,IP:127.0.0.1,IP:10.0.2.2" \
    -keyout certs/server.key -out certs/server.crt
  chmod 644 certs/server.key
fi
if [ ! -f keys/id_ed25519 ]; then
  ssh-keygen -t ed25519 -N "" -C "files-test" -f keys/id_ed25519
fi
docker compose up -d --build --wait
echo "Test servers are up. Export FILES_TEST_SERVERS=1 to run the contract tests against them."
