// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.openapi;

import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.Function;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.spring.http.HttpHeaderCarrier;
import org.higherkindedj.spring.web.returnvalue.ErrorTypeStatus;
import org.jspecify.annotations.Nullable;
import org.springframework.core.ResolvableType;

/**
 * Groups the values an error type can hold by the HTTP status a handler writes them with, reading
 * the type as the handlers read a value.
 *
 * <p>A sealed type is read as its permitted subclasses, recursively, and each one is placed as the
 * handlers place a value of it:
 *
 * <ul>
 *   <li>A final class, a record or an enum takes the status it declares ({@link
 *       ErrorTypeStatus#declaredBy(Class)}), and otherwise the handler's own rule for an undeclared
 *       error.
 *   <li>A class that can be extended, or an interface that is not sealed, chooses by value: a value
 *       of a subclass may declare its own status, which the type cannot show.
 *   <li>A collection or an array takes the status every element declares when they all declare the
 *       same one, and is otherwise placed by the handler's rule for the collection. An {@code
 *       Iterable} that is neither a {@code Collection} nor a {@code NonEmptyList} is copied into a
 *       list first, as the handlers copy it, so that rule reads a list and the body is an array.
 * </ul>
 *
 * <p>A collection is read as holding at least one element, of the class it is declared as. The
 * handlers place an empty one by their rule for an empty payload, and a value of a {@code
 * Collection} subclass that declares its own status by that status; the document lists neither.
 */
final class FailureGroups {

  /** What chooses the status of a type that can be extended. */
  private static final ErrorTypeStatus OPEN =
      ErrorTypeStatus.byValue("the class of each value, which may declare its own status");

  /** Ascending status, with the {@code default} response, which has none, last. */
  private static final Comparator<OptionalInt> STATUS_ORDER =
      Comparator.comparingInt(status -> status.isPresent() ? status.getAsInt() : Integer.MAX_VALUE);

  private FailureGroups() {
    throw new UnsupportedOperationException("Utility class");
  }

  /**
   * One response a handler can write for a failure.
   *
   * @param status the status, or empty when the value chooses it, which OpenAPI calls the {@code
   *     default} response
   * @param bodies the types the {@code error} in the body can be, one schema alternative each
   * @param variants the error types written with this status, for the description: a type's name,
   *     or {@code a list of} the element types whose agreement gives the status
   * @param chosenBy what chooses the status of each type in a {@code default} response
   * @param headerCarriers the names of the error types in this response that set headers
   */
  record FailureGroup(
      OptionalInt status,
      List<ResolvableType> bodies,
      List<String> variants,
      List<String> chosenBy,
      List<String> headerCarriers) {

    FailureGroup {
      Objects.requireNonNull(status, "status must not be null");
      bodies = List.copyOf(bodies);
      variants = List.copyOf(variants);
      chosenBy = List.copyOf(chosenBy);
      headerCarriers = List.copyOf(headerCarriers);
    }

    /** Returns the error types written with this status, for a reader: {@code A or B}. */
    String describeVariants() {
      return Names.either(variants);
    }
  }

  /**
   * Groups the values of {@code declared} by status.
   *
   * @param declared the declared error type, with its type arguments resolved where the method
   *     gives them
   * @param undeclared the handler's rule for a value that declares no status of its own
   * @return the groups, in ascending status order with the {@code default} group last
   */
  static List<FailureGroup> of(
      ResolvableType declared, Function<Class<?>, ErrorTypeStatus> undeclared) {
    Map<OptionalInt, Accumulator> groups = new LinkedHashMap<>();
    Class<?> raw = declared.toClass();
    for (Class<?> leaf : leaves(raw)) {
      ResolvableType type = Types.asSubtype(declared, leaf);
      ResolvableType element = elementOf(type);
      if (element != null) {
        collection(groups, type, element, undeclared);
      } else if (isOpen(leaf)) {
        group(groups, OPEN).variant(type, OPEN);
      } else {
        ErrorTypeStatus status =
            ErrorTypeStatus.declaredBy(leaf).orElseGet(() -> undeclared.apply(leaf));
        group(groups, status).variant(type, status);
      }
    }
    return groups.entrySet().stream()
        .sorted(Map.Entry.comparingByKey(STATUS_ORDER))
        .map(entry -> entry.getValue().toGroup(entry.getKey()))
        .toList();
  }

