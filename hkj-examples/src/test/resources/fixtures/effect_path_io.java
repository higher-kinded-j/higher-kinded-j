// Fixture for hkj-book/src/effect/path_io.md
//
// The page runs a service call and a pooled connection through the IOPath operations. The pool
// shows bracket with a custom release. Opening a file shows a checked acquire with withResource.
//
// The JDBC stand-ins declare SQLException, so the nested-resource snippets compile with the same
// checked exceptions as JDBC.
//
// java.nio.file.Path is deliberately not imported: it would collide with the effect Path the
// whole page is about.
//
// NOTE: imports in a fixture serve the snippets it is spliced into. Spotless excludes
// src/test/resources/fixtures so an "unused import" cleanup cannot break fixtures
// (see build.gradle.kts).

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.stream.Collectors;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.effect.IOPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.PathOps;
import org.higherkindedj.hkt.effect.TryPath;
import org.higherkindedj.hkt.io.IO;
import org.higherkindedj.hkt.resilience.Bulkhead;
import org.higherkindedj.hkt.resilience.CircuitBreaker;
import org.higherkindedj.hkt.resilience.RetryPolicy;
import org.higherkindedj.hkt.trymonad.Try;

record Data(String value) {}

record Result(String value) {}

record Report(String value) {}

record Config(String name) {

  static Config defaults() {
    return new Config("defaults");
  }
}

final class Connection {

  Report query(String sql) {
    return new Report(sql);
  }
}

record Row(String value) {}

final class JdbcResultSet implements AutoCloseable {
  Row next() throws SQLException {
    return new Row("row");
  }

  public void close() throws SQLException {}
}

final class JdbcStatement implements AutoCloseable {
  JdbcResultSet executeQuery() throws SQLException {
    return new JdbcResultSet();
  }

  public void close() throws SQLException {}
}

final class JdbcConnection implements AutoCloseable {
  JdbcStatement prepareStatement(String sql) throws SQLException {
    return new JdbcStatement();
  }

  Result execute(String query) {
    return new Result(query);
  }

  public void close() throws SQLException {}
}

final class ConnectionPool {

  Connection borrow() {
    return new Connection();
  }

  void release(Connection connection) {}
}

class Fixture {

  static final String url = "https://example.test/api";

  static final String sql = "select 1";
  static final String query = "select 1";
  static final File path = new File("data.txt");

  static final ConnectionPool pool = new ConnectionPool();

  static final IO<Connection> databaseIO = IO.delay(Connection::new);

  static final CircuitBreaker serviceBreaker = CircuitBreaker.withDefaults();

  static final Bulkhead serviceBulkhead = Bulkhead.withMaxConcurrent(8);

  static final IOPath<String> io1 = Path.io(() -> "one");

  static final IOPath<String> io2 = Path.io(() -> "two");

  static final IOPath<String> io3 = Path.io(() -> "three");

  static String fetchFromApi(String url) {
    return "{}";
  }

  Data parse(String content) {
    return new Data(content);
  }

  static Result process(String content) {
    return new Result(content);
  }

  static String readHeader() {
    return "header";
  }

  static String readBody() {
    return "body";
  }

  static void log(String message) {}

  static Data loadData() {
    return new Data("data");
  }

  static String fetchData() {
    return "data";
  }

  static Config loadConfig() {
    return new Config("primary");
  }

  static Config loadBackupConfig() {
    return new Config("backup");
  }

  static void releaseResources() {}

  static String callServiceA() {
    return "a";
  }

  static String callServiceB() {
    return "b";
  }

  static String callFlakyService() {
    return "flaky";
  }

  // ---- resource helpers ----------------------------------------------------------------------

  static BufferedReader openReader(File file) {
    return new BufferedReader(new StringReader(""));
  }

  static InputStream openStream(String name) {
    return new ByteArrayInputStream(new byte[0]);
  }

  static void closeQuietly(AutoCloseable closeable) {
    try {
      closeable.close();
    } catch (Exception e) {
      // Nothing useful to do while unwinding.
    }
  }

  static Config parseConfig(InputStream stream) {
    return new Config("parsed");
  }

  static JdbcConnection acquireConnection() throws SQLException {
    return new JdbcConnection();
  }

  static List<Row> processResults(JdbcResultSet resultSet) throws SQLException {
    return List.of(resultSet.next());
  }
}
