package com.gizmodata.hardcharger.jdbc;

import com.gizmodata.chargewire.jdbc.SessionSetup;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.sql.DriverPropertyInfo;
import java.sql.SQLException;
import java.sql.SQLNonTransientConnectionException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * The connection properties this driver has beyond the Chargewire driver's: Hardcharger session
 * settings, set in every session the connection opens ({@link SessionSetup}).
 *
 * <ul>
 *   <li>{@value #SESSION_TAG}: a JSON object tagging the session (the setting {@code
 *       hardcharger.session_tag});
 *   <li>{@value #SESSION_QUERY_TAG}: a JSON object recorded with every statement of the session
 *       (the setting {@code hardcharger.query_tag}). The Chargewire driver's {@code queryTag} is
 *       another thing: it goes with each statement the driver sends;
 *   <li>{@code setting.NAME}: {@code SET SESSION hardcharger.NAME}.
 * </ul>
 *
 * <p>They are taken out of the URL and the {@code Properties}, whose rest is the Chargewire
 * driver's.
 */
final class SessionSettings {
  static final String SESSION_TAG = "sessionTag";
  static final String SESSION_QUERY_TAG = "sessionQueryTag";
  static final String SETTING_PREFIX = "setting.";

  private static final Pattern SETTING_NAME = Pattern.compile("[a-z_][a-z0-9_]*");

  /** The URL without this driver's own options. */
  final String url;

  /** The properties without this driver's own. */
  final Properties info;

  /** The settings, by their names without {@code hardcharger.}, in the order they are set. */
  private final Map<String, String> settings;

  private SessionSettings(String url, Properties info, Map<String, String> settings) {
    this.url = url;
    this.info = info;
    this.settings = settings;
  }

  /**
   * Takes this driver's own options out of a URL and properties. A value in the URL wins, as with
   * the Chargewire driver's.
   *
   * @param chargewireUrl the URL as {@link HardchargerUrl#toChargewire} made it
   * @param info the properties, or {@code null}
   * @param givenUrl the application's URL, for messages
   * @throws SQLException (SQLState 08001) for a bad setting name or a key that nearly names one
   */
  static SessionSettings read(String chargewireUrl, Properties info, String givenUrl)
      throws SQLException {
    return read(chargewireUrl, info, givenUrl, true);
  }

  /**
   * As {@link #read(String, Properties, String)}, for listing properties: a key that nearly names
   * one of this driver's is left with the others.
   */
  static SessionSettings list(String chargewireUrl, Properties info, String givenUrl)
      throws SQLException {
    return read(chargewireUrl, info, givenUrl, false);
  }

  private static SessionSettings read(
      String chargewireUrl, Properties info, String givenUrl, boolean strict) throws SQLException {
    Map<String, String> found = new LinkedHashMap<>();
    Properties rest = info == null ? null : new Properties();
    if (info != null) {
      for (Map.Entry<Object, Object> entry : info.entrySet()) {
        if (!(entry.getKey() instanceof String)) {
          rest.put(entry.getKey(), entry.getValue());
        }
      }
      for (String key : keys(info)) {
        // An own value wins over a default, also one that is no text (getProperty skips those).
        Object own = info.get(key);
        Object value = own != null ? own : info.getProperty(key);
        if (value == null) {
          continue;
        }
        String name = setting(key, "the connection's Properties", strict);
        if (name == null) {
          rest.put(key, value);
        } else {
          found.put(name, value.toString());
        }
      }
      if (found.isEmpty()) {
        // Nothing of this driver's: the other driver gets exactly what the application gave.
        rest = info;
      }
    }
    String url = takeFromUrl(chargewireUrl, givenUrl, found);
    // The tags first, so that they are on record with the settings that follow.
    Map<String, String> ordered = new LinkedHashMap<>();
    for (String tag : List.of("session_tag", "query_tag")) {
      if (found.containsKey(tag)) {
        ordered.put(tag, found.remove(tag));
      }
    }
    ordered.putAll(found);
    return new SessionSettings(url, rest, ordered);
  }

  private static Set<String> keys(Properties info) {
    Set<String> keys = new TreeSet<>(info.stringPropertyNames());
    for (Object key : info.keySet()) {
      if (key instanceof String text) {
        keys.add(text);
      }
    }
    return keys;
  }

  /**
   * Takes this driver's options out of the URL's text. It is split as the Chargewire driver splits
   * it: after the first {@code ;}, options end at each {@code ;}, and before it, in the query, at
   * each {@code &}. A URL with a fragment is left as it is: that driver refuses it.
   */
  private static String takeFromUrl(String url, String givenUrl, Map<String, String> found)
      throws SQLException {
    int semicolon = url.indexOf(';');
    String head = semicolon < 0 ? url : url.substring(0, semicolon);
    if (head.indexOf('#') >= 0) {
      return url;
    }
    StringBuilder rest = new StringBuilder();
    StringBuilder tail = new StringBuilder();
    if (semicolon >= 0) {
      for (String option : url.substring(semicolon + 1).split(";", -1)) {
        if (!take(option, givenUrl, found)) {
          tail.append(';').append(option);
        }
      }
    }
    int question = head.indexOf('?');
    rest.append(question < 0 ? head : head.substring(0, question));
    if (question >= 0) {
      char separator = '?';
      for (String option : head.substring(question + 1).split("&", -1)) {
        if (!take(option, givenUrl, found)) {
          rest.append(separator).append(option);
          separator = '&';
        }
      }
    }
    return rest.append(tail).toString();
  }

  private static boolean take(String option, String givenUrl, Map<String, String> found)
      throws SQLException {
    int equals = option.indexOf('=');
    if (equals <= 0) {
      return false;
    }
    String key;
    try {
      key = decode(option.substring(0, equals));
    } catch (IllegalArgumentException e) {
      return false;
    }
    // A key that is nearly one of this driver's is left in the URL, where the Chargewire driver
    // refuses it, and knows whether its name may be shown: it can be the rest of a password.
    String name = setting(key, "the URL", false);
    if (name == null) {
      return false;
    }
    try {
      found.put(name, decode(option.substring(equals + 1)));
    } catch (IllegalArgumentException e) {
      // Its message quotes what follows the '%'.
      throw refused(
          "Invalid Hardcharger URL '"
              + HardchargerUrl.redact(givenUrl)
              + "': an option has a '%' that two hexadecimal digits do not follow; a literal % is"
              + " written %25");
    }
    return true;
  }

  private static String decode(String text) {
    return URLDecoder.decode(text.replace("+", "%2B"), StandardCharsets.UTF_8);
  }

  /**
   * The setting a key names, or {@code null} if the key is not one of this driver's.
   *
   * @param strict whether to refuse a key that is nearly one
   */
  private static String setting(String key, String where, boolean strict) throws SQLException {
    String lower = key.toLowerCase(Locale.ROOT);
    if (lower.equals("sessiontag")) {
      return "session_tag";
    }
    if (lower.equals("sessionquerytag")) {
      return "query_tag";
    }
    if (lower.startsWith(SETTING_PREFIX)) {
      String name = lower.substring(SETTING_PREFIX.length());
      if (!SETTING_NAME.matcher(name).matches()) {
        throw refused(
            "Invalid connection property in "
                + where
                + ": after 'setting.' comes the name of a Hardcharger setting, as in"
                + " setting.query_timeout");
      }
      return name;
    }
    if (!strict) {
      return null;
    }
    // Written for this driver and nearly right: refused, not left to be ignored.
    String letters = lower.replaceAll("[^a-z]", "");
    String meant =
        letters.equals("sessiontag") || letters.equals("hardchargersessiontag")
            ? SESSION_TAG
            : letters.equals("sessionquerytag") || letters.equals("hardchargersessionquerytag")
                ? SESSION_QUERY_TAG
                : lower.startsWith("settings.") || lower.startsWith("hardcharger.setting.")
                    ? SETTING_PREFIX + "NAME"
                    : null;
    if (meant != null) {
      throw refused(
          "Unknown connection property '"
              + key
              + "' in "
              + where
              + ": did you mean '"
              + meant
              + "'?");
    }
    return null;
  }

  private static SQLException refused(String message) {
    return new SQLNonTransientConnectionException(message, "08001");
  }

  /** What to run in each new session, or {@code null} for nothing. */
  SessionSetup setup() {
    if (settings.isEmpty()) {
      return null;
    }
    Map<String, String> toSet = Collections.unmodifiableMap(settings);
    return session -> {
      for (Map.Entry<String, String> setting : toSet.entrySet()) {
        session.execute(statement(setting.getKey(), setting.getValue()));
      }
    };
  }

  /** The statement that sets a setting, or resets it for an empty value. */
  static String statement(String name, String value) {
    return value.isEmpty()
        ? "RESET SESSION hardcharger." + name
        : "SET SESSION hardcharger." + name + " = '" + value.replace("'", "''") + "'";
  }

  /** The two tags, for tools that list a driver's properties. */
  List<DriverPropertyInfo> propertyInfo() {
    DriverPropertyInfo session = new DriverPropertyInfo(SESSION_TAG, settings.get("session_tag"));
    session.description = "JSON object that tags the session in Hardcharger's instrumentation";
    DriverPropertyInfo query = new DriverPropertyInfo(SESSION_QUERY_TAG, settings.get("query_tag"));
    query.description =
        "JSON object recorded with every statement of the session (hardcharger.query_tag)";
    return List.of(session, query);
  }
}
