// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.tutorial.expression;

import static org.assertj.core.api.Assertions.assertThat;
import static org.higherkindedj.hkt.assertions.MaybeAssert.assertThatMaybe;
import static org.higherkindedj.hkt.instances.Witnesses.*;
import static org.higherkindedj.hkt.maybe.MaybeKindHelper.MAYBE;

import java.util.List;
import java.util.Optional;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.Monad;
import org.higherkindedj.hkt.MonadZero;
import org.higherkindedj.hkt.expression.For;
import org.higherkindedj.hkt.expression.ForState;
import org.higherkindedj.hkt.id.Id;
import org.higherkindedj.hkt.id.IdKind;
import org.higherkindedj.hkt.id.IdKindHelper;
import org.higherkindedj.hkt.instances.Instances;
import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.hkt.maybe.MaybeKind;
import org.higherkindedj.optics.Lens;
import org.higherkindedj.optics.Prism;
import org.higherkindedj.optics.util.Traversals;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Tutorial 01: ForState Basics — state-threaded comprehensions.
 *
 * <p>Pain → Promise. Workflows that thread mutating state through every step (an order moving
 * through validation, processing, confirmation) are usually written with a mutable field per stage
 * and a chain of {@code if (!order.isValidated()) return ERROR;} guards.
 *
 * <pre>
 *   OrderContext ctx = OrderContext.start(orderId);
 *   if (!validate(ctx)) return ERROR;
 *   ctx.setValidated(true);
 *   if (!process(ctx)) return ERROR;
 *   ctx.setProcessed(true);
 *   ctx.setConfirmationId(generateId());
 *   return ctx;
 * </pre>
 *
 * <p>{@link ForState} captures the same workflow as a comprehension that threads state
 * declaratively, with {@link Lens} updates instead of mutation:
 *
 * <pre>
 *   ForState.withState(maybeMonad, MAYBE.just(OrderContext.start(orderId)))
 *       .update(validatedLens, true)
 *       .when(OrderContext::validated)
 *       .update(processedLens, true)
 *       .update(confirmationIdLens, "CONF-" + orderId)
 *       .yield();
 * </pre>
 *
 * <p>Same semantics, no mutation, no shadowed booleans. The original notes follow.
 *
 * <p>The answers also use {@link For}, {@link Id} and {@link Traversals}, which are imported
 * already.
 *
 * <p>Key Concepts:
 *
 * <ul>
 *   <li>State threading: carry state through each computation step
 *   <li>Lens-based updates: update/modify state fields using lenses
 *   <li>Guards (when): short-circuit workflows based on predicates
 *   <li>Pattern matching (matchThen): extract values from sum types via Prisms
 *   <li>Traversals (traverse): bulk operations over collection fields
 *   <li>Zooming (zoom/endZoom): narrow state scope to sub-parts
 *   <li>Bridge (toState): transition from For comprehensions to ForState mid-chain
 * </ul>
 *
 * <p>By the end of this tutorial you will understand how ForState enables declarative, type-safe
 * workflow definitions.
 *
 * <p>Replace each {@code answerRequired()} call with the correct code to make the tests pass. Each
 * exercise has a Nudge, a Strategy and a Spoiler. Stop reading once you have enough.
 */
public class Tutorial01_ForStateBasics {

  /** Helper for incomplete exercises. */
  private static <T> T answerRequired() {
    throw new RuntimeException("Answer required");
  }

  // --- Shared Domain Model ---

  record OrderContext(String orderId, boolean validated, boolean processed, String confirmationId) {
    static OrderContext start(String orderId) {
      return new OrderContext(orderId, false, false, null);
    }
  }

  static final Lens<OrderContext, Boolean> validatedLens =
      Lens.of(
          OrderContext::validated,
          (ctx, v) -> new OrderContext(ctx.orderId(), v, ctx.processed(), ctx.confirmationId()));

