# Security policy

## Reporting a vulnerability

Please **do not open a public issue** for security problems.

Use GitHub's private reporting instead: on the repository page open **Security**, then **Report a vulnerability**.
Include what you found, how to reproduce it, and the version or commit you tested.

You can expect an acknowledgement within a few days. This is a small project maintained by one person, so fixes are
made on a best-effort basis; reporters are credited in the release notes unless they prefer otherwise.

## Supported versions

Only the latest commit on `main` and the most recent release receive fixes.

## Scope and known limitations

PulseHook is not yet hardened for hostile, internet-facing production use. Known gaps you should weigh before
deploying it:

- **Signing secrets are stored in plain text** in PostgreSQL (the HMAC needs the secret). Protect database access and
  backups accordingly. Encryption at rest is on the to-do list.
- **SSRF protection has a small time-of-check window.** Customer URLs are validated at registration and again before
  each delivery, but DNS can change between the check and the connection. Add network-level egress rules to block
  private ranges in any deployment that accepts URLs from untrusted tenants.
- **`allow-private-networks` must stay `false`** (the default) outside local development and tests.
- **Health details are public by default** (`management.endpoint.health.show-details: always`). Restrict the
  `/actuator` routes at your gateway or change that setting for public deployments.
- **The Docker Compose files are for local use.** They publish the PostgreSQL, Redis and Kafka ports and use
  development defaults. Remove the published ports and set strong passwords before using them anywhere shared.
- **The API documentation is public.** `/v3/api-docs` and `/swagger-ui.html` need no API key. They describe the API only,
  but you can switch them off with `SPRINGDOC_API_DOCS_ENABLED=false` and `SPRINGDOC_SWAGGER_UI_ENABLED=false`.
- **Set a long, random `PULSEHOOK_ADMIN_TOKEN`.** It guards the tenant administration routes.
- API keys are stored hashed (bcrypt); a rotated or revoked key stays valid on other instances for up to the
  verification cache lifetime (`pulsehook.auth.cache-ttl`, 60 s by default).
