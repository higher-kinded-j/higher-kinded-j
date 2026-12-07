// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.openapi;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.function.Function;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.spring.http.ErrorStatus;
import org.higherkindedj.spring.http.HttpHeaderCarrier;
import org.higherkindedj.spring.http.HttpStatusCarrier;
import org.higherkindedj.spring.openapi.FailureGroups.FailureGroup;
import org.higherkindedj.spring.web.returnvalue.ErrorTypeStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.ResolvableType;

@DisplayName("FailureGroups")
class FailureGroupsTest {

  /** A sealed class that is itself concrete: a value may be exactly this class. */
  static sealed class Outcome permits Late {}

  @ErrorStatus(409)
  static final class Late extends Outcome {}

  sealed interface Problem permits Missing, Busy, Carried {}

  record Missing() implements Problem {}

  @ErrorStatus(503)
  record Busy() implements Problem {}

  record Carried(int httpStatus) implements Problem, HttpStatusCarrier {}

  private static final Function<Class<?>, ErrorTypeStatus> AT_500 = _ -> ErrorTypeStatus.fixed(500);

  /** An error class that can be extended: a subclass may declare its own status. */
  @ErrorStatus(400)
  static class OpenFailure {}

  /** An enum whose constants have bodies, which makes it sealed. */
  @ErrorStatus(429)
  enum Limit {
    SOFT {
      @Override
      int seconds() {
        return 1;
      }
    };

    abstract int seconds();
  }

  /** A sealed type mixing single errors with an Iterable one, all declaring 409. */
  sealed interface Clash permits Taken, Clashes, Locked {}

  @ErrorStatus(409)
  record Taken(String id) implements Clash {}

  @ErrorStatus(409)
  record Locked(String id) implements Clash {}

  @ErrorStatus(409)
  record Clashes(List<String> ids) implements Clash, Iterable<String> {
    @Override
    public Iterator<String> iterator() {
      return ids.iterator();
    }
  }

  /** An element that sets headers. */
  @ErrorStatus(429)
  record Slow(int seconds) implements HttpHeaderCarrier {
    @Override
    public Map<String, String> headers() {
      return Map.of("Retry-After", Integer.toString(seconds));
    }
  }

  /** An Iterable that is neither a Collection nor a NonEmptyList, which the handlers copy. */
  record Bag(List<String> items) implements Iterable<String> {
    @Override
    public Iterator<String> iterator() {
      return items.iterator();
    }
  }

  /** A final Iterable that sets headers itself, holding errors that all declare 503. */
  record HeaderBag(List<Busy> items) implements Iterable<Busy>, HttpHeaderCarrier {
    @Override
    public Iterator<Busy> iterator() {
      return items.iterator();
    }

    @Override
    public Map<String, String> headers() {
      return Map.of("Retry-After", "30");
    }
  }

  /** A sealed type generic in the detail its variant carries. */
  sealed interface Refusal<T> permits Refused {}

  @ErrorStatus(422)
  record Refused<T>(T detail) implements Refusal<T> {}

  private static List<OptionalInt> statuses(List<FailureGroup> groups) {
    return groups.stream().map(FailureGroup::status).toList();
  }

  @Test
  @DisplayName("Reads a sealed type as its permitted subclasses, and a concrete sealed class too")
  void leaves() {
    assertThat(FailureGroups.leaves(Problem.class))
        .containsExactly(Busy.class, Carried.class, Missing.class);
    assertThat(FailureGroups.leaves(Outcome.class)).containsExactly(Late.class, Outcome.class);
    assertThat(FailureGroups.leaves(String.class)).containsExactly(String.class);
  }

  @Test
  @DisplayName("Groups single values by status, the default group last")
  void singleValues() {
    List<FailureGroup> groups = FailureGroups.of(ResolvableType.forClass(Problem.class), AT_500);

    assertThat(statuses(groups))
        .containsExactly(OptionalInt.of(500), OptionalInt.of(503), OptionalInt.empty());
    assertThat(groups.getLast().chosenBy())
        .containsExactly("Carried: HttpStatusCarrier.httpStatus()");
    assertThat(groups.getFirst().variants()).containsExactly("Missing");
  }

  @Test
  @DisplayName("A collection whose elements may disagree also takes the rule for the collection")
  void disagreeingCollection() {
    ResolvableType batch = ResolvableType.forClassWithGenerics(NonEmptyList.class, Problem.class);

    List<FailureGroup> groups = FailureGroups.of(batch, AT_500);

    assertThat(statuses(groups))
        .containsExactly(OptionalInt.of(500), OptionalInt.of(503), OptionalInt.empty());
    assertThat(groups.getFirst().describeVariants()).isEqualTo("a list of Problem");
    assertThat(groups.get(1).describeVariants()).isEqualTo("a list of Busy");
    assertThat(groups.getLast().chosenBy())
        .containsExactly("a list of Carried: HttpStatusCarrier.httpStatus()");
  }

