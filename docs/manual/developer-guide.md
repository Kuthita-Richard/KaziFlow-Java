# Adding or changing a feature

1. Read `docs/HANDOFF.md` and the design under `docs/design/`.
2. Rules belong in one service (for example `services/Receivables`, `security/LoginSecurity`), not in screens.
3. Numbers, names and lists come from settings or the database.
4. A new screen is a module (`modules/`) or a tab of one. Use named colours (`-c-…`) and `utils/WrapRow` for rows that may not fit.
5. Schema: create if missing; add columns, never drop. Money is added in cents.
6. Permissions: `SpecialPermissions.register`. Document numbers: `NumberSequence.DocType`.
7. Write a check with hand-worked figures, then break the code on purpose and see it fail.
8. Update the changelog and the manual (README "The rule"), then commit.
