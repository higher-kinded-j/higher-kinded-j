// Fixture for hkj-book/src/effect/forpath_comprehension.md
//
// The page contrasts the standard For class with ForPath, walks each comprehension operation,
// then gives worked examples by Path type, `par()` and traverse. One domain runs through it: a
// user with an address, the profile that goes with them, and the order they place.
//
// Two fences declare User, Address and Order themselves, so those are declared here in exactly
// the same shape: the extractor drops this copy when a snippet brings its own, and every helper
// below has to keep compiling against either.
//
// NOTE: imports in a fixture serve the snippets it is spliced into. Spotless excludes
// src/test/resources/fixtures so an "unused import" cleanup cannot break fixtures
// (see build.gradle.kts).

import static org.higherkindedj.hkt.either.EitherKindHelper.EITHER;
import static org.higherkindedj.hkt.instances.Witnesses.list;
import static org.higherkindedj.hkt.instances.Witnesses.maybe;
import static org.higherkindedj.hkt.list.ListKindHelper.LIST;
import static org.higherkindedj.hkt.maybe.MaybeKindHelper.MAYBE;

import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.MonadZero;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.IOPath;
import org.higherkindedj.hkt.effect.IdPath;
import org.higherkindedj.hkt.effect.MaybePath;
import org.higherkindedj.hkt.effect.NonDetPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.VResultPath;
import org.higherkindedj.hkt.effect.VTaskPath;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.expression.For;
import org.higherkindedj.hkt.expression.ForPath;
import org.higherkindedj.hkt.id.Id;
import org.higherkindedj.hkt.instances.Instances;
import org.higherkindedj.hkt.list.ListKind;
import org.higherkindedj.hkt.list.ListTraverse;
import org.higherkindedj.hkt.maybe.MaybeKind;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.optics.Affine;
import org.higherkindedj.optics.Lens;
import org.higherkindedj.optics.focus.AffinePath;
import org.higherkindedj.optics.focus.FocusPath;

record Address(String city) {}

record User(String id, String name, Address address) {}

record Order(String orderId, User user) {}

record Profile(String city) {}

record Validated(String id) {}

record Reserved(String id) {}

record Payment(String transactionId) {}

record Confirmation(String sentAt) {}

record OrderSummary(String orderId, String transactionId, String sentAt) {}

final class UserService {

  User fetch(String id) {
    return new User(id, "Alice", new Address("London"));
  }
}

final class ProfileService {

  Profile fetch(String id) {
    return new Profile("London");
  }
}

class Fixture {

  // ---- The For and ForPath contrast, and the core operations ----

  static final MonadZero<MaybeKind.Witness> maybeMonad = Instances.monadZero(maybe());

  static final MaybePath<Integer> path1 = Path.just(1);

  static final MaybePath<Integer> path2 = Path.just(2);

  // ---- Optics integration ----

  static final User user = new User("user-1", "Ada", new Address("London"));

  static final Lens<User, Address> addressLens =
      Lens.of(User::address, (u, a) -> new User(u.id(), u.name(), a));

  static final Lens<Address, String> cityLens = Lens.of(Address::city, (a, c) -> new Address(c));

  // ---- Examples by Path type ----

  static final String userId = "user-1";

  static final String profileId = "profile-1";

  static final UserService userService = new UserService();

  static final ProfileService profileService = new ProfileService();

  static final Object order = new Object();

  static Validated validateOrder(Object order) {
    return new Validated("order-123");
  }

  static Reserved reserveInventory(Validated validated) {
    return new Reserved(validated.id());
  }

  static Payment processPayment(Reserved reserved) {
    return new Payment("txn-1");
  }

  static Confirmation sendConfirmation(Payment payment) {
    return new Confirmation("2026-09-06T10:00:00Z");
  }

  // ---- par(): a user and the application config, fetched independently ----

  static String fetchUserData(String userId) {
    return "user " + userId;
  }

  static String fetchConfigData() {
    return "config";
  }

  static Either<String, String> fetchUser(String userId) {
    return Either.right("user " + userId);
  }

  static Either<String, String> fetchConfig() {
    return Either.right("config");
  }

  static String buildResponse(String user, String config) {
    return user + " / " + config;
  }

  // ---- Traverse: the one Traverse instance the page names, and a stock reservation ----

  static final ListTraverse listTraverse = ListTraverse.INSTANCE;

  static VResultPath<String, Integer> reserve(String sku) {
    return Path.vresultRight(sku.length());
  }
}
