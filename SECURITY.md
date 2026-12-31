# Security Notes

## Current authentication boundary

The current backend authenticates `/v1/*` requests with one configured `PET_SYNC_TOKEN`. The API currently maps authenticated requests to a single shared `default` user record.

This is a single-owner sync model, not multi-user authentication. Anyone who obtains the shared token can access or modify the same pet state, chat history, memories, and custom pet packs. Do not expose the token in a public client distribution or treat the current API as safe for unrelated users.

## Before multi-user production

Implement a real identity boundary before accepting multiple independent users:

1. Add an identity provider or server-verifiable per-user credentials.
2. Derive the database user ID from verified identity claims; never trust a client-supplied user ID header.
3. Scope every D1 query and R2 object key to that verified identity.
4. Add migration and account-linking behavior for existing `default` data.
5. Restrict browser CORS origins where browser clients are supported.
6. Add authorization-isolation tests covering state, messages, memories, and pet uploads/downloads.

## Secret handling

- Keep `PET_SYNC_TOKEN` and `GEMINI_API_KEY` in Cloudflare Worker secrets, not source control.
- Rotate credentials immediately if they are exposed.
- Avoid logging authorization headers, API keys, or private chat content.