  static final Lens<OrderContext, Boolean> processedLens =
      Lens.of(
          OrderContext::processed,
          (ctx, p) -> new OrderContext(ctx.orderId(), ctx.validated(), p, ctx.confirmationId()));

  static final Lens<OrderContext, String> confirmationIdLens =
      Lens.of(
          OrderContext::confirmationId,
          (ctx, id) -> new OrderContext(ctx.orderId(), ctx.validated(), ctx.processed(), id));

  // =========================================================================
  // Exercise 1: Basic state threading with update()
  // =========================================================================

  /**
   * Exercise 1: Basic state threading with {@code update}.
   *
   * <pre>
   *   // Nudge:    Carry the result of each field change into the next one.
   *   // Strategy: withState starts with the order. Each update takes a lens and a value. yield returns the final order.
   *   // Spoiler:  ForState.withState(idMonad, Id.of(initial))
   *   //               .update(validatedLens, true)
   *   //               .update(processedLens, true)
   *   //               .update(confirmationIdLens, "CONF-001")
   *   //               .yield()
   * </pre>
   */
  @Test
  @DisplayName("Exercise 1: thread state through three lens updates")
  void exercise1_basicStateUpdate() {
    Monad<IdKind.Witness> idMonad = Instances.monad(id());
    OrderContext initial = OrderContext.start("ORD-100");

    // TODO: Set validation, processing and the confirmation identifier in sequence.
    Kind<IdKind.Witness, OrderContext> result = answerRequired();

    OrderContext ctx = IdKindHelper.ID.unwrap(result);
    assertThat(ctx.validated()).isTrue();
    assertThat(ctx.processed()).isTrue();
    assertThat(ctx.confirmationId()).isEqualTo("CONF-001");
    assertThat(ctx.orderId()).isEqualTo("ORD-100");
  }

  // =========================================================================
  // Exercise 2: Effectful operations with fromThen()
  // =========================================================================

  /**
   * Exercise 2: Effectful update with {@code fromThen}.
   *
   * <pre>
   *   // Nudge:    The identifier depends on the order already in the state.
   *   // Strategy: fromThen takes a producer that reads the order and a lens for its result.
   *   // Spoiler:  ForState.withState(idMonad, Id.of(initial))
   *   //               .fromThen(ctx -&gt; Id.of("CONF-" + ctx.orderId()), confirmationIdLens)
   *   //               .yield()
   * </pre>
   */
  @Test
  @DisplayName("Exercise 2: fromThen runs an effectful computation against state")
  void exercise2_fromThenEffectfulUpdate() {
    Monad<IdKind.Witness> idMonad = Instances.monad(id());
    OrderContext initial = OrderContext.start("ORD-200");

    // TODO: Generate the confirmation identifier from the order identifier.
    Kind<IdKind.Witness, OrderContext> result = answerRequired();

    OrderContext ctx = IdKindHelper.ID.unwrap(result);
    assertThat(ctx.confirmationId()).isEqualTo("CONF-ORD-200");
  }

  // =========================================================================
  // Exercise 3: modify() to transform a field
  // =========================================================================

  /**
   * Exercise 3: {@code modify} transforms a field via a function.
   *
   * <pre>
   *   // Nudge:    The new flag depends on its previous setting.
   *   // Strategy: modify takes the lens and a function that flips the current flag.
   *   // Spoiler:  ForState.withState(idMonad, Id.of(initial)).modify(validatedLens, v -&gt; !v).yield()
   * </pre>
   */
  @Test
  @DisplayName("Exercise 3: modify transforms a state field through a lens")
  void exercise3_modifyField() {
    Monad<IdKind.Witness> idMonad = Instances.monad(id());
    OrderContext initial = OrderContext.start("ORD-300");

    // TODO: Toggle the validation flag.
    Kind<IdKind.Witness, OrderContext> result = answerRequired();

    OrderContext ctx = IdKindHelper.ID.unwrap(result);
    assertThat(ctx.validated()).isTrue();
  }

