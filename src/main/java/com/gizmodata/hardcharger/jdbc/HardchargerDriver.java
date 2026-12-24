package com.gizmodata.hardcharger.jdbc;

import com.gizmodata.chargewire.jdbc.ChargewireDriver;
import java.io.IOException;
import java.io.InputStream;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.DriverPropertyInfo;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.SQLNonTransientConnectionException;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.logging.Logger;

/**
 * The Hardcharger JDBC driver: {@code jdbc:hardcharger://host[:port][/catalog][?key=value&...]}.
 *
 * <p>Hardcharger speaks Chargewire, so this driver hands every connection to the Chargewire JDBC
 * driver ({@link ChargewireDriver}), with the URL rewritten to {@code jdbc:chargewire://} and the
 * port defaulting to {@value HardchargerUrl#DEFAULT_PORT}, or to {@value HardchargerUrl#CLOUD_PORT}
 * on a GizmoData Cloud host ({@code gizmodata.com} or a name ending in {@code .gizmodata.com}). The
 * connection properties, TLS included, are the Chargewire driver's: TLS is on unless {@code
 * useEncryption=false}. To them this driver adds {@code sessionTag}, {@code sessionQueryTag} and
 * {@code setting.NAME}, Hardcharger settings it sets in every session it opens. Connections report
 * this driver's name and version in {@link java.sql.DatabaseMetaData}, and the URL the application
 * gave.
 *
 * <p>It registers itself with {@link DriverManager} when loaded, and through {@code
 * META-INF/services/java.sql.Driver}. It does not accept {@code jdbc:chargewire:} URLs; the
 * Chargewire driver, which registers itself as well, does.
 */
public final class HardchargerDriver implements Driver {
  /** The driver's name, as {@link java.sql.DatabaseMetaData#getDriverName()} reports it. */
  public static final String NAME = "Hardcharger JDBC Driver";

  private static final String VERSION = readVersion();

  static {
    try {
      DriverManager.registerDriver(new HardchargerDriver());
    } catch (SQLException e) {
      throw new ExceptionInInitializerError(e);
    }
  }

  private final ChargewireDriver chargewire = new ChargewireDriver();

  /** Creates the driver; applications normally let {@link DriverManager} do this. */
  public HardchargerDriver() {}

  private static String readVersion() {
    try (InputStream in = HardchargerDriver.class.getResourceAsStream("driver.properties")) {
      Properties properties = new Properties();
      if (in != null) {
        properties.load(in);
      }
      return properties.getProperty("version", "0.0.0");
    } catch (IOException e) {
      return "0.0.0";
    }
  }

  /**
   * Returns the driver's version.
   *
   * @return for example {@code 0.1.0}
   */
  public static String version() {
    return VERSION;
  }

  /**
   * Forgets every browser sign-in this process shares ({@code shareSignIn=true}), for a sign-out:
   * the next connection signs in again. Open connections keep the token they have.
   */
  public static void forgetSharedSignIns() {
    ChargewireDriver.forgetSharedSignIns();
  }

  static int versionPart(int index) {
    String[] parts = VERSION.split("[.-]");
    try {
      return index < parts.length ? Integer.parseInt(parts[index]) : 0;
    } catch (NumberFormatException e) {
      return 0;
    }
  }

  @Override
  public Connection connect(String url, Properties info) throws SQLException {
    if (!acceptsURL(url)) {
      return null;
    }
    String chargewireUrl = HardchargerUrl.toChargewire(url);
    SessionSettings settings = SessionSettings.read(chargewireUrl, info, url);
    Connection connection;
    try {
      if (settings.setup() != null && attaches(settings)) {
        throw new SQLNonTransientConnectionException(
            "sessionId attaches to a session as it is; remove sessionTag, sessionQueryTag and"
                + " setting.NAME, or change the settings with SQL once connected",
            "08001");
      }
      connection = chargewire.connect(settings.url, settings.info, settings.setup());
    } catch (SQLException e) {
      throw HardchargerUrl.restate(e, url, settings.url);
    }
    return Wrappers.connection(connection, url);
  }

  /** Whether the connection is to work in a session that exists already. */
  private boolean attaches(SessionSettings settings) throws SQLException {
    for (DriverPropertyInfo property : chargewire.getPropertyInfo(settings.url, settings.info)) {
      if ("sessionId".equals(property.name)) {
        return property.value != null && !property.value.isEmpty();
      }
    }
    return false;
  }

  @Override
  public boolean acceptsURL(String url) {
    return HardchargerUrl.accepts(url);
  }

  @Override
  public DriverPropertyInfo[] getPropertyInfo(String url, Properties info) throws SQLException {
    SessionSettings settings =
        SessionSettings.list(acceptsURL(url) ? HardchargerUrl.toChargewire(url) : "", info, url);
    List<DriverPropertyInfo> all =
        new ArrayList<>(
            List.of(
                chargewire.getPropertyInfo(
                    settings.url.isEmpty() ? null : settings.url, settings.info)));
    all.addAll(settings.propertyInfo());
    return all.toArray(new DriverPropertyInfo[0]);
  }

  @Override
  public int getMajorVersion() {
    return versionPart(0);
  }

  @Override
  public int getMinorVersion() {
    return versionPart(1);
  }

  @Override
  public boolean jdbcCompliant() {
    return false;
  }

  @Override
  public Logger getParentLogger() throws SQLFeatureNotSupportedException {
    throw new SQLFeatureNotSupportedException("The driver does not log through java.util.logging");
  }
}
