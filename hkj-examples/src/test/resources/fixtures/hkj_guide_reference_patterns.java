// Fixture for .claude/skills/hkj-guide/reference/patterns.md
//
// The page's patterns are about the shape of a pipeline, so each one elides the domain it runs over:
// the services, the repository, the logger. Supplying them here means the pipelines themselves are
// compiled against the REAL library, so a combinator that is renamed or re-signatured fails the
// build instead of quietly misleading a reader.
//
// NOTE: the imports below look unused *here*. They are for the snippet this file is spliced into.
// That is why spotless excludes src/test/resources/fixtures (see build.gradle.kts).

import static org.assertj.core.api.Assertions.assertThat;
import static org.higherkindedj.hkt.assertions.EitherAssert.assertThatEither;
import static org.higherkindedj.hkt.assertions.TryAssert.assertThatTry;

import java.io.IOException;
import java.sql.Connection;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import javax.sql.DataSource;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.IOPath;
import org.higherkindedj.hkt.effect.MaybePath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.TryPath;
import org.higherkindedj.hkt.effect.ValidationPath;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.expression.ForPath;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.resilience.CircuitBreaker;
import org.higherkindedj.hkt.resilience.RetryPolicy;
import org.higherkindedj.hkt.validated.FieldError;
import org.junit.jupiter.api.Test;

/** The reader's own domain. */
record User(String name, String email, int age) {}

/** The form the validation examples check. */
record UserInput(String name, String email, int age) {}

record Item(String sku) {}

record Money(long pence) {}

record Reservation(String id) {
  Money total() {
    return new Money(1_000);
  }
}

record Payment(String id) {}

record Order(String id) {}

record Response(int status) {}

record RawData(String body) {}

record Rows(int count) {}

record Report(int rowCount) {}

record ReportRequest(String from) {}

record Config(int port) {
  static Config defaults() {
    return new Config(8080);
  }
}

/** What the caller's work on a connection gives. */
record Result(int rows) {}

record Data(List<String> rows) {
  static Data empty() {
    return new Data(List.of());
  }
}

/** The reader's own error type, as the enrichment example writes it. */
record AppError(String message) {}

record DetailedError(AppError cause, String operation, Map<String, Object> context, Instant at) {}

record ConfigError(String message) {}

record ServiceError(String message, Throwable cause) {}

sealed interface UserError {
  String message();

  record NotFound(String id) implements UserError {
    @Override
    public String message() {
      return "no user " + id;
    }
  }
}

/** What a caller that expects an exception is given. */
final class UserRefused extends RuntimeException {
  final UserError error;

  UserRefused(UserError error) {
    super(error.message());
    this.error = error;
  }
}

/** The unified error the service layer maps everything onto. */
record OrderError(String message) {
  static OrderError fromUserError(UserError e) {
    return new OrderError(e.message());
  }

  static OrderError fromInventoryError(InventoryError e) {
    return new OrderError(e.message());
  }

  static OrderError fromPaymentError(PaymentError e) {
    return new OrderError(e.message());
  }
}

record InventoryError(String message) {}

record PaymentError(String message) {}

/** A logger, so the pages' `log.warn(...)` calls are real calls. */
final class Log {
  void debug(String message, Object... args) {}

  void info(String message, Object... args) {}

  void warn(String message, Object... args) {}
}

/** The one lookup the service needs, with the shape of Spring Data's {@code findById}. */
interface UserRepository {
  Optional<User> findById(String id);
}

final class UserService {
  EitherPath<UserError, User> getById(String id) {
    return Path.right(new User("Ada", "ada@example.com", 36));
  }
}

final class InventoryService {
  EitherPath<InventoryError, Reservation> reserve(List<Item> items) {
    return Path.right(new Reservation("r-1"));
  }
}

final class PaymentService {
  EitherPath<PaymentError, Payment> charge(User user, Money amount) {
    return Path.right(new Payment("p-1"));
  }
}

/** The exception-throwing API the TryPath examples wrap. */
final class LegacyApi {
  Data fetchData(String id) {
    return Data.empty();
  }
}

/** The Optional-returning API the MaybePath example wraps. */
final class ModernApi {
  Optional<User> findUser(String id) {
    return Optional.of(new User("Ada", "ada@example.com", 36));
  }
}

final class HttpClient {
  Response get(String url) {
    return new Response(200);
  }
}

/** The service whose deferred pipeline the IOPath example runs. */
final class ReportPipeline {
  IOPath<Report> generateReport(ReportRequest req) {
    return Path.ioPure(new Report(0));
  }
}

class Fixture {

  static final Log log = new Log();

  static final User ada = new User("Ada", "ada@example.com", 36);
  static final UserRepository repository = _ -> Optional.of(ada);
  static final UserService service = new UserService();
  static final CircuitBreaker serviceBreaker = CircuitBreaker.withDefaults();

  /** Only the shape matters: no snippet opens a connection. */
  static DataSource dataSource;

  static final UserService users = new UserService();
  static final InventoryService inventory = new InventoryService();
  static final PaymentService payments = new PaymentService();
  static final LegacyApi legacy = new LegacyApi();
  static final ModernApi modern = new ModernApi();
  static final HttpClient httpClient = new HttpClient();
  static final ReportPipeline pipeline = new ReportPipeline();

  static final String url = "https://example.test/api";
  static final ReportRequest req = new ReportRequest("2026-01-01");

  /** The failing path the recovery-with-logging example recovers. */
  static final EitherPath<AppError, String> path = Path.left(new AppError("boom"));

  static final String fallback = "fallback";

  // ----- the validation examples -----

  static EitherPath<String, String> checkName(String raw) {
    return Path.right(raw);
  }

  static EitherPath<String, String> checkEmail(String raw) {
    return Path.right(raw);
  }

  static EitherPath<String, Integer> checkAge(int raw) {
    return Path.right(raw);
  }

  static ValidationPath<NonEmptyList<FieldError>, String> nameField(String raw) {
    return Path.validNel(raw);
  }

  static ValidationPath<NonEmptyList<FieldError>, String> emailField(String raw) {
    return Path.validNel(raw);
  }

  static ValidationPath<NonEmptyList<FieldError>, Integer> ageField(int raw) {
    return Path.validNel(raw);
  }

  // ----- the service-layer examples -----

  static Order createOrder(User user, List<Item> items, Payment payment) {
    return new Order("o-1");
  }

  static Either<ConfigError, Config> loadFromFile() {
    return Either.left(new ConfigError("no file"));
  }

  static Either<ConfigError, Config> loadFromEnv() {
    return Either.left(new ConfigError("no env"));
  }

  // ----- the deferred-pipeline example -----

  static RawData fetchData(ReportRequest req) {
    return new RawData("");
  }

  static Rows transform(RawData data) {
    return new Rows(0);
  }

  static Report format(Rows rows) {
    return new Report(rows.count());
  }

  // ----- the retry example -----

  static IOPath<Data> fetchFromPrimary() {
    return Path.ioPure(Data.empty());
  }

  static IOPath<Data> fetchFromBackup() {
    return Path.ioPure(Data.empty());
  }
}
