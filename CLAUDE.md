# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project

University Java course project (Java Application Programming, 24KTPM2, team "RushDL - 13"): a chat system with a Swing user client, a Swing admin client, and a Spring Boot TCP server backed by PostgreSQL. The assignment spec is `docs/Final Project.pdf`.

**State:** Version 1 (UI and database design) is submitted. In Version 2 both subsystems (Admin F13–F21, User F01–F12) work end to end through the server. What is left is release and submission work: `.claude/tasks.md`.

**Documents:** `docs/AGENT.md` (team, ownership, F-codes), `docs/SERVER_GUIDE.md` (setup, config, network, adding a service, shared data rules, limits), `docs/ADMIN_UI.md`, `docs/USER_UI.md` (both apps as built), `script/README.md` (database, sample data, binary formats).

**Reports:** V1 (submitted, do not edit) in `docs/report version 1/`, V2 in `docs/report-v2/`. Entry point `main.tex`; keep the `config/ cover/ sections/ images/` siblings in place. In V2, missing content is marked `\placeholder{...}` (red in the PDF); none may be left at submission.

Everything is in English: code, UI labels, docs and report. Member names keep their Vietnamese spelling.

## Commands

Run from the repo root (PowerShell). Java 21, Maven via wrapper.

```powershell
.\mvnw.cmd verify                                   # build + test all modules
.\mvnw.cmd -pl src/admin-client -am test            # one module (plus its deps, i.e. common)
.\mvnw.cmd -pl src/admin-client -am test "-Dtest=AdminUiTest#lockAndUnlockShareOneAccountStateAndHistory" "-Dsurefire.failIfNoSpecifiedTests=false"

# server tests on a real database (they wipe and reload it; the URL must contain "test")
$env:CHATAPP_TEST_DB_URL = "jdbc:postgresql://localhost:5433/chatapp_test"
$env:CHATAPP_TEST_DB_PASSWORD = "<password>"
.\mvnw.cmd -pl src/server -am verify
```

Without `CHATAPP_TEST_DB_URL` the database tests are **left out** and the build is still green: check the server test count and `Skipped: 0` before calling server code tested.

**Run:** there is no exec or Spring Boot Maven plugin yet. Start `chatapp.server.ServerApp` from the IDE with the repo root as working directory, then the apps:

```powershell
java -cp "src/admin-client/target/classes;src/common/target/classes" chatapp.admin.AdminApp
java -cp "src/user-client/target/classes;src/common/target/classes" chatapp.user.UserApp      # add --preview for no server
```

Sample sign-ins use the password `chatapp123` (`admin`; `mayachen`; `linhng` is locked). PostgreSQL 17 runs on port 5433 (Docker container `chatapp-db`).

**Configuration:** one gitignored `chatapp.properties` in the working directory (copy `chatapp.properties.example`), or any file given with `-Dchatapp.config=<path>`.

## Architecture

Maven multi-module build. Root `pom.xml` (groupId `vn.rushdl.chatapp`) owns all versions. Modules live under `src/<module>/` with standard Maven layout.

| Module | Root package | Layers |
| --- | --- | --- |
| `common` | `chatapp.common` | `net` (wire), `service` (`UserService`, `AdminService`), `dto`, `enums` |
| `server` | `chatapp.server` | `network` (TCP) → `service`, `service/user` → `dao`, `dao/user` (plain JDBC); `model`, `config` |
| `admin-client` | `chatapp.admin` | `ui` (Swing), `network` |
| `user-client` | `chatapp.user` | `ui` (Swing), `net` (reconnecting link), `crypto` (group encryption), `preview` |

Constraints:
- All three apps depend only on `common`; clients never depend on `server` and never talk to PostgreSQL. Everything goes through the server over raw Java TCP sockets.
- Server uses `spring-boot-starter` with `spring.main.web-application-type=none`: no web starter, no WebSocket, no JPA/ORM. DAOs use JDBC directly. Only `server` has the PostgreSQL driver.
- Authorization is enforced on the server; separate client apps are not a security boundary.
- Secrets live only in the gitignored `chatapp.properties`, never in `application.properties` or git.
- Encryption is end to end: the server stores only public keys, wrapped keys and ciphertext.
- The server's time zone is forced to `Asia/Ho_Chi_Minh`; reporting days and months use `dao/Times.ZONE`. Every reporting period is a calendar year.
- Wrong sign-ins (both apps) are limited per client IP by one shared `SignInGuard` (5 tries / 15 minutes).
- A reply is one wire message of at most 4 MB and 100,000 objects: cap long lists.

### UI

- Both apps: `shared/Ui` holds colors, fonts and widget factories; reuse it instead of styling components ad hoc. Its widgets turn off Swing's HTML rendering so user text shows as typed; keep that for any new component showing user text.
- Tests find buttons by text and check `JTable` column names, so renaming a label or header breaks `AdminUiTest` / `UserUiTest`.
- Admin screens call the service through `shared/Background` (`swing()` in the app, `INLINE` in tests) and drop stale replies with a request ticket. The user app runs only the slow calls (sign in, password reset, AI) off the Swing thread.
- Admin: `AdminFrame.createContent()` builds the workspace on the in-memory `PreviewAdminService`; screens extend `shared/Screen` and share one `PeriodPicker` and one `AdminService`.
- User: `UserFrame` runs on `UserService`: `EncryptingUserService` around `ReconnectingUserService` in the app, `PreviewServer` in tests and `--preview`.
- `preview/PreviewData` (admin) and `preview/SampleData` (user) are one sample data set: change both together. It is smaller than `script/sample_data.sql` and does not match it one to one. `sample_data.sql` is edited by hand, never regenerated.
