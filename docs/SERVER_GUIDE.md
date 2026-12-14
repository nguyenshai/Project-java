# Server and network guide

For everyone who writes client or server code. It covers how to run the database, how a client talks to the
server, and how to add a service. The wire rules are enforced by the code in `common` and
`server/network`; this page says how to use them. Project rules and F-codes are in `AGENT.md`.

## 1. Set up the database

You need PostgreSQL 17 on port 5433. The full steps (Docker or local install) are in `script/README.md`.
The short version with Docker:

```powershell
docker run -d --name chatapp-db -e POSTGRES_PASSWORD=<password> -e POSTGRES_DB=chatapp -p 5433:5432 postgres:17
docker cp script/. chatapp-db:/script
docker exec chatapp-db psql -U postgres -d chatapp -v ON_ERROR_STOP=1 -f /script/create_database.sql
docker exec chatapp-db psql -U postgres -d chatapp -v ON_ERROR_STOP=1 -f /script/sample_data.sql
docker exec chatapp-db psql -U postgres -c "CREATE DATABASE chatapp_test"   # for the tests, see section 2
```

Then copy `chatapp.properties.example` to `chatapp.properties` (gitignored) and set `db.password`.
Every account in the sample data has the password `chatapp123`; `admin` is the admin.

## 2. Build and test

```powershell
$env:CHATAPP_TEST_DB_URL = "jdbc:postgresql://localhost:5433/chatapp_test"
$env:CHATAPP_TEST_DB_PASSWORD = "<password>"
.\mvnw.cmd verify
```

- The database tests wipe and reload their database every run. The URL must contain `test`, or they refuse to run.
- **Without `CHATAPP_TEST_DB_URL` those tests are skipped and the build is still green.** Read the `Skipped:` number
  in the Maven summary. It must be 0 before you say server code is tested.
- A test class that needs the database extends `chatapp.server.dao.DbTestBase` (it provides `db`).

## 3. Configuration

One file, `chatapp.properties`, next to the jars (or any path given with `-Dchatapp.config=<file>`). A missing file
means defaults. Never commit real passwords or keys.

| Keys | Read by | Meaning |
| --- | --- | --- |
| `server.host`, `server.port` | clients and server | Default `localhost:5555` |
| `db.url`, `db.user`, `db.password` | server | Default `jdbc:postgresql://localhost:5433/chatapp`, `postgres` |
| `mail.host`, `mail.port`, `mail.user`, `mail.password` | server | SMTP for password reset (Gmail: an app password) |
| `llm.url`, `llm.model`, `llm.api-key` | server | Any OpenAI-compatible endpoint for Suggest / Improve |

Empty `mail.*` or `llm.*` gives a "not configured" error for that feature; the rest of the app works.

`llm.model` may be a comma-separated list. The next model is tried when one answers 404, 429 or a server error, or
does not answer in time; a wrong key or a bad request (400, 401, 403) stops at once. All tries share 8 seconds, so
the User client's 10-second call limit is not reached.

Restart the server after changing the file.

**Start the server** by running `chatapp.server.ServerApp` from the IDE with the repo root as working directory (so it
finds `chatapp.properties`). There is no `spring-boot:run` or exec plugin yet, and no release build.
`application.properties` holds only Spring settings (`web-application-type=none`), never the port or passwords.

## 4. How a client talks to the server

The server is plain Java sockets with Java object streams. There is no HTTP. A client sees only service interfaces
in `chatapp.common.service` (for example `UserService`, `AdminService`).

```java
RpcClient rpc = new RpcClient(ClientConfig.load());           // connects now; throws ServiceException(CONNECTION)
UserService users = rpc.service(UserService.class);           // a proxy: calls go over the socket
try {
    users.signIn("mayachen", "chatapp123");                   // blocks until the reply (10 s timeout)
} catch (ServiceException e) {
    show(e.getMessage());                                     // see the code table below
}
rpc.onEvent(event -> SwingUtilities.invokeLater(() -> refresh(event)));
```

- **Never call a service on the Swing thread** for anything that can be slow: use a `SwingWorker` or a background
  thread. A call blocks until the reply arrives.
- **Events arrive on the reader thread, not the Swing thread.** Wrap UI work in `SwingUtilities.invokeLater`.
- Events only say that something changed (`ServerEvent(type, targetId)`). Ask the server for the data again.
  Types: `MESSAGE`, `DELIVERY`, `FRIENDS`, `GROUP`, `PRESENCE`, `ACCOUNT_LOCKED`, `ACCOUNT_DELETED`, `DISCONNECTED`.
- `DISCONNECTED` fires once when the connection is gone (server stopped, account locked or deleted, network).
  An `RpcClient` never reconnects by itself. The admin app creates a new one at the next sign-in; the user app does
  it in `ReconnectingUserService`. A new connection is signed out.
