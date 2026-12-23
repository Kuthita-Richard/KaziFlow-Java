# Prompt for the mobile app builder (paste into a NEW chat; attach this file and docs/mobile/API.md)

You are building the **KaziFlow Worker** phone app: an "Uber-driver-style" app for the staff who carry out jobs handed out by a front desk or cashier. The desktop system (KaziFlow ERP, JavaFX, offline-first, for Kenyan SMEs) already has the task engine (`DispatchService`) and its rules; you build the phone side against the contract in `docs/mobile/API.md` (read it fully first; it is authoritative).

## The idea
A desk person creates a task and picks a worker ("deliver 20 bags of cement to Mama Njeri, Milimani, gate 3"; in a hospital "give the patient in bed 4 the 10am injection"; in a workshop "collect the part from the supplier"). The worker's phone shows it; the worker accepts (or declines with a reason), starts it, and finishes it by getting the receiver's signature and name on the phone. The desk and the worker never need to meet. Task types, wording and whether a signature is needed come from the business's own settings (task types are data), so the app must not hardcode "Delivery" or any industry word: show what the server sends.

## Users and context
Warehouse loaders, riders, nurses, technicians in Kenya: often cheap Android phones (Android 8+), patchy connection, bright sunlight, one-handed use, sometimes shared or lost phones. English and Swahili (put every string in a resource file; start with English).

## Scope for version 1 (screens)
1. **Pairing:** scan the QR code shown on the desk (it carries `https://host:port`, the certificate fingerprint and optionally the code) or type the 6-digit code and address; call `/pair`; keep the token in the secure store; pin the certificate fingerprint.
2. **Task list:** tabs "Now" (assigned/accepted/in progress) and "Done" (completed in the last 30 days); urgent first; clear "Waiting to send" markers for actions not yet delivered; an offline/online indicator; pull to refresh; polling about every 30 s while open.
3. **Task detail:** number, title, details, customer name, phone (tap to call), address (tap to open maps), priority, due time, what the worker has done so far. Big buttons: Accept / Decline (asks for a reason) / Start / Complete.
4. **Complete:** signature pad (PNG, at most 300 KB; shrink before sending), recipient name (required when `requiresSignature`), optional note, a position only if the phone really has a fix (ask permission; never send a made-up one), a confirmation screen. Works fully offline and sends later.
5. **Failures:** show the server's `message` as it is; handle 401 (removed phone: clear token, back to pairing), 409 (task changed: refresh, keep the worker's proof), 429, and no network.
6. **Settings:** worker name, server address, language, "forget this phone", app and API version.

## Engineering requirements
- Recommended stack: **Flutter** (one codebase, Android first, iOS later), a local database (drift or sqflite) for tasks and the outgoing action queue, secure storage for the token, a signature-pad package, `mobile_scanner` for the QR. If you choose native Kotlin + Compose instead, say why.
- Offline-first exactly as in "Offline behaviour" of API.md: a queue with stable `requestId`s, ordered sending, safe replays, the server's answer is the truth, never show a task as completed before the server confirmed it.
- Security: HTTPS only with the pinned fingerprint; no token in logs; clear all data on "forget this phone" and on a 401.
- **No fabricated data anywhere:** an empty list says "No tasks right now", never sample tasks. A number or time on screen is real or shows "—".
- Testing: build a small **mock server** that implements API.md (including replay, BAD_STATE, NOT_YOURS and 401) and write real tests: unit tests for the queue and sync logic with hand-computed expectations, widget tests for each screen, and a few integration tests against the mock. **Mutation-test** the queue/sync logic (break it on purpose; the tests must fail).
- Accessibility and low-end phones: large touch targets, high contrast, no heavy animation, works at 1.3x font scale, starts in under 3 s on a 2 GB phone.
- Deliver in small committed stages with a changelog and a README (how to run, test, and point the app at a real desk later). **Zip and save after every stage** (the sandbox can reset without warning). Do not invent API fields: if you need something the contract lacks, write it as a proposed change to API.md and keep working against the mock.

## Do NOT
Talk to the desktop database or the LAN mode; keep the token anywhere but the secure store; trust the phone's clock for anything the server decides; add chat, maps or photos before version 1 works end to end.

## Ask the owner early (do not assume)
Android only first? Minimum Android version? App name and icon? How will it be distributed (Play Store or a direct APK)? Will workers use their own phones (then the pairing screen should explain that the desk can remove the phone at any time)?
