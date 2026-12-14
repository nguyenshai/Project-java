# Chat System — RushDL - 13

Final project for "Java Application Programming", class 24KTPM2: a chat system with a user app, an admin app,
a server and PostgreSQL.

- Nguyễn Sơn Hải — 24127163 (User subsystem, F01–F12)
- Châu Vũ Trung — 24127256 (Admin subsystem, F13–F21)

## Status (Version 2)

Version 1 (UI and database design) is submitted. In Version 2 **both subsystems work end to end** through the
server on a real database:

- **Admin app:** user management, sign-in history, groups, spam reports and analytics.
- **User app:** register, sign in, password reset by email, profile, friends, private and group chat (real-time and
  offline), search, group management, end-to-end group encryption, spam reports and AI reply help.

Still to do before submission: release jars, the V2 report's open fields, the demo video and the archive. The list
is in [`.claude/tasks.md`](.claude/tasks.md).

## Run it

You need JDK 21 (`JAVA_HOME` set) and PostgreSQL 17 on port 5433. Commands are PowerShell, from the repo root.

1. Create and load the database: [`script/README.md`](script/README.md).
2. Copy `chatapp.properties.example` to `chatapp.properties` (gitignored) and set `db.password`. The `mail.*` and
   `llm.*` lines are optional: without them, password reset and AI help report "not configured".
3. Build and test:

   ```powershell
   .\mvnw.cmd verify
   ```

4. Start the server: run `chatapp.server.ServerApp` from the IDE with the repo root as working directory
   (or pass `-Dchatapp.config=<path>`). It listens on port 5555.
5. Start the apps:

   ```powershell
   java -cp "src/admin-client/target/classes;src/common/target/classes" chatapp.admin.AdminApp
   java -cp "src/user-client/target/classes;src/common/target/classes" chatapp.user.UserApp
   ```

`UserApp --preview` runs the user app without a server, on test data in memory.

The first build needs Internet access to download Maven and the libraries.

## Sample accounts

Every account in `script/sample_data.sql` uses the password `chatapp123`.

| App | Sign in with | Notes |
| --- | --- | --- |
| Admin | `admin` | ADMIN role only |
| User | `mayachen`, `noahp`, `avab`, `ethanp`, … | USER role only |
| User | `linhng`, `owentran`, `ryanh` | Locked: sign-in shows the lock error |

Five wrong sign-ins from one computer block further tries for 15 minutes; restarting the server clears this.

## Layout

```text
Project/
├── pom.xml                  # Parent Maven build: versions and modules
├── src/
│   ├── common/              # Wire contract: RpcClient, service interfaces, DTOs, enums
│   ├── server/              # Spring Boot (no web), TCP, services, JDBC
│   ├── admin-client/        # Swing app for administrators
│   └── user-client/         # Swing app for users
├── script/                  # create_database.sql, sample_data.sql
├── docs/                    # Assignment spec, guides, report version 1/ and report-v2/ (LaTeX)
└── git/                     # Commit screenshots for submission
```

All three apps depend only on `common`. The clients never depend on the server and never connect to PostgreSQL.
Authorization is enforced on the server.

**Technology:** Java 21, Swing, Spring Boot 3.5.16 (basic starter, no web or WebSocket), Java TCP sockets,
PostgreSQL JDBC with a HikariCP connection pool, JavaMail, Maven, JUnit Jupiter. Versions are managed in the root
`pom.xml`. No JPA/ORM.

## Documents

| Document | Content |
| --- | --- |
| [`docs/SERVER_GUIDE.md`](docs/SERVER_GUIDE.md) | Database, configuration, tests, network, adding a service, shared rules, limits |
| [`docs/ADMIN_UI.md`](docs/ADMIN_UI.md) | Admin app as built |
| [`docs/USER_UI.md`](docs/USER_UI.md) | User app as built |
| [`docs/AGENT.md`](docs/AGENT.md) | Team, ownership, feature codes, rules |
| [`script/README.md`](script/README.md) | Database scripts, sample data, binary formats |
| [`.claude/tasks.md`](.claude/tasks.md) | Decisions and remaining work |

To edit a report, open its `main.tex` and keep the `config`, `cover`, `sections` and `images` folders next to it.