  /**
   * Returns the classes a value of {@code type} can have, as far as the type says: a sealed type's
   * permitted subclasses, recursively, and the type itself when it is concrete; an enum, and any
   * other type, itself.
   *
   * @param type the error type
   * @return the classes, sorted by name so the document does not depend on declaration order
   */
  static List<Class<?>> leaves(Class<?> type) {
    Set<Class<?>> found = new LinkedHashSet<>();
    collectLeaves(type, found);
    return found.stream().sorted(Comparator.comparing(Class::getName)).toList();
  }

  private static void collectLeaves(Class<?> type, Set<Class<?>> found) {
    // An enum whose constants have bodies is sealed, its permitted subclasses anonymous
    if (!type.isSealed() || type.isEnum()) {
      found.add(type);
      return;
    }
    if (!type.isInterface() && !Modifier.isAbstract(type.getModifiers())) {
      found.add(type);
    }
    for (Class<?> permitted : type.getPermittedSubclasses()) {
      collectLeaves(permitted, found);
    }
  }

  /**
   * Whether a value of {@code type} may belong to a subclass that is not among the leaves: a class
   * that is neither final nor sealed, or an interface that is not sealed. An enum is closed.
   */
  private static boolean isOpen(Class<?> type) {
    return !type.isEnum()
        && !type.isArray()
        && !type.isSealed()
        && !Modifier.isFinal(type.getModifiers());
  }

  /**
   * Places a collection as the handlers place one: its own declaration first, then the status its
   * elements all declare, and otherwise the rule for the collection, which reads the list a handler
   * copies an {@code Iterable} into.
   */
  private static void collection(
      Map<OptionalInt, Accumulator> groups,
      ResolvableType declared,
      ResolvableType element,
      Function<Class<?>, ErrorTypeStatus> undeclared) {
    Class<?> raw = declared.toClass();
    // An Iterable whose class is not fixed may be a Collection, written as it is, or another
    // Iterable, copied first; the value's own class decides, and may declare its own status
    boolean openIterable = isCopied(raw) && isOpen(raw);
    ResolvableType body = isCopied(raw) ? listOf(element) : declared;
    String name = Names.describe(body);
    List<Class<?>> elementLeaves = leaves(element.toClass());
    // A collection that sets headers itself is read alone, as the handlers read it
    boolean setsOwnHeaders = HttpHeaderCarrier.class.isAssignableFrom(raw);
    List<String> carriers =
        setsOwnHeaders
            ? List.of(Names.of(ResolvableType.forClass(raw)))
            : elementLeaves.stream()
                .filter(HttpHeaderCarrier.class::isAssignableFrom)
                .map(leaf -> Names.describe(Types.asSubtype(element, leaf)))
                .toList();
    Optional<ErrorTypeStatus> own =
        openIterable ? Optional.empty() : ErrorTypeStatus.declaredBy(raw);
    if (own.isPresent()) {
      group(groups, own.get()).anyCollection(body, name, own.get(), carriers);
      return;
    }
    List<ErrorTypeStatus> declarations = new ArrayList<>();
    boolean everyDeclares = true;
    for (Class<?> leaf : elementLeaves) {
      Optional<ErrorTypeStatus> declaration =
          isOpen(leaf) ? Optional.of(OPEN) : ErrorTypeStatus.declaredBy(leaf);
      if (declaration.isPresent()) {
        declarations.add(declaration.get());
        String leafName = Names.describe(Types.asSubtype(element, leaf));
        // Name the element only when the element type has several, to say which one agrees
        Optional<String> named =
            elementLeaves.size() > 1 ? Optional.of(leafName) : Optional.empty();
        group(groups, declaration.get())
            .agreedElements(
                body,
                name,
                named,
                declaration.get(),
                setsOwnHeaders
                    ? carriers
                    : carriers.contains(leafName) ? List.of(leafName) : List.of());
      }
      everyDeclares &= declaration.isPresent();
    }
    boolean agreed =
        everyDeclares
            && declarations.stream().distinct().count() == 1
            && declarations.getFirst() instanceof ErrorTypeStatus.Fixed;
    if (openIterable) {
      group(groups, OPEN).anyCollection(body, name, OPEN, carriers);
    } else if (!agreed) {
      ErrorTypeStatus status = undeclared.apply(isCopied(raw) ? ArrayList.class : raw);
      group(groups, status).anyCollection(body, name, status, carriers);
    }
  }

