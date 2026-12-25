// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.higherkindedj.hkt.assertions.EitherAssert.assertThatEither;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Currency;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.higherkindedj.example.book.optics.cast.Customer;
import org.higherkindedj.example.book.optics.cast.EmailAddress;
import org.higherkindedj.example.book.optics.cast.LineItem;
import org.higherkindedj.example.book.optics.cast.Order;
import org.higherkindedj.example.book.optics.cast.OrderStatus;
import org.higherkindedj.hkt.either.Either;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** Holds what the Effect chapter's pages rely on from the stand-ins its examples share. */
@DisplayName("The Effect chapter's cast: the stand-ins behave as the pages say")
class EffectCastTest {

  static final UUID PLACED = UUID.fromString("00000000-0000-0000-0000-000000000001");
  static final UUID UNKNOWN = UUID.fromString("00000000-0000-0000-0000-000000000009");
  static final BigDecimal AMOUNT = new BigDecimal("40.00");

  static Order order(UUID id) {
    return new Order(
        id,
        new Customer("Ada", new EmailAddress("ada@example.com")),
        List.of(new LineItem("LAMP", 1, AMOUNT)),
        Instant.parse("2026-10-01T09:00:00Z"),
        Currency.getInstance("GBP"),
        OrderStatus.NEW);
  }

  @Test
  @DisplayName("a search gives an Optional, empty for an order that is not there")
  void findGivesAnOptional() {
    JpaOrders orders = InMemoryJpaOrders.of(order(PLACED));

    assertThat(orders.findById(PLACED)).contains(order(PLACED));
    assertThat(orders.findById(UNKNOWN)).isEmpty();
  }

  @Test
  @DisplayName("a save gives back the order, and a later search finds it")
  void saveStoresTheOrder() {
    JpaOrders orders = InMemoryJpaOrders.of();

    assertThat(orders.save(order(PLACED))).isEqualTo(order(PLACED));
    assertThat(orders.findById(PLACED)).contains(order(PLACED));
  }

  @Test
  @DisplayName("an accepting gateway gives a receipt for the amount, and counts the charge")
  void acceptingGatewayGivesAReceipt() {
    StubGateway gateway = StubGateway.accepting();

    Either<GatewayDeclined, PaymentReceipt> answer = gateway.charge(order(PLACED), AMOUNT);

    assertThatEither(answer).isRight().hasRight(new PaymentReceipt(PLACED, AMOUNT, "ch_00000000"));
    assertThat(gateway.charges()).isEqualTo(1);
  }

  @Test
  @DisplayName("a declining gateway answers with its code, and still counts the charge")
  void decliningGatewayAnswersWithItsCode() {
    StubGateway gateway = StubGateway.declining("insufficient_funds");

    Either<GatewayDeclined, PaymentReceipt> answer = gateway.charge(order(PLACED), AMOUNT);

    assertThatEither(answer).isLeft().hasLeft(new GatewayDeclined("insufficient_funds"));
    assertThat(gateway.charges()).isEqualTo(1);
  }

  @Test
  @DisplayName("a decline needs a code, and a stalled gateway a latch")
  void declineNeedsACode() {
    assertThatThrownBy(() -> StubGateway.declining(" "))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("a decline needs a code");
    assertThatThrownBy(() -> StubGateway.declining(null))
        .isInstanceOf(NullPointerException.class)
        .hasMessage("code must not be null");
    assertThatThrownBy(() -> StubGateway.stalled(null))
        .isInstanceOf(NullPointerException.class)
        .hasMessage("release must not be null");
  }

  @Test
  @Timeout(value = 5, unit = TimeUnit.SECONDS)
  @DisplayName("a stalled gateway counts the charge at once and answers only when released")
  void stalledGatewayAnswersWhenReleased() throws Exception {
    CountDownLatch release = new CountDownLatch(1);
    StubGateway gateway = StubGateway.stalled(release);
    AtomicReference<Either<GatewayDeclined, PaymentReceipt>> answer = new AtomicReference<>();

    Thread caller =
        Thread.ofVirtual().start(() -> answer.set(gateway.charge(order(PLACED), AMOUNT)));
    awaitParked(caller);

    assertThat(gateway.charges()).isEqualTo(1);
    assertThat(answer.get()).isNull();
    release.countDown();
    caller.join();
    assertThatEither(answer.get()).isRight();
  }

  /**
   * Waits until the thread is parked in the gateway, sleeping between looks so a timeout ends it.
   */
  private static void awaitParked(Thread thread) throws InterruptedException {
    while (thread.getState() != Thread.State.WAITING) {
      Thread.sleep(1);
    }
  }

  @Test
  @Timeout(value = 5, unit = TimeUnit.SECONDS)
  @DisplayName("an interrupt ends a stalled charge, and the thread stays interrupted")
  void interruptEndsAStalledCharge() throws Exception {
    StubGateway gateway = StubGateway.stalled(new CountDownLatch(1));
    Throwable[] thrown = new Throwable[1];
    boolean[] stillInterrupted = new boolean[1];

    Thread caller =
        Thread.ofVirtual()
            .start(
                () -> {
                  try {
                    gateway.charge(order(PLACED), AMOUNT);
                  } catch (IllegalStateException e) {
                    thrown[0] = e;
                    stillInterrupted[0] = Thread.currentThread().isInterrupted();
                  }
                });
    awaitParked(caller);
    caller.interrupt();
    caller.join();

    assertThat(thrown[0]).hasMessage("interrupted while waiting for the gateway");
    assertThat(stillInterrupted[0]).isTrue();
  }
}