  // =========================================================================
  // Exercise 4: Guards with when() and MonadZero
  // =========================================================================

  /**
   * Exercise 4a: Guard with {@code when} (success path).
   *
   * <pre>
   *   // Nudge:    Processing should happen only after validation.
   *   // Strategy: when takes a predicate over the order. Follow it with an update to the processing flag.
   *   // Spoiler:  ForState.withState(maybeMonad, MAYBE.just(validCtx))
   *   //               .when(OrderContext::validated)
   *   //               .update(processedLens, true)
   *   //               .yield()
   * </pre>
   */
  @Test
  @DisplayName("Exercise 4a: when() guard passes on a validated order")
  void exercise4a_whenGuardPasses() {
    MonadZero<MaybeKind.Witness> maybeMonad = Instances.monadZero(maybe());
    OrderContext validCtx = new OrderContext("ORD-400", true, false, null);

    // TODO: Guard processing on validation and mark the order processed.
    Kind<MaybeKind.Witness, OrderContext> result = answerRequired();

    assertThatMaybe(MAYBE.narrow(result)).hasValue(new OrderContext("ORD-400", true, true, null));
  }

  /**
   * Exercise 4b: Guard with {@code when} (failure path) — the workflow short-circuits to Nothing
   * because the predicate fails.
   *
   * <pre>
   *   // Nudge:    A failed guard should stop the remaining work.
   *   // Strategy: when takes the validation predicate. Put the processing update after the guard.
   *   // Spoiler:  ForState.withState(maybeMonad, MAYBE.just(invalidCtx))
   *   //               .when(OrderContext::validated)
   *   //               .update(processedLens, true)
   *   //               .yield()
   * </pre>
   */
  @Test
  @DisplayName("Exercise 4b: when() guard short-circuits to Nothing")
  void exercise4b_whenGuardFails() {
    MonadZero<MaybeKind.Witness> maybeMonad = Instances.monadZero(maybe());
    OrderContext invalidCtx = OrderContext.start("ORD-401");

    // TODO: Try to process the unvalidated order using the same guard.
    Kind<MaybeKind.Witness, OrderContext> result = answerRequired();

    assertThatMaybe(MAYBE.narrow(result)).isNothing();
  }

  // =========================================================================
  // Exercise 5: Pattern matching with matchThen()
  // =========================================================================

  sealed interface Status {
    record Active(String code) implements Status {}

    record Inactive(String reason) implements Status {}
  }

  record MatchContext(Status status, String extractedCode) {}

  static final Lens<MatchContext, Status> matchStatusLens =
      Lens.of(MatchContext::status, (ctx, s) -> new MatchContext(s, ctx.extractedCode()));

  static final Lens<MatchContext, String> extractedCodeLens =
      Lens.of(MatchContext::extractedCode, (ctx, c) -> new MatchContext(ctx.status(), c));

  static final Prism<Status, String> activeCodePrism =
      Prism.of(
          s -> s instanceof Status.Active a ? Optional.of(a.code()) : Optional.empty(),
          code -> new Status.Active(code));

  /**
   * Exercise 5a: Pattern matching with {@code matchThen} (success path).
   *
   * <pre>
   *   // Nudge:    Only the active case carries a code to save.
   *   // Strategy: matchThen takes the status lens, the prism for an active code and the destination lens.
   *   // Spoiler:  ForState.withState(maybeMonad, MAYBE.just(ctx))
   *   //               .matchThen(matchStatusLens, activeCodePrism, extractedCodeLens)
   *   //               .yield()
   * </pre>
   */
  @Test
  @DisplayName("Exercise 5a: matchThen extracts a prism focus into a target lens")
  void exercise5a_matchThenSuccess() {
    MonadZero<MaybeKind.Witness> maybeMonad = Instances.monadZero(maybe());
    MatchContext ctx = new MatchContext(new Status.Active("A-001"), null);

    // TODO: Extract the active code into the destination field.
    Kind<MaybeKind.Witness, MatchContext> result = answerRequired();

    assertThatMaybe(MAYBE.narrow(result))
        .hasValue(new MatchContext(new Status.Active("A-001"), "A-001"));
  }

