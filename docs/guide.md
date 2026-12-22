# DB Desk guide

[← README](../README.md)

DB Desk is a plugin for IntelliJ IDEA 2026.1–2026.3 (builds 261–263). The PostgreSQL and SQLite drivers are included in the ZIP. Database Tools is optional. When it is loaded, DB Desk uses its icons. Without it, the plugin uses the platform icons and draws the rest itself.

## Getting started

1. Open **Settings → Plugins → ⚙ → Install Plugin from Disk…** and choose `build/distributions/db-desk-<version>.zip`. Do not unpack the archive. Restart IDEA if it asks you to.
2. Open a project, choose **View → Tool Windows → DB Desk**, and click **+** in the panel on the right.
3. Choose **Data Source → SQLite** and select an existing file, for example `examples/demo.sqlite`. For PostgreSQL, enter the host, port, database, user, password and SSL mode.
4. Click **Test Connection**, then **OK**. The plugin opens the first table and loads up to 200 rows. In PostgreSQL, the `public` schema comes first. If there are no tables but there are views, the first view opens.
5. Expand the connection, the database, the PostgreSQL schema and the `tables` group. In SQLite, the primary database is called `main`. The arrow on the left expands an object; a double-click or <kbd>Enter</kbd> opens it.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="images/dark/connection.png">
  <img src="images/light/connection.png" width="640" alt="PostgreSQL connection settings in the Data Sources dialog">
</picture>

## Project and global connections

The **Data Sources** dialog has two groups: **Project Data Sources** and **Global Data Sources**. New profiles are created in the current project. To move or remove one, right-click it in the dialog or in the DB Desk tree.

- **Make Global** makes the profile available to other projects in the same IDEA configuration. Active connections and session passwords are not shared between projects.
- **Move to Project** moves the profile to the current project. It disappears from the list in other projects, but editors already open there stay open.
- **Remove Data Source…** asks for confirmation. A global profile is removed from all projects. The SQLite file and the contents of the database are kept.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="images/dark/sources.png">
  <img src="images/light/sources.png" width="640" alt="Project and global data sources, with the context menu of a global profile">
</picture>

Moving or removing a saved profile takes effect at once. For a new connection, the group you choose is saved together with the settings when you click **Apply** or **OK**.

## Connecting to PostgreSQL by URL

Paste an address such as `jdbc:postgresql://user:password@localhost:5432/mydb?sslmode=require` into the **URL** field. The `postgresql://` and `postgres://` prefixes work too. The dialog fills in the other fields and removes the credentials from the address. Encode special characters in the password, for example `@` as `%40`, `#` as `%23` and `/` as `%2F`.

The supported parameters are `user`, `password`, `sslmode`, `ssl`, `currentSchema` and `connectTimeout`. Check the fields and click **Test Connection** before you connect. If the server is unavailable right now, **Save Anyway** next to the error saves the profile without connecting.

The **Save** field controls how long the password is kept. **Forever**, the default for a new PostgreSQL connection, stores it in the IDE's Password Safe. **For this session** keeps it only until the IDE restarts.

## Trying it out on SQLite

Choose **+ → SQLite Demo**. The plugin creates a local copy of a sample database for the current project in the IDEA system directory. It has an `actor` table with eight rows.

1. In the console, run `SELECT * FROM actor;` with <kbd>⌘</kbd> <kbd>Enter</kbd> or <kbd>Ctrl</kbd> <kbd>Enter</kbd> and find the result in **Services**.
2. Double-click `actor` in the tree to open its data.
3. Click the sort arrows in the `first_name` header, then the funnel in the `last_name` header. Type `JO` and select all the values found.

Five rows remain, and the first one is ALMA JONES.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="images/dark/sqlite.png">
  <img src="images/light/sqlite.png" alt="The actor table sorted by first_name, with a local filter on last_name">
</picture>

To open your own database, double-click a `.sqlite` or `.sqlite3` file in the Project window. Files with the `.db` and `.db3` extensions open only if they are recognized as SQLite. DB Desk connects with an empty password and reuses the profile that has the same path. SQLCipher is not supported.

In **Data Source Properties** you can change the color, comment, timeout, read-only mode and the list of schemas. For PostgreSQL, you can also set up SSL and connect through an SSH tunnel that is already open.

## Pages and column widths

A floating bar at the bottom center of the table has buttons for the first, previous, next and last pages. Click the page size between the arrows to change it, enter your own with **Custom…**, or choose **All Rows**. Changing the size takes you back to the first page. The current range of rows is shown in the status bar and in the tooltip.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="images/dark/pages.png">
  <img src="images/light/pages.png" alt="The second page of the orders table with the page size menu open">
</picture>

