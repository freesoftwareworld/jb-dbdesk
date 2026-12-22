<div align="center">

# DB Desk

**PostgreSQL and SQLite client for IntelliJ IDEA**

Object tree, data editor, SQL console and table design.<br>

[![IntelliJ IDEA](https://img.shields.io/badge/IntelliJ_IDEA-2026.1–2026.3-000000?logo=intellijidea&logoColor=white)](#installation)

[Installation](#installation) ·
[Quick start](#quick-start) ·
[Features](#features) ·
[Shortcuts](#shortcuts) ·
[Guide](docs/guide.md)

<br>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/dark/console.png">
  <img src="docs/images/light/console.png" width="900" alt="DB Desk SQL console: a query with joins, its result in Services and the PostgreSQL object tree">
</picture>

</div>

## Installation

The ZIP contains the PostgreSQL and SQLite drivers. The Database Tools plugin is not required.

1. Build the plugin (requires IntelliJ IDEA, see [Development](#development)):

   ```sh
   ./gradlew buildPlugin
   ```

2. In IDEA, open **Settings → Plugins → ⚙ → Install Plugin from Disk…** and choose `build/distributions/db-desk-<version>.zip`. Do not unpack the archive.
3. Open **View → Tool Windows → DB Desk**.

## Quick start

**SQLite Demo.** Click **+ → SQLite Demo**. The plugin creates a sample database and connects to it.

**PostgreSQL.** Click **+ → Data Source → PostgreSQL** and paste an address like this one into the **URL** field. The dialog fills in the other fields.

```text
postgresql://user:password@localhost:5432/mydb?sslmode=require
```

**SQLite.** Double-click a `.sqlite` or `.sqlite3` file in the project tree.

Then double-click a table to open it, or create a console with **New → Query Console** and run a query with <kbd>⌘</kbd> <kbd>Enter</kbd>. The [guide](docs/guide.md) covers connections, the console, transactions and table design in more detail.

## Features

### Browse and edit data

Double-click a cell to edit it. Changed values are highlighted and stay local until you click **Submit Changes** and confirm. They are written in one transaction. If someone else has changed one of the rows, the transaction is rolled back.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/dark/edit.png">
  <img src="docs/images/light/edit.png" alt="The customers table with four changed rows ready to submit">
</picture>

### Filter, sort and export

`WHERE` and `ORDER BY` run in the database. The funnel in a column header filters the loaded page by value. You can export the rows of the page to CSV, TSV or JSON.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/dark/filter.png">
  <img src="docs/images/light/filter.png" alt="Filtering the city column by value">
</picture>

### SQL console

- Runs the selected text or the statement at the caret
- Shows the result and the execution log in **Services**, or the result below the query
- Has **Explain Plan** and a query history
- Has automatic and manual transactions with **Commit** and **Roll Back**, and transaction isolation for PostgreSQL
- Underlines the place of a PostgreSQL error in the query

### Table design and connections

<table>
  <tr>
    <td width="50%" valign="top">
      <picture>
        <source media="(prefers-color-scheme: dark)" srcset="docs/images/dark/modify.png">
        <img src="docs/images/light/modify.png" alt="The Modify Table dialog with an ALTER TABLE preview">
      </picture>
    </td>
    <td width="50%" valign="top">
      <picture>
        <source media="(prefers-color-scheme: dark)" srcset="docs/images/dark/connection.png">
        <img src="docs/images/light/connection.png" alt="PostgreSQL connection settings">
      </picture>
    </td>
  </tr>
  <tr>
    <td valign="top"><b>Modify Table</b> changes columns, keys, indexes and checks. It shows the SQL, which you can run or open in a console.</td>
    <td valign="top"><b>Data Sources</b> sets up SSL, read-only mode, schemas and connection colors. A profile belongs to the project or to the whole IDE. Project profiles are stored in <code>.idea/openjb-datasources</code>, without passwords.</td>
  </tr>
</table>

You can also create tables, views, schemas and roles, view the DDL of a table, and compare the DDL of two tables.

## Shortcuts

On Windows and Linux, use <kbd>Ctrl</kbd> instead of <kbd>⌘</kbd> and <kbd>Alt</kbd> instead of <kbd>⌥</kbd>.

| Action | Keys |
|---|---|
| Run query | <kbd>⌘</kbd> <kbd>Enter</kbd> |
| Commit the transaction | <kbd>⌘</kbd> <kbd>⌥</kbd> <kbd>⇧</kbd> <kbd>Enter</kbd> |
| Complete code in the console | <kbd>Ctrl</kbd> <kbd>Space</kbd> |
| Find in data | <kbd>⌘</kbd> <kbd>F</kbd> |
| Add row | <kbd>⌘</kbd> <kbd>N</kbd> |
| Delete rows | <kbd>⌘</kbd> <kbd>⌫</kbd> |
| Set `NULL` | <kbd>⌘</kbd> <kbd>⌥</kbd> <kbd>N</kbd> |
| Submit changes | <kbd>⌘</kbd> <kbd>Enter</kbd> |
| Revert changes | <kbd>⌘</kbd> <kbd>⌥</kbd> <kbd>Z</kbd> |
| Modify Table | <kbd>⌘</kbd> <kbd>F6</kbd> |

## Limitations

- Only PostgreSQL and SQLite are supported. SQLCipher is not.
- The type and default value of an existing SQLite column cannot be changed, because that would require rebuilding the table.
- Data import, diagrams and comparison of table contents are not available.
- Code completion knows table names, column names and keywords, but does not analyze the whole query.

> [!WARNING]
> The console runs SQL immediately, with the permissions of the connection. For production databases, turn on **Read-only connection** or use a database user with read-only access.

## Development

You need JDK 25 and a local copy of IntelliJ IDEA 2026.3. On macOS, the Java runtime bundled with IDEA is enough:

```sh
export JAVA_HOME="/Applications/IntelliJ IDEA.app/Contents/jbr/Contents/Home"
```

| Command | What it does |
|---|---|
| `./gradlew build` | Builds the ZIP and runs the tests on SQLite |
| `./gradlew runIde` | Opens IDEA with the plugin in a separate profile (macOS) |
| `scripts/test-postgres.sh` | Runs the tests on a temporary PostgreSQL server |

If IDEA is installed elsewhere, set `IDEA_HOME` or pass `-PideaHome` with the path to the directory that contains `lib`.
