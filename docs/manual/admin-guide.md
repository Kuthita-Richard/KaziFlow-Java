# Owner and administrator

## First day
1. Change the administrator password (the first one is printed in the project README, so treat it as public): **Settings**, Users & Access.
2. **Edit Business Details**: name, address, tax details.
3. Choose the business type; switch modules on or off.
4. Set tax and payroll rates. Confirm them with your accountant.
5. Take a backup and keep a copy off this computer.

## Users and permissions
**+ Add New User**, then **Manage Positions & Access** to choose what each position may do. New passwords need letters and numbers.

| Permission | Lets a person |
|---|---|
| Sell on credit | Make pay-later sales |
| Exceed credit limits | Set limits and sell past them |
| Receive customer payments | Record money against debts |
| Reverse customer receipts | Cancel a receipt; change credit settings |
| Approve leave | Approve leave |
| Manage leave and attendance setup | Set leave types, days |
| Assign tasks to workers | Use dispatch |
| Manage task types and worker phones | Set up dispatch |
| Approve receiving large purchase orders | Approve big receipts |
| Approve large stock count adjustments | Approve big stock changes |
| Manage approval rules | Set those thresholds |
| Use the AI assistant | Ask the assistant; business figures go to the AI provider |

## Settings you can change without a developer
- **Sign-in security** (Users & Access): wrong attempts, lockout minutes, password length, idle sign-out (0 = never).
- **Credit settings** and **Customer limits** (Deni Book, Money owed): days to pay, overdue bands, stop credit while overdue, limit per customer.
- Payment methods, document numbering, currency, language, approval rules, leave types, working week, holidays.

## Several computers
Join them by cable or your private network. Host: **Settings**, Network / Multi-Computer, "Host for other computers"; note the address and connection code; restart. Others: "Connect to another computer", enter them, **Test Connection**, save, restart. Allow the port (8765 unless changed) through the host's firewall. A computer with the code is trusted with your data. **New code** disconnects all. Avoid the shared-file option.

## M-Pesa
**Settings**, M-Pesa: your keys, till number, passkey and a **callback address you control** (https). Payment prompts are refused until the address is set.

## Backups and safety
**Data Management**: **📦 Backup Now** and **♻ Restore** (Ctrl+B also backs up). Restoring has not been tested: try it on a spare copy before you rely on it. The data is in the folder `KaziFlowERP` in your user folder, file `kaziflow.db`. **Audit Trail** shows who did what; **Verify Chain Integrity** checks it.
