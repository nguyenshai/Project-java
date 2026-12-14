# Version 2: decisions and remaining work

Replaces `plan_version_2.md`, `tasks_trung.md` and `tasks_hai.md` (see git history for them).
How the system works is in `docs/`; this file holds only what was decided and what is left.
Last checked: 14/12/2026.

## Done

- Contracts, TCP server, database layer (T0 cleanup, T1–T4, H0–H3).
- Admin F13–F21 on the real server (T5–T10).
- User F01–F12 on the real server, including mail, AI help and group encryption (G1, H4–H10).
- User parts of the V2 report and `docs/USER_UI.md` (H11, H12 except the demo video).

## Left to do

Dates in the old plan were proposals (freeze 11/12, submit by 15/12). **Confirm the real deadline first.**

| # | Task | Owner |
| --- | --- | --- |
| 1 | Commit the current changes on `trung` (bug fixes, connection pool, AI model fallback, docs) and merge to `main` | Trung |
| 2 | **T11 Release build:** `release/` with `server.jar`, `admin.jar`, `user.jar`, `chatapp.properties` and a short `README.txt`. Server: Spring Boot repackage. Clients: shaded jar with `common`. Done when, from an empty folder, only the config file needs editing | Trung |
| 3 | Check the run commands in the V2 user guide against the release build | Trung |
| 4 | Record the demo video of both subsystems | Both |
| 5 | **T12 Report:** fill every `\placeholder{...}` in `docs/report-v2/` (submission date, video link, T11–T13 rows, user guide commands, AI tool row, reference access date) | Trung |
| 6 | Get the self-assessment template from the course page and fill it | Both |
| 7 | Add each member's V2 commit screenshots to `git/` (Hải's is there; Trung's image is from V1: check) | Each |
| 8 | **T13 Submit:** zip `src/` with the Maven files, `release/`, `script/`, `git/`, report, self-assessment. Test it on a clean database. No real passwords or API keys inside | Both |

The spec gives 0 points for a member with no commits, a wrong archive structure or an incomplete report.

## Decisions

| # | Decision |
| --- | --- |
| D1 | Each member builds server and client of their own subsystem. Trung: Admin, shared base, release, report assembly. Hải: User. |
| D2 | Time filters are a calendar year (one `PeriodPicker`). The spec says "choose a time range": state the year rule in the report. |
| D3 | Group encryption is end to end. |
| D4 | Wire format: Java object serialization over TCP with a class allow-list. |
| D5 | The contract is two interfaces in `common` (`UserService`, `AdminService`); a proxy sends the calls. |
| D6 | `PreviewServer` and `PreviewData` stay, for UI tests and offline work. |
| D7 | AI: any OpenAI-compatible endpoint. Mail: SMTP. Both are called by the server; keys live only in the config file. |

## Ownership

| Member | Owns |
| --- | --- |
| Trung | `admin-client/**`, `common/net`, `ServiceException`, `AdminService`, `dto/admin`, server base, `service` and `dao` (admin), all `pom.xml`, shared config, release |
| Hải | `user-client/**`, `UserService`, `dto/user`, `server/service/user`, `server/dao/user` |

Recent fixes by Trung touched Hải's files (server `service/user` and `dao/user`, user client): tell Hải.

## Check before the demo

| Case | Expected |
| --- | --- |
| Server stops while a client is open | Message, back to Sign in, no frozen window |
| Admin locks or deletes a signed-in user | That session ends at once |
| Another user's chat id, or a user calling an admin method | `FORBIDDEN` |
| Password reset or admin password change, then an encrypted group | New key pair, no crash, unreadable messages are labelled |
| Vietnamese text, emoji, `<html>`, too-long input | Shown as typed, or a field error |
| AI help with the real key; password reset with the real mail account | A reply; an email |

## If something is cut

Record it in the self-assessment. Do not cut a spec feature without both members agreeing.
