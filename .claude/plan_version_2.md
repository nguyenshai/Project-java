# Version 2 Plan: ChatApp (RushDL - 13)

Written 28/11/2026. Member task lists: [`tasks_trung.md`](tasks_trung.md), [`tasks_hai.md`](tasks_hai.md).
This file holds the review, the decisions and the shared contract. The member files hold the steps.

## 1. Decisions

| # | Topic | Decision | From |
| --- | --- | --- | --- |
| D1 | Work split | Each member builds server **and** client for their own subsystem. Trung: Admin F13–F21, shared base, release, report assembly. Hai: User F01–F12. | Agreed 28/11 |
| D2 | Deadline | 2–3 weeks. Dates below are proposed: code freeze 11/12, submit by 15/12. **Replace with the real deadline.** | Agreed 28/11 |
| D3 | Time filter | Keep the year-only `PeriodPicker`. | Agreed 28/11 |
| D4 | Group encryption | Keep end-to-end (as in the V1 report). Build it last. | Agreed 28/11 |
| D5 | Wire format | Java object serialization over TCP with a class allow-list. No new library, records go through as they are. | Planner's call |
| D6 | API style | The contract is two Java interfaces in `common` (`UserService`, `AdminService`). A small proxy sends each call to the server. A new feature = one new method, no protocol code. | Planner's call |
| D7 | Preview models | `PreviewServer` and `PreviewData` stay and implement the interfaces. UI tests and UI work use them without a server. | Planner's call |
| D8 | LLM and email | LLM: any OpenAI-compatible HTTP endpoint. Email: SMTP (e.g. a Gmail app password). Both are called by the server; keys live only in the config file. | Planner's call |

D3 risk: the spec says "choose a time range" for Admin 4b, 5 and 8. State the year rule clearly in the V2 report.

## 2. Review: spec vs. current project

### What exists
- Both Swing UIs, navigable, on in-memory data, with `AdminUiTest` and `UserUiTest`.
- `script/create_database.sql` (16 tables) and `script/sample_data.sql` (25 accounts, real hashes and keys).
- Empty `common` and `server` modules. No server main class, no network code, no `release/`.

### Feature gap
Every feature F01–F21 has a screen. **None** reads or writes the database.

| Code | Beyond "connect it to the server and database" | Owner |
| --- | --- | --- |
| F01, F03, F05 | PBKDF2 password hashing | Hai |
| F02 | Locked / deleted / admin accounts refused by the server; record sign-in and app open | Hai |
| F04 | Real SMTP email; the new password must **not** be returned to the client (the V1 screen shows it) | Hai |
| F06–F09 | Live online status | Hai |
| F10 | Encrypted message reports carry a plain-text copy | Hai |
| F11 a–b | Real-time push, offline delivery | Hai |
| F11 c–g | Search in the database; encrypted text searched on the client | Hai |
| F11 h | Real LLM call | Hai |
| F12 a–f | Write `group_event` rows | Hai |
| F12 g | RSA + AES encryption, key sharing and rotation | Hai |
| F13 | Real add / edit / soft delete / lock / password. Lock and delete end the live session. Gender list offers "Not specified", which the database rejects | Trung |
| F14, F15, F17 | Queries | Trung |
| F16 | Lock from a report writes `account_lock_log` | Trung |
| F18–F21 | Aggregate queries, current year instead of the fixed preview clock | Trung |
| Sign in (Admin) | Real check: password hash, role ADMIN, status ACTIVE | Trung |

### Submission gap (V2, 80%)
| Required by spec | Today | Task |
| --- | --- | --- |
| `src/`: runnable code of both subsystems | UI only | all |
| `release/`: ≥2 jars (admin, user) + 1 config file; edit the file and run | missing | T11 |
| `script/` | done; recheck at the end | T13 |
| `git/`: commit screenshots per member (no commits = 0 points) | V1 images only | T13, H12 |
| Report: team, tasks, contributions (sum 100), highlights/extras, system design, DB design, user guide with pictures, YouTube demo link, GitHub link | V1 report only | T12, H11 |
| Self-assessment report (course template; missing = 0 points) | **template not in the repo** | T0 |

## 3. Shared contract