In tables and query results, <kbd>Ctrl</kbd> <kbd>Alt</kbd> <kbd>↑</kbd> and <kbd>Ctrl</kbd> <kbd>Alt</kbd> <kbd>↓</kbd> switch pages. Column widths set with the mouse are kept while the tab is open and the set of columns stays the same.

SQL results have 1000 rows per page by default. Services and the table below the query show the same page. Switching pages does not run the SQL again: rows that have been read stay in memory until you run SQL again or close the tab. For SQLite, they are also dropped when a transaction ends or its mode changes. For large results, going to the last page or choosing **All Rows** can take a lot of memory. An open SQLite cursor can hold a read lock until all rows have been fetched.

## Tabs and databases

- Double-clicking a table or view opens it in an editor tab. You can work with several data sources at once. Each tab has its own connection. **Disconnect** closes the tabs of the data source.
- Profiles are stored in the project or IDE settings, without passwords.
- For PostgreSQL, the tree shows the databases available on the current server and loads their structure as you expand them. For another SQLite file, create a separate connection.
- The demo database has 240 customers, their orders and a revenue view. Open `customers`, type `city = 'Казань'` into the **WHERE** field and press <kbd>Enter</kbd>. The table shows 80 rows.

## The SQL console

To open an empty console, right-click a database or table and choose **New → Query Console**. The data grid has a **New Query Console** item. **SQL Scripts → SELECT * in Console** drafts a query for the table.

To run a query, click **Execute** or press <kbd>Ctrl/⌘</kbd> <kbd>Enter</kbd>. In the demo database, try `SELECT city, count(*) FROM customers GROUP BY city ORDER BY city`. The result appears in **Services**. **Show Results Below the Query** on the console toolbar puts it under the query instead.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="images/dark/console.png">
  <img src="images/light/console.png" alt="A query with joins in the console and its result in Services">
</picture>

> [!WARNING]
> SQL runs immediately, with the permissions of the connection. If the data must not change, use a database user with read-only access.

**Execute** runs the selected text or, if nothing is selected, the statement at the caret. If several statements are selected, they run one after another until the first error, and the result of the last one is shown. A green frame marks a statement that ran successfully and disappears when you edit the text. When PostgreSQL reports an error, its place in the query is underlined.

**Explain Plan** requests the plan of a single SELECT, INSERT, UPDATE or DELETE. For SQLite, it uses EXPLAIN QUERY PLAN.

<kbd>Ctrl</kbd> <kbd>Space</kbd> completes table names, column names and keywords.

In **Services**, the **Output** tab records the time, the text of each statement, the number of rows and any errors. The **Result** tab shows the rows.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="images/dark/output.png">
  <img src="images/light/output.png" alt="Three statements run in turn: the wrong table name is underlined and the Output tab shows the log">
</picture>

### Transactions

The **Tx** menu on the console toolbar sets how the console works with transactions. The console remembers the choice after a restart of the IDE. Table tabs use their own connections.

| Mode | What happens |
|---|---|
| **Auto** | Every statement is committed at once. This is the default. |
| **Manual** | The first statement begins a transaction. It goes on until you click **Commit** (<kbd>Ctrl/⌘</kbd> <kbd>Alt/⌥</kbd> <kbd>Shift</kbd> <kbd>Enter</kbd>) or **Roll Back**. |

The buttons also end a transaction that you begin with `BEGIN` in **Auto** mode, and typing `COMMIT` or `ROLLBACK` works too. While there is something to commit, the status bar says **Not committed**. The object tree shows new tables and other objects after the commit.

For PostgreSQL, the same menu sets the **Transaction Isolation**: **Read Uncommitted**, **Read Committed**, **Repeatable Read**, **Serializable**, or **Database Default** for the one set on the server.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="images/dark/transactions.png">
  <img src="images/light/transactions.png" alt="The Tx: Manual menu with the transaction modes and isolation levels, next to the Commit and Roll Back buttons">
</picture>

After an error, PostgreSQL refuses every statement until the transaction is rolled back. Click **Roll Back** to go on.

If you close a console, disconnect or close the project with changes that are not committed, DB Desk asks whether to commit them, roll them back or cancel. It asks the same when you switch from **Manual** to **Auto** or change the isolation. If the connection is lost, the changes are lost with it, and the console stays in its mode on the new connection.

The items of the **New** menu open dialogs for creating a table, column, index, key, view and other objects. The bottom of the dialog shows the SQL that **Execute** will run, and **Open in Console** moves it to a console.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="images/dark/create.png">
  <img src="images/light/create.png" width="560" alt="Creating a view, with a preview of the SQL">
</picture>

## Object tree

Table nodes show columns, primary and unique keys, foreign keys, indexes with their expressions, and CHECK constraints. Hover over a column to see its full type and constraints.

