// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import org.higherkindedj.example.book.optics.cast.Order;
import org.higherkindedj.hkt.either.Either;

/**
 * A {@link PaymentGateway} for the chapter's examples and their tests. It counts the charges it is
 * asked for, so a test can say when a charge happened and how many times.
 */
public final class StubGateway implements PaymentGateway {

  private final AtomicInteger charges = new AtomicInteger();
  private final Optional<GatewayDeclined> refusal;
  private final CountDownLatch release;

  private StubGateway(Optional<GatewayDeclined> refusal, CountDownLatch release) {
    this.refusal = refusal;
    this.release = release;
  }

  /** A gateway that takes every charge. */
  public static StubGateway accepting() {
    return new StubGateway(Optional.empty(), new CountDownLatch(0));
  }

  /** A gateway that refuses every charge with the given code. */
  public static StubGateway declining(String code) {
    Objects.requireNonNull(code, "code must not be null");
    if (code.isBlank()) {
      throw new IllegalArgumentException("a decline needs a code");
    }
    return new StubGateway(Optional.of(new GatewayDeclined(code)), new CountDownLatch(0));
  }

  /**
   * A gateway that does not answer until {@code release} is counted down, then takes the charge.
   */
  public static StubGateway stalled(CountDownLatch release) {
    Objects.requireNonNull(release, "release must not be null");
    return new StubGateway(Optional.empty(), release);
  }

  /** How many charges this gateway has been asked for, answered or not. */
  public int charges() {
    return charges.get();
  }

  @Override
  public Either<GatewayDeclined, PaymentReceipt> charge(Order order, BigDecimal amount) {
    charges.incrementAndGet();
    try {
      release.await();
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("interrupted while waiting for the gateway", interrupted);
    }
    return refusal
        .<Either<GatewayDeclined, PaymentReceipt>>map(Either::left)
        .orElseGet(
            () ->
                Either.right(
                    new PaymentReceipt(
                        order.id(), amount, "ch_" + order.id().toString().substring(0, 8))));
  }
}