  /**
   * Exercise 5b: matchThen failure path — short-circuits to Nothing because the prism does not
   * match.
   *
   * <pre>
   *   // Nudge:    The inactive case has no code, so the workflow should stop.
   *   // Strategy: matchThen takes the source lens, the active code prism and the destination lens.
   *   // Spoiler:  ForState.withState(maybeMonad, MAYBE.just(ctx))
   *   //               .matchThen(matchStatusLens, activeCodePrism, extractedCodeLens)
   *   //               .yield()
   * </pre>
   */
  @Test
  @DisplayName("Exercise 5b: matchThen short-circuits when the prism doesn't match")
  void exercise5b_matchThenFailure() {
    MonadZero<MaybeKind.Witness> maybeMonad = Instances.monadZero(maybe());
    MatchContext ctx = new MatchContext(new Status.Inactive("retired"), null);

    // TODO: Try to extract a code from the inactive status.
    Kind<MaybeKind.Witness, MatchContext> result = answerRequired();

    assertThatMaybe(MAYBE.narrow(result)).isNothing();
  }

  // =========================================================================
  // Exercise 6: Bulk operations with traverse()
  // =========================================================================

  record TaggedItem(String name, List<String> tags) {}

  static final Lens<TaggedItem, List<String>> itemTagsLens =
      Lens.of(TaggedItem::tags, (item, t) -> new TaggedItem(item.name(), t));

  /**
   * Exercise 6: Bulk operations with {@code traverse}.
   *
   * <pre>
   *   // Nudge:    Apply the same transformation to each element while keeping the rest of the item intact.
   *   // Strategy: traverse takes the tags lens, a list traversal and a function returning an effect for each tag.
   *   // Spoiler:  ForState.withState(idMonad, Id.of(item))
   *   //               .traverse(itemTagsLens, Traversals.forList(), tag -&gt; Id.of(tag.toUpperCase()))
   *   //               .yield()
   * </pre>
   */
  @Test
  @DisplayName("Exercise 6: traverse applies a function to every element of a collection field")
  void exercise6_traverseBulkOperation() {
    Monad<IdKind.Witness> idMonad = Instances.monad(id());
    TaggedItem item = new TaggedItem("Widget", List.of("sale", "new", "featured"));

    // TODO: Convert all tags to uppercase.
    Kind<IdKind.Witness, TaggedItem> result = answerRequired();

    TaggedItem finalItem = IdKindHelper.ID.unwrap(result);
    assertThat(finalItem.tags()).containsExactly("SALE", "NEW", "FEATURED");
    assertThat(finalItem.name()).isEqualTo("Widget");
  }

  // =========================================================================
  // Exercise 7: Zooming into sub-state
  // =========================================================================

  record Address(String street, String city, String zip) {}

  record Customer(String name, Address address) {}

  static final Lens<Customer, Address> customerAddressLens =
      Lens.of(Customer::address, (c, a) -> new Customer(c.name(), a));

  static final Lens<Customer, String> customerNameLens =
      Lens.of(Customer::name, (c, n) -> new Customer(n, c.address()));

  static final Lens<Address, String> streetLens =
      Lens.of(Address::street, (a, s) -> new Address(s, a.city(), a.zip()));

  static final Lens<Address, String> cityLens =
      Lens.of(Address::city, (a, c) -> new Address(a.street(), c, a.zip()));