In SQLite, the system table `sqlite_master` opens in the grid as read-only. **Server Objects** lists the functions, modules (under `packages`) and collations of the current SQLite driver.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="images/dark/tree.png">
  <img src="images/light/tree.png" width="340" alt="The SQLite demo database in the tree: columns, keys, indexes, checks and Server Objects">
</picture>

To see the DDL of the selected table, use **Go to DDL**. **Compare Table DDL…** compares the definitions of two tables in the same database. For PostgreSQL, the DDL is put together from the metadata available to the plugin, so use the database's own tools for backups.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="images/dark/ddl.png">
  <img src="images/light/ddl.png" width="560" alt="The DDL of the orders table">
</picture>

## Changing the structure

Choose **Modify Table…** in the menu of a table, or double-click one of its columns or indexes. Columns, keys, foreign keys, indexes and checks are listed on the left, the properties of the selected item are on the right, and the SQL of your changes is at the bottom. **Execute** runs it in a transaction. If the table has been changed in the meantime, nothing is executed.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="images/dark/modify.png">
  <img src="images/light/modify.png" width="640" alt="The Modify Table dialog with an ALTER TABLE preview">
</picture>

In PostgreSQL, you can change the name, type, default value, nullability and comment of a column. In SQLite, you can rename and drop ordinary columns and change their NOT NULL constraint; changing the type or default value would require rebuilding the table. Changing an index recreates it and may lock the table. Columns of views open for viewing only.

## Working with data

### Reading

- **Refresh** reloads the schema and the page, and **‹** and **›** switch pages.
- Sorting by a column header is done by the database, before the rows are split into pages. **WHERE** and **ORDER BY** also apply to the query. The funnel filters only the loaded page.
- Sorting a console result and exporting to CSV, TSV or JSON work on the loaded rows.
- Without a primary key, the order of pages depends on the database.
- **Find in Data** (<kbd>⌘</kbd> <kbd>F</kbd>) highlights the matches on the loaded page. <kbd>Enter</kbd> and <kbd>Shift</kbd> <kbd>Enter</kbd> move between them, and <kbd>Esc</kbd> closes the search.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="images/dark/find.png">
  <img src="images/light/find.png" alt="Find in Data: the matches are highlighted in the customers table">
</picture>

### Editing

- Double-click a cell to change its value locally. Typing replaces the value of the selected cell right away. To write NULL, enter `\N` or press <kbd>⌘</kbd> <kbd>⌥</kbd> <kbd>N</kbd>. Fields of a new row that you leave empty get their default values.
- **Submit Changes** asks for confirmation and writes the changes in a transaction. **Revert Changes** discards the local changes.
- Updates and deletions compare the original fields of the row. If anything other than exactly one row matches, everything is rolled back.
- Views and SQL results are read-only.
- If the connection to the database is lost, the next read opens a new one. A write is never repeated automatically on a new connection.
- Table shortcuts: <kbd>⌘</kbd> <kbd>N</kbd> adds a row, <kbd>⌘</kbd> <kbd>⌫</kbd> deletes the selected rows, <kbd>⌘</kbd> <kbd>Enter</kbd> submits the changes, and <kbd>⌘</kbd> <kbd>⌥</kbd> <kbd>Z</kbd> reverts them.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="images/dark/edit.png">
  <img src="images/light/edit.png" alt="Changed cells in the customers table before they are submitted">
</picture>

## Display settings

**Settings → Tools → DB Desk** controls alignment and the formats of NULL, numbers, dates and times. To turn animations off, clear **Animate highlights and the progress bar**. Power Save Mode turns them off as well.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="images/dark/settings.png">
  <img src="images/light/settings.png" width="640" alt="The DB Desk page in the IDE settings">
</picture>

## What is not included

DB Desk has no AI features, diagrams, comparison of table data, data import, Spring/JPA integration or full SQL analysis.

## Building and testing

You need JDK 25 and a local copy of IntelliJ IDEA 2026.3. On macOS with IDEA in its usual location, the bundled Java is enough.

```sh
export JAVA_HOME="/Applications/IntelliJ IDEA.app/Contents/jbr/Contents/Home"
./gradlew clean build
./gradlew runIde
```

To use another IDE directory, set the `IDEA_HOME` variable or pass `-PideaHome` with the path to the directory that contains `lib`. The `runIde` task is made for macOS and uses a separate profile in `build/sandbox`. The `clean` command deletes that profile.

The standard build tests SQLite. To test both databases, run `scripts/test-postgres.sh` with `initdb`, `pg_ctl`, `python3` and `openssl` available in `PATH`. The script creates a temporary cluster on the loopback interface with a random password, then stops and deletes it after the test. The Swing tests run without a graphical display.
