# Debugging (developers)

## Where to look
- Data: `<user home>/KaziFlowERP/kaziflow.db`; settings for LAN in `network.properties`, host identity in `lan-server.p12` / `.properties`.
- Run from a terminal to see messages; they are prefixed, e.g. `[DB]`, `[NetworkServer]`, `[LoginSecurity]`, `[Receivables]`.
- `[DB] Index skipped (table not yet created)` on a new database is normal.
- A copy of the database can be opened with any SQLite tool. Never edit the live one.

## Reproduce with a check
Each suite in `tools/checks/` uses its own temporary home folder and a real database:
`bash tools/sandbox-verify.sh --setup` once, then `bash tools/sandbox-verify.sh` to compile. See `docs/HANDOFF.md` for running a suite. Time-dependent work: `tools/checks/run-timezones.sh`.

## Traps that have already cost time
| Symptom | Cause |
|---|---|
| `SQLITE_BUSY_SNAPSHOT` | Read then write in one transaction: take the lock first (`BEGIN IMMEDIATE`, or write first) |
| `Invalid color specification` or unresolved `-c-…` | A named colour passed to `Color.web`, or a window without `main.css` |
| Text white on white | `-fx-background: transparent` on a scroll pane |
| Screen part stays light in dark mode | A typed hex colour; run `tools/tokenise-colours.py` |
| Client computer gets "not allowed over the network" | `network/SqlGuard` refuses that statement |
| A refused action "passes" in a test | Assert the exact message, not just failure |
| Stored times look 3 hours off | Stored UTC; convert with `utils/DbTime` |

## Layout and theme
`tools/checks/ResponsiveCheck` lists squeezed controls and unreadable text; `DarkDialogCheck` opens pop-ups in dark mode.
