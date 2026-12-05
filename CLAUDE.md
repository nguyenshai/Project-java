# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project

University Java course project (Java Application Programming, 24KTPM2, team "RushDL - 13"): a chat system with a Swing user client, a Swing admin client, and a Spring Boot TCP server backed by PostgreSQL. The assignment spec is `docs/Final Project.pdf`; the submitted V1 LaTeX report lives in `docs/report version 1/` and the V2 report in `docs/report-v2/` (entry point `main.tex` in each; keep the `config/ cover/ sections/ images/` siblings in place because `\input` and image paths are relative). In V2, missing content is marked `\placeholder{...}` (red in the PDF, defined in `config/preamble.tex`); none may be left at submission. Everything is in English: the report, README, `docs/*.md`, code and UI labels (the spec sets no language; member names keep their Vietnamese spelling). See `docs/AGENT.md` (project rules, F-codes), `docs/SERVER_GUIDE.md` (V2 server and network guide: DB setup, config, `RpcClient`, adding a service, wire rules), `docs/ADMIN_UI.md` (admin UI reference), `docs/UI_PLAN.md` (V1 plan by report task) and `docs/USER_UI.md` (User UI as built: pre-login flow + Chat/Group/Friend/Account pages, rules, tests). The V2 task lists are `.claude/tasks_trung.md` and `.claude/tasks_hai.md`.

Version 1 (UI and database design) is submitted; Version 2 (working system) is in progress. **Current state:** the **Admin subsystem works end to end**: `admin-client` signs in through the server (`AdminClient` → `RpcClient`) and every screen (F13–F21) calls `chatapp.common.service.AdminService`; the server (`chatapp.server.ServerApp`) implements it over PostgreSQL. `common` holds the wire contract (`net`: `RpcClient`, `Call`, `Reply`, `ServerEvent`, `Wire`, `ClientConfig`; `service`: `AdminService`; `dto/admin`, `enums`). `user-client` still has the V1 User UI (F01–F12) driven by an in-memory `chatapp.user.preview.PreviewServer` (sign in as `mayachen` / `chatapp123`; `linhng`, `owentran`, `ryanh` are locked; launch `chatapp.user.UserApp`); Hải's `UserService` is not built yet. `script/` holds the PostgreSQL 17 schema (`create_database.sql`) and the team's shared sample data (`sample_data.sql`, edited by hand and never regenerated; 25 accounts with simulated activity 1 Oct–19 Nov 2026, every password `chatapp123`); see `script/README.md` for formats. The sample data is richer than the Swing previews' in-memory data and does not match it one to one. Every reporting period is a calendar year (shared `PeriodPicker`).

## Commands

Run from the repo root (PowerShell). Java 21 (`maven.compiler.release=21`), Maven via wrapper.

```powershell
.\mvnw.cmd verify                                   # build + test all modules
.\mvnw.cmd -pl src/admin-client -am test            # one module (plus its deps, i.e. common)
.\mvnw.cmd -pl src/admin-client -am test "-Dtest=AdminUiTest#lockAndUnlockShareOneAccountStateAndHistory" "-Dsurefire.failIfNoSpecifiedTests=false"

# server tests on a real database (they wipe and reload it; the URL must contain "test")
$env:CHATAPP_TEST_DB_URL = "jdbc:postgresql://localhost:5433/chatapp_test"
$env:CHATAPP_TEST_DB_PASSWORD = "<password>"
.\mvnw.cmd -pl src/server -am verify
```

Without `CHATAPP_TEST_DB_URL` the database tests are **skipped** and the build is still green: check `Skipped: 0` before calling server code tested.

**Configuration:** one gitignored `chatapp.properties` in the working directory (copy `chatapp.properties.example`), or any file given with `-Dchatapp.config=<path>`. Clients read `server.host` / `server.port` (default `localhost:5555`); the server also reads `db.url`, `db.user`, `db.password` (default `jdbc:postgresql://localhost:5433/chatapp`, `postgres`). PostgreSQL 17 runs on port 5433 (Docker container `chatapp-db`, see `docs/SERVER_GUIDE.md`).

**Run:** there is no exec or Spring Boot Maven plugin. Start `chatapp.server.ServerApp` from the IDE with the repo root as working directory, then `chatapp.admin.AdminApp` (sign in as `admin` / `chatapp123` from the sample data). The admin UI can also run after compiling with
`java -cp "src/admin-client/target/classes;src/common/target/classes" chatapp.admin.AdminApp`.