  /**
   * Exercise 7: Zooming with {@code zoom} / {@code endZoom}.
   *
   * <pre>
   *   // Nudge:    Work inside the address before returning to the customer.
   *   // Strategy: zoom takes the address lens. Use update for each field and endZoom before changing the name.
   *   // Spoiler:  ForState.withState(idMonad, Id.of(customer))
   *   //               .zoom(customerAddressLens)
   *   //               .update(streetLens, "456 Oak")
   *   //               .update(cityLens, "Shelbyville")
   *   //               .endZoom()
   *   //               .update(customerNameLens, "Bob")
   *   //               .yield()
   * </pre>
   */
  @Test
  @DisplayName("Exercise 7: zoom narrows state to a sub-record; endZoom returns to outer")
  void exercise7_zoomIntoSubState() {
    Monad<IdKind.Witness> idMonad = Instances.monad(id());
    Customer customer = new Customer("Alice", new Address("123 Main", "Springfield", "62701"));

    // TODO: Change the street and city, then change the customer name.
    Kind<IdKind.Witness, Customer> result = answerRequired();

    Customer finalCustomer = IdKindHelper.ID.unwrap(result);
    assertThat(finalCustomer.name()).isEqualTo("Bob");
    assertThat(finalCustomer.address().street()).isEqualTo("456 Oak");
    assertThat(finalCustomer.address().city()).isEqualTo("Shelbyville");
    assertThat(finalCustomer.address().zip()).isEqualTo("62701"); // unchanged
  }

  // =========================================================================
  // Exercise 8: Combined workflow
  // =========================================================================

  /**
   * Exercise 8: Combined workflow — update + when + fromThen + yield(projection).
   *
   * <pre>
   *   // Nudge:    Validate the order before deriving its identifier and returning a summary.
   *   // Strategy: update sets validation, when checks it, fromThen stores the generated identifier and yield takes a projection.
   *   // Spoiler:  ForState.withState(maybeMonad, MAYBE.just(initial))
   *   //               .update(validatedLens, true)
   *   //               .when(OrderContext::validated)
   *   //               .fromThen(ctx -&gt; MAYBE.just("CONF-" + ctx.orderId()), confirmationIdLens)
   *   //               .yield(ctx -&gt; ctx.orderId() + ":" + ctx.confirmationId())
   * </pre>
   */
  @Test
  @DisplayName("Exercise 8: combined update / guard / fromThen / yield(projection)")
  void exercise8_combinedWorkflow() {
    MonadZero<MaybeKind.Witness> maybeMonad = Instances.monadZero(maybe());
    OrderContext initial = OrderContext.start("ORD-800");

    // TODO: Build the order workflow and return its summary.
    Kind<MaybeKind.Witness, String> result = answerRequired();

    assertThatMaybe(MAYBE.narrow(result)).hasValue("ORD-800:CONF-ORD-800");
  }

  // =========================================================================
  // Exercise 9: Bridging from For to ForState with toState()
  // =========================================================================

  record Dashboard(String user, int count, boolean ready) {}

  static final Lens<Dashboard, Boolean> dashboardReadyLens =
      Lens.of(Dashboard::ready, (d, v) -> new Dashboard(d.user(), d.count(), v));

  static final Lens<Dashboard, Integer> dashboardCountLens =
      Lens.of(Dashboard::count, (d, v) -> new Dashboard(d.user(), v, d.ready()));

  /**
   * Exercise 9a: Use For.from() to get a name, then toState() to construct a Dashboard record, then
   * use lens operations to update it.
   *
   * <p>The workflow should: start with "Alice", construct Dashboard("Alice", 0, false), set
   * ready=true, and yield the Dashboard.
   *
   * <pre>
   *   // Nudge:    Turn the gathered name into a state that can be updated.
   *   // Strategy: from starts with the name. toState takes a constructor function and update sets the readiness flag.
   *   // Spoiler:  For.from(idMonad, Id.of("Alice"))
   *   //               .toState(name -&gt; new Dashboard(name, 0, false))
   *   //               .update(dashboardReadyLens, true)
   *   //               .yield()
   * </pre>
   */
  @Test
  @DisplayName("Exercise 9a: For.toState bridges from value comprehensions to ForState")
  void exercise9a_basicToStateBridge() {
    Monad<IdKind.Witness> idMonad = Instances.monad(id());

    // TODO: Build a dashboard from the name and mark it ready.
    Kind<IdKind.Witness, Dashboard> result = answerRequired();

    Dashboard dashboard = IdKindHelper.ID.unwrap(result);
    assertThat(dashboard.user()).isEqualTo("Alice");
    assertThat(dashboard.ready()).isTrue();
  }