  /**
   * Whether the handlers copy a payload of this class into a list before reading it: an {@code
   * Iterable} that is neither a {@code Collection} nor a {@code NonEmptyList}.
   */
  private static boolean isCopied(Class<?> raw) {
    return Iterable.class.isAssignableFrom(raw)
        && !Collection.class.isAssignableFrom(raw)
        && !NonEmptyList.class.isAssignableFrom(raw);
  }

  private static ResolvableType listOf(ResolvableType element) {
    return ResolvableType.forClassWithGenerics(
        List.class, element.resolve() == null ? ResolvableType.forClass(Object.class) : element);
  }

  /** Returns the element type of a collection or array payload, or null for a single value. */
  private static @Nullable ResolvableType elementOf(ResolvableType declared) {
    Class<?> raw = declared.toClass();
    if (raw.isArray()) {
      return declared.getComponentType();
    }
    if (Iterable.class.isAssignableFrom(raw)) {
      return declared.as(Iterable.class).getGeneric(0);
    }
    return null;
  }

  private static Accumulator group(Map<OptionalInt, Accumulator> groups, ErrorTypeStatus status) {
    OptionalInt key =
        switch (status) {
          case ErrorTypeStatus.Fixed fixed -> OptionalInt.of(fixed.status());
          case ErrorTypeStatus.ByValue _ -> OptionalInt.empty();
        };
    return groups.computeIfAbsent(key, _ -> new Accumulator());
  }

  /** Collects one group's bodies and names, each once, in the order they are first seen. */
  private static final class Accumulator {
    private final Map<String, ResolvableType> bodies = new LinkedHashMap<>();
    private final Set<String> singles = new LinkedHashSet<>();
    private final Map<String, Set<String>> agreed = new LinkedHashMap<>();
    private final Set<String> anyCollections = new LinkedHashSet<>();
    private final Set<String> chosenBy = new LinkedHashSet<>();
    private final Set<String> headerCarriers = new LinkedHashSet<>();

    /** A single error type written with this group's status. */
    void variant(ResolvableType body, ErrorTypeStatus status) {
      String name = Names.describe(body);
      bodies.putIfAbsent(body.toString(), body);
      singles.add(name);
      chosen(name, status);
      if (HttpHeaderCarrier.class.isAssignableFrom(body.toClass())) {
        headerCarriers.add(name);
      }
    }

    /** A collection whose elements of one type all declare this group's status. */
    void agreedElements(
        ResolvableType body,
        String name,
        Optional<String> element,
        ErrorTypeStatus status,
        List<String> carriers) {
      bodies.putIfAbsent(body.toString(), body);
      Set<String> elements = agreed.computeIfAbsent(name, _ -> new LinkedHashSet<>());
      element.ifPresent(elements::add);
      chosen(element.map(e -> "a list of " + e).orElse(name), status);
      headerCarriers.addAll(carriers);
    }

    /** Any collection of this type, whatever its elements, written with this group's status. */
    void anyCollection(
        ResolvableType body, String name, ErrorTypeStatus status, List<String> carriers) {
      bodies.putIfAbsent(body.toString(), body);
      anyCollections.add(name);
      chosen(name, status);
      headerCarriers.addAll(carriers);
    }

    private void chosen(String name, ErrorTypeStatus status) {
      if (status instanceof ErrorTypeStatus.ByValue byValue) {
        chosenBy.add(name + ": " + byValue.source());
      }
    }

    /**
     * Returns the names of the error types in this group: each single type, each collection any of
     * whose values takes the status, and for a collection only some of whose values do, the
     * elements that agree.
     */
    private List<String> variants() {
      List<String> variants = new ArrayList<>(singles);
      variants.addAll(anyCollections);
      agreed.forEach(
          (collection, elements) -> {
            if (!anyCollections.contains(collection)) {
              variants.add(
                  elements.isEmpty()
                      ? collection
                      : "a list of " + Names.either(List.copyOf(elements)));
            }
          });
      return variants;
    }

    FailureGroup toGroup(OptionalInt status) {
      return new FailureGroup(
          status,
          List.copyOf(bodies.values()),
          variants(),
          List.copyOf(chosenBy),
          List.copyOf(headerCarriers));
    }
  }
}
