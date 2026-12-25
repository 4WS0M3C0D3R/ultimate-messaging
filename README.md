# ULTIMATE MESSAGING

Modular Android messaging + 3GPP Delivery Report Lab project designed for easy debugging and GitHub builds.

## Modules
- `:core-pdu` — Standalone 3GPP TS 23.040 §9.2.3.10 `SMS-STATUS-REPORT` byte-array decoder & color-coded section model.
- `:feature-messages` — Unrooted default SMS/MMS support (`ROLE_SMS`, receivers, `HeadlessSmsSendService`, `SmsManager` sender).
- `:feature-lab` — Delivery Report Lab UI (Option B authoritative store + color-coded TPDU inspector).
- `:feature-privileged` — Strictly isolated Shizuku/Root IMS enrichment module (never required for core messaging or PDU decoding).
- `:feature-about` — Developer info, theme presets, and GitHub Releases APK updater.

## Repository
https://github.com/4WS0M3C0D3R/ultimate-messaging