  /**
   * Exercise 9b: toState with multiple accumulated values.
   *
   * <pre>
   *   // Nudge:    The dashboard needs the name and a count derived from it.
   *   // Strategy: from gathers the length. toState takes a function of both values, then modify scales the count and update sets readiness.
   *   // Spoiler:  For.from(idMonad, Id.of("Bob"))
   *   //               .from(name -&gt; Id.of(name.length()))
   *   //               .toState((name, count) -&gt; new Dashboard(name, count, false))
   *   //               .modify(dashboardCountLens, c -&gt; c * 10)
   *   //               .update(dashboardReadyLens, true)
   *   //               .yield()
   * </pre>
   */
  @Test
  @DisplayName("Exercise 9b: For.toState handles multi-value accumulation")
  void exercise9b_multiValueToStateBridge() {
    Monad<IdKind.Witness> idMonad = Instances.monad(id());

    // TODO: Build a dashboard from the name and its length, scale the count and mark it ready.
    Kind<IdKind.Witness, Dashboard> result = answerRequired();

    Dashboard dashboard = IdKindHelper.ID.unwrap(result);
    assertThat(dashboard.user()).isEqualTo("Bob");
    assertThat(dashboard.count()).isEqualTo(30); // 3 * 10
    assertThat(dashboard.ready()).isTrue();
  }

  /**
   * Exercise 9c: toState preserves MonadZero filtering across the bridge.
   *
   * <pre>
   *   // Nudge:    A rejected count should leave the workflow empty.
   *   // Strategy: toState takes the name and count. when checks the count and update sets readiness on the passing path.
   *   // Spoiler:  passResult = For.from(maybeMonad, MAYBE.just("Grace"))
   *   //               .from(name -&gt; MAYBE.just(8))
   *   //               .toState((name, count) -&gt; new Dashboard(name, count, false))
   *   //               .when(d -&gt; d.count() &gt; 5)
   *   //               .update(dashboardReadyLens, true)
   *   //               .yield()
   *   //           failResult = For.from(maybeMonad, MAYBE.just("Hank"))
   *   //               .from(name -&gt; MAYBE.just(2))
   *   //               .toState((name, count) -&gt; new Dashboard(name, count, false))
   *   //               .when(d -&gt; d.count() &gt; 5)
   *   //               .yield()
   * </pre>
   */
  @Test
  @DisplayName("Exercise 9c: For.toState preserves MonadZero filtering")
  void exercise9c_filterableToStateBridge() {
    MonadZero<MaybeKind.Witness> maybeMonad = Instances.monadZero(maybe());

    // TODO: Bridge "Grace" and a count of 8 into a dashboard, keep it only if the count is over 5,
    //       and mark it ready.
    Kind<MaybeKind.Witness, Dashboard> passResult = answerRequired();

    // TODO: Put "Hank" and a count of 2 through the same guard, which should stop the workflow.
    Kind<MaybeKind.Witness, Dashboard> failResult = answerRequired();

    Maybe<Dashboard> pass = MAYBE.narrow(passResult);
    assertThatMaybe(pass)
        .isJust()
        .hasValueSatisfying(
            dashboard -> {
              assertThat(dashboard.user()).isEqualTo("Grace");
              assertThat(dashboard.ready()).isTrue();
            });

    assertThatMaybe(MAYBE.narrow(failResult)).isNothing();
  }
}
