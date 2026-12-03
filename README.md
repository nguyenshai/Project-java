# Chat System — RushDL - 13

Final project for "Java Application Programming", class 24KTPM2.

- Nguyễn Sơn Hải — 24127163 (User subsystem)
- Châu Vũ Trung — 24127256 (Admin subsystem)

## Current status (Version 2 in progress)

Version 1 (UI and database design) is submitted. Version 2 makes the system work.

- **Admin subsystem: works end to end.** The admin client signs in through the server and every admin screen
  (F13–F21) reads and changes real data in PostgreSQL. See [`docs/ADMIN_UI.md`](docs/ADMIN_UI.md).
- **Server:** Spring Boot (no web) with a raw TCP server, role checks, `AdminService`, and JDBC DAOs.
  See [`docs/SERVER_GUIDE.md`](docs/SERVER_GUIDE.md).
- **Common:** the wire contract shared by all apps (`RpcClient`, `Call`, `Reply`, `ServerEvent`, service
  interfaces, DTOs).
- **User client:** the V1 Swing UI (pre-login flow and the Chat, Group, Friend and Account pages, F01–F12), still
  driven by an in-memory `PreviewServer`. The User service on the server is next. See [`docs/USER_UI.md`](docs/USER_UI.md).
- **Database:** `script/create_database.sql` (PostgreSQL 17 schema, 16 tables) and `script/sample_data.sql`
  (the team's shared sample data). See [`script/README.md`](script/README.md). The ERD is in the report.

Server and network guide: [`docs/SERVER_GUIDE.md`](docs/SERVER_GUIDE.md).
Contributor and agent guide: [`docs/AGENT.md`](docs/AGENT.md).
V1 plan (history): [`docs/UI_PLAN.md`](docs/UI_PLAN.md).

## Layout

```text
Project/
├── pom.xml                       # Parent Maven build: versions and modules
├── mvnw / mvnw.cmd               # Maven wrapper
├── src/
│   ├── common/                   # Wire contract: RpcClient, service interfaces, DTOs, enums
│   ├── user-client/              # Swing app for users
│   ├── admin-client/             # Swing app for administrators
│   └── server/                   # Spring Boot (no web), services, JDBC, TCP
├── script/                       # create_database.sql, sample_data.sql, README.md (PostgreSQL 17)
├── docs/
│   ├── Final Project.pdf         # Assignment spec
│   ├── AGENT.md, SERVER_GUIDE.md, ADMIN_UI.md, USER_UI.md, UI_PLAN.md
│   └── report version 1/         # LaTeX report (English), images and diagrams
└── git/                          # Commit screenshots for submission
```

Each module uses the standard Maven layout (`src/main/java`, `src/main/resources`, `src/test/java`).

| Module | Root package | Packages |
| --- | --- | --- |
| common | `chatapp.common` | `net`, `service`, `dto`, `enums` |
| user-client | `chatapp.user` | `ui`, `network`, `preview` |
| admin-client | `chatapp.admin` | `ui`, `network` |
| server | `chatapp.server` | `model`, `service`, `dao`, `network`, `config` |

All three apps depend only on `common`. The clients never depend on the server and never connect to
PostgreSQL. Admin/User authorization is enforced on the server. Two separate client apps are not a
security boundary.

## Technology

Java 21, Swing, Spring Boot 3.5.16 (basic starter, no web or WebSocket), Java TCP sockets,
PostgreSQL JDBC driver 42.7.14 (server only), Maven 3.9.11, JUnit Jupiter 5.13.4.
Library versions are managed in the root `pom.xml`. DAOs use JDBC directly (no JPA/ORM).

## Build and run

1. Install JDK 21 and set `JAVA_HOME`.
2. Import the root `pom.xml` as a Maven project.
3. Start PostgreSQL 17 on port 5433 and load `script/create_database.sql` and `script/sample_data.sql`
   (steps in [`docs/SERVER_GUIDE.md`](docs/SERVER_GUIDE.md) section 1).
4. Copy `chatapp.properties.example` to `chatapp.properties` (gitignored) in the repo root and set `db.password`.
   Never commit this file.
5. From the repo root (PowerShell):

```powershell
.\mvnw.cmd verify                                        # build and test all modules
```

6. Start the server: run `chatapp.server.ServerApp` from the IDE, with the repo root as working directory
   (or pass `-Dchatapp.config=<path to chatapp.properties>`). It listens on port 5555.
7. Start the apps:

```powershell
java -cp "src/admin-client/target/classes;src/common/target/classes" chatapp.admin.AdminApp
java -cp "src/user-client/target/classes;src/common/target/classes" chatapp.user.UserApp
```

The first build needs Internet access to download Maven and the libraries. There is no `spring-boot:run` or
exec plugin; release jars come later in V2.

## Sample accounts

Every account in `script/sample_data.sql` uses the password `chatapp123`.

| App | Sign in with | Data | Notes |
| --- | --- | --- | --- |
| Admin (`AdminApp`) | `admin` / `chatapp123` | PostgreSQL, through the server | The server checks the password hash and the ADMIN role. 5 wrong tries from one computer block sign-in for 15 minutes (restart the server to clear). |
| User (`UserApp`) | `mayachen` / `chatapp123` | In-memory preview | Maya Chen; also `noahp`, `avab`, `ethanp`. Changes last until the window closes. |
| User (`UserApp`) | `linhng`, `owentran`, `ryanh` | In-memory preview | Locked by an administrator: sign-in shows the lock error. |

The database stores only PBKDF2 password hashes. The user preview keeps passwords as plain text in memory.
The database sample data is larger than the in-memory preview data and does not match it one to one.

To edit the report, open `docs/report version 1/main.tex`. Keep the `config`, `cover`, `sections` and
`images` folders next to it so `\input` and image paths resolve.