- Calls from several threads on one `RpcClient` are allowed. The server runs the calls of one connection one after
  another.

**In a Swing screen** the admin client wraps this in `Background` (`chatapp.admin.ui.shared`):
`background.run(() -> service.listUsers(text, status), rows -> show(rows), error -> showError(error))`. The first
lambda runs on a background thread; the other two run on the Swing thread. Tests pass `Background.INLINE`, which
runs everything at once, and the in-memory `PreviewAdminService` instead of a server. The Users pages in
`chatapp.admin.ui.accounts.Accounts` are the working example, with dialogs behind `Prompts` so tests can script them.

### Error codes (`ServiceException.code()`)

| Code | Meaning | What the UI does |
| --- | --- | --- |
| `RULE` | A business rule or a validation failed. `getMessage()` is safe to show; `fieldErrors()` maps field names to messages. | Show the message next to the field. |
| `ACCOUNT_LOCKED` | The account is locked. | Show the locked-account message. |
| `NOT_SIGNED_IN` | The call needs a signed-in session. | Go to the sign-in page. |
| `FORBIDDEN` | Wrong role, or the method does not exist. | Treat as a bug. |
| `CONNECTION` | Could not connect, timed out, or the link dropped. | "Cannot reach the server." |
| `SERVER` | An unexpected error. The message is generic; the detail is in the server log. | "Something went wrong." |

## 5. Rules for the wire

- **Allowed classes.** The server and the clients accept only classes in `chatapp.**` and `java.base` (strings,
  numbers, `java.util` collections, `java.time`). Anything else (`java.sql.*`, Swing, a library class) drops the
  connection. Put DTOs in `chatapp.common.dto`.
- **Size limits per message.** One message may hold at most 4 MB and 100,000 objects; a bigger one drops the
  connection. That is why long lists are capped (20,000 rows, "Too many results"). Open streams with `Wire.input` and
  read with `Wire.read`, never `in.readObject()`: `Wire.read` starts the count again for each message. (Java's own
  stream counters never reset, so a limit in the filter pattern alone added up over a connection and cut it after
  about 4 MB of replies in total.)
- **DTOs are immutable records that implement `Serializable`.** Do not send entities with behaviour.
- **Ids are `long`.** Clients never use list positions or names as keys (a group is its `id`, not its name).
- **No overloads.** Two methods with the same name in one service interface are refused when the server starts.
  Calls are matched by interface simple name plus method name.
- **Results must be `Serializable`.** Return a DTO, a `List` of DTOs, or `void`.
- **Sign-in first.** A method is callable without sign-in only if it has `@Anonymous` (sign-in, register,
  password reset). Every other method needs a signed-in session of the right role. The role check is on the server;
  a separate admin client is not a security boundary.

## 6. Add a service method (server side)

1. **Interface and DTOs** in `common` (`chatapp.common.service`, `chatapp.common.dto`). This is a contract change:
   make it a small separate commit, push it the same day, and tell the other developer.
2. **Implementation** in `server/service`: one object per session, built by a factory that receives the `Session`.
   The session tells you who is calling: `session.accountId()` and `session.role()`.
3. **SQL** only in `server/dao`, taking a `Connection`. Open the transaction in the service with `db.tx(c -> ...)`.
   Throw `ServiceException` for anything the user can fix (`RULE` with a field message). Do not catch other
   exceptions: the dispatcher turns them into a generic `SERVER` error and logs the detail.
4. **Register it** once, in `ServerApp.registry()`:

   ```java
   registry.register(UserService.class, Role.USER, UserServiceImpl.factory(db, accounts, hub, guard));
   ```

   `UserService` uses `Role.USER`, `AdminService` uses `Role.ADMIN`. A method marked `@Anonymous` skips the
   sign-in and role checks.
5. **Sign-in** in the implementation: check the password with `PasswordHasher.matches(password, account.passwordHash())`,
   refuse a `LOCKED` or `DELETED` account, check that `account.role()` matches the service, then call
   `session.signIn(account.id(), role)`. Use one generic message for "unknown user" and "wrong password".
   `AdminServiceImpl` is the working example (`server/service`): the user app does the mirror image and refuses
   `ADMIN` accounts with the same generic message. Slow down failures (the admin one waits 300 ms) and count them
   with the server's shared `SignInGuard` (see below): `guard.blocked(session.address())` before checking,
   `guard.failed(...)` after a wrong try, `guard.succeeded(...)` after a right one, and
   `session.closeAfterReply()` when the address gets blocked.
6. **Tell other users** with the `EventHub`: `hub.publish(accountId, new ServerEvent(Type.MESSAGE, conversationId))`.
   After locking or deleting an account, call `hub.kick(accountId, new ServerEvent(Type.ACCOUNT_LOCKED, accountId))`
   so its open sessions are closed.
7. **Test** it with a service test on the real database (`DbTestBase`), and one round trip through
   `RpcClient` if the method has a role rule.

