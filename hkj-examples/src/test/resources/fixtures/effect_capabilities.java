// Fixture for hkj-book/src/effect/capabilities.md
//
// The page quotes each capability interface's abstract methods and then shows a path type using
// it. A quotation of body-less signatures compiles as an interface, which takes this fixture's
// type parameters, so `P`, `E` and `A` in a quoted signature resolve as they do in the library.
//
// NOTE: imports in a fixture serve the snippets it is spliced into. Spotless excludes
// src/test/resources/fixtures so an "unused import" cleanup cannot break fixtures
// (see build.gradle.kts).

import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.IOPath;
import org.higherkindedj.hkt.effect.MaybePath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.TryPath;
import org.higherkindedj.hkt.either.Either;
import java.util.List;
import org.higherkindedj.hkt.function.Function3;
import org.higherkindedj.hkt.Semigroups;
import org.higherkindedj.hkt.effect.ValidationPath;
import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.hkt.effect.capability.Accumulating;
import org.higherkindedj.hkt.effect.capability.Chainable;
import org.higherkindedj.hkt.effect.capability.Combinable;
import org.higherkindedj.hkt.effect.capability.Composable;
import org.higherkindedj.hkt.effect.capability.Effectful;
import org.higherkindedj.hkt.effect.capability.Recoverable;
import org.higherkindedj.hkt.trymonad.Try;

record User(String name, String email, Integer age) {

  static User guest() {
    return new User("guest", "", 0);
  }
}

record UserInput(String name, String email, int age) {}

record Cart(String id) {}

record Total(long pence) {}

record Invoice(String id) {}

record AppError(String message) {}

record ConfigError(String message, AppError cause) {}

record Config(String name) {

  static Config defaults() {
    return new Config("defaults");
  }
}

record Data(String value) {}

record Resource(String name) {}

class Fixture<P, E, A> {

  static final java.nio.file.Path path = java.nio.file.Path.of("data.txt");

  static String contentsOf(java.nio.file.Path path) {
    return "contents";
  }

  static Resource acquireResource() {
    return new Resource("r");
  }

  static Data useResource(Resource resource) {
    return new Data(resource.name());
  }

  static void releaseResource() {}

  static ValidationPath<List<String>, String> validateName(UserInput input) {
    return Path.valid(input.name(), Semigroups.list());
  }

  static ValidationPath<List<String>, String> validateEmail(UserInput input) {
    return Path.valid(input.email(), Semigroups.list());
  }

  static ValidationPath<List<String>, Integer> validateAge(UserInput input) {
    return Path.valid(input.age(), Semigroups.list());
  }

  static final String rawAge = "36";


  static final String id = "u-1";

  static final String userId = "u-1";

  static final UserInput input = new UserInput("Ada", "ada@example.com", 36);

  static final Logger log = new Logger();

  static EitherPath<String, String> validateName(String name) {
    return Path.right(name);
  }

  static EitherPath<String, String> validateEmail(String email) {
    return Path.right(email);
  }

  static EitherPath<String, Integer> validateAge(int age) {
    return Path.right(age);
  }

  static Either<AppError, User> findUser(String userId) {
    return Either.right(User.guest());
  }

  /** The lookup that answers with absence, as distinct from the one that answers with an error. */
  static Maybe<User> lookupUser(String id) {
    return Maybe.just(User.guest());
  }

  static Either<AppError, Cart> getCart(User user) {
    return Either.right(new Cart("c-1"));
  }

  static Either<AppError, Total> calculateTotal(Cart cart) {
    return Either.right(new Total(0));
  }

  static Either<AppError, Invoice> createInvoice(Total total) {
    return Either.right(new Invoice("i-1"));
  }

  static Either<AppError, Config> loadConfig() {
    return Either.right(new Config("app"));
  }

  static void initialise() {}

  static void process() {}

  static Invoice issueInvoice() {
    return new Invoice("i-2");
  }

  /** A side effect for the eager-or-deferred example to show running, or not. */
  static int audit(int value) {
    return value;
  }

  /** Stands in for whatever logger the reader has, with SLF4J's void {@code info}. */
  static final class Logger {

    void info(String message) {}
  }
}
