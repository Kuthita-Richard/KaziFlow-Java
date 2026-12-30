# KaziFlow ERP manual

| If you are | Read |
|---|---|
| Serving customers | [user-guide.md](user-guide.md) |
| Looking for "where is…?" | [quick-reference.md](quick-reference.md) |
| Wondering how one part affects another | [feature-map.md](feature-map.md) |
| The owner or administrator | [admin-guide.md](admin-guide.md) |
| Seeing a message or something wrong | [troubleshooting.md](troubleshooting.md) |
| A developer chasing a bug | [debugging.md](debugging.md) |
| A developer adding a feature | [developer-guide.md](developer-guide.md) |
| Asking what is not done or not tested | [known-limits.md](known-limits.md) |
| Asking what changed | [CHANGES.md](CHANGES.md) |

## The rule

Every change to the app updates the manual in the same commit:
1. a line in `CHANGES.md` naming the changelog file,
2. the page that tells people how to use it,
3. its row in `feature-map.md`,
4. `known-limits.md` if something is left out or untested.

`tools/checks/ManualCheck.java` fails when a module, permission, keyboard shortcut or changelog file is missing from the manual. It cannot tell whether the wording is right.

The pages were written from the code at v12.13. They have not been followed step by step on a Windows computer; correct anything that does not match what you see.