### Design decision: wrong sign-ins are limited per IP address

A limit per connection did not stop guessing: the server hung up after five wrong tries, but the client simply
opened a new connection on the next click, which started the count again. The limit is now kept per client IP
address in one `SignInGuard` shared by the whole server (a Spring bean in `ServerApp`, passed to every service):

- After **5** wrong tries from one address within **15 minutes**, that address is refused for **15 minutes**,
  with the message "Too many wrong tries from this computer. Wait 15 minutes and try again." The connection is
  closed after that reply. Other addresses are not affected.
- A right password resets the address's count. Tries spread over more than 15 minutes do not add up.
- `Session.address()` is the IP the `TcpServer` sees (`socket.getInetAddress()`); sessions made in tests use
  `"local"`.
- The counts live in memory: restarting the server clears them. Old entries are swept out once 10,000 addresses
  are stored, so the map cannot grow without limit.

Chosen over the alternatives: a count per **username** would let anyone lock a real admin out by typing their
name five times; stopping the **client** from reconnecting is not a security boundary, because an attacker writes
their own client. Trade-offs to keep in mind:

- Everyone behind one address shares the count. In a demo where all apps run on one machine (`127.0.0.1`), five
  wrong tries in any app block sign-in on that machine for 15 minutes. Restart the server to clear it.
- One address can still try 5 passwords every 15 minutes, and an attacker with many addresses gets 5 per address.
  This is a rate limit, not a lockout.
- The User service uses the same guard, so the admin and user apps share one count per address.

### Known limit: a new password and the user's encryption key

`user_key.encrypted_private_key` is encrypted with a key derived from the user's password. When an administrator sets
a new password (`AdminService.setPassword`), only `password_hash` changes, so that user can no longer unlock the old
private key. The same happens after a password reset by email. The User client then creates a new key pair and gets
new key shares from a group admin; earlier encrypted messages may stay unreadable.

## 7. Layers and where things live

| Package (`chatapp.server`) | Holds |
| --- | --- |
| `network` | `TcpServer`, `Dispatcher`, `Session`, `EventHub`, `ServiceRegistry`, `Role`. Do not put business rules here. |
| `service`, `service/user` | Admin and User service implementations, password hashing, mail, AI. Rules and transactions. |
| `dao`, `dao/user` | `Db` (transactions), `*Dao` (SQL only). |
| `model` | Server-only records (for example `Account`). Never sent to a client. |
| `config` | `ServerConfig`. |

Passwords are hashed with PBKDF2 (`PasswordHasher`). Logs must not contain passwords, hashes or full messages.

- **Database connections** come from a HikariCP pool (10 at most, 5 s wait), shared by all sessions.
- **Events** are queued per connection and written by that session's own thread, so a client that stops reading
  cannot hold up the sender. A client 1,000 events behind is disconnected.

## 8. Data rules both subsystems depend on

| Rule | Detail |
| --- | --- |
| Sign in | Admin app: role `ADMIN` only. User app: role `USER` only. `LOCKED` gives `ACCOUNT_LOCKED`; `DELETED` gives "Incorrect username or password." |
| Activity | Each User sign-in adds a `login_history` row; the first on a connection also adds `app_open_event`. |
| Lock / delete | The status changes, lock and unlock add `account_lock_log`, then `EventHub.kick` ends the sessions. |
| Delete | Soft delete (`status = DELETED`, `deleted_at`). Missing names show as "Deleted account". |
| Account fields | Username `^[A-Za-z0-9._]{3,30}$`; password at least 8; gender `Male`, `Female` or `Other`; full name 100, address 255, email 254 at most. |
| `group_event` | Written by the User service in the same transaction as the change, read by Admin: `CREATED`, `RENAMED`, `MEMBER_ADDED`, `MEMBER_LEFT`, `MEMBER_REMOVED`, `ROLE_CHANGED`, `ENCRYPTION_ON`, `ENCRYPTION_OFF`. |
| `spam_report` | `reason` is the text from the Report spam dialog; `reported_content` only for encrypted messages. |
| Delivery | Only private messages use `delivered_at`. |
| Time | `LocalDateTime` in `Asia/Ho_Chi_Minh`; a year starts 1 January 00:00 local. |

## 9. Known limits

- Passwords and messages travel over plain TCP. TLS is not in the spec and not built.
- Opening a chat loads its newest 2,000 messages (fewer if their text passes 3 MB); older ones are not shown.
- A search returns the newest 200 matches.
- Sign-in counts are kept in memory and clear when the server restarts.

## 10. Git rules

- Work on your own branch. Merge `main` in daily. Push to `main` only when `.\mvnw.cmd verify` is green with
  `Skipped: 0` on the server module.
- A change to `common` or another shared file goes in its own small commit, pushed the same day, with a message to the
  other developer.
- Stage files by path; never `git add -A`.
