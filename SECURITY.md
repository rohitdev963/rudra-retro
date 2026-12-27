# Security Policy

## Reporting a Vulnerability
Please report security issues privately through GitHub Security Advisories on this repository rather than opening a public issue.

## Security Design Notes
- The QR Phone Gamepad server binds strictly to the TV's local-network interface on port `8766` and requires a 6-digit pairing PIN + per-session token.
- Loopback IPC between the UI process and the isolated `:retro` emulator process binds to `127.0.0.1` ports `41983`/`41984`.
- No analytics, telemetry, ads, or remote code execution endpoints are included.
- ROM folders are accessed via Android Storage Access Framework (`ACTION_OPEN_DOCUMENT_TREE`) without requesting `MANAGE_EXTERNAL_STORAGE`.
