// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
/**
 * OpenRewrite recipes for Higher-Kinded-J code migrations.
 *
 * <h2>Arity Migration (0.2.x to 0.3.0)</h2>
 *
 * <p>Recipes that automate the migration from 0.2.x to 0.3.0, which introduced the type arity
 * system with {@code WitnessArity} and {@code TypeArity}.
 *
 * <ul>
 *   <li>{@code org.higherkindedj.openrewrite.AddArityBounds} - Complete arity migration recipe
 *   <li>{@code org.higherkindedj.openrewrite.AddWitnessArityToWitness} - Adds WitnessArity to
 *       witness classes (and the required imports)
 *   <li>{@code org.higherkindedj.openrewrite.AddArityBoundsToTypeParameters} - Adds bounds to type
 *       parameters (and the required imports)
 * </ul>
 *
 * <h2>Effect Algebra Migration</h2>
 *
 * <p>Recipes that help migrate effect algebra code to use {@code @EffectAlgebra} and
 * {@code @ComposeEffects} generated infrastructure.
 *
 * <ul>
 *   <li>{@code org.higherkindedj.openrewrite.EffectAlgebraMigration} - Complete effect migration
 *   <li>{@code org.higherkindedj.openrewrite.AddHandleErrorCaseRecipe} - Detects Free switches
 *       missing HandleError/Ap cases
 *   <li>{@code org.higherkindedj.openrewrite.ConvertRawFreeToFreePathRecipe} - Detects raw Free
 *       usage for FreePath migration
 *   <li>{@code org.higherkindedj.openrewrite.DetectInjectBoilerplateRecipe} - Detects manual Inject
 *       construction
 * </ul>
 *
 * <p>The three effect-algebra recipes are detection-only: they tag call sites with an OpenRewrite
 * search-result marker rather than rewriting source, because the migration target is user-specific
 * generated code (see each recipe's Javadoc).
 *
 * <h2>0.5.0 Deprecation Migration</h2>
 *
 * <p>Rewrites usages of APIs deprecated for removal in 0.5.0 to their replacements, removes a
 * deprecated annotation that has no effect, replaces two deprecated {@code @PathSource}
 * capabilities with the levels they generate, and drops the {@code Monad} argument that {@code
 * StateT} no longer takes. Adds to {@code @GenerateFocus}'s {@code widenFields} each container a
 * 0.4.x navigator stepped into, replaces {@code Void} with {@code Unit} as a success's value type,
 * and marks the other nulls 0.5.0 refuses. The recipes match the 0.4.x signatures, so run them from
 * this module's 0.5.0 release or later before the project moves to 0.5.0.
 *
 * <ul>
 *   <li>{@code org.higherkindedj.openrewrite.MigrateDeprecationsTo0_5_0} - Runs all 0.5.0
 *       deprecation migrations
 *   <li>{@code org.higherkindedj.openrewrite.RenameStateTKindNarrowK} - {@code StateTKind.narrowK}
 *       to {@code StateTKind.narrow}
 *   <li>{@code org.higherkindedj.openrewrite.RenameKindValidatorNarrowWithPattern} - {@code
 *       KindValidator.narrowWithPattern} to {@code KindValidator.narrowHolder}
 *   <li>{@code org.higherkindedj.openrewrite.SwapTryFoldToFoldFailureFirstRecipe} - {@code
 *       Try.fold} and {@code TryPath.fold} to {@code foldFailureFirst}, swapping the arguments,
 *       where {@code fold} takes the success function first; the failure-first {@code fold} of
 *       0.6.0 is left alone
 *   <li>{@code org.higherkindedj.openrewrite.RemovePathConfig} - Removes {@code @PathConfig}, which
 *       has no effect
 *   <li>{@code org.higherkindedj.openrewrite.ReplaceDeprecatedPathSourceCapabilitiesRecipe} -
 *       {@code EFFECTFUL} to {@code CHAINABLE} and {@code ACCUMULATING} to {@code RECOVERABLE}
 *   <li>{@code org.higherkindedj.openrewrite.RemoveStateTMonadArgument} - Drops the {@code Monad}
 *       argument from {@code StateT} construction and {@code StateT.mapT}
 *   <li>{@code org.higherkindedj.openrewrite.AddWidenFieldsForNavigatedContainersRecipe} - Adds to
 *       {@code widenFields} each {@code Map} or third-party collection of {@code @GenerateFocus}
 *       records that a 0.4.x navigator stepped into, marking one whose elements have a field named
 *       like a path method
 *   <li>{@code org.higherkindedj.openrewrite.ReplaceVoidSuccessWithUnitRecipe} - {@code Void} to
 *       {@code Unit} as a success's value type, and each {@code null} it can tie to that value to
 *       {@code Unit.INSTANCE}
 *   <li>{@code org.higherkindedj.openrewrite.DetectNullSuccessValuesRecipe} - Marks the null
 *       successes it finds that 0.5.0 refuses, and each type that holds {@code Void} as its value
 *   <li>{@code org.higherkindedj.openrewrite.DetectPossibleNullSuccessValuesRecipe} - Marks each
 *       value that may reach a success as null, where no {@code null} is written
 *   <li>{@code org.higherkindedj.openrewrite.DetectNullErrorValuesRecipe} - Marks the null errors
 *       it finds that 0.5.0 refuses, and each type that holds {@code Void} as its error
 * </ul>
 *
 * <h2>0.6.0 Deprecation Migration</h2>
 *
 * <p>Rewrites usages of APIs deprecated in 0.5.0 for removal in 0.6.0 to their replacements. The
 * recipes match the deprecated signatures, so run them from this module's 0.5.x release before the
 * project moves to 0.6.0.
 *
 * <ul>
 *   <li>{@code org.higherkindedj.openrewrite.MigrateDeprecationsTo0_6_0} - Runs all 0.6.0
 *       deprecation migrations
 *   <li>{@code org.higherkindedj.openrewrite.ReplaceUntypedPathShortcutsRecipe} - A Focus path's
 *       untyped shortcuts, such as {@code each()} and {@code some()}, to their typed forms, such as
 *       {@code each(EachInstances.listEach())} and {@code some(FocusPaths.optionalSome())}
 * </ul>
 *
 * <h2>0.6.0 Path Family</h2>
 *
 * <p>Adds the Path family that 0.6.0's capability interfaces take as their first type parameter to
 * code that names one. Run it from this module's 0.6.0 release, before or after the project moves
 * to 0.6.0.
 *
 * <ul>
 *   <li>{@code org.higherkindedj.openrewrite.AddPathFamily} - Runs the recipe below
 *   <li>{@code org.higherkindedj.openrewrite.AddPathFamilyToCapabilityTypesRecipe} - {@code
 *       Chainable<A>} to {@code Chainable<?, A>}, and likewise {@code Combinable}, {@code
 *       Effectful}, {@code Recoverable} and {@code Accumulating}
 * </ul>
 *
 * <h2>0.7.0 Deprecation Migration</h2>
 *
 * <p>Rewrites usages of APIs deprecated in 0.6.0 for removal in 0.7.0 to their replacements. The
 * recipes match the deprecated signatures, so run them from this module's 0.6.x release while the
 * project is on 0.6.x.
 *
 * <ul>
 *   <li>{@code org.higherkindedj.openrewrite.MigrateDeprecationsTo0_7_0} - Runs all 0.7.0
 *       deprecation migrations
 *   <li>{@code org.higherkindedj.openrewrite.ReplaceParCollectWithToListRecipe} - {@code
 *       VStreamPar.parCollect}, {@code VStreamPath.parCollect} and {@code
 *       PathOps.parCollectVStream} to {@code toList()} on the stream
 *   <li>{@code org.higherkindedj.openrewrite.RenameTryFoldFailureFirst} - {@code
 *       Try.foldFailureFirst} and {@code TryPath.foldFailureFirst} to {@code fold}, which takes the
 *       same two functions in the same order, in a file whose {@code foldFailureFirst} is
 *       deprecated, as it is from 0.6.0
 *   <li>{@code org.higherkindedj.openrewrite.FindDeprecatedFoldFailureFirstRecipe} - Marks each
 *       call of, and method reference to, a deprecated {@code foldFailureFirst}: the rename's
 *       precondition
 *   <li>{@code org.higherkindedj.openrewrite.ReplaceNaturalTransformationWithNatural} - The effect
 *       package's {@code NaturalTransformation} to {@code Natural}, which it extends, and {@code
 *       FreePath.foldMapWith} and {@code FreeApPath.foldMapWith} to {@code foldMap} and {@code
 *       foldMapKind}
 *   <li>{@code org.higherkindedj.openrewrite.RenameWriterPathListenToTell} - {@code
 *       WriterPath.listen(log)} to {@code tell(log)}, which appends the same log
 *   <li>{@code org.higherkindedj.openrewrite.MoveHttpHeaderCarrierToHttpPackage} - The Spring
 *       integration's {@code web.returnvalue.HttpHeaderCarrier} to {@code http.HttpHeaderCarrier},
 *       which it extends
 *   <li>{@code org.higherkindedj.openrewrite.RemovePathSourceMonadArgumentRecipe} - A {@code
 *       RECOVERABLE @PathSource} Path's {@code of(kind, monad, monadError)} and {@code pure(value,
 *       monad, monadError)} to {@code of(kind, monadError)} and {@code pure(value, monadError)},
 *       where the call passes one instance twice
 *   <li>{@code org.higherkindedj.openrewrite.WrapScopeJoinerInStructuredJoinersRecipe} - {@code
 *       scopeJoiner.joiner()} to {@code StructuredJoiners.of(scopeJoiner)}, where {@code joiner()}
 *       gives the JDK's {@code StructuredTaskScope.Joiner}
 * </ul>
 *
 * <h2>0.8.0 Deprecation Migration</h2>
 *
 * <p>Rewrites usages of APIs deprecated in 0.7.0 for removal in 0.8.0 to their replacements. The
 * recipes match the deprecated signatures, so run them while the project is on 0.7.x.
 *
 * <ul>
 *   <li>{@code org.higherkindedj.openrewrite.MigrateDeprecationsTo0_8_0} - Runs all 0.8.0
 *       deprecation migrations
 *   <li>{@code org.higherkindedj.openrewrite.RenameVTaskContextRunToRunSafe} - {@code
 *       VTaskContext.run()} to {@code runSafe()}, which does the same
 * </ul>
 *
 * <h2>Usage</h2>
 *
 * <pre>{@code
 * plugins {
 *     id("org.openrewrite.rewrite") version "7.39.0"
 * }
 *
 * dependencies {
 *     // 0.3.0 or later; the recipes remain available in newer releases.
 *     rewrite("io.github.higher-kinded-j:hkj-openrewrite:0.3.0")
 * }
 *
 * rewrite {
 *     activeRecipe("org.higherkindedj.openrewrite.AddArityBounds")
 * }
 * }</pre>
 *
 * <p>Then run:
 *
 * <pre>{@code
 * ./gradlew rewriteRun
 * }</pre>
 */
package org.higherkindedj.openrewrite;
