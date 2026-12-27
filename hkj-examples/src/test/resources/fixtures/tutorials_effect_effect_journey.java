// Fixture for hkj-book/src/tutorials/effect/effect_journey.md
//
// The journey quotes one exercise per tutorial, as the reader meets it, so the order service the
// exercises work on and the placeholder they start from are supplied here.
//
// NOTE: imports in a fixture serve the snippets it is spliced into. Spotless excludes
// src/test/resources/fixtures so an "unused import" cleanup cannot break fixtures
// (see build.gradle.kts).

import static org.assertj.core.api.Assertions.assertThat;
import static org.higherkindedj.hkt.assertions.EitherAssert.assertThatEither;

import java.util.UUID;
import java.util.function.Function;
import org.higherkindedj.example.book.effect.PaymentReceipt;
import org.higherkindedj.example.book.effect.StubGateway;
import org.higherkindedj.example.book.foundations.CheckoutError;
import org.higherkindedj.example.book.foundations.OrderError;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.VResultPath;

class Fixture {

  static final UUID PLACED = UUID.fromString("00000000-0000-0000-0000-000000000001");
  static final UUID SHIPPED = UUID.fromString("00000000-0000-0000-0000-000000000002");

  static final StubGateway gateway = StubGateway.accepting();

  static <T> T answerRequired() {
    throw new RuntimeException("Answer required");
  }
}
