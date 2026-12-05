#!/usr/bin/env sh
set -eu

CONNECT_URL="${1:-http://localhost:8086}"
DIR="$(cd "$(dirname "$0")" && pwd)"

for file in wallet-outbox-connector.json auction-outbox-connector.json auction-cdc-connector.json; do
  echo "Registering connector from $file..."
  curl -fsS -X POST -H "Content-Type: application/json" --data "@$DIR/$file" "$CONNECT_URL/connectors" || true
done
echo "Done."
