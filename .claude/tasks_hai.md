# V2 Tasks: Hai (User subsystem F01–F12)

Do them in order. Full plan: [`plan_version_2.md`](plan_version_2.md). Trung's list: [`tasks_trung.md`](tasks_trung.md).
Dates are proposed.

## Tasks

### Part 0: Interface (28–29/11) → G0
- [ ] **H0 Setup.** Merge `main` into `hai`. Start PostgreSQL 17 and run both scripts (`script/README.md`). `.\mvnw.cmd verify` is green.
- [ ] **H1 Make the UI depend on an interface.** No server needed.
  - Move `Views` to `common/…/common/dto/user/` (records `Serializable`). Add `Integer keyVersion` to `Message`.
  - Create `common/…/common/service/UserService` from the public methods of `PreviewServer`. `PreviewServer` implements it; every page uses `UserService`.
  - Change `resetPassword` so it does **not** return the new password (return the email address only). Update the "Check your email" card and its test.
  - After Trung's T1: delete your `ServiceException`, use `chatapp.common.ServiceException`, and mark `signIn`, `register`, `resetPassword` with `@Anonymous`.
  - Done: tests green, app still runs on the preview, pushed to `main`.

### Part 1: While the server base is built (30/11–02/12) → G1
- [ ] **H2 Client ready for the network.** `SwingWorker` for `resetPassword`, `suggest`, `improve`. One event handler in `UserFrame` that refreshes the open page (`invokeLater`). `ACCOUNT_LOCKED`, `ACCOUNT_DELETED`, `DISCONNECTED` → back to Sign in with a message.
  - Done: tests send fake events and check the screen.
- [ ] **H3 Mail and LLM classes** in `server/…/service/user`. Plain classes, config values passed in. Mail: send the new password. LLM: OpenAI-compatible call, `suggest` returns 3 replies, `improve` takes a tone; timeout and clear errors.
  - Done: tests with a fake mail sender / fake HTTP server; one manual real send and call.
- [ ] **G1 (needs T3, T4):** `signIn` / `signOut` / `me` on the real server; `UserApp` uses `RpcClient`.
  - Done: `mayachen` / `chatapp123` signs in; `linhng` shows the lock error; `admin` is refused.

### Part 2: User core (03–07/12) → G2
For each task: DAO + service on the server, then check the screen against the real database.
- [ ] **H4 Account (F01–F03, F05).** Register, profile, change password; field errors as in the preview. Write `login_history` and `app_open_event` (rule below). Check that an admin lock ends your session.
- [ ] **H5 Friends (F06–F09).** List, filter, requests, accept / decline, unfriend, block, find people (hide people who blocked me). Online status from `EventHub.isOnline`; publish `PRESENCE` and `FRIENDS`.
- [ ] **H6 Chat (F11a–g).** List, history, send, push `MESSAGE`, offline delivery with `delivered_at` + `DELIVERY`, delete messages (for me), clear history, search in one chat and in all chats with jump.
  - Check on the server that the user is a member of every chat id.
- [ ] **H7 Groups (F12a–f).** Create, rename, add, make admin, remove (admins only), group chat, at least 2 members. Write `group_event` rows; publish `GROUP`.
  - Done for H4–H7: server tests for the rules; two `UserApp` windows chat live; preview tests green.
  - **G2:** cross-check Trung's Admin features.

### Part 3: Hard features (08–11/12) → G3
- [ ] **H8 Reset by email (F04).** Random password, save the hash, send with H3. If sending fails, keep the old password.
- [ ] **H9 Spam report (F10) and AI help (F11h).** Save reports. Connect Suggest / Improve to H3; refuse encrypted and closed chats.
- [ ] **H10 Group encryption (F12g).**
  - **a. Crypto library** in `user-client` (formats in `script/README.md`). No server needed: use it early if you are waiting. Test: decrypt a real key and message from `sample_data.sql`.
  - **b. Server:** store and return public keys, private keys (encrypted), group keys and shares. Never decrypt.
  - **c. Client:** an `EncryptingUserService` around the remote one. Create a key pair at register, or at sign in when none exists or it can't be opened. Encrypt on send, decrypt on read.
  - **d. Key changes:** turn on / off; share with new members; new key version after a removal; an admin client shares again with a member who has a new key.
  - **e.** Search encrypted chats on the client; spam report sends a plain-text copy; AI stays off.
  - Add new `UserService` methods only; do not change existing ones.
  - Done: sample encrypted groups are readable; the database shows only ciphertext; a removed member can't read new messages; after a password reset the app works and labels unreadable messages.
- [ ] **G3:** test `release/user.jar`; cross-check F13–F21. Feature freeze 11/12.

