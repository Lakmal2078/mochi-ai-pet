#!/usr/bin/env bash
set -euo pipefail

# One-command Cloudflare Workers + D1 + R2 deployment helper for Mochi AI Pet Backend
cd "$(dirname "$0")"

echo "==> Checking Wrangler authentication..."
npx wrangler whoami

echo "==> Creating D1 database (if not exists)..."
npx wrangler d1 create mochi-ai-pet-db || true

echo "==> Creating R2 bucket (if not exists)..."
npx wrangler r2 bucket create mochi-ai-pet-packs || true

if grep -q "REPLACE_WITH_D1_DATABASE_ID" wrangler.jsonc; then
  echo ""
  echo "ERROR: Please copy the database_id printed above into backend/wrangler.jsonc and re-run ./deploy.sh"
  exit 1
fi

echo "==> Applying D1 migrations remotely..."
npx wrangler d1 migrations apply mochi-ai-pet-db --remote

echo "==> Deploying Cloudflare Worker..."
npx wrangler deploy

echo ""
echo "Done! Remember to set your secrets once if you haven't already:"
echo "  npx wrangler secret put PET_SYNC_TOKEN"
echo "  npx wrangler secret put GEMINI_API_KEY"
