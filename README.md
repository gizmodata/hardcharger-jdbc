<p align="center">
  <a href="https://github.com/gizmodata/hardcharger">
    <picture>
      <source media="(prefers-color-scheme: dark)" srcset="docs/assets/hardcharger-banner-dark.png">
      <img src="docs/assets/hardcharger-banner-light.png" alt="Hardcharger™" width="400">
    </picture>
  </a>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/JDBC-4.2-red.svg?logo=openjdk" alt="JDBC 4.2">
  <img src="https://img.shields.io/badge/Java-17%2B-orange.svg?logo=openjdk" alt="Java 17+">
  <a href="https://github.com/gizmodata/hardcharger"><img src="https://img.shields.io/badge/server-Hardcharger-f15a24.svg" alt="Hardcharger"></a>
  <a href="https://github.com/gizmodata/chargewire-jdbc"><img src="https://img.shields.io/badge/built%20on-Chargewire%20JDBC-31a8db.svg" alt="Built on the Chargewire JDBC driver"></a>
  <a href="https://github.com/gizmodata/hardcharger-jdbc/releases/latest"><img src="https://img.shields.io/badge/release-jar-orange.svg?logo=GitHub" alt="Release jar"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-Apache%202.0-brightgreen.svg" alt="Apache 2.0 license"></a>
  <a href="https://gizmodata.com"><img src="https://img.shields.io/badge/by-GizmoData%E2%84%A2-f15a24.svg" alt="GizmoData™"></a>
</p>

<h3 align="center">Hardcharger for Java applications, DBeaver and other JDBC tools: one jar.</h3>

---

## ☕ What is it?