### Part 4: Ship (12–15/12) → G4
- [ ] **H11 Report, by 13/12.** In `docs/report-v2/` (created): replace every `\placeholder{...}` in the User parts: `sections/03-feature-coverage.tex` (User table), `05-02-user-application.tex`, the User guide in `06-user-guide.tex`, new `images/user-swing-*.png` (1280×800, from the server-backed app), your task rows and share in `02-task-assignment.tex`, your highlights, tests and AI rows.
- [ ] **H12 Finish.** Record your part of the demo video. Add your commit screenshots to `git/`. Update `docs/USER_UI.md`. Review the final zip with Trung.

## Context and rules

### What you own
`user-client/**`, `common/…/service/UserService`, `common/…/dto/user/`, `server/…/service/user`, `server/…/dao/user`.
Trung owns: `common/net`, `ServiceException`, server base (`config`, `network`, `dao/shared`, `service/shared`), all `pom.xml`, shared config files, Admin code, release. Ask Trung for changes there.

### What Trung gives you
| What | By |
| --- | --- |
| `ServiceException`, network records, `@Anonymous`, mail and JSON libraries in the server (T1) | 28/11 |
| `RpcClient`, server base, `Db`, `PasswordHasher`, `AccountDao`, DB test base (T2–T4) | 01/12 |
| `release/` jars | 10/12 |

If something is late, do H3 or H10a. Neither needs the server base.

### How to use the base
- Server: your `UserService` class is created once per connection. `Session.userId()` is "me". Call `Session.signedIn(id, role)` after a good sign in.
- `Db.tx(conn -> …)`: one transaction; time zone already set.
- `EventHub.publish(userIds, new ServerEvent(type, targetId))`; `EventHub.isOnline(userId)`.
- Event `targetId`: conversation id for `MESSAGE`, `DELIVERY`, `GROUP`; user id for the others. Events carry no data: ask the server again.
- Client: `RpcClient.service(UserService.class)`; `onEvent` runs off the Swing thread.
- Method names must be unique; arguments and results `Serializable`.
- Show errors by throwing `ServiceException` (`RULE`, `ACCOUNT_LOCKED`, `NOT_SIGNED_IN`, `FORBIDDEN`, `CONNECTION`, `SERVER`).
- Config keys: `mail.*`, `llm.*` in `chatapp.properties` (see `chatapp.properties.example`). Empty → "not configured" error.

### Data rules (Trung's screens depend on these)
- Sign in: User app accepts role USER only. `LOCKED` → `ACCOUNT_LOCKED`. `DELETED` → "Incorrect username or password."
- Each sign in adds `login_history`. The first one on a connection also adds `app_open_event`. Keep the connection open across Sign Out.
- A deleted account is a soft delete. Show "Deleted account".
- Username `^[A-Za-z0-9._]{3,30}$`; password ≥ 8; gender `Male` / `Female` / `Other`; full name ≤ 100; address ≤ 255; email ≤ 254.
- `group_event`: `CREATED` (new = name), `RENAMED` (old, new), `MEMBER_ADDED` / `MEMBER_LEFT` / `MEMBER_REMOVED` (target), `ROLE_CHANGED` (target, `MEMBER` → `ADMIN`), `ENCRYPTION_ON` / `ENCRYPTION_OFF`. Same transaction as the change.
- `spam_report`: `reason` = dialog text; `reported_content` only for encrypted messages.
- Only private messages use `delivered_at`.
- Search SQL: `lower(col) LIKE '%' || lower(?) || '%'` (not `ILIKE`). Escape `%` and `_` in the search text.
- Times: `Asia/Ho_Chi_Minh`.
- Use `PreparedStatement` only; never join user text into SQL.

### Test these
- Server stops → message, back to Sign in, window not frozen.
- Admin locks you → session ends at once.
- Another person's chat id → `FORBIDDEN`.
- Vietnamese text, emoji, `<html>`, too-long input → shown as typed, or a field error.

### Rules
- Work on branch `hai`. Merge `main` in daily; push to `main` only when `.\mvnw.cmd verify` is green.
- Commit your own work with your own account, often (no commits = 0 points). Mention F-codes or task ids.
- Contract change (`common/`): small separate commit, push the same day, tell Trung.
- `PreviewServer` stays and implements `UserService`: UI tests run on it without a server.
- Server tests skip without `CHATAPP_TEST_DB_URL`: check the skip count before ticking a task.
- `create_database.sql` deletes all data. Change `script/` only after telling Trung.
- No DB, mail or LLM secrets in git. Code and UI in English.
- Daily update to Trung: done, next, blocked, contract changes.
