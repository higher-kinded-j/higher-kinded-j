// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.order.incremental;

import static org.higherkindedj.example.order.incremental.PhasedState.discount;
import static org.higherkindedj.example.order.incremental.PhasedState.payment;
import static org.higherkindedj.example.order.incremental.PhasedState.shipment;

import org.higherkindedj.example.order.incremental.PhasedState.Filled;
import org.higherkindedj.example.order.model.OrderResult;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.Monad;
import org.higherkindedj.hkt.TypeArity;
import org.higherkindedj.hkt.WitnessArity;
import org.higherkindedj.hkt.expression.For;

/**
 * The workflow over {@link PhasedState}: one class throughout, with a phantom type parameter per
 * later field that each step flips from empty to filled.
 *
 * <p>A later field is read through a static method that accepts only a state whose parameter for
 * that field is filled, so {@code payment(s)} before the payment step does not compile. Steps that
 * do not depend on each other may run in either order.
 */
public final class PhasedWorkflow {

  private PhasedWorkflow() {}

  public static <M extends WitnessArity<TypeArity.Unary>> Kind<M, OrderResult> process(
      Monad<M> monad, OrderSteps<M> steps) {
    return For.from(monad, steps.validateAddress())
        .from(address -> steps.lookupCustomer())
        .from(t -> steps.buildOrder(t._1(), t._2()))
        .toState(PhasedState::start)
        .fromInto(s -> steps.reserveInventory(s.order()), PhasedState::withReservation)
        .fromInto(s -> steps.applyDiscounts(s.order(), s.customer()), PhasedState::withDiscount)
        .fromInto(s -> steps.processPayment(s.order(), discount(s)), PhasedState::withPayment)
        .fromInto(s -> steps.createShipment(s.order(), s.address()), PhasedState::withShipment)
        .fromInto(
            s -> steps.sendNotifications(s.order(), s.customer(), discount(s)),
            PhasedState::withNotification)
        .yield(PhasedWorkflow::toOrderResult);
  }

  private static OrderResult toOrderResult(PhasedState<?, Filled, Filled, Filled, ?> s) {
    return OrderResults.of(s.order(), discount(s), payment(s), shipment(s));
  }
}
