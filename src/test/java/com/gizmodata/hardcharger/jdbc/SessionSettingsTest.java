package com.gizmodata.hardcharger.jdbc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.gizmodata.chargewire.jdbc.SessionSetup;
import java.sql.DriverPropertyInfo;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** How the session settings are read from the URL and the properties, and what they run. */
class SessionSettingsTest {
  private static final String BASE = "jdbc:chargewire://h:1/cat";

  private static SessionSettings read(String options, Properties info) throws SQLException {
    return SessionSettings.read(BASE + options, info, "jdbc:hardcharger://h:1/cat" + options);
  }

  private static List<String> statements(SessionSettings settings) throws SQLException {
    List<String> statements = new ArrayList<>();
    SessionSetup setup = settings.setup();
    if (setup != null) {
      setup.apply(
          new SessionSetup.NewSession() {
            @Override
            public String id() {
              return "s";
            }

            @Override
            public void execute(String sql) {
              statements.add(sql);
            }
          });
    }
    return statements;
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      nullValues = "none",
      value = {
        "''|''|none",
        "?useEncryption=false|?useEncryption=false|none",
        "?setting.a=1|''|1",
        "?setting.a=1&user=joe|?user=joe|1",
        "?user=joe&SETTING.A=1&token=t|?user=joe&token=t|1",
        "?user=joe&setting.a=1|?user=joe|1",
        ";setting.a=1|''|1",
        ";user=joe;setting.a=1;token=t|;user=joe;token=t|1",
        "?setting.a=1;user=joe|;user=joe|1",
        "?user=joe;setting.a=1|?user=joe|1",
        "?setting%2Ea=a%26b%3Bc+d|''|a&b;c+d",
        // After a ';' an '&' is part of the value, as the Chargewire driver reads it.
        ";setting.a=1&b=2|''|1&b=2",
        // The query's value wins over the same option after a ';', as there.
        "?setting.a=1;setting.a=2|''|1",
        "?a?setting.a=1|?a?setting.a=1|none"
      })
  void theUrlIsReadAsTheChargewireDriverReadsIt(String options, String rest, String value)
      throws SQLException {
    SessionSettings settings = read(options, null);
    assertEquals(BASE + rest, settings.url);
    assertNull(settings.info);
    assertEquals(
        value == null ? List.of() : List.of("SET SESSION hardcharger.a = '" + value + "'"),
        statements(settings));
  }

  @Test
  void theTagsComeFirstAndValuesAreQuoted() throws SQLException {
    Properties info = new Properties();
    info.setProperty("setting.query_timeout", "30");
    info.setProperty("sessionQueryTag", "{\"job\": \"it's\"}");
    info.setProperty("SessionTag", "{\"app\": \"x\"}");
    info.setProperty("setting.log_level", "");
    info.setProperty("user", "joe");
    info.put("number", 7);
    SessionSettings settings = read("", info);
    assertEquals(
        List.of(
            "SET SESSION hardcharger.session_tag = '{\"app\": \"x\"}'",
            "SET SESSION hardcharger.query_tag = '{\"job\": \"it''s\"}'",
            "RESET SESSION hardcharger.log_level",
            "SET SESSION hardcharger.query_timeout = '30'"),
        statements(settings));
    Properties expected = new Properties();
    expected.setProperty("user", "joe");
    expected.put("number", 7);
    assertEquals(expected, settings.info);
    assertEquals(6, info.size(), "the application's own properties are not changed");
  }

  @Test
  void theUrlWinsAndDefaultsCount() throws SQLException {
    Properties defaults = new Properties();
    defaults.setProperty("setting.a", "default");
    defaults.setProperty("setting.b", "default");
    SessionSettings settings = read("?setting.a=url", new Properties(defaults));
    assertEquals(
        List.of("SET SESSION hardcharger.a = 'url'", "SET SESSION hardcharger.b = 'default'"),
        statements(settings));
  }

  @ParameterizedTest
  @ValueSource(strings = {"setting.", "setting.a b", "setting.a;DROP", "setting.a.b", "setting.é"})
  void aSettingsNameIsOnlyAName(String key) {
    Properties info = new Properties();
    info.setProperty(key, "s3cret");
    SQLException error = assertThrows(SQLException.class, () -> read("", info));
    assertEquals("08001", error.getSQLState());
    assertFalse(error.getMessage().contains("s3cret"));
  }