## Architecture

Maven multi-module build. Root `pom.xml` (groupId `vn.rushdl.chatapp`) owns all versions (Spring Boot 3.5.16 BOM, JUnit 5.13.4 BOM, PostgreSQL driver 42.7.14) and adds JUnit Jupiter to every module. Modules live under `src/<module>/` with standard Maven layout inside each.

| Module | Root package | Intended layers |
| --- | --- | --- |
| `common` | `chatapp.common` | `net` (wire), `service` (contracts), `dto`, `enums` |
| `server` | `chatapp.server` | `network` (TCP) → `service` → `dao` (plain JDBC) / `model`, `config` |
| `admin-client` | `chatapp.admin` | `ui` (Swing), `network` (TCP client) |
| `user-client` | `chatapp.user` | `ui` (Swing), `network` (TCP client) |

Design constraints stated in README (keep to them when implementing):
- All three apps depend only on `common`; clients never depend on `server` and never talk to PostgreSQL directly — everything goes through the server over raw Java TCP sockets.
- Server uses only `spring-boot-starter` with `spring.main.web-application-type=none` — no web starter, no WebSocket, no JPA/ORM. DAOs use JDBC directly. Only `server` has the PostgreSQL driver.
- Admin vs. user authorization must be enforced on the server; separate client apps are not a security boundary.
- Do not put DB passwords in `application.properties`. Secrets live only in the gitignored `chatapp.properties` (`application-local.properties` and `.env*` are gitignored too).
- The server's JVM time zone is forced from the old Windows name `Asia/Saigon` to `Asia/Ho_Chi_Minh` (PostgreSQL 17 rejects the old name). Reporting days and months use `Asia/Ho_Chi_Minh` (`dao/Times.ZONE`).
- Wrong admin sign-ins are limited per client IP by one shared `SignInGuard` (5 tries / 15 minutes); see `docs/SERVER_GUIDE.md`.

### Admin client UI structure

- `AdminFrame` shows `login/AdminLogin` first (separate from the User login); signing in (`network/AdminClient`, one connection, reconnects on the next sign-in) builds the workspace, Sign Out returns to login, and a lost connection returns to login with a message. `AdminFrame.createContent()` builds the signed-in workspace (sidebar + `CardLayout` content) on the in-memory `PreviewAdminService`; `createContent(onSignOut, name, service, background)` builds it on any `AdminService`; `AdminFrame.createLogin(authenticator, onSignedIn)` builds the login page. Screens call the service through `shared/Background` (`swing()` in the app, `INLINE` in tests) and drop stale replies with a request ticket. Tests use `createContent()` directly and drive navigation by finding buttons by text and calling `doClick()`, then asserting on `JTable` column names — so renaming button labels or column headers breaks `AdminUiTest`.
- Screens (`accounts/Accounts`, `history/History`, `groups/Groups`, `moderation/Moderation`, `analytics/Analytics`) extend `shared/Screen`, which provides `page(title)` and `display(page)` (rebuilds the scrollable body on each render).
- `shared/Ui` is the single source of colors, fonts, and widget factories (`button`, `table`, `rows`, `onRow`, `tabs`, `search`, `icon`, …). Icons load from `src/main/resources/images/admin/<name>.png` (with `-active` variants for the selected sidebar item). Reuse these helpers rather than styling Swing components ad hoc.
- `shared/PeriodPicker` provides the year-based reporting period (`Range.year/month`) shared across reporting screens; all screens share one `PeriodPicker` and one `AdminService` from the workspace.
- `preview/PreviewData` (exposed as an `AdminService` by `preview/PreviewAdminService`) is the in-memory stand-in for the server, used by tests and the screenshot previews: Java records (`User`, `SignIn`, `Friend`, `Group`, `Report`, `LockAction`, …) with a fixed clock `PreviewData.NOW = 2026-11-11T12:00`. Groups are keyed by numeric `id` (never by name); the signed-in admin is `PreviewData.ADMIN_NAME = "Admin"`. It is the same sample data set as the User client's `chatapp.user.preview.SampleData` (same accounts, locks, friendships, groups, messages, spam reports): change both together. Mutations (e.g. lock/unlock) update shared state and history so every screen stays consistent.
- Report screenshots in `docs/report version 1/images/admin-swing-*.png` document this UI; update them when visible UI changes.
