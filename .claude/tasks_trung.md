# V2 Tasks: Trung (shared base + Admin F13–F21)

Do them in order. Full plan: [`plan_version_2.md`](plan_version_2.md). Hai's list: [`tasks_hai.md`](tasks_hai.md).
Dates are proposed.

## Tasks

### Part 0: Contracts (28–29/11)
- [ ] **T0 Housekeeping.** Commit the pending cleanup (`docs/AGENT.md`, moved `Report-V1.pdf`, removed Figma plugin). Commit and push these three `.claude/*.md` plan files so Hai has them. Get the self-assessment template and the real deadline.
  - Done: `main` is clean and pushed.
- [ ] **T1 Shared contract. Do this first, Hai needs it (day 1).**
  - `common`: `ServiceException` (copy from user-client, add the codes), `Call`, `Reply`, `ServerEvent`, `Anonymous`.
  - `server/pom.xml`: add `spring-boot-starter-mail` and `jackson-databind` (for Hai).
  - `chatapp.properties.example`; add `chatapp.properties` to `.gitignore`.
  - Done: `verify` green, pushed to `main`, Hai told.

### Part 1: Base (30/11–02/12) → G1
- [ ] **T2 `RpcClient` + `ClientConfig`.** Proxy, reader thread, timeout, events, `DISCONNECTED`.
  - Done: test with a fake server covers a result, a `ServiceException`, an event, and a dropped connection.
- [ ] **T3 Server base.** Main class, config loading, TCP accept loop, dispatcher, `Session`, role checks, `@Anonymous`, `EventHub`, input filter.
  - Done: tests show an unsigned or wrong-role call gets `NOT_SIGNED_IN` / `FORBIDDEN`, and a non-interface method is refused. Server starts.
- [ ] **T4 Data base.** `Db.tx`, `PasswordHasher` (format in `script/README.md`), `AccountDao`, test base class using `CHATAPP_TEST_DB_URL`. Write the DB setup steps for Hai.
  - Done: `PasswordHasher` accepts `chatapp123` against a hash from `sample_data.sql`.
  - **Tell Hai when T3 + T4 are on `main`.**
- [ ] **T5 Admin sign in, end to end.** First version of `AdminService` (`signIn`, `signOut`), server side, `AdminLogin` uses it.
  - Done: `admin` / `chatapp123` signs in; a user or locked account is refused.
  - **G1:** Hai's user sign-in works too.

### Part 2: Admin core (03–07/12) → G2
- [ ] **T6 Users (F13).** Add records in `dto/admin` and methods to `AdminService`. Make `PreviewData` implement it (through a `PreviewAdminService`), then move `Accounts` to the interface (long ids, no direct list access). Server: list with name / username / status filter, add, edit, soft delete, lock / unlock (+ `account_lock_log` + kick), set password, login history, friends.
  - Fix: gender list must match the database (no "Not specified"); password ≥ 8; make "Update password" really save.
  - Done: server tests for add, duplicate, soft delete, lock + log; `AdminUiTest` green.
- [ ] **T7 Account History (F14, F17).** Sign-in list by time; new accounts in the year. Move the screen to the interface.
- [ ] **T8 Chat Groups (F15).** List, name filter, members, group admins, Activity and Monitoring (from `message` + `group_event`; encrypted text shows only "sent an encrypted message").
- [ ] **T9 Spam Reports (F16).** List, sort, filter by year and username, detail, lock from report (stores `spam_report_id`), By account view.
  - Done for T7–T9: each screen shows `sample_data.sql` figures; tests green.

### Part 3: Analytics and release (08–11/12) → G3
- [ ] **T10 Analytics (F18–F21).** Registrations per month, friend counts (direct, with friends of friends, `= < >` filter), active users (opens, people, groups, `= < >`), active users per month (distinct users). Default year = current year. After this, admin screens no longer read `PreviewData` directly.
  - Done: SQL counting tested against known sample rows.
- [ ] **T11 Release build.** `release/server.jar`, `admin.jar`, `user.jar`, `chatapp.properties`. Server: Spring Boot repackage. Clients: shaded jar with `common`. Add a short `release/README.txt` (set up DB, edit config, start order).
  - Done: from an empty folder, edit only the config file and all three jars run.
- [ ] **G3:** cross-check every F01–F12 feature of Hai's; list bugs. Feature freeze 11/12.

### Part 4: Ship (12–15/12) → G4
- [ ] **T12 Report V2.** Draft is in `docs/report-v2/` (search `\placeholder` for what is left). Update team, tasks, contributions (sum 100); add highlights, system design (protocol, layers, security, limits), DB design, Admin user guide with pictures, YouTube and GitHub links, AI declaration. Merge Hai's sections (due 13/12). State the year-period rule.
- [ ] **T13 Submit.** Record the demo video together. Fill the self-assessment. Add your commit screenshots to `git/`. Update `README.md`, `CLAUDE.md`, `docs/*.md`. Build the zip: `src/` (plus the Maven files needed to build), `release/`, `script/`, `git/`, report, self-assessment. Test it on a clean database. No real passwords or API keys inside.

## Context and rules

### What you own
`admin-client/**`, `common` (`ServiceException`, `net/`, `AdminService`, `dto/admin/`), server base and `service/admin`, `dao/admin`, all `pom.xml`, shared config files, release, report assembly.
Hai owns `user-client/**`, `UserService`, `dto/user/`, `service/user`, `dao/user`. Ask before editing them.

### The contract (details: plan section 3)
- Two interfaces in `common/service`. Server implements them per session; clients get a proxy from `RpcClient`.
- Method names are unique; arguments and results are `Serializable`.
- Events only say "something changed" (`ServerEvent(type, targetId)`); the client asks again.
- The server checks role, membership and rights. Never trust ids from a client.
- Lock / delete: update status → write `account_lock_log` (lock / unlock) → `EventHub.kick`.
- Hai writes `group_event` and `spam_report` in the format in plan 3.4; your screens read them.
- Times: `Asia/Ho_Chi_Minh`; period = calendar year.

### Hai is waiting on you for
| What | By |
| --- | --- |
| T1 | 28/11 |
| T3 + T4 | 01/12 |
| `release/` jars to test | 10/12 |

### Rules
- Work on branch `trung`. Merge `main` in daily; push to `main` only when `.\mvnw.cmd verify` is green.
- Contract or shared-file change: small separate commit, push the same day, tell Hai.
- Server tests skip without `CHATAPP_TEST_DB_URL`: check the skip count before ticking a task.
- UI tests find buttons and columns by text: rename them only together with tests, report and screenshots.
- Visible UI change → new 1280×800 screenshot.
- No DB, mail or LLM secrets in git.
- Daily update to Hai: done, next, blocked, contract changes.
