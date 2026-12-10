// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.order.incremental;

import static org.assertj.core.api.Assertions.assertThat;
import static org.higherkindedj.example.order.incremental.FixedSteps.ADDRESS;
import static org.higherkindedj.example.order.incremental.FixedSteps.CUSTOMER;
import static org.higherkindedj.example.order.incremental.FixedSteps.DISCOUNT;
import static org.higherkindedj.example.order.incremental.FixedSteps.NOTIFICATION;
import static org.higherkindedj.example.order.incremental.FixedSteps.ORDER;
import static org.higherkindedj.example.order.incremental.FixedSteps.PAYMENT;
import static org.higherkindedj.example.order.incremental.FixedSteps.RESERVATION;
import static org.higherkindedj.example.order.incremental.FixedSteps.SHIPMENT;
import static org.higherkindedj.hkt.either.EitherKindHelper.EITHER;
import static org.higherkindedj.hkt.instances.Witnesses.either;

import java.util.List;
import java.util.function.BiFunction;
import java.util.stream.Stream;
import org.higherkindedj.example.order.audit.AuditLog;
import org.higherkindedj.example.order.incremental.PhasedState.Empty;
import org.higherkindedj.example.order.incremental.PhasedState.Filled;
import org.higherkindedj.example.order.model.OrderResult;
import org.higherkindedj.example.order.workflow.ProcessingState;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.Monad;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.VResultPath;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.either.EitherKind;
import org.higherkindedj.hkt.instances.Instances;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

@DisplayName("Order workflow accumulators: lens, staged and phased")
class IncrementalWorkflowsTest {

  private static final Monad<EitherKind.Witness<String>> MONAD = Instances.monadError(either());

  private static final ProcessingState COMPLETE =
      new ProcessingState(
          ADDRESS, CUSTOMER, ORDER, RESERVATION, DISCOUNT, PAYMENT, SHIPMENT, NOTIFICATION);

  /** What the result carries, less its audit log, whose entries are stamped with the time. */
  private static final List<Object> EXPECTED =
      List.of(
          ORDER.orderId(),
          ORDER.customerId(),
          DISCOUNT.finalTotal(),
          PAYMENT.transactionId(),
          SHIPMENT.trackingNumber(),
          List.of("ORDER_CREATED", "PAYMENT_PROCESSED", "SHIPMENT_CREATED"));

  private static List<Object> summary(OrderResult result) {
    return List.of(
        result.orderId(),
        result.customerId(),
        result.totalCharged(),
        result.transactionId(),
        result.trackingNumber(),
        result.auditLog().entries().stream().map(AuditLog.AuditEntry::action).toList());
  }

  private static final List<String> ALL_STEPS =
      List.of(
          "address",
          "customer",
          "order",
          "reservation",
          "discount",
          "payment",
          "shipment",
          "notification");

  /** One of the three workflows, under a name for the test report. */
  record Workflow(
      String name,
      BiFunction<
              Monad<EitherKind.Witness<String>>,
              OrderSteps<EitherKind.Witness<String>>,
              Kind<EitherKind.Witness<String>, OrderResult>>
          process) {
    @Override
    public String toString() {
      return name;
    }
  }

