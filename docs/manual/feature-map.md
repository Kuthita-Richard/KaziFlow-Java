# Features: where they are and what they touch

| Module | Use it for | Connects to |
|---|---|---|
| Dashboard | Today at a glance | Reads sales, stock, money owed |
| Sales & POS | Selling, receipts, history, returns | Reduces stock; credit sales go to Money owed; delivery button feeds Delivery |
| Inventory | Products, stock take | Sales and purchases change the quantities |
| Batch & Expiry | Lots with expiry dates | Inventory; expiry alerts |
| Purchases | Suppliers, orders, receiving, returns, payables | Receiving raises stock; large receipts can need approval |
| Deni Book | Informal debts, and the Money owed tab | Customers; Finance; credit limits |
| Quotations | Price offers | Convert into a sale |
| Delivery | Deliveries, locations, rates, Dispatch | Sales; employees as riders and workers |
| Employees | Staff, attendance, leave | Payroll; dispatch; permissions |
| Payroll | Salary runs and deductions | Employees, attendance |
| Finance | Income, expenses, summaries | Management figures, not statutory books (no ledger) |
| Reports | Analysis and export | Reads the other modules |
| Appointments | Bookings | Customers, services |
| Patients | Patient records | Appointments |
| Restaurant | Tables and orders | Sales, stock |
| Workshop | Job cards | Customers, parts |
| Gym | Members and plans | Customers |
| Laundry | Laundry orders | Customers |
| Hotel | Rooms and stays | Customers |
| Fuel Station | Tanks, pumps, shifts | Sales |
| School Canteen | Student balances | Sales |
| SACCO / SHG | Members, savings, loans | Its own records; nothing posts to Finance |
| Settings | Business, users, tax, network, backups, custom modules | Everything |
| Help & Support | Help and system information | — |

## How money and stock move
- Cash sale: stock down; counted as sales and cash.
- Credit sale: stock down; counted as sales; **not** cash until a receipt is recorded.
- Receipt: lowers what the customer owes. Reversing it puts the debt back.
- Return (cash sales only): stock up; cash refund recorded as an expense.
- Purchase received: stock up; unpaid amount shows as payable.