  @ParameterizedTest
  @CsvSource({
    "session_tag, sessionTag",
    "hardcharger.session.tag, sessionTag",
    "session.query_tag, sessionQueryTag",
    "hardcharger.session.query_tag, sessionQueryTag",
    "settings.query_timeout, setting.NAME",
    "hardcharger.setting.query_timeout, setting.NAME"
  })
  void aNearMissIsRefused(String key, String meant) {
    Properties info = new Properties();
    info.setProperty(key, "s3cret");
    SQLException error = assertThrows(SQLException.class, () -> read("", info));
    assertTrue(error.getMessage().endsWith("did you mean '" + meant + "'?"), error.getMessage());
    assertFalse(error.getMessage().contains("s3cret"));
  }

  @Test
  void aBadEscapeDoesNotShowTheValue() {
    SQLException error =
        assertThrows(SQLException.class, () -> read("?sessionTag=s3cret%zz", null));
    assertFalse(error.getMessage().contains("s3cret"), error.getMessage());
    assertTrue(error.getMessage().startsWith("Invalid Hardcharger URL"), error.getMessage());
  }

  @Test
  void anAttachedSessionTakesNoSettings() {
    SQLException error =
        assertThrows(
            SQLException.class,
            () ->
                new HardchargerDriver()
                    .connect(
                        "jdbc:hardcharger://127.0.0.1:1?useEncryption=false&sessionId=s"
                            + "&setting.query_timeout=5",
                        null));
    assertTrue(error.getMessage().startsWith("sessionId attaches"), error.getMessage());
  }

  @Test
  void theTagsAreListedWithTheirValues() throws SQLException {
    DriverPropertyInfo[] all =
        new HardchargerDriver().getPropertyInfo("jdbc:hardcharger://h?sessionTag=%7B%7D", null);
    DriverPropertyInfo tag =
        Arrays.stream(all).filter(p -> p.name.equals("sessionTag")).findFirst().orElseThrow();
    assertEquals("{}", tag.value);
    assertTrue(
        Arrays.stream(new HardchargerDriver().getPropertyInfo("", null))
            .anyMatch(p -> p.name.equals("sessionQueryTag") && p.value == null));
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void anOwnValueThatIsNoTextWinsOverADefault(boolean withASetting) throws SQLException {
    Properties defaults = new Properties();
    defaults.setProperty("useEncryption", "false");
    defaults.setProperty("readOnly", "false");
    defaults.setProperty("disableCertificateVerification", "true");
    Properties info = new Properties(defaults);
    info.put("useEncryption", Boolean.TRUE);
    info.put("readOnly", Boolean.TRUE);
    info.put("disableCertificateVerification", Boolean.FALSE);
    if (withASetting) {
      info.setProperty("setting.a", "1");
    }
    List<String> listed =
        Arrays.stream(new HardchargerDriver().getPropertyInfo("jdbc:hardcharger://h", info))
            .map(p -> p.name + "=" + p.value)
            .toList();
    assertTrue(listed.contains("useEncryption=true"), listed.toString());
    assertTrue(listed.contains("readOnly=true"), listed.toString());
    assertTrue(listed.contains("disableCertificateVerification=false"), listed.toString());
  }

  @Test
  void withoutSettingsThePropertiesArePassedOnAsTheyAre() throws SQLException {
    Properties info = new Properties();
    info.setProperty("user", "joe");
    assertTrue(read("?setting.a=1", info).info == info);
  }

  @ParameterizedTest
  @ValueSource(strings = {"settings.S3cretTail", "session_s3crettail_tag", "session_tag"})
  void aKeyAfterAPasswordInTheUrlIsNotNamed(String key) {
    String url = "jdbc:hardcharger://127.0.0.1:1?useEncryption=false&user=joe&password=hunter2&";
    SQLException error =
        assertThrows(
            SQLException.class, () -> new HardchargerDriver().connect(url + key + "=x", null));
    assertTrue(error.getMessage().contains("after 'password'"), error.getMessage());
    assertFalse(error.getMessage().contains(key), error.getMessage());
    assertFalse(error.getMessage().contains("hunter2"), error.getMessage());
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "?sessionTag=x"})
  void aBadUrlIsReportedAsThisDriversWithSettingsToo(String options) {
    SQLException error =
        assertThrows(
            SQLException.class,
            () -> new HardchargerDriver().connect("jdbc:hardcharger://h/a/b" + options, null));
    assertTrue(error.getMessage().startsWith("Invalid Hardcharger URL"), error.getMessage());
  }

  @Test
  void listingThePropertiesAnswersForAnyKeys() throws SQLException {
    Properties info = new Properties();
    info.setProperty("session_tag", "x");
    info.setProperty("settings.pool", "5");
    assertTrue(new HardchargerDriver().getPropertyInfo(null, info).length > 0);
  }
}
