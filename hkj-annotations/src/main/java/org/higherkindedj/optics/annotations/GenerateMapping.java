// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Generates a compile-time, reflection-free bidirectional record mapping from a {@link MappingSpec}
 * interface.
 *
 * <p>The generated class is named {@code <Spec>Impl} beside the spec (a nested spec joins its
 * enclosing simple names, so {@code Shop.CustomerMapping} generates {@code
 * ShopCustomerMappingImpl}) and is used through its {@code INSTANCE} constant (generic specs use
 * the {@code instance()} accessor or the {@code of(...)} factory instead; see the generics bullet
 * below). It exposes a total {@code build(Domain) : Wire} and an accumulating {@code parse(Wire) :
 * Validated<NonEmptyList<FieldError>, Domain>} whose failures are located by component name.
 *
 * <p>The happy path is one empty interface:
 *
 * <pre>{@code
 * public record Customer(String name, EmailAddress email) {}
 * public record CustomerDto(String name, String email) {}
 *
 * @GenerateMapping
 * public interface CustomerMapping extends MappingSpec<Customer, CustomerDto> {
 *   // same-named, same-typed components map automatically; this leaf parses the one that differs
 *   default ValidatedPrism<String, EmailAddress> email() { return EmailCodecs.EMAIL; }
 * }
 *
 * CustomerDto dto = CustomerMappingImpl.INSTANCE.build(customer);              // total
 * Validated<NonEmptyList<FieldError>, Customer> back =
 *     CustomerMappingImpl.INSTANCE.parse(dto);                                 // every bad field
 * }</pre>
 *
 * <p>The full shape taxonomy, for when a mapping is not the happy path:
 *
 * <ul>
 *   <li>The spec extends {@code MappingSpec} directly, and may additionally extend plain
 *       <em>mix-in</em> interfaces: renames, leaves and derived fields inherited from a mix-in
 *       (transitively) count exactly as if declared on the spec, with Java's own precedence — a
 *       local override hides the mix-in's member, unrelated mix-ins agreeing on an abstract rename
 *       count once, and conflicting rename targets are diagnosed naming both interfaces. A mix-in
 *       may be generic: its members are read under the spec's instantiation, so {@code Emails<T>}
 *       extended as {@code Emails<EmailAddress>} contributes {@code ValidatedPrism<String,
 *       EmailAddress>}. It must not itself be a mapping spec, and must not be raw nor reached
 *       through a raw supertype: raw erases every member of the type below it, so a mix-in that
 *       contributes one is refused, while one contributing nothing is left alone. Diagnostics about
 *       inherited members name the declaring interface.
 *   <li>Same-named, same-typed components match automatically; {@link MapField} declares renames.
 *   <li>A validated leaf is a zero-parameter {@code default} method named after the domain
 *       component, returning {@code ValidatedPrism<WireComponent, DomainComponent>}. An explicit
 *       leaf wins even over a same-typed match, so it can validate or normalise a copied field.
 *   <li>Record components mapped by another spec nest automatically, whether that spec is in the
 *       same compilation or in a dependency compiled with the processor (each generated Impl is
 *       accompanied by a {@code MappingIndexEntry} that a downstream compilation reads; a spec in
 *       the compilation shadows a classpath spec for the same pair, and named modules neither write
 *       nor read the index). {@code List}, {@code Set}, reference-array, {@code Optional} and
 *       {@code Map} components lift through the element's leaf or spec.
 *   <li>A domain {@code Optional<T>} against a nullable wire component {@code T} bridges through
 *       {@code null} (empty maps to absent): automatically on a bean wire, and on a record wire
 *       wherever the spec marks the component with {@link OptionalBridge} — on a bare abstract
 *       marker when the element copies or its pair has a spec of its own, or on that component's
 *       leaf when a leaf converts it. It is never inferred on a record wire, where {@code null}
 *       stays an error by default.
 *   <li>A nested domain record component can be spread across the wire's flat components with a
 *       {@link Flatten} marker named after it: {@code build} fills each flat component from the
 *       record's same-named component, {@code parse} assembles the record through its own ladder
 *       and locates failures under the domain path ({@code address.street}), and renames, leaves
 *       and nested specs apply to the inner components by name.
 *   <li>Sealed interface pairs dispatch over their permitted subtype pairs, one spec per pair.
 *   <li>Generic records map three ways. As concrete instantiations: {@code
 *       MappingSpec<Page<Customer>, PageDto<CustomerDto>>} classifies every component under the
 *       substitution. As threaded specs: {@code PageMapping<T> extends MappingSpec<Page<T>,
 *       PageDto<T>>} generates one generic Impl serving every instantiation, reached through the
 *       {@code instance()} generic-singleton convention ({@code EitherMonad.instance()}); elements
 *       sharing a variable copy by identity. As element-mapped specs: the two sides thread under
 *       different variables and an abstract {@code ValidatedPrism<TDto, T>} leaf declares the
 *       element mapping, supplied at runtime through the generated {@code of(...)} factory (one
 *       prism per leaf, declaration order; the Impl carries them, so no singleton). All three nest:
 *       instantiated mappings register like any other, threaded specs resolve at use sites by
 *       type-argument unification, element-mapped specs compose in place ({@code of(entries())})
 *       with an unresolvable element pair diagnosed. So the pair names every type parameter the
 *       spec declares: one neither side names is refused, as nothing could bind it, except on a
 *       spec over two concrete types with an abstract leaf, whose prism the caller passes to {@code
 *       of(...)}. Generic mappings are record-to-record only (bean-shaped wires and {@code
 *       UpdateSpec} mappings stay concrete); raw uses and wildcards are diagnosed, array arguments
 *       are concrete and unify structurally.
 *   <li>Every reference-typed {@code parse} read is null-guarded into a located {@code FieldError}
 *       (inside containers too: a null element or map value locates by index or key, and a null map
 *       key reports under its map, identity copies included, at every depth and however the
 *       container is declared), on both wire shapes: an unset bean property is null, and a JSON
 *       binder leaves a missing record component null just the same. A bean's guarded reads make
 *       {@code asIso()} truthful only for an all-primitive bean; a lossless record mapping keeps
 *       {@code asIso()}, its guards covering hostile bindings only, unless its wire declares
 *       {@code @Nullable} a component, or an element or map key inside it, that the domain declares
 *       non-null.
 *   <li>A component with the same container type on both sides and no leaf of its own crosses as a
 *       copy in both directions, not as the container that was read: an unmodifiable copy in the
 *       source's order, a set as a set and a null element carried, with every level inside copied
 *       too. Only a level declared exactly {@code List}, {@code Set}, {@code Collection}, {@code
 *       Map} or {@code Optional}, or as an array (by {@code clone()}), has a copy of its own type;
 *       a subtype such as {@code ArrayList}, any other interface, a same-typed record, a type
 *       variable, an element declared through a wildcard, the collections inside an array and any
 *       element of a set that holds a {@code Collection} are handed over as they are.
 *   <li>Once every component has parsed, the domain's canonical constructor runs, and a {@code
 *       RuntimeException} it throws (the record's own invariant) becomes a {@code FieldError} at
 *       the record's path carrying its message, in {@code parse}, the validated {@code patch} and a
 *       flattened group alike. {@code asIso().reverseGet} and {@code asLens().set} cannot return an
 *       error, so there the exception propagates.
 *   <li>The wire may be a bean-shaped class instead of a record: a mutable class with a no-args
 *       constructor and getters/setters, or an immutable one with a builder. {@code build} fills it
 *       through setters or a builder — or, for a getter-only {@code List}, through {@code
 *       getX().addAll(...)}, which needs the property to name its element type — and {@code parse}
 *       reads it through getters. A domain {@code Optional<T>} bridges to a nullable bean property
 *       {@code T} (empty writes {@code null}, replacing any default the bean starts with), with no
 *       declaration, unless that property is written through its own getter, which leaves it
 *       nothing to write absence into; on a record wire the same bridge is opted into per component
 *       with {@link OptionalBridge}. A protobuf-java message is such a builder bean, read by its
 *       fields rather than by every accessor protoc generates: a field with {@code hasX()} reads
 *       {@code null} when unset, an empty {@code Optional} leaves it unset, and one without {@code
 *       hasX()} refuses the bridge. A oneof maps to a domain component named after it, a sealed
 *       interface with a record named after each member, or each member to an {@code Optional}. The
 *       domain stays a record. A bean crossed one way only maps that way: one with getters and
 *       nothing that writes it generates {@code parse} and {@code asValidatedParse()} and no {@code
 *       build}, and one that can be written but declares no getter generates {@code build} and
 *       {@code asValidatedBuild()} and no {@code parse}. A note names the direction, and such a
 *       mapping nests wherever only its direction is used. A getter with no setter on a bean read
 *       both ways, or a getter-only {@code List} there, is read only where a {@link ReadOnly}
 *       marker names it: {@code parse} reads it and {@code build} leaves it out, so the mapping
 *       carries {@code asValidatedParse()} and {@code asValidatedBuild()} in place of {@code
 *       asValidatedPrism()}.
 *   <li>A lossless mapping additionally gets {@code asIso()}; a wire with fewer components maps as
 *       a projection with {@code asLens()} and no {@code parse} (truthful types); a projection
 *       carrying a fallible leaf, a bean projection with a reference property (which can read
 *       null), or a record projection whose wire declares {@code @Nullable} what the domain
 *       declares non-null, swaps the lens for a validated {@code patch(Domain, Wire)} write-back —
 *       <em>dense</em> semantics: every projected component is written, never skipped, so a null is
 *       a located error (a bridged {@code Optional} reads it as empty). Every mapping that builds
 *       and parses gets {@code asValidatedPrism()} so it plugs in wherever a leaf does, unless it
 *       reads a {@link ReadOnly} property, or nests or dispatches to a mapping that does, when it
 *       has the two halves instead.
 *   <li>A spec extending {@link UpdateSpec} instead of {@link MappingSpec} opts into
 *       <em>sparse</em> null-as-absent PATCH — the REST {@code PATCH} contract: it generates only
 *       {@code updateFrom(Wire) : Edits.Accumulated<Domain>}, folding the present (non-null) wire
 *       properties into an update and leaving absent ones unchanged. A property is absent only when
 *       its getter answers {@code null}, so a PATCH bean's getters must answer {@code null} until
 *       set: a default the bean gives itself, from a field initialiser, its constructor or a getter
 *       that creates one, reads as sent. The two write-backs are deliberate opposites: {@code
 *       patch} is dense (a missing value is an error), {@code updateFrom} is sparse (a missing
 *       value means keep the current one). {@code updateFrom} constructs the record once, from the
 *       values the PATCH ends on, so a constructor checking its fields against each other never
 *       sees a PATCH half applied. Over a protobuf-java message it generates {@code
 *       updateFrom(Wire, FieldMask)} instead, which edits the fields the mask names.
 * </ul>
 *
 * <p>Retained in the class file for an incremental build: Gradle hands the processor each unchanged
 * spec by name, and the processor reads it from its class file.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.CLASS)
public @interface GenerateMapping {}
