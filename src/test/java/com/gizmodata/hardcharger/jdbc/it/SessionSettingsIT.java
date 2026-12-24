package com.gizmodata.hardcharger.jdbc.it;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.gizmodata.chargewire.jdbc.BulkIngest;
import com.gizmodata.chargewire.jdbc.ChargewireConnection;
import com.gizmodata.chargewire.jdbc.ChargewireStatement;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Properties;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Session tags, query tags and settings as connection properties, on a server that records them.
 */
class SessionSettingsIT {
  private static HardchargerServer server;

  @BeforeAll
  static void start() {
    server = HardchargerServer.start("--enable-instrumentation");
  }

  @AfterAll
  static void stop() {
    server.close();
  }

  private static Connection connect(String... settings) throws SQLException {
    Properties properties = server.properties();
    for (int i = 0; i < settings.length; i += 2) {
      properties.setProperty(settings[i], settings[i + 1]);
    }
    return DriverManager.getConnection(server.url(""), properties);
  }

  private static String value(Connection connection, String sql) throws SQLException {
    try (Statement statement = connection.createStatement();
        ResultSet rows = statement.executeQuery(sql)) {
      return rows.next() ? rows.getString(1) : null;
    }
  }

  private static String setting(Connection connection, String name) throws SQLException {
    return value(
        connection,
        "SELECT CAST(value AS VARCHAR) FROM hardcharger_settings() WHERE name = 'hardcharger."
            + name
            + "'");
  }

  /** The instrumentation is written in the background. */
  private static void eventually(Connection connection, String sql, String expected)
      throws Exception {
    long deadline = System.nanoTime() + 20_000_000_000L;
    String actual = value(connection, sql);
    while (!expected.equals(actual) && System.nanoTime() < deadline) {
      Thread.sleep(100);
      actual = value(connection, sql);
    }
    assertEquals(expected, actual, sql);
  }

  private static String tagOf(String marker) {
    return "SELECT query_tag->>'job' FROM _hardcharger_instr.sql_statements WHERE sql_text LIKE '%"
        + marker
        + "%' AND sql_text NOT LIKE '%sql_statements%'";
  }

  /** Ends the session as another client of the same user would, so that the server loses it. */
  private static void endSession(Connection connection) throws Exception {
    ChargewireConnection chargewire = connection.unwrap(ChargewireConnection.class);
    int status =
        HttpClient.newHttpClient()
            .send(
                HttpRequest.newBuilder(
                        URI.create(
                            "http://127.0.0.1:"
                                + server.port
                                + "/chargewire/v1/sessions/"
                                + chargewire.getSessionId()))
                    .header("Authorization", "Bearer " + chargewire.getAccessToken())
                    .DELETE()
                    .build(),
                HttpResponse.BodyHandlers.discarding())
            .statusCode();
    assertEquals(2, status / 100);
  }

  @Test
  void bothTagsAreRecorded() throws Exception {
    try (Connection connection =
        connect(
            "sessionTag", "{\"app\":\"jdbc's tests\"}", "sessionQueryTag", "{\"job\":\"load\"}")) {
      value(connection, "SELECT 1 AS tagged_by_property");
      eventually(connection, tagOf("tagged_by_property"), "load");
      String session = value(connection, "SELECT CAST(HARDCHARGER_CURRENT_SESSION() AS VARCHAR)");
      eventually(
          connection,
          "SELECT session_tag->>'app' FROM _hardcharger_instr.sessions WHERE session_id = '"
              + session
              + "'",
          "jdbc's tests");
      // The Chargewire tag is each statement's own, and does not change the session's.
      try (Statement statement = connection.createStatement()) {
        statement.unwrap(ChargewireStatement.class).setQueryTag("{\"job\":\"one statement\"}");
        statement.execute("SELECT 1 AS tagged_alone");
      }
      eventually(connection, tagOf("tagged_alone"), "one statement");
      value(connection, "SELECT 1 AS tagged_after");
      eventually(connection, tagOf("tagged_after"), "load");
    }
  }