The JDBC driver for [Hardcharger™](https://github.com/gizmodata/hardcharger), GizmoData™'s DuckDB 2.0
server. Hardcharger speaks [Chargewire](https://github.com/gizmodata/chargewire), so this driver is
a thin layer on the [Chargewire JDBC driver](https://github.com/gizmodata/chargewire-jdbc): it
accepts `jdbc:hardcharger://` URLs, uses Hardcharger's port (31337, or 443 on a GizmoData Cloud host) when the URL names none, and names
itself "Hardcharger JDBC Driver" to the tools that show it. Everything else, from TLS to result
streaming and partitioned reads, is the Chargewire driver's, which speaks the Chargewire protocol
1.0.0.

**Current release: 2.7.0**, published on Maven Central, on Chargewire JDBC 2.5.0. Read-only
connections require Hardcharger 2.13.0 or newer. Ordinary connections remain compatible with
older servers, including 2.2.0 from before the protocol rename.

## 📦 Install

Maven:

```xml
<dependency>
  <groupId>com.gizmodata</groupId>
  <artifactId>hardcharger-jdbc</artifactId>
  <version>2.7.0</version>
</dependency>
```

Gradle:

```groovy
implementation 'com.gizmodata:hardcharger-jdbc:2.7.0'
```

It brings one dependency, `com.gizmodata:chargewire-jdbc`, itself a single jar with everything
relocated inside. For DBeaver and other tools, download the standalone `hardcharger-jdbc.jar` from
the [latest release](https://github.com/gizmodata/hardcharger-jdbc/releases/latest).

## 🛠️ Build

The Chargewire JDBC driver is a submodule while `pom.xml` names a `-SNAPSHOT` of it
(`chargewire-jdbc.version`); a released version comes from Maven Central instead:

```bash
git clone --recurse-submodules https://github.com/gizmodata/hardcharger-jdbc.git
cd hardcharger-jdbc
mvn -f third_party/chargewire-jdbc/pom.xml -DskipTests -DskipITs install   # the Chargewire driver, into ~/.m2
mvn package            # unit tests, then the jars
mvn verify             # also the integration tests (needs a hardcharger-server; see Testing)
```

Two jars come out:

| Jar | Contents | For |
|---|---|---|
| `target/hardcharger-jdbc.jar` | this driver, the Chargewire driver and every dependency, relocated | DBeaver and other tools, or any class path: it is the only file you need |
| `target/hardcharger-jdbc-<version>.jar` | this driver only | builds that already bring `chargewire-jdbc` |

## 🚀 Connect

```
jdbc:hardcharger://host[:port][/catalog][?key=value&...]
```

The port defaults to 31337, except on a GizmoData Cloud host, where it defaults to 443: a host that
is `gizmodata.com` or ends in `.gizmodata.com` (any case, a trailing dot allowed; `evilgizmodata.com`
and `gizmodata.com.example.org` are not), so `jdbc:hardcharger://mycluster.us-east-1.aws.gizmodata.com`
reaches the cluster at port 443. A port in the URL always wins, and a name with a final dot
(`mycluster.us-east-1.aws.gizmodata.com.`) connects as the name without it. The Hardcharger CLI and web UI use
the same rule. TLS is on unless `useEncryption=false`, as with `jdbc:chargewire://`;
there is no separate scheme for plain HTTP. Options can also follow semicolons or come in the
`Properties`, and keys are case-insensitive.

```java
Properties properties = new Properties();
properties.setProperty("user", "hardcharger");
properties.setProperty("password", "change-me");
properties.setProperty("useEncryption", "false"); // plain HTTP on localhost
try (Connection connection = DriverManager.getConnection("jdbc:hardcharger://localhost", properties);
     ResultSet rows = connection.createStatement().executeQuery("SELECT 42 AS answer")) {
  rows.next();
  System.out.println(rows.getInt("answer"));
}
```

The connection properties (`tlsRootCerts`, mutual TLS, `async`, `retainResults`,
`ipcCompression`, `resultPartitions`, ...) and their defaults are the Chargewire driver's: see its
[property table](https://github.com/gizmodata/chargewire-jdbc#properties). This driver sets no
defaults of its own beyond the port, so it reads a large result in up to 32 partitions at once,
each over its own connection (`resultPartitions`, default 32; the server sizes the split by the
result, and `resultPartitions=1` reads one stream), in the server's row order unless
`resultOrder=any`. Results come compressed (`ipcCompression=auto`: `lz4_frame` on a near link,
`zstd` on a far one).

### 🏷️ Session tags and settings

To the Chargewire driver's properties this one adds Hardcharger's session settings:

| Property | Meaning |
|---|---|
| `sessionTag` | A JSON object tagging the session (the setting `hardcharger.session_tag`) |
| `sessionQueryTag` | A JSON object recorded with every statement of the session (the setting `hardcharger.query_tag`) |
| `setting.NAME` | `SET SESSION hardcharger.NAME`, for example `setting.query_timeout`; an empty value resets it |

```java
properties.setProperty("sessionTag", "{\"app\": \"nightly-etl\"}");
properties.setProperty("sessionQueryTag", "{\"job\": \"load-orders\"}");
properties.setProperty("setting.query_timeout", "300");
```

In a URL, percent-encode the JSON (`sessionTag=%7B%22app%22%3A%22etl%22%7D`).

The driver sets them in every session it opens for the connection, before anything else runs there:
the first one, and each that replaces a session the server lost. (What an application changes with
SQL `SET` is not carried over.) If the server refuses one, the connection fails, or the statement
that needed the new session does, and that session is ended. A connection to a stopped server sets
them when its first statement opens the session. They can't be given beside `sessionId`, which works
in a session as it is.

A server started with `--enable-instrumentation` records the tags in
`_hardcharger_instr.sessions.session_tag` and `_hardcharger_instr.sql_statements.query_tag`. The
Chargewire driver's `queryTag` property and `setQueryTag` tag single statements; for those, their
tag is recorded instead of the session's.

### 🌐 One browser sign-in for a pool

With `authType=oauth_browser`, each connection opens a sign-in page of its own. `shareSignIn=true`
makes this process's connections to the same server, with the same TLS settings and the same
`signInKey`, share one sign-in; `HardchargerDriver.forgetSharedSignIns()` signs out. In an
application that serves several people, give each their own `signInKey`. The
[rules](https://github.com/gizmodata/chargewire-jdbc#-browser-sign-in) are the Chargewire driver's,
as are [bulk ingest](https://github.com/gizmodata/chargewire-jdbc#-bulk-ingest) and
[attaching to a session](https://github.com/gizmodata/chargewire-jdbc#-sessions), which
`connection.unwrap(ChargewireConnection.class)` reaches.

A key that is not one of those properties is never ignored silently, so a misspelled setting
can't quietly not apply. In the URL it fails the connection (SQLSTATE `08001`): `Unknown
connection property 'tlsRootCert' in the URL: did you mean 'tlsRootCerts'?`. In the `Properties` a
key fails the same way when it resembles a property or names TLS or signing in in another
driver's words (`sslmode`, `useSSL`); any other key there is left alone, because frameworks put
their own in (Spark's read options, Hibernate's connection settings), and is reported as a
warning on the connection (`getWarnings()`, SQLSTATE `01S00`).
The [rules](https://github.com/gizmodata/chargewire-jdbc#properties) are the Chargewire driver's.

**No message shows a password or a token**, or any part of one. Messages name keys, never values.
A URL in a message, and the one `getURL()` returns, shows `***` for passwords, tokens and the value
of every unknown key, and after the first of those only the driver's own options
(`…?password=***&useEncryption=false&***`), because a password with an unencoded `&`, `;` or `#` in
it continues there. Percent-encode a password in a URL (`%26` for `&`, `%3B` for `;`, `%23` for
`#`, `%25` for `%`), or give it in the `Properties`, where it needs no encoding. Credentials before
the host (`jdbc:hardcharger://user:password@host`) are refused, and shown as `***@`.

### 🔢 Types and time zones

Every Hardcharger type reads as itself, without the application choosing anything: UUID as
`java.util.UUID`, TIME WITH TIME ZONE as `java.time.OffsetTime`, HUGEINT and UHUGEINT as
`BigDecimal` through their whole range, BIGNUM as `BigDecimal`, BIT as its bits (`"10101"`),
VARIANT as the Java value it holds, BOOLEAN as `Boolean`; and each takes what `getObject` returns
for it as a parameter. The driver asks the server for its exact Arrow types as each session opens;
`arrowLosslessConversion=false` leaves the session as the server opens it (UUID as text, TIME
WITH TIME ZONE without its offset, HUGEINT as DECIMAL(38, 0)). The table is the Chargewire
driver's: [DuckDB types](https://github.com/gizmodata/chargewire-jdbc#duckdb-types).

A `TIMESTAMP WITH TIME ZONE` is an instant, shown in the session's `TimeZone` (never the JVM's).
As a parameter, a value that is a point in time (`Instant`, `OffsetDateTime`, `ZonedDateTime`,
`java.sql.Timestamp`) is stored as that instant, and a value without a zone (`LocalDateTime`,
`LocalDate`, `java.sql.Date`, text without an offset) means what the same literal means in that
session: `ts = ?` with a `LocalDateTime` finds the rows `ts = TIMESTAMP '…'` finds, whatever the
JVM's default zone is. That holds where the server types the parameter (`ts = ?`, `ts IN (?, ?)`, an
`INSERT`); in an expression it cannot type (`ts >= ? - INTERVAL 7 DAY`) a `java.sql.Timestamp` goes
as a TIMESTAMP holding the JVM zone's wall clock: bind an `Instant` or an `OffsetDateTime` there,
or write `CAST(? AS TIMESTAMPTZ)`. See
[Time zones](https://github.com/gizmodata/chargewire-jdbc#time-zones).

`getColumns`, a result's metadata and a parameter's give a type the same JDBC type, size and
scale. A UNION reads its member whatever the member's type. Inside a list, a struct or a map, a
`TIMESTAMP WITH TIME ZONE` has the text it has as a column. A parameter is the value it had when
its setter was called, so one `Timestamp` or array can be set to each row's value in turn, and
`executeBatch` stores what the same rows store one by one: a VARIANT keeps each row's own type (a
batch whose rows differ in type there goes as one request per run of rows of the same type).

### 🔒 Read-only connections

Set the `readOnly=true` connection property to require server-enforced read-only mode:

```java
Properties properties = new Properties();
properties.setProperty("user", username);
properties.setProperty("password", password);
properties.setProperty("readOnly", "true");
try (Connection connection = DriverManager.getConnection(url, properties);
     Statement statement = connection.createStatement();
     ResultSet rows = statement.executeQuery("SELECT 42 AS answer")) {
  rows.next();
  System.out.println(rows.getInt(1));
}
```

Here `url`, `username` and `password` are your connection details; import `java.sql.*`
and `java.util.Properties`. `connection.setReadOnly(true)` requests the same enforced
restriction on an existing connection. It is one-way: open a separate connection to write.
The driver confirms the mode before session setup, and requests and confirms it again
when replacing a lost session. A lazy connection confirms on its first operation;
`isReadOnly()` also confirms a requested read-only connection.

Older servers that reject or ignore the option cause an error, never a writable fallback.
Connections that omit it keep their existing behavior. Refused writes have SQLSTATE
`25006`. Read-only adds no permissions and does not sandbox installed extension code.

### ⏳ A stopped cluster that resumes

A GizmoData Cloud cluster with auto-resume stops while nobody uses it and starts again at the
next sign-in. While it starts, its address answers `server_resuming` (HTTP 503, with
`Retry-After`), and the driver waits and sends the same request again, the sign-in included:
`getConnection` simply takes longer and then returns a working connection.

| Property | Default | Meaning |
|---|---|---|
| `resumeTimeout` | `600` | Seconds to keep retrying while the server answers `server_resuming`; `0` reports the first such answer at once |

It waits the `Retry-After` (3 s without one, at least 1 s, at most 60 s) between attempts. After
`resumeTimeout` the error reaches the application with SQLState `08001` and code `server_resuming`
(`SQLTransientConnectionException`). A connection pool's own connection timeout may need to allow
for a resume. Since a resuming server may hold an answer for up to 25 s, every request but
discovery waits at least 30 s for its answer, whatever `connectTimeout` or `networkTimeout` say.
`isValid(timeout)` and a statement's query timeout stop the retries at their own limit, and
`Statement.cancel()` ends them. The rules in full are the Chargewire driver's
([A server that is resuming](https://github.com/gizmodata/chargewire-jdbc#-a-server-that-is-resuming)).
A server with no stand-in in front of it never answers `server_resuming`, so nothing changes for
one.

Closing a connection or a statement, cancelling, and a pool's check of an idle connection
(`isValid()`, which HikariCP's `keepaliveTime` and DBeaver's keep-alive call) never sign in and never
open a session, so they don't start a stopped cluster. `isValid()` returns `true` for a session the
stopped cluster no longer has when the next statement can run on a new session, and that statement
starts the cluster. It returns `false` when a transaction may have been lost, or when the token was
revoked, as GizmoData Cloud does with the tokens issued before someone stops a cluster.

A connection to a stopped cluster is made without signing in: GizmoData Cloud says the cluster is
stopped in the discovery document (`"state": "stopped"`), so `getConnection` reads that and nothing
more. The first call that does work (a statement, a prepare, or `DatabaseMetaData` asking the
server) signs in, which starts the cluster, and waits while it resumes. Until then `isValid()` is
`true` and closing sends nothing, and `setAutoCommit`, `setCatalog` and `setSchema` are sent with the
session. So a pool's connections, its refills (HikariCP replaces each connection at `maxLifetime`)
and its checks never start a stopped cluster. A wrong password fails at that first call.

### 🪪 Client certificate sign-in (mutual TLS)

On a server that verifies client certificates and lets them sign in (`--mtls-ca-cert` with
`--mtls-certificate-sign-in`), the certificate is the credential: set `authType` to
`client_certificate` (or `mtls`) and give no user or password.

```java
Properties properties = new Properties();
properties.setProperty("authType", "client_certificate");
properties.setProperty("clientCertificate", "client.pem");
properties.setProperty("clientKey", "client-key.pem");    // PKCS#8, PKCS#1 RSA or SEC1 EC, unencrypted
properties.setProperty("tlsRootCerts", "server-ca.pem");  // when the server's CA is private
try (Connection connection = DriverManager.getConnection("jdbc:hardcharger://db.example.com", properties);
     ResultSet rows = connection.createStatement().executeQuery("SELECT HARDCHARGER_USER()")) {
  rows.next();
  System.out.println(rows.getString(1)); // the certificate's identity: ops@example.com
}
```

The same keys work in the URL
(`jdbc:hardcharger://db.example.com?authType=mtls&clientCertificate=client.pem&clientKey=client-key.pem`).
The identity is the certificate's e-mail SAN unless the server says otherwise
(`--mtls-identity-source`); it must be one of `--mtls-admin-identities` or, under access
control, a user of the store. The token is bound to the certificate, and every connection the
driver opens (result partitions too) presents it. Refusals have SQLState 28000, with the
server's code in `ChargewireProblem.codeOf(error)` (`unknown_certificate_identity`,
`certificate_mismatch`, `certificate_required` (also when the server refuses a connection
without a certificate at the TLS handshake), `certificate_revoked`,
`certificate_identity_mismatch`).

### 🌐 Browser sign-in

On a server with browser sign-in configured (`--oauth-client-id` and the identity provider's
`--token-allowed-issuer`; its discovery then lists the `oauth_browser` capability), the person
signs in with that identity provider in a web browser and the application holds no password:
set `authType` to `oauth_browser` (or `external`) and give no user or password.

```java
Properties properties = new Properties();
properties.setProperty("authType", "oauth_browser");
try (Connection connection = DriverManager.getConnection("jdbc:hardcharger://db.example.com", properties);
     ResultSet rows = connection.createStatement().executeQuery("SELECT HARDCHARGER_USER()")) {
  rows.next();
  System.out.println(rows.getString(1)); // whoever signed in to the identity provider
}
```

These are the Chargewire driver's settings, passed through unchanged (and the same keys work in the
URL: `jdbc:hardcharger://db.example.com?authType=external&oauthTimeout=120`):

| Property | Default | Meaning |
|---|---|---|
| `authType` | `password` | `oauth_browser` (alias `external`): browser sign-in (Chargewire spec §4.3) |
| `oauthBrowser` | the desktop's browser | The command that opens the sign-in page, given its URL as the last argument (split on spaces, no shell); `none` prints the URL to standard error for you to open |
| `oauthTimeout` | `300` | Seconds to wait for the person to sign in |

`getConnection` opens the sign-in page and waits, polling the server, until the person has signed
in or `oauthTimeout` passes (`SQLTimeoutException`). A refusal at the identity provider
(`access_denied`) or a person the server doesn't admit (`invalid_credentials`, outside
`--token-authorized-emails`) is an `SQLInvalidAuthorizationSpecException` with SQLState 28000 and
the server's code in `ChargewireProblem.codeOf(error)`; a server without browser sign-in is refused
before any browser opens. The access token isn't renewed on its own: when it expires, connect
again. `user`, `password`, `token` and `subjectToken` can't be given beside it. See the Chargewire
driver's [Browser sign-in](https://github.com/gizmodata/chargewire-jdbc#-browser-sign-in) section.

What is Hardcharger's in `DatabaseMetaData`:

| Method | Answer |
|---|---|
| `getDriverName()` | `Hardcharger JDBC Driver` |
| `getDriverVersion()`, `getDriverMajorVersion()`, `getDriverMinorVersion()` | this driver's version |
| `getURL()` | the `jdbc:hardcharger:` URL you gave, with passwords and tokens shown as `***` |
| `getDatabaseProductName()`, `getDatabaseProductVersion()` | the server's own answer: `Hardcharger`, and its version |
| `isReadOnly()` | the server's own answer (`server_read_only`): true for a server started with `--read-only` |
| `getIndexInfo()` | the indexes `duckdb_indexes()` lists; a nested schema (`CREATE SCHEMA sales.payroll`) is named by its path, `sales.payroll`, as in every other metadata call, and a part containing a dot or a double quote is quoted |

`connection.unwrap(com.gizmodata.chargewire.jdbc.ChargewireConnection.class)` reaches the
Chargewire connection (for `getSessionId()`, or `getTransactionState()`: the server's view of the
session's transaction, which sees SQL `BEGIN` too; right after a statement that may begin one, a
`none` reads as `UNKNOWN` until one that may end it, because Hardcharger through 2.7.0 can still say
`none` for a moment after a `BEGIN`). A lost session's statement runs again in a new
session only when the driver knows no transaction was open, and not after the old session ran
`USE`, `SET`, `RESET` or `PRAGMA` whose effect the new session would lack; a session Hardcharger ended for a
transaction left idle (`--idle-in-transaction-session-timeout`) fails the statement with SQLState
`40000` and opens a new session (the Chargewire driver's
[Lost sessions](https://github.com/gizmodata/chargewire-jdbc#readme) rules). Errors carry the server's code in
`ChargewireProblem.codeOf(error)`, or a `client_` code for a failure the driver found in the
server's answer (`client_http_error`, `client_protocol_error`). `Statement.getConnection()` returns
that Chargewire connection too, not the Hardcharger one. `jdbc:chargewire://` URLs keep going to
the Chargewire driver, which the standalone jar also registers.

## 🦫 DBeaver

1. **Database > Driver Manager > New.**
2. On **Settings**: driver name `Hardcharger`; class name
   `com.gizmodata.hardcharger.jdbc.HardchargerDriver`; URL template
   `jdbc:hardcharger://{host}[:{port}][/{database}]`; default port `31337`; leave the default
   user empty or set `hardcharger`.
3. On **Libraries**: **Add File**, and pick `hardcharger-jdbc.jar` (the standalone jar from the
   [release](https://github.com/gizmodata/hardcharger-jdbc/releases/latest) or `target/`). **Find
   Class** should show `com.gizmodata.hardcharger.jdbc.HardchargerDriver`. Click **OK**.
4. **Database > New Database Connection**, choose **Hardcharger**, and enter the host, the port
   (31337 unless you changed it; 443 for a GizmoData Cloud cluster, since DBeaver always puts a port
   in the URL), and the user and password.
5. On **Driver properties**: for a server without TLS (a local one, or the Docker quick start)
   set `useEncryption` to `false`. For a server with a private CA, set `tlsRootCerts` to its PEM
   file instead.
6. **Test Connection**, then **Finish**. DBeaver shows the server as Hardcharger and the driver as
   Hardcharger JDBC Driver.

No JVM options are needed. Keep DBeaver's default of a separate connection for metadata reads.

Since 2.0.1, `DatabaseMetaData.getIndexInfo()` reads explicitly created indexes from
`duckdb_indexes()`, including uniqueness, column order and quoted column names. Catalog, schema
and table filters match names exactly; `null` leaves a filter unrestricted, including a null
table for tools that load a schema's indexes together. Cardinality and page counts are unknown
and reported as zero. Primary keys are exposed separately through `getPrimaryKeys()`.

## ✅ Testing

Unit tests (`mvn package`) need nothing else. Integration tests (`mvn verify`) start
`hardcharger-server` for themselves, on free ports, with a fresh administrator password that
contains `:` and `@`, an empty home directory, and only `PATH`, `HOME`, `TMPDIR` and
`HARDCHARGER_ADMIN_PASSWORD` in its environment:

```bash
docker run -d --name hardcharger-legacy -p 127.0.0.1:41337:31337 \
  -e HARDCHARGER_ADMIN_PASSWORD="$LEGACY_PASSWORD" ghcr.io/gizmodata/hardcharger:2.2.0
HARDCHARGER_JDBC_TEST_SERVER_BINARY=/path/to/hardcharger-server \
  HARDCHARGER_JDBC_TEST_LEGACY_SERVER=127.0.0.1:41337 \
  HARDCHARGER_JDBC_TEST_LEGACY_SERVER_PASSWORD="$LEGACY_PASSWORD" \
  mvn verify
```

`LegacyCompatibilityIT` also connects to a server released before the protocol was renamed
Chargewire (Hardcharger 2.2.0 or earlier, plain HTTP, user `hardcharger` unless
`HARDCHARGER_JDBC_TEST_LEGACY_SERVER_USER` names another), named by
`HARDCHARGER_JDBC_TEST_LEGACY_SERVER` (`host:port`) and
`HARDCHARGER_JDBC_TEST_LEGACY_SERVER_PASSWORD`, and checks that it is one.

Without the variables they fail; they never skip. One test starts a server on 31337 to prove a URL
without a port reaches it, and fails if anything else holds that port. They run against
`target/hardcharger-jdbc.jar` with no other dependency on the class path, so they also prove the
standalone jar is self-contained. Negative tests assert the SQLState and message, each beside a
positive twin. The TLS certificates in `src/test/resources/certs` are chargewire-jdbc's throwaway
test certificates (keys public, trusted by nothing but these tests).

CI runs both on JDK 17 and 21 against `hardcharger-server` from the image named in
`.github/workflows/ci.yml` (`ghcr.io/gizmodata/hardcharger:main`, Hardcharger's main branch;
pin a `:sha-<short>` tag to reproduce a run; pulled with the workflow's
`GITHUB_TOKEN`; the package grants this repository read access), and `LegacyCompatibilityIT`
against a container of `ghcr.io/gizmodata/hardcharger:2.2.0`. For a `-SNAPSHOT`
`chargewire-jdbc.version`, which must match the submodule's version, CI builds the driver from the
submodule; for a released version it checks Maven Central has it and uses that. No personal token
is involved.

Formatting is google-java-format, checked by Spotless: `mvn spotless:apply` (on JDK 17).

## 📦 Releases

The version in `pom.xml` is the next release with `-SNAPSHOT`. A release depends on a released
Chargewire JDBC driver, so release chargewire-jdbc first. To release X.Y.Z: set
`<version>X.Y.Z</version>` and `chargewire-jdbc.version` to the released driver (and repin the
submodule to its tag), move `[Unreleased]` in the [CHANGELOG](CHANGELOG.md) to
`## [X.Y.Z] - <date>`, and merge a pull request after its required checks pass. Fetch
`origin/main`, verify its tree matches the tested candidate, and tag that exact landed commit
`vX.Y.Z`. Push the release tag without moving it afterward.

`.github/workflows/release.yml` then waits (up to an hour) until Maven Central serves that Chargewire
driver, runs the full test suite (unit and integration) on the tagged commit against it, builds the
jar, sources and Javadoc jars, signs each file with GizmoData's Maven Central key
(`BAAC1F9A2083FE825C9834D39CB426669B8EEEAA`), checks the bundle (`dev/check-central-bundle.sh`),
uploads it to Maven Central and waits until it is published, and makes a GitHub Release with both
jars, their signatures and the CHANGELOG section. Pushing the tag is the decision to publish; Maven
Central never takes a version twice.

A dry run, from a `release/*` branch: **Actions > release > Run workflow**. It runs the tests and
builds, signs and checks the bundle (a workflow artifact) without uploading; a Chargewire driver
version Central doesn't have yet is built from the submodule for the run. With `central_upload` it
also uploads the bundle as USER_MANAGED: Central validates it and holds it under **Deployments** on
[central.sonatype.com](https://central.sonatype.com/publishing/deployments) for Publish or Drop.
Drop it there to test without publishing.

By hand: `mvn -P release deploy` with the Central Portal token as server `central` in
`settings.xml`, the key in gpg's keyring and its passphrase in `MAVEN_GPG_PASSPHRASE`. It uploads
USER_MANAGED (`-Dcentral.autoPublish=true` publishes as soon as it validates), and
`-Dcentral.skipUpload=true` only builds `target/central-publishing/central-bundle.zip`.

## 📄 License

[Apache License 2.0](LICENSE).

Both jars carry their licences. The driver-only jar has `META-INF/LICENSE` and `META-INF/NOTICE`.
The standalone jar also contains the Chargewire JDBC driver and what that driver bundles (Arrow,
Jackson, Commons, FlatBuffers, SLF4J, zstd-jni), so its `META-INF/NOTICE` is this driver's notice
followed by the Chargewire driver's and each component's, and it has the Chargewire driver's
`META-INF/THIRD-PARTY-NOTICES.txt` (every component with its version and licence) and
`META-INF/licenses/`. `JarLicensesIT` checks both jars, and that the listing names exactly the
components in the standalone jar.

---

<p align="center">
  <a href="https://gizmodata.com"><img src="docs/assets/gizmodata-logo.png" alt="GizmoData™" width="56"></a><br>
  <sub>Built by <a href="https://gizmodata.com">GizmoData™</a></sub>
</p>

<p align="center"><sub>Hardcharger™ and GizmoData™ are trademarks of GizmoData LLC.</sub></p>
