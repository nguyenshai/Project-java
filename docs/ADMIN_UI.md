# Admin UI

Swing client for system administrators, module `src/admin-client`, root package `chatapp.admin`.
Since V2 it works end to end: it signs in through the server and every screen calls `AdminService` over TCP,
backed by PostgreSQL. Tests and screenshot previews use the in-memory `PreviewAdminService` instead.
Owner: Châu Vũ Trung.

Design source: Figma file `maCogjZs9eOOhfkxsOZoIU` ("ChatApp Admin"). Node links per screen are in
`docs/report version 1/sections/03-02-01-admin-application.tex`. The V2 report describes the app in
`docs/report-v2/sections/05-01-admin-application.tex`.

## Run and test

```powershell
.\mvnw.cmd -pl src/admin-client -am test        # AdminUiTest
.\mvnw.cmd -pl src/admin-client -am package -DskipTests
java -cp "src/admin-client/target/classes;src/common/target/classes" chatapp.admin.AdminApp
```

Or run `chatapp.admin.AdminApp` from the IDE. Start the server first (`chatapp.server.ServerApp`, see
`SERVER_GUIDE.md`); the app reads the server address from `chatapp.properties` (default `localhost:5555`).
The app opens on the **Admin Sign in** page (class `AdminLogin`). Sign in as `admin` / `chatapp123` (sample data).
The server checks the password hash, the ADMIN role and the account status; 5 wrong tries from one computer block
sign-in for 15 minutes. **Sign Out** returns to the login page. If the server ends the connection, the app returns to
the login page with "The connection to the server was lost. Sign in again."

## Structure

```text
chatapp.admin
├── AdminApp                 main(): shows AdminFrame
├── network/AdminClient      one RpcClient connection: signIn, service() proxy, signOut, onConnectionLost
└── ui
    ├── AdminFrame           CardLayout: Login ↔ Workspace (sidebar + CardLayout of screens)
    ├── login/AdminLogin     Admin-only sign-in page (separate from the User client's login)
    ├── accounts/Accounts    Users screen (F13, on AdminService); dialogs behind Prompts
    ├── history/History      Account History (Sign-ins, New Accounts), on AdminService
    ├── groups/Groups        Chat Groups (list, members, Activity, Monitoring), on AdminService
    ├── moderation/Moderation  Spam Reports (F16, on AdminService: listReports, getReport, lockFromReport, lockHistory)
    ├── analytics/Analytics  Analytics (F18-F21, on AdminService: analyticsOverview, friendCounts, friendsOfFriends, activity)
    ├── preview/PreviewData  in-memory data; PreviewAdminService exposes it as an AdminService for tests
    └── shared
        ├── Screen           base class: page(title) builds a page, display(page) swaps the scrollable body
        ├── Background       runs service calls off the Swing thread (swing()); INLINE for tests
        ├── Ui               colors, fonts, widget factories (button, field, search, table, rows, onRow, tabs, choice, card, icon)
        ├── PeriodPicker     the single shared reporting year ("Period: 2026" button + popup)
        └── BarChart         12-month bar chart; BarChart.forDates(year, dates)
```

- `AdminFrame.createContent()` returns the signed-in workspace on `PreviewAdminService` (tests use it directly);
  `createContent(onSignOut, name, service, background)` builds it on any `AdminService`.
  `AdminFrame.createLogin(authenticator, onSignedIn)` returns the login page.
- Each screen keeps a request ticket: a reply that arrives after a newer request (or after leaving the page) is dropped.
- All screens share one `PeriodPicker` and one `AdminService` (the real server, or `PreviewAdminService` over `PreviewData` in tests and previews), so a lock or a year change is visible everywhere.
- Icons: `src/main/resources/images/admin/<name>.png`, with `-active` variants for the selected sidebar item.
- The signed-in administrator is shown as **"Admin"** (`PreviewData.ADMIN_NAME`). It is also used as the actor in lock history.

## Preview data

`PreviewData` holds Java records (`User`, `SignIn`, `AppOpen`, `Friend`, `Group`, `Member`, `Event`, `Message`,
`Report`, `LockAction`) with a fixed clock `PreviewData.NOW = 2026-11-11T12:00`.