  /** The server records no tag for a prepared statement's executions. */
  @Test
  void theQueryTagIsRecordedForPlainAndBatchedStatements() throws Exception {
    try (Connection connection = connect("queryTag", "{\"job\":\"nightly\"}")) {
      value(connection, "SELECT 1 AS tagged_plain");
      try (Statement statement = connection.createStatement()) {
        statement.execute("CREATE TEMP TABLE tagged_rows (id INTEGER)");
        statement.addBatch("INSERT INTO tagged_rows VALUES (1) /* tagged_batch_a */");
        statement.addBatch("INSERT INTO tagged_rows VALUES (2) /* tagged_batch_b */");
        statement.executeBatch();
      }
      for (String marker : List.of("tagged_plain", "tagged_batch_a", "tagged_batch_b")) {
        eventually(connection, tagOf(marker), "nightly");
      }
    }
  }

  @Test
  void aSettingSurvivesAReplacedSession() throws Exception {
    try (Connection connection =
        DriverManager.getConnection(
            server.url("setting.query_timeout=77&sessionQueryTag=%7B%22job%22:%22kept%22%7D"),
            server.properties())) {
      assertEquals("77", setting(connection, "query_timeout"));
      String first = connection.unwrap(ChargewireConnection.class).getSessionId();
      connection.isValid(5);
      endSession(connection);
      assertEquals("77", setting(connection, "query_timeout"));
      assertNotEquals(first, connection.unwrap(ChargewireConnection.class).getSessionId());
      value(connection, "SELECT 1 AS tagged_replacement");
      eventually(connection, tagOf("tagged_replacement"), "kept");
    }
    try (Connection connection = connect()) {
      assertNotEquals("77", setting(connection, "query_timeout"), "another session's setting");
    }
  }

  @Test
  void aSettingWorksOnAReadOnlyConnection() throws Exception {
    try (Connection connection = connect("readOnly", "true", "setting.query_timeout", "77")) {
      assertTrue(connection.isReadOnly());
      assertEquals("77", setting(connection, "query_timeout"));
    }
  }

  @Test
  void aRefusedSettingFailsTheConnection() {
    for (String[] bad :
        new String[][] {
          {"setting.query_timeout", "soon"},
          {"setting.no_such_setting", "1"},
          {"sessionTag", "not json"},
          {"sessionQueryTag", "not json"}
        }) {
      SQLException error = assertThrows(SQLException.class, () -> connect(bad).close(), bad[0]);
      assertTrue(error.getMessage().startsWith("Setting up session"), error.getMessage());
    }
  }

  /** The bulk ingest of the README, through this driver's connection. */
  @Test
  void bulkIngestIsReachedThroughUnwrap() throws Exception {
    try (Connection connection = connect()) {
      ChargewireConnection chargewire = connection.unwrap(ChargewireConnection.class);
      HttpResponse<java.io.InputStream> rows =
          HttpClient.newHttpClient()
              .send(
                  HttpRequest.newBuilder(
                          URI.create(
                              "http://127.0.0.1:"
                                  + server.port
                                  + "/chargewire/v1/sessions/"
                                  + chargewire.getSessionId()
                                  + "/statements"))
                      .header("Authorization", "Bearer " + chargewire.getAccessToken())
                      .header("Content-Type", "application/json")
                      .header("Accept", "application/vnd.apache.arrow.stream")
                      .POST(
                          HttpRequest.BodyPublishers.ofString(
                              "{\"sql\":\"SELECT i FROM range(1000) t(i)\"}"))
                      .build(),
                  HttpResponse.BodyHandlers.ofInputStream());
      byte[] arrow = rows.body().readAllBytes();
      long loaded =
          chargewire
              .bulkIngest("bulk_rows")
              .mode(BulkIngest.Mode.CREATE)
              .load(new java.io.ByteArrayInputStream(arrow));
      assertEquals(1000, loaded);
      assertEquals("499500", value(connection, "SELECT sum(i) FROM bulk_rows"));
    }
  }
}