  static Stream<Arguments> workflows() {
    return Stream.of(
        Arguments.of(new Workflow("lens", LensWorkflow::process)),
        Arguments.of(new Workflow("staged", StagedWorkflow::process)),
        Arguments.of(new Workflow("phased", PhasedWorkflow::process)));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("workflows")
  @DisplayName("runs all eight steps in order and assembles the result")
  void runsEveryStep(Workflow workflow) {
    var steps = new FixedSteps<>(MONAD);

    Either<String, OrderResult> result = EITHER.narrow(workflow.process().apply(MONAD, steps));

    assertThat(result.map(IncrementalWorkflowsTest::summary)).isEqualTo(Either.right(EXPECTED));
    assertThat(steps.ran()).isEqualTo(ALL_STEPS);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("workflows")
  @DisplayName("stops at a failing step and runs none after it")
  void stopsAtAFailure(Workflow workflow) {
    var steps = new FixedSteps<>(MONAD, "payment", name -> EITHER.widen(Either.left(name)));

    Either<String, OrderResult> result = EITHER.narrow(workflow.process().apply(MONAD, steps));

    assertThat(result).isEqualTo(Either.left("payment"));
    assertThat(steps.ran()).isEqualTo(ALL_STEPS.subList(0, 6));
  }

  @Test
  @DisplayName("the last stage is the record, with every field present")
  void stagesEndAsTheRecord() {
    ProcessingState state =
        ProcessingStateStages.start(ADDRESS, CUSTOMER, ORDER)
            .withReservation(RESERVATION)
            .withDiscount(DISCOUNT)
            .withPayment(PAYMENT)
            .withShipment(SHIPMENT)
            .withNotification(NOTIFICATION);

    assertThat(state).isEqualTo(COMPLETE);
  }

  @Test
  @DisplayName("any stage answers for a later value as an Optional")
  void anyStageReadsALaterValueOptionally() {
    var start = ProcessingStateStages.start(ADDRESS, CUSTOMER, ORDER);
    var withDiscount = start.withReservation(RESERVATION).withDiscount(DISCOUNT);
    var withShipment = withDiscount.withPayment(PAYMENT).withShipment(SHIPMENT);

    assertThat(describe(start)).isEqualTo("ORD-1 unpaid");
    assertThat(describe(withDiscount)).isEqualTo("ORD-1 unpaid");
    assertThat(describe(withShipment)).isEqualTo("ORD-1 paid TX-1");
    assertThat(start.reservationIfPresent()).isEmpty();
    assertThat(start.discountIfPresent()).isEmpty();
    assertThat(start.shipmentIfPresent()).isEmpty();
    assertThat(withShipment.reservationIfPresent()).contains(RESERVATION);
    assertThat(withShipment.discountIfPresent()).contains(DISCOUNT);
    assertThat(withShipment.shipmentIfPresent()).contains(SHIPMENT);
  }

  /** Code that runs at any stage reads what every stage has, and the rest optionally. */
  private static String describe(ProcessingStateStages.Stage stage) {
    return stage.order().orderId().value()
        + stage.paymentIfPresent().map(p -> " paid " + p.transactionId()).orElse(" unpaid");
  }

  @Test
  @DisplayName("a phased state fills in any order and completes as the record")
  void phasedFillsInAnyOrder() {
    PhasedState<Empty, Empty, Empty, Empty, Empty> start =
        PhasedState.start(ADDRESS, CUSTOMER, ORDER);
    PhasedState<Filled, Filled, Filled, Filled, Filled> full =
        start
            .withShipment(SHIPMENT)
            .withNotification(NOTIFICATION)
            .withPayment(PAYMENT)
            .withReservation(RESERVATION)
            .withDiscount(DISCOUNT);

    assertThat(start.paymentIfPresent()).isEmpty();
    assertThat(full.paymentIfPresent()).contains(PAYMENT);
    assertThat(PhasedState.complete(full)).isEqualTo(COMPLETE);
  }

  @Test
  @DisplayName("stages thread through an Effect Path with via and map alone")
  void stagesThreadThroughAPath() {
    VResultPath<String, ProcessingState> path =
        ok(ProcessingStateStages.start(ADDRESS, CUSTOMER, ORDER))
            .via(s -> ok(RESERVATION).map(s::withReservation))
            .via(s -> ok(DISCOUNT).map(s::withDiscount))
            .via(s -> ok(PAYMENT).map(s::withPayment))
            .via(s -> ok(SHIPMENT).map(s::withShipment))
            .via(s -> ok(NOTIFICATION).map(s::withNotification));

    assertThat(path.unsafeRun()).isEqualTo(Either.right(COMPLETE));
  }

  private static <A> VResultPath<String, A> ok(A value) {
    return Path.vresultRight(value);
  }
}