  @Test
  @DisplayName("A collection whose every element declares one status takes only that")
  void agreeingCollection() {
    ResolvableType batch = ResolvableType.forClassWithGenerics(List.class, Busy.class);
    List<FailureGroup> groups = FailureGroups.of(batch, AT_500);

    assertThat(statuses(groups)).containsExactly(OptionalInt.of(503));
    assertThat(groups.getFirst().describeVariants()).isEqualTo("a list of Busy");
  }

  @Test
  @DisplayName("An array is read as a collection of its component type")
  void array() {
    ResolvableType arrayOfLate = ResolvableType.forClass(Late[].class);

    assertThat(statuses(FailureGroups.of(arrayOfLate, AT_500)))
        .containsExactly(OptionalInt.of(409));
  }

  @Test
  @DisplayName("A class that can be extended chooses by value, whatever it declares")
  void openClass() {
    List<FailureGroup> groups =
        FailureGroups.of(ResolvableType.forClass(OpenFailure.class), AT_500);

    assertThat(statuses(groups)).containsExactly(OptionalInt.empty());
    assertThat(groups.getFirst().chosenBy())
        .containsExactly("OpenFailure: the class of each value, which may declare its own status");
  }

  @Test
  @DisplayName("An enum is one leaf, even when its constants have bodies")
  void enumLeaf() {
    assertThat(FailureGroups.leaves(Limit.class)).containsExactly(Limit.class);
    assertThat(statuses(FailureGroups.of(ResolvableType.forClass(Limit.class), AT_500)))
        .containsExactly(OptionalInt.of(429));
  }

  @Test
  @DisplayName("A copied Iterable is placed by the rule for a list, and written as an array")
  void copiedIterable() {
    Function<Class<?>, ErrorTypeStatus> listsAt422 =
        type -> ErrorTypeStatus.fixed(type == ArrayList.class ? 422 : 409);

    List<FailureGroup> groups = FailureGroups.of(ResolvableType.forClass(Bag.class), listsAt422);

    assertThat(statuses(groups)).containsExactly(OptionalInt.of(422));
    assertThat(groups.getFirst().bodies().getFirst().toClass()).isEqualTo(List.class);
    assertThat(groups.getFirst().describeVariants()).isEqualTo("a list of String");
  }

  @Test
  @DisplayName("Names both the single errors and the collection that share a status")
  void mixedSinglesAndCollection() {
    List<FailureGroup> groups = FailureGroups.of(ResolvableType.forClass(Clash.class), AT_500);

    assertThat(statuses(groups)).containsExactly(OptionalInt.of(409));
    assertThat(groups.getFirst().describeVariants()).isEqualTo("Locked, Taken or a list of String");
  }

  @Test
  @DisplayName("An Iterable whose class is not fixed may be any collection, so its value chooses")
  void openIterable() {
    ResolvableType declared = ResolvableType.forClassWithGenerics(Iterable.class, Slow.class);

    List<FailureGroup> groups = FailureGroups.of(declared, AT_500);

    assertThat(statuses(groups)).containsExactly(OptionalInt.of(429), OptionalInt.empty());
    assertThat(groups.getLast().describeVariants()).isEqualTo("a list of Slow");
  }

  @Test
  @DisplayName("Names an element type that sets headers")
  void elementHeaderCarriers() {
    ResolvableType declared = ResolvableType.forClassWithGenerics(List.class, Slow.class);

    assertThat(FailureGroups.of(declared, AT_500).getFirst().headerCarriers())
        .containsExactly("Slow");
  }

  @Test
  @DisplayName("Elements that all choose by value are not an agreement")
  void carriedElements() {
    ResolvableType batch = ResolvableType.forClassWithGenerics(List.class, Carried.class);

    assertThat(statuses(FailureGroups.of(batch, AT_500)))
        .containsExactly(OptionalInt.of(500), OptionalInt.empty());
  }

  @Test
  @DisplayName("A collection that sets headers keeps them under the status its elements agree on")
  void collectionHeaderCarrier() {
    List<FailureGroup> groups = FailureGroups.of(ResolvableType.forClass(HeaderBag.class), AT_500);

    assertThat(statuses(groups)).containsExactly(OptionalInt.of(503));
    assertThat(groups.getFirst().headerCarriers()).containsExactly("HeaderBag");
  }

  @Test
  @DisplayName("Reads a generic variant with the type arguments its sealed type is declared with")
  void genericVariant() {
    ResolvableType declared = ResolvableType.forClassWithGenerics(Refusal.class, String.class);

    FailureGroup group = FailureGroups.of(declared, AT_500).getFirst();

    assertThat(group.status()).isEqualTo(OptionalInt.of(422));
    assertThat(group.bodies().getFirst().getGeneric(0).resolve()).isEqualTo(String.class);
    assertThat(group.describeVariants()).isEqualTo("Refused<String>");
  }
}
