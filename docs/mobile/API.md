# KaziFlow mobile API, version 1 (the contract; the gateway that serves it is NOT built yet)

**Purpose.** A worker's phone receives tasks handed out by the front desk, accepts or declines them, starts them, and completes them with proof (a signature), without meeting the desk. The desk side is `services/DispatchService` (built and tested, v12.7). This file is the contract the phone app is built against; the desk builds the HTTPS gateway to match it. The phone app can be built NOW against a mock server that follows this file.

**The phone must never use the existing LAN mode** (`network/NetworkServer`): it executes any SQL it is sent, with no login or encryption. The mobile gateway is a separate, narrow, authenticated HTTPS service.

## Transport and security
- HTTPS only, served by the desk computer on the local network (same Wi-Fi) at `https://<desk-ip>:<port>`. The certificate is self-signed; the pairing QR code carries the address, the port AND the certificate's SHA-256 fingerprint, and the app pins that fingerprint (trust on first use through the QR). No plain HTTP.
- Authentication: `Authorization: Bearer <token>` on every call except `/health` and `/pair`. The token is returned ONCE by `/pair`; the app keeps it in the platform secure store (Android Keystore). The server keeps only its SHA-256.
- All times are UTC text `yyyy-MM-dd HH:mm:ss`; the phone converts for display. JSON, UTF-8. Every worker action carries `requestId` (a fresh UUID per user action, at most 80 characters).
- Limits: signature PNG at most 300 KB; request body at most 1 MB; rate limits per phone and per address; pairing is paused after 5 wrong codes in 10 minutes.

## Endpoints
`GET /api/v1/health` (no auth) -> `{"service":"kaziflow","apiVersion":1,"serverTime":"..."}`

`POST /api/v1/pair` (no auth) `{"code":"123456","deviceName":"Wafula's Tecno"}`
- 200 `{"token":"...","employeeId":7,"workerName":"Wafula Barasa","businessName":"...","serverTime":"..."}`
- 400/401 `{"error":"That code is wrong or has expired. Ask the desk for a new one."}`; 429 `{"error":"Too many wrong codes. Wait a few minutes and ask for a new code."}`

`GET /api/v1/me` -> `{"employeeId":7,"workerName":"...","deviceId":3}`; 401 `{"error":"This phone was removed. Pair it again."}` (the app must clear its token and show the pairing screen).

`GET /api/v1/tasks?since=<UTC time, optional>` -> `{"serverTime":"...","tasks":[Task,...]}`
- Without `since`: all unfinished tasks plus those changed in the last 30 days. With `since`: tasks changed AFTER that time. Oldest change first; keep the last `updatedAtUtc` seen as the next `since`.
- Cancelled and declined tasks are included so the phone learns of them. Only the signed-in worker's own tasks are ever returned.

`POST /api/v1/tasks/{id}/accept` `{"requestId":"..."}`
`POST /api/v1/tasks/{id}/decline` `{"requestId":"...","reason":"Truck broke down"}` (reason at least 3 characters)
`POST /api/v1/tasks/{id}/start` `{"requestId":"..."}`
`POST /api/v1/tasks/{id}/complete` `{"requestId":"...","recipientName":"Mama Njeri","note":"left at the gate","signaturePngBase64":"...","lat":-0.0917,"lon":34.768}`
- `signaturePngBase64` and `recipientName` are required when the task's `requiresSignature` is true; `note`, `lat`, `lon` are optional (send a position only if the phone really has one).

Every action answers `{"ok":true|false,"code":"OK|BAD_STATE|NOT_YOURS|NOT_FOUND|INVALID|ERROR","message":"plain words to show the worker","replayed":false,"task":Task|null}` with HTTP 200 (ok), 409 (BAD_STATE), 403 (NOT_YOURS), 404 (NOT_FOUND), 422 (INVALID), 401 (not signed in), 429 (too many requests), 500 (ERROR). These codes and messages are exactly what `DispatchService.Outcome` returns.

## Task object
`{"id":12,"number":"TSK-0012","typeId":1,"typeName":"Delivery","requiresSignature":true,"title":"Deliver 20 bags of cement","details":"gate 3","customerName":"Mama Njeri","customerPhone":"0711 222 333","address":"Kisumu, Milimani","refType":"sale","refId":42,"status":"assigned|accepted|in_progress|completed|declined|cancelled","priority":"normal|urgent","dueAtUtc":null,"createdAtUtc":"...","updatedAtUtc":"...","acceptedAtUtc":null,"startedAtUtc":null,"completedAtUtc":null,"reason":null,"completionNote":null,"recipientName":null,"hasSignature":false,"version":3}`

## Lifecycle
`assigned -> accepted -> in_progress -> completed`. A worker may decline from `assigned` or `accepted` (a reason is needed); the desk may cancel or reassign. `completed` and `cancelled` are final. Completing needs `accepted` or `in_progress` (the app may offer "Complete" straight after "Accept"). A worker cannot act on a task that is not theirs.

## Offline behaviour (the app's job)
1. Keep a local copy of the tasks and a queue of actions not yet sent. Each action gets its `requestId` WHEN THE WORKER TAPS and keeps it for every retry.
2. Send the queue in order when there is a connection. Sending the same `requestId` again is safe: the server answers the same thing with `replayed:true` and does nothing twice.
3. The server's answer is the truth. If an action fails with `BAD_STATE` (for example the desk cancelled the task while the worker was offline) show the message, mark the action rejected, and KEEP the proof (signature picture, name) so the worker can show it.
4. Never invent state locally: a task shows `completed` only after the server said so; until then show "Waiting to send".
5. Poll `/tasks?since=` about every 30 seconds while the app is open (the desk PC cannot push to a phone by itself). Push notifications need a relay and are out of scope for version 1.

## Not in version 1
Photos of delivered goods, chat, route maps, a cloud relay (phones away from the shop's Wi-Fi), iOS push.