### 3.1 Where code goes
| Path | Content | Owner |
| --- | --- | --- |
| `common/…/chatapp/common` | `ServiceException` | Trung |
| `common/…/common/net` | `Call`, `Reply`, `ServerEvent`, `RpcClient`, `Anonymous`, `ClientConfig` | Trung |
| `common/…/common/service/UserService.java`, `common/…/common/dto/user/` | User contract and records | Hai |
| `common/…/common/service/AdminService.java`, `common/…/common/dto/admin/` | Admin contract and records | Trung |
| `server/…/config`, `network`, `dao/shared`, `service/shared` | Server base | Trung |
| `server/…/service/user`, `dao/user` | User logic | Hai |
| `server/…/service/admin`, `dao/admin` | Admin logic | Trung |
| `user-client/**` / `admin-client/**` | Clients | Hai / Trung |
| All `pom.xml`, `application.properties`, `chatapp.properties.example`, `.gitignore`, `README.md`, `CLAUDE.md` | Shared files | Trung (Hai asks) |
| `script/` | Both. Change only with a message to the other member first | Both |

### 3.2 Network (built in T1–T3)
```java
// chatapp.common.net  (all records are Serializable)
record Call(long id, String service, String method, Object[] args)
record Reply(long id, Object result, ServiceException error)
record ServerEvent(Type type, long targetId)
    enum Type { MESSAGE, DELIVERY, FRIENDS, GROUP, PRESENCE, ACCOUNT_LOCKED, ACCOUNT_DELETED, DISCONNECTED }
@interface Anonymous            // on interface methods callable before sign-in
final class RpcClient implements AutoCloseable {
    RpcClient(String host, int port)
    <T> T service(Class<T> api)             // proxy; throws ServiceException
    void onEvent(Consumer<ServerEvent> l)   // called on the reader thread: use SwingUtilities.invokeLater
}
```
- `targetId`: conversation id for `MESSAGE`, `DELIVERY`, `GROUP`; user id for the rest; 0 for `DISCONNECTED` (made by the client). On an event the page **asks the server again**; events carry no data.
- Interface methods have **unique names** (no overloads). Arguments and results are `Serializable`.
- After each `writeObject`, call `reset()`. Both sides set an `ObjectInputFilter`: `chatapp.**;java.base/*;!*` plus size and depth limits.
- Calls time out after 10 s. UI calls stay synchronous, except slow ones (`resetPassword`, `suggest`, `improve`), which use `SwingWorker`.

`ServiceException.Code`: `RULE`, `ACCOUNT_LOCKED`, `NOT_SIGNED_IN`, `FORBIDDEN`, `CONNECTION`, `SERVER`.
Unexpected server errors reach the client as `SERVER` with a generic message; details stay in the server log.

### 3.3 Server base (built in T3)
```java
final class Session { Long userId(); String role(); void signedIn(long userId, String role); void signedOut(); }
final class EventHub {
    boolean isOnline(long userId);
    void publish(Collection<Long> userIds, ServerEvent event);
    void kick(long userId, ServerEvent reason);      // send, then close that user's sessions
}
final class Db { <T> T tx(SqlWork<T> work); }        // one connection, commit or rollback, time zone Asia/Ho_Chi_Minh
final class PasswordHasher { String hash(String pw); boolean matches(String pw, String stored); }
final class AccountDao { /* shared: find by username / id, insert, update status, update password */ }
```
- One connection = one session. The server builds a service object per session, so `UserService.me()` means the session's user.
- The dispatcher allows only methods declared on the two interfaces. `AdminService` needs role ADMIN, `UserService` needs role USER, except `@Anonymous` methods.
- Never trust ids from the client: check membership, ownership and group-admin rights in the service.

### 3.4 Rules both sides depend on
| Rule | Detail |
| --- | --- |
| Sign in | Admin service: role ADMIN only. User service: role USER only. `LOCKED` → code `ACCOUNT_LOCKED`. `DELETED` → "Incorrect username or password." |
| Activity | Each User sign-in adds a `login_history` row. The first one on a connection also adds `app_open_event`. The user client keeps its connection across Sign Out. |
| Lock / delete | Admin changes status, writes `account_lock_log` (lock/unlock), then `EventHub.kick`. User client returns to Sign in with a message. |
| Delete | Soft delete: `status = DELETED`, `deleted_at`. Show missing names as "Deleted account". |
| Account fields | Username `^[A-Za-z0-9._]{3,30}$`; password ≥ 8; gender `Male`, `Female`, `Other`; full name ≤ 100; address ≤ 255; email ≤ 254. |
| `group_event` (Hai writes, Trung reads) | `CREATED` new=name · `RENAMED` old, new · `MEMBER_ADDED` / `MEMBER_LEFT` / `MEMBER_REMOVED` target · `ROLE_CHANGED` target, old=`MEMBER`, new=`ADMIN` · `ENCRYPTION_ON` / `OFF`. Same transaction as the change. |
| `spam_report` (Hai writes, Trung reads) | `reason` is the text from the Report spam dialog; `reported_content` only for encrypted messages. |
| Encrypted data | Formats in `script/README.md`. The server never sees plain text or a plain group key. |
| `Message` record | Add `Integer keyVersion` (null = plain) in H1, so encryption needs no later contract break. |
| Time | `LocalDateTime` in `Asia/Ho_Chi_Minh`. A year starts 1 January 00:00 local. |