- **One sample data set for both apps.** The User client's `chatapp.user.preview.SampleData` holds the same 14
  accounts, created dates, locked accounts (Linh, Owen, Ryan), friendships, groups (creator, members, roles, joined
  dates), messages and spam reports (reasons use the User client's Report spam choices). Change both files together.
  Olivia Reed is the member Noah removed from Project Team; the encrypted Java Study Group logs messages without content.

- Groups are identified by a numeric `id` (mirrors `Conversation.id`), never by name, because group names are not unique.
  `Event.groupId` and `Message.groupId` reference it. `Message.groupId == null` means a private message.
- `lock(id, locked)` updates the user and appends a `LockAction` only when the state changes.
- Deleting a user removes the `User` only. Other records resolve the missing user to "Deleted account".

**Integration seam (done in V2):** screens use only the `AdminService` interface (`chatapp.common.service`), with
two implementations: `PreviewAdminService` (tests, previews) and the server through `AdminClient.service()`.
DTOs live in `chatapp.common.dto.admin`.

## Spec coverage

The reporting period is a **calendar year**. The team applies "khoảng thời gian" (time range) in the spec
as a year selected with **Period**. Every chart always shows Jan–Dec.
Sorting is done by clicking a column header (`Ui.table` enables `setAutoCreateRowSorter`).

| Spec (Admin) | Code | Screen → where | Class / method |
| --- | --- | --- | --- |
| (sign-in, implied by server-side authorization) | — | Admin Sign in | `AdminLogin` |
| 1 Manage users: list, filter name/username/status, sort name/created | F13 | Users | `Accounts.directory` |
| 1b Add / edit / delete | F13 | Users → Add user, Edit user, Delete account | `Accounts.form`, `Accounts.profile` |
| 1c Lock / unlock | F13 | Users → profile | `Accounts.profile` → `AdminService.lockUser` / `unlockUser` |
| 1d Update password | F13 | Users → Update password | `Accounts.password` → `AdminService.setPassword` |
| 1e Login history | F13 | Users → Login History tab | `Accounts.history` |
| 1f Friend list | F13 | Users → Friends & Groups tab | `Accounts.relationships` |
| 2 Sign-ins in time order (time, username, full name) | F14 | Account History → Sign-ins | `History` (Sign-ins tab) |
| 3 Chat groups: sort name/created, filter name, members, admins | F15 | Chat Groups → Members / Group admins tabs | `Groups` (list, members, group admins) |
| 4 Spam reports: sort time/username, filter time/username/email, lock | F16 | Spam Reports → Reports, report detail | `Moderation.reports`, `Moderation.showDetail` (lock: `AdminService.lockFromReport`) |
| 5 New registrations in a period: sort name/created/email, filter name/email | F17 | Account History → New Accounts | `History` (New Accounts tab) |
| 6 Registrations per month chart | F18 | Analytics → Overview (Graph: Registrations) | `Analytics.overview` |
| 7 Users with direct / friends-of-friends counts, filters `= < >` | F19 | Analytics → Friend Counts | `Analytics.friendCounts`, `friendDetail` |
| 8 Active users in a period with opens / people / groups, filters `= < >` | F20 | Analytics → Activity | `Analytics.activity` |
| 9 Active users per month chart | F21 | Analytics → Overview (Graph: Active users) | `Analytics.overview` |

### Extras beyond the spec
- Spam Reports → **By account** (report count, prior locks, lock history per account).
- Sign-in metrics and charts on Account History, Login History and Activity; **Sign-ins** and **Messages sent** graphs on Overview.
- Chat Groups → **Activity** and **Monitoring** tabs (backed by the `group_event` and `message` tables; encrypted messages show no text; the filter also lists Group created, Encryption on and Encryption off).

## Test contract

`AdminUiTest` and the per-screen tests (`AccountsTest`, `HistoryTest`, `GroupsTest`, `ModerationTest`,
`AnalyticsTest`) find buttons by their **text** and check **JTable column names**; `AdminClientTest` covers the
connection and `PlainTextTest` checks that user text is never rendered as HTML. Renaming a
sidebar item, tab, button or column header breaks the tests. Update the tests and the report
together with the UI.

## Screenshots

`docs/report version 1/images/admin-swing-*.png`: `login`, `users`, `account-history`, `period-picker`,
`new-accounts`, `groups`, `spam-reports`, `overview`, `active-users`, `friend-counts`, `activity`.
They are rendered at 1280×800 from `AdminFrame.createContent()`. Re-capture them whenever visible UI changes.

## Database support for the extras (decided 19/11/2026)

- **Chat Groups → Activity / Monitoring** are kept. The ERD has a `GroupEvent` table (created, renamed, member
  added / left / removed, role changed, encryption on / off). Message rows come from `Message`.
  `PreviewData.Event` is its preview stand-in.
- **Lock history** is kept. The ERD has `AccountLockLog(userId, adminId, action, reason?, spamReportId?, createdAt)`;
  `PreviewData.LockAction` is its preview stand-in.
- Admin password update stores a new PBKDF2 hash on the server (V2).

## Known issues (minor)

- Integer columns use JTable's default number renderer (right-aligned, no custom padding), so they look slightly
  different from text columns.
- Analytics counts only User accounts. The overview includes deleted accounts (registrations, sign-ins, active users, messages); Friend Counts and Activity list existing accounts only. "People chatted with" counts the people a user sent a private message to, "Groups chatted in" the groups they sent a message in, both in the chosen year. Friend counts show today's friendships. The `= < >` filters run in the client.
- Spam report search matches the **reported** account's username, full name or email, not the reporter. New Accounts search also matches the email, and its table has an Email column. A deleted reported account is shown as "Deleted account" with status Deleted and cannot be locked. An encrypted message shows the reporter's copy sent with the report, or a note that there is none.
- Wrong sign-ins are limited per IP address (5 tries / 15 minutes, in server memory). When all apps run on one
  machine, wrong tries in any app count together; restart the server to clear the count.
