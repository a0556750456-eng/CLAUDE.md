# NFC unlock — NTAG 424 DNA SUN only

Status: client + server implemented locally, **not applied/deployed yet** (migration 016, `nfc-sun-verify`, `nfc-tag-admin`; owner approval required). Until
`MANUL_NFC_SUN_VERIFY_URL` points at a real HTTPS verifier, every tap fails
closed (`SERVER_NOT_CONFIGURED`). There is deliberately no UID, static-code,
or local fallback — those are cloneable and must never unlock Manul.

## Client (this repo)

- `security/nfc/Ntag424SunReader.kt` — foreground reader mode only while the
  NFC screen is open and the user asked to tap. Accepts only ISO-DEP/NDEF
  Type-4 tags; MIFARE Classic/Ultralight/NTAG21x are rejected. The tag UID
  (`Tag.getId()`) is never read as an identity.
- `security/nfc/NfcSunModels.kt` — SUN payload model + parser. A mirrored URI
  must carry `picc_data` (32 hex = AES-128 encrypted PICC data) and `cmac`
  (16 hex = truncated SDM CMAC), optionally `enc` (AES file data). Missing
  parameters = static content = rejected before any network call. Duplicate
  or malformed parameters are rejected.
- `security/nfc/NfcSunVerifier.kt` — verifier interface, fail-closed
  unconfigured implementation, and an HTTPS client (endpoint from BuildConfig
  so it cannot be repointed from preferences; non-HTTPS = not configured;
  no redirects; 10 s timeouts). Each tap sends a fresh 32-byte challenge
  nonce, the scope, the enrolled device id, and the app version. SUN
  payloads are never logged or persisted.
- `security/nfc/NfcSessionManager.kt` — at most one session, in memory only,
  hard cap 5 minutes, monotonic-clock expiry (wall-clock changes cannot
  stretch it), grant must echo the tap's nonce and scope. Sensitive gates
  must call `consume(scope)` (single-use), not trust a stored flag.
- `NfcUnlockScreen.kt` — Hebrew/English UI explaining the NTAG 424 DNA-only
  rule, static/UID rejection, server-not-connected state, and the live
  session countdown with "end session now". Entry: password settings, after QR section.

### AndroidManifest (now in this overlay)

```xml
<uses-permission android:name="android.permission.NFC" />
<uses-feature android:name="android.hardware.nfc" android:required="false" />
```

No NFC intent filters: reader mode is foreground-only by design, so a tag
waved at the phone outside the NFC screen does nothing.

### Build config

```
MANUL_NFC_SUN_VERIFY_URL=https://<project>.supabase.co/functions/v1/nfc-sun-verify
```

(Gradle property or environment variable, like the Supabase values. Empty =
not deployed = fail closed.)

## Server contract (to implement, e.g. Supabase Edge Function)

The server is the only holder of the tag AES-128 keys. Keys must never ship
in the app, in preferences, or in the repo. Store per-tag keys (or a master
key + per-tag diversification) in a server-side secret store / KMS, with the
enrolled tag UID, owner/device binding, scope, and revoked flag in the DB.

`POST /nfc-sun-verify` with the signed-in user's JWT (the publishable/anon
key alone must never be enough):

```json
{
  "picc_data": "<32 hex>",
  "cmac": "<16 hex>",
  "enc": "<hex or null>",
  "scope": "admin_settings",
  "nonce": "<64 hex, one-time client challenge>",
  "device_id": "<enrolled managed-device id>",
  "app_version": "1.3.2"
}
```

The server MUST, in order, rejecting with a generic 4xx (no oracle about
which check failed) and rate-limiting per device/tag/IP:

1. Authenticate the user JWT and check the device is enrolled to that user.
2. Decrypt `picc_data` with the SDM meta-read key (AES-128-CBC, zero IV per
   AN12196): parse PICCDataTag, 7-byte UID, 3-byte SDM read counter.
3. Look up the tag by UID; reject unknown, revoked, or wrong-device tags.
4. Verify the SDM CMAC with the tag's MAC key (session MAC key derivation
   SV1/SV2 per AN12196, over the mirrored data as configured), constant-time
   compare. If `enc` is present, decrypt/verify file data with the file key.
5. Enforce the read counter is **strictly greater** than the last accepted
   counter for that tag, and burn it atomically (single UPDATE … WHERE
   last_counter < :counter). This is the anti-replay/anti-clone core: a
   copied SUN payload can never verify twice.
6. Only then issue a grant: TTL ≤ 5 minutes, single scope, echoing the
   client's `nonce`, bound to the device:

```json
{
  "session_id": "<opaque, >=16 chars>",
  "scope": "admin_settings",
  "issued_at": 0,
  "expires_at": 0,
  "nonce": "<echo of request nonce>"
}
```

(epoch milliseconds). The client re-validates nonce, scope, and TTL and
refuses anything longer than 5 minutes.

Also required server-side: audit log of grants/rejections (without storing
raw SUN payloads), tag enrollment/revocation flow (admin-only), and key
rotation plan.

## Tag provisioning (NTAG 424 DNA, done once per tag, off-device)

- Change all default keys; set per-tag diversified AES-128 keys
  (app master, SDM meta-read, SDM MAC, file-data) matching the server.
- Enable SDM on the NDEF file: PICC data mirroring (UID + read counter,
  encrypted), SDM MAC mirroring, optionally encrypted file-data mirroring;
  mirror into a URI like
  `https://verify.example/nfc?picc_data=…&cmac=…` with the placeholder
  offsets the chip fills in on each tap.
- Lock configuration (SDM settings, key versions) so the tag cannot be
  reconfigured back to static content; keep a provisioning record of the
  UID → key version mapping on the server only.
- Test vectors: verify against NXP AN12196 examples on the server before
  enrolling real tags; test replay (same payload twice), clone (static
  tag), revoked tag, wrong device, and expired grant.

## Not wired yet (next steps, in order)

1. Deploy the verifier (above) and set `MANUL_NFC_SUN_VERIFY_URL`.
2. ~~Add the manifest permission/feature~~ — done in this overlay.
3. Let password/kiosk-exit gates call `NfcSessionManager.shared.consume(scope)`
   as an alternative to typing the password — only after 1–2 are verified
   on a real device with a real provisioned NTAG 424 DNA tag.
