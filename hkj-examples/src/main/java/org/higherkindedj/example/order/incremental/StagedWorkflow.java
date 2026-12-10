// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.order.incremental;

import org.higherkindedj.example.order.model.OrderResult;
import org.higherkindedj.example.order.workflow.ProcessingState;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.Monad;
import org.higherkindedj.hkt.TypeArity;
import org.higherkindedj.hkt.WitnessArity;
import org.higherkindedj.hkt.expression.For;

/**
 * The workflow over {@link ProcessingStateStages}: each step moves the state on to the next stage,
 * which has one more accessor.
 *
 * <p>A step reads only what its stage has. {@code s.payment()} before the payment step does not
 * compile, and nor does a step moved ahead of one it depends on. The state ends as a {@link
 * ProcessingState} with every field present.
 */
public final class StagedWorkflow {

  private StagedWorkflow() {}

  public static <M extends WitnessArity<TypeArity.Unary>> Kind<M, OrderResult> process(
      Monad<M> monad, OrderSteps<M> steps) {
    return For.from(monad, steps.validateAddress())
        .from(address -> steps.lookupCustomer())
        .from(t -> steps.buildOrder(t._1(), t._2()))
        .toState(ProcessingStateStages::start)
        .fromInto(
            s -> steps.reserveInventory(s.order()), ProcessingStateStages.Start::withReservation)
        .fromInto(
            s -> steps.applyDiscounts(s.order(), s.customer()),
            ProcessingStateStages.WithReservation::withDiscount)
        .fromInto(
            s -> steps.processPayment(s.order(), s.discount()),
            ProcessingStateStages.WithDiscount::withPayment)
        .fromInto(
            s -> steps.createShipment(s.order(), s.address()),
            ProcessingStateStages.WithPayment::withShipment)
        .fromInto(
            s -> steps.sendNotifications(s.order(), s.customer(), s.discount()),
            ProcessingStateStages.WithShipment::withNotification)
        .yield(StagedWorkflow::toOrderResult);
  }

  private static OrderResult toOrderResult(ProcessingState s) {
    return OrderResults.of(s.order(), s.discount(), s.payment(), s.shipment());
  }
}
