// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Generates a compile-time, reflection-free assembly of one target record from several source
 * records. Forward-only: the multi-source case has no general inverse, so none is generated
 * (truthful types).
 *
 * <p>The spec method's signature <em>is</em> the merge declaration — target and sources are carried
 * by a typed, refactor-safe abstract method, never by class-literal annotation attributes:
 *
 * <pre>{@code
 * @GenerateMerge
 * public interface DashboardAssembly {
 *   Dashboard assemble(Customer customer, Account account, Settings settings);
 * }
 *
 * Dashboard dashboard = DashboardAssemblyImpl.INSTANCE.assemble(customer, account, settings);
 * }</pre>
 *
 * <p>Each target component is filled from the one source with a same-named component: identity when
 * the types match (a same-typed container fills with a copy, as a {@link GenerateMapping} identity
 * component does), through a zero-parameter {@code default} leaf method returning {@code
 * ValidatedPrism<SourceComponent, TargetComponent>} (an explicit leaf wins even over a same-typed
 * match, so it can validate or normalise a copied value), or through a sibling
 * {@code @GenerateMapping} spec, in this compilation or in a dependency compiled with the processor
 * — nested failures locate as dotted paths. A generic spec fills as it nests in a mapping, an
 * element-mapped one composed in place, with a leaf over the element pair supplying its prism where
 * it has one abstract leaf. An ambiguous component (same name in two sources) or an unfilled one is
 * a compile error. With any fallible fill the declared return type must be {@code
 * Validated<NonEmptyList<FieldError>, Target>} — the types never over- or under-claim fallibility.
 * On that fallible path every reference-typed source-component read is null-guarded: a null
 * component is a located, accumulated {@code FieldError} ({@code must not be null}), never an
 * exception, while a null source <em>argument</em> stays the caller's {@code NullPointerException}.
 * The target's constructor runs once every fill is valid, and an exception it throws (the target's
 * own invariant) is an unlabelled {@code FieldError} carrying its message. A plain-return merge is
 * total by its declaration: nulls flow through to the target constructor, and whatever it throws
 * propagates.
 *
 * <p>Retained in the class file for an incremental build: Gradle hands the processor each unchanged
 * merge by name, and the processor reads it from its class file. The generated Impl names each
 * source in its null check, so the class file must record the merge method's parameter names, as
 * one compiled with {@code -parameters} does; the processor refuses one that records none.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.CLASS)
public @interface GenerateMerge {}