### 3.5 Config file (one file for all three jars)
`chatapp.properties`, read from the working folder. Real file is gitignored; `chatapp.properties.example` is committed.
```properties
server.host=localhost
server.port=5555
db.url=jdbc:postgresql://localhost:5433/chatapp
db.user=postgres
db.password=
mail.host=smtp.gmail.com
mail.port=587
mail.user=
mail.password=
llm.url=
llm.model=
llm.api-key=
```
Clients read only `server.*`. Empty `mail.*` or `llm.*` gives a clear "not configured" error; the rest of the app works.

## 4. Schedule

| Part | Dates (proposed) | Trung | Hai | Gate at the end |
| --- | --- | --- | --- | --- |
| 0 Contracts | 28–29/11 | T0, T1 | H0, H1 | **G0:** contracts and interfaces on `main` |
| 1 Base | 30/11–02/12 | T2–T5 | H2, H3 | **G1:** both apps sign in through the real server |
| 2 Core | 03–07/12 | T6–T9 | H4–H7 | **G2:** F01–F03, F05–F09, F11a–g, F12a–f, F13–F17 real |
| 3 Hard features | 08–11/12 | T10, T11 | H8–H10 | **G3:** everything real; feature freeze 11/12 |
| 4 Ship | 12–15/12 | T12, T13 | H11, H12 | **G4:** zip checked on a clean setup, submitted |

### Dependencies (the only places one member waits)
| Needs | From | If it is late |
| --- | --- | --- |
| H1 last step (`common.ServiceException`, `@Anonymous`) | T1 | Do the rest of H1 first |
| H4 (User server code) | T3, T4 | Do H3 (mail and LLM classes) or H10a (crypto library): neither needs the server base |
| T6 lock test with a live user | H4 | Test with a unit test on `EventHub`; recheck at G2 |
| T8–T9 data from user actions | H6, H7 | Not blocking: `sample_data.sql` already has groups, events and reports |
| T12 report | H11 | Hai delivers their section as separate `.tex` files by 13/12 |

### If time runs short
Cut in this order, and record it in the self-assessment: (1) Admin extras (extra charts, group Monitoring tab),
(2) sharing old group keys again after a password reset, (3) LLM "Improve" tones (keep Suggest).
Do not cut a spec feature without both members agreeing.

## 5. Git and sync
- Branches `trung` and `hai`. Merge `main` into your branch every morning. Merge into `main` at least at every gate.
- Before pushing to `main`: `.\mvnw.cmd verify` is green.
- A change to anything in section 3 is a **small separate commit**, pushed to `main` the same day, with a message to the other member. Add methods; do not rename or remove one the other member uses.
- Commit messages: imperative, with F-codes or task ids (`T6`, `H4`).
- Daily 5-line Messenger update: done, next, blocked, contract changes.
- Cross-check at each gate: run the other member's features (V1 report rule).

## 6. Testing
- UI tests keep running on the preview models, offline.
- Server tests use a real PostgreSQL 17 test database loaded by the two scripts. They skip when `CHATAPP_TEST_DB_URL` is not set. **Check the skip count before calling a server task done.**
- Never test against a database whose data you want to keep: `create_database.sql` drops all tables.

## 7. Check these (most likely to break in a demo)
| Case | Expected | Task |
| --- | --- | --- |
| Server stops while a client is open | Message, back to Sign in, no frozen window | T2, H2 |
| Admin locks or deletes a signed-in user | That session ends at once | T6, H4 |
| A client sends another user's chat id, or a user calls an admin method | `FORBIDDEN` from the server | T3, H6 |
| Password reset or admin password change, then open an encrypted group | New key pair, no crash, unreadable old messages are labelled | H10 |
| Vietnamese text, emoji, `<html>`, too-long input | Saved and shown as typed, or a field error | H4, T6 |

Each of these needs a test in the task that owns it.

## 8. Open items
1. Real V2 deadline (update D2 and section 4).
2. Self-assessment template: get it from the course page (T0).
3. Which LLM and mail account to use for the demo (needed by 08/12).
4. Demo setup: one machine, or clients on other machines (sets `server.host`).
5. Passwords travel over plain TCP. TLS is not in the spec and not planned; mention it as a limitation in the report.
