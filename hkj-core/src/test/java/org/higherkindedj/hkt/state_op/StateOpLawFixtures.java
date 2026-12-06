// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.state_op;

import static org.higherkindedj.hkt.state_op.StateOpKindHelper.STATE_OP;

import java.util.List;
import java.util.Optional;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.stream.Stream;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.state.StateTuple;
import org.higherkindedj.optics.Getter;
import org.higherkindedj.optics.Lens;
import org.higherkindedj.optics.Prism;
import org.higherkindedj.optics.Traversal;
import org.higherkindedj.optics.each.EachInstances;
import org.junit.jupiter.params.provider.Arguments;

/**
 * Shared law fixtures for the {@code StateOpFunctor} tests: one operation of each of the six kinds,
 * all over one state type, {@link Person}.
 *
 * <p>Referenced from the {@code *LawTests} block via a fully-qualified {@code @MethodSource}. An
 * operation holds a continuation it has not run, so equality runs both sides from the same starting
 * state through {@link StateOp#interpretState} and compares the two {@link StateTuple}s, value and
 * final state. It also asks for the same record, so a {@code mapK} that rebuilds the wrong
 * operation fails.
 */
@SuppressWarnings("unused") // referenced reflectively via @MethodSource
final class StateOpLawFixtures {

  private StateOpLawFixtures() {}

  record Person(String name, int age, List<String> tags) {}

  static final Getter<Person, String> NAME = Getter.of(Person::name);

  static final Lens<Person, String> NAME_LENS =
      Lens.of(Person::name, (person, name) -> new Person(name, person.age(), person.tags()));

  static final Lens<Person, Integer> AGE =
      Lens.of(Person::age, (person, age) -> new Person(person.name(), age, person.tags()));

  static final Lens<Person, List<String>> TAGS =
      Lens.of(Person::tags, (person, tags) -> new Person(person.name(), person.age(), tags));

  static final Prism<Person, Integer> POSITIVE_AGE =
      Prism.of(
          person -> person.age() > 0 ? Optional.of(person.age()) : Optional.empty(),
          age -> new Person("", age, List.of()));

  static final Traversal<Person, String> EACH_TAG =
      TAGS.asTraversal().andThen(EachInstances.<String>listEach().each());

  static final Person ALICE = new Person("Alice", 30, List.of("admin", "user"));

  /** Same record, and the same value and final state once both are run from {@link #ALICE}. */
  static final BiPredicate<
          Kind<StateOpKind.Witness<Person>, ?>, Kind<StateOpKind.Witness<Person>, ?>>
      EQ =
          (k1, k2) ->
              STATE_OP.narrow(k1).getClass() == STATE_OP.narrow(k2).getClass()
                  && run(k1).equals(run(k2));

  static StateTuple<Person, ?> run(Kind<StateOpKind.Witness<Person>, ?> op) {
    return STATE_OP.narrow(op).interpretState(ALICE);
  }

  /** A view of {@code ALICE}'s name, for the tests that need one operation. */
  static Kind<StateOpKind.Witness<Person>, String> viewName() {
    return STATE_OP.widen(new StateOp.View<>(NAME, Function.identity()));
  }

  /** One operation of each kind, each with the identity continuation. */
  static Stream<Arguments> kinds() {
    return Stream.of(
        Arguments.of("View", viewName()),
        Arguments.of(
            "Over", STATE_OP.widen(new StateOp.Over<>(AGE, age -> age + 1, Function.identity()))),
        Arguments.of(
            "Assign", STATE_OP.widen(new StateOp.Assign<>(NAME_LENS, "Bob", Function.identity()))),
        Arguments.of(
            "Preview", STATE_OP.widen(new StateOp.Preview<>(POSITIVE_AGE, Function.identity()))),
        Arguments.of(
            "TraverseOver",
            STATE_OP.widen(
                new StateOp.TraverseOver<>(EACH_TAG, String::toUpperCase, Function.identity()))),
        Arguments.of(
            "GetState", STATE_OP.widen(new StateOp.GetState<Person, Person>(Function.identity()))));
  }
}
