// Fixture for hkj-book/src/release-history/v0_6_0.md
//
// The page opens with the same "New in 0.6.0" band as the home page, whose lead card is a Path
// chain javac rejects. Only the names that snippet uses are declared here.

import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.maybe.Maybe;

sealed interface AppError permits UserNotFound {}

record UserNotFound(String userId) implements AppError {}

record User(String name) {}

class Fixture {

  static final String userId = "u-1";

  static Maybe<User> findUser(String userId) {
    return Maybe.just(new User("Ada"));
  }
}
