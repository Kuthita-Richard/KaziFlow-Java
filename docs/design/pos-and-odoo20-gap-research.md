# Owner's to-do list (25 Dec 2026): what the code has, what it lacks

Code claims come from searching and reading `src/main/java`. Nothing was tried with real hardware.
The wording of the to-do matches public descriptions of Odoo 20 (released 24 Sep 2026; third-party write-ups, e.g.
onestopodoo.com/blogs/whats-new-in-odoo-20, say its AI features need paid credits).

## Checkout hardware (ports belong to the PC; the software has to drive the devices)
| Device | Today | Needed |
|---|---|---|
| USB barcode scanner (types like a keyboard) | Works by design: exact SKU/barcode + Enter. The "Scan" button only focuses the box | Test with a real scanner |
| Receipt printer | Writes a .txt file and asks the OS to print it. No printer choice, paper width, cut | ESC/POS over USB (installed printer) and LAN (port 9100), with a setting and test print |
| Cash drawer | None | Pulse through the receipt printer on cash sales, permission for manual open, audit entry |
| Customer display | None | Second-monitor window (VGA/HDMI); serial pole displays later |
| LAN | Secured in v12.7 | Two-machine test |
| Scan sound | None found | Small, optional |
| Touch screen | Not verified | Check target sizes on a real terminal |

## AI and offline
| Item | Today | Approach |
|---|---|---|
| Sales order from email | Email is send-only; AI is a chat with no actions | Read a pasted email first (mailbox later). AI proposes a DRAFT; a person confirms |
| Audit for reconciliation errors | No ledger | Fixed rules first (M-Pesa vs sales, stock vs movements, till totals). AI may explain, not decide |
| Draft purchase orders from stock | Low-stock query and `PurchaseDraft` exist; not connected | Rules, no AI needed: group by supplier, draft, approve. Confirm products carry a supplier |
| Website from a prompt | None | Recommend not building: a different product (hosting, domains, security) |
| Full offline | The desktop already works without internet. AI, M-Pesa, SMS, email need it. A LAN client needs the host | Offline tills would need sync and conflict rules: a large design job. Phone app: queue actions (worker actions are already idempotent) |

Before any AI that acts: remove the default admin login from the AI prompt, add a permission gate to the AI panel, and decide what
customer data may be sent to a third party (Data Protection Act).

## Proposed order
1. P0 security remainder. 2. Finish dispatch desk screens and phone gateway. 3. Receipt printer and cash drawer.
4. Low stock to draft purchase order. 5. Email to draft sales order. 6. Reconciliation checks. 7. Customer display.
