// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.checker;

import java.util.Collection;
import java.util.List;
import java.util.Locale;

/**
 * Centralised error message formatting for the HKJ checker.
 *
 * <p>This class provides consistent error messages across all check sites. Messages follow the
 * pattern: describe what was expected, what was received, and how to fix it.
 */
public final class DiagnosticMessages {

  private DiagnosticMessages() {}

  /** Base URL for the published Higher-Kinded-J documentation. */
  static final String DOCS_BASE = "https://higher-kinded-j.github.io/latest/";

  /**
   * Appends a documentation pointer to a diagnostic message.
   *
   * <p>A link names a heading fragment only where the page pins that heading with an explicit
   * {@code {#id}}, which rewording the heading leaves alone; the page marks each such heading with
   * a "keep its id" comment, and {@code BookCheckerLinksTest} in hkj-examples holds every link to a
   * pinned id. mdBook generates the other anchors from heading text, so a link to one would rot.
   *
   * @param message the diagnostic message to extend
   * @param relativePath the documentation path relative to {@link #DOCS_BASE} (e.g.
   *     "effect/compiler_errors.html")
   * @return the message with a trailing " See: &lt;url&gt;" pointer
   */
  static String withDocLink(String message, String relativePath) {
    return message + " See: " + DOCS_BASE + relativePath;
  }

  /**
   * Formats the note for the parts of the compiler argument that the checker ignored.
   *
   * @param unknownIds the ids the argument names that no check has
   * @param ignored the directives nothing was read from, as written
   * @param knownIds the id of every check
   * @return the note, naming whichever of the two lists is not empty
   */
  public static String argumentIgnored(
      Collection<String> unknownIds, List<String> ignored, Collection<String> knownIds) {
    StringBuilder body = new StringBuilder("HKJChecker ignored part of its argument.");
    if (!unknownIds.isEmpty()) {
      body.append(" No check is called ")
          .append(String.join(", ", unknownIds))
          .append(". The checks are: ")
          .append(String.join(", ", knownIds))
          .append('.');
    }
    if (!ignored.isEmpty()) {
      body.append(" Not read: ")
          .append(String.join(" ", ignored))
          .append(". It reads disable=<id>[,<id>...], severity=error|warn")
          .append(" and severity:<id>=error|warn.");
    }
    return withDocLink(body.toString(), "tooling/compile_checks.html");
  }

  /**
   * What the received Path has as a conversion into the expected Path type, named by {@link
   * PathTypeRegistry#conversionMethodName(String)}. It decides how a Path type mismatch note writes
   * the call.
   */
  public enum Conversion {
    /** The received Path has no conversion into the expected type. */
    NONE,
    /** One overload of the conversion takes no arguments, so the note writes {@code toX()}. */
    NO_ARGUMENTS,
    /** Every overload of the conversion takes an argument, so the note writes {@code toX(...)}. */
    NEEDS_ARGUMENTS
  }

  /**
   * Formats a Path type mismatch error message.
   *
   * <p>The note names the conversion into the expected type only when the received Path has it,
   * with empty parentheses only when an overload takes no arguments; otherwise it ends as the
   * run-time mismatch message does, pointing to the conversion methods and the Path factories in
   * general.
   *
   * @param methodName the method where the mismatch was detected (e.g., "via", "zipWith")
   * @param expectedType the simple name of the expected Path type (e.g., "MaybePath")
   * @param actualType the simple name of the actual Path type (e.g., "IOPath")
   * @param conversion what the actual Path type has as a conversion into the expected one
   * @return a formatted error message
   */
  public static String pathTypeMismatch(
      String methodName, String expectedType, String actualType, Conversion conversion) {
    String base =
        String.format(
                Locale.ROOT,
                "Path type mismatch in %s(): expected %s but received %s. ",
                methodName,
                expectedType,
                actualType)
            + "Each Path type can only chain with the same type.";

    String body =
        switch (conversion) {
          case NO_ARGUMENTS -> base + conversionHint(expectedType, "()");
          case NEEDS_ARGUMENTS -> base + conversionHint(expectedType, "(...)");
          case NONE ->
              base
                  + " Use conversion methods (toEitherPath, toMaybePath, etc.) or a Path factory to"
                  + " change types.";
        };
    return withDocLink(
        body, "effect/compiler_errors.html#2-a-step-that-returns-the-wrong-kind-of-path");
  }

  private static String conversionHint(String expectedType, String arguments) {
    return " Use conversion methods like "
        + PathTypeRegistry.conversionMethodName(expectedType)
        + arguments
        + " to convert.";
  }

  /**
   * Formats the companion diagnostic for a transformer monad constructed with no arguments.
   *
   * <p>Every transformer monad needs the outer {@code Monad<F>} instance (and {@code WriterTMonad}
   * additionally a {@code Monoid<W>}); the constructor cannot infer it. Emitted alongside javac's
   * own "constructor cannot be applied to given types" error.
   *
   * @param simpleName the transformer monad class simple name (e.g. "EitherTMonad")
   * @return a formatted error message
   */
  public static String transformerMissingMonad(String simpleName) {
    boolean writerT = "WriterTMonad".equals(simpleName);
    String example =
        writerT
            ? "new WriterTMonad<>(someOuterMonad, outputMonoid)"
            : String.format(Locale.ROOT, "new %s<>(someOuterMonad)", simpleName);
    String body =
        String.format(
                Locale.ROOT, "%s needs the outer Monad<F> instance, e.g. %s. ", simpleName, example)
            + "Every transformer wraps an outer effect and cannot infer it"
            + (writerT ? "; WriterTMonad also needs a Monoid<W> for the accumulated output." : ".");
    return withDocLink(body, "transformers/common_errors.html");
  }

  /**
   * Formats the companion diagnostic for a {@code switch} over {@code Free} that omits the {@code
   * HandleError} and/or {@code Ap} variants.
   *
   * <p>{@code Free} is a sealed type with variants {@code Pure}, {@code Suspend}, {@code
   * FlatMapped}, {@code HandleError} and {@code Ap}. An interpreter that pattern-matches the older
   * three but not the error-handling/applicative variants is no longer exhaustive once those are
   * used. (No documentation link: this consolidates the {@code AddHandleErrorCaseRecipe}
   * OpenRewrite diagnosis, which has no companion doc chapter.)
   *
   * @param missingHandleError whether the {@code HandleError} case is absent
   * @param missingAp whether the {@code Ap} case is absent
   * @return a formatted error message
   */
  public static String freeSwitchMissingCases(boolean missingHandleError, boolean missingAp) {
    String missing =
        (missingHandleError && missingAp)
            ? "Free.HandleError and Free.Ap cases"
            : missingHandleError ? "Free.HandleError case" : "Free.Ap case";
    return String.format(
            Locale.ROOT,
            "This switch over Free is missing the %s. Free has variants Pure, Suspend, FlatMapped, ",
            missing)
        + "HandleError (error recovery) and Ap (applicative); an interpreter must handle them all.";
  }

  /**
   * Formats the diagnostic for a deferred effect built then discarded as a bare statement.
   *
   * <p>A {@code Deferred} path ({@code IOPath}, {@code VTaskPath}, {@code LazyPath}, {@code
   * FreePath} and the rest of that capability's permits clause) or a {@code VTask} describes work
   * that waits until it is run. A bare statement that drops the effect compiles silently without
   * this check.
   *
   * <p>Eager paths are outside the rule. {@code MaybePath} and friends hold a value that already
   * exists, so discarding one drops a result rather than skipping work, and this wording would not
   * describe what happened.
   *
   * @param typeName the discarded effect's simple type name (e.g. "IOPath")
   * @return a formatted error message
   */
  public static String discardedEffect(String typeName) {
    String body =
        String.format(
            Locale.ROOT,
            "This %s is built but never used: it describes work that has not run. "
                + "Return it, pass it on, or run it (e.g. unsafeRun() or runSafe(), run() on a "
                + "VTask, or an interpreter). As a bare statement it is a silent no-op.",
            typeName);
    return withDocLink(body, "effect/capabilities.html#discarded-effect");
  }

  /**
   * Formats the diagnostic for a deferred effect built inside a void-returning callback or method
   * reference and dropped when the callback returns.
   *
   * <p>A {@code Deferred} path or {@code VTask} produced by an expression-bodied lambda or method
   * reference whose target functional interface method returns {@code void} (such as {@code
   * Consumer.accept} or {@code Runnable.run}) is never returned to a caller and never runs.
   *
   * @param typeName the discarded effect's simple type name (e.g. "VTask")
   * @param targetMethod the target functional interface and method name (e.g. "Consumer.accept")
   * @return a formatted error message
   */
  public static String discardedEffectInVoidCallback(String typeName, String targetMethod) {
    String body =
        String.format(
            Locale.ROOT,
            "This %s is built but never used: it describes work that has not run. "
                + "%s returns nothing, so the %s is dropped. "
                + "Run it where it is built (e.g. unsafeRun() or runSafe(), run() on a "
                + "VTask, or an interpreter), or build one from them all and run that.",
            typeName,
            targetMethod,
            typeName);
    return withDocLink(body, "effect/capabilities.html#discarded-effect");
  }

  /**
   * Formats the note for a step whose error shares a supertype with a chain typed too narrowly: the
   * fix is to type the chain on the supertype where it is typed.
   *
   * @param methodName the chain method (e.g. "via")
   * @param chainE the chain's error type, simple name
   * @param stepE the step's error type, simple name
   * @param supertype the most specific supertype of both, simple name
   * @param witness what to write where the chain is typed (e.g. {@code .<OrderError>mapError(...)})
   * @return a formatted message
   */
  public static String errorTypeNarrowChain(
      String methodName, String chainE, String stepE, String supertype, String witness) {
    String body =
        String.format(
            Locale.ROOT,
            "Error type mismatch in %s(): the chain is typed on %s, and this step fails with %s. "
                + "Type the chain on %s where it is typed: write %s.",
            methodName,
            chainE,
            stepE,
            supertype,
            witness);
    return withDocLink(body, "effect/compiler_errors.html#a-chain-typed-on-one-variant");
  }

  /**
   * Formats the note for a step typed on a catch-all such as {@code Object}, because nothing gave
   * its own chain an error type: the fix is to type it on the chain's error where it starts.
   *
   * @param methodName the chain method (e.g. "via")
   * @param stepE the step's error type, simple name
   * @param chainE the chain's error type, simple name
   * @param witness what to write where the step's chain starts (e.g. {@code Path.<OrderError,
   *     Order>right(...)}), or {@code null} when the start cannot be named
   * @return a formatted message
   */
  public static String errorTypeUntypedStep(
      String methodName, String stepE, String chainE, String witness) {
    String body =
        String.format(
            Locale.ROOT,
            "Error type mismatch in %s(): this step is typed on %s, because nothing gave its "
                + "chain an error type. Type it on %s where it starts%s.",
            methodName,
            stepE,
            chainE,
            witness == null ? "" : ": write " + witness);
    return withDocLink(
        body, "effect/compiler_errors.html#5-a-step-that-fails-with-another-error-type");
  }

  /**
   * Formats the note for a step whose error type is unrelated to the chain's: the fix is to map the
   * step's error into the chain's.
   *
   * @param methodName the chain method (e.g. "via")
   * @param stepE the step's error type, simple name
   * @param chainE the chain's error type, simple name
   * @param mapping the method that maps the step's error (e.g. ".mapError(...)")
   * @return a formatted message
   */
  public static String errorTypeUnrelatedStep(
      String methodName, String stepE, String chainE, String mapping) {
    String body =
        String.format(
            Locale.ROOT,
            "Error type mismatch in %s(): this step fails with %s, which does not extend %s. "
                + "Map it into the chain's error type inside the step, with %s.",
            methodName,
            stepE,
            chainE,
            mapping);
    return withDocLink(
        body, "effect/compiler_errors.html#5-a-step-that-fails-with-another-error-type");
  }

  /**
   * Formats the companion diagnostic for {@code value()} called on a bare {@code Kind}.
   *
   * <p>{@code org.higherkindedj.hkt.Kind} is an empty marker interface; {@code value()} lives on
   * the concrete transformer ({@code EitherT}/{@code OptionalT}/{@code MaybeT}), while {@code
   * ReaderT} and {@code WriterT} expose {@code run()} and {@code StateT} exposes {@code
   * runStateT(state)}. Emitted alongside javac's own "cannot find symbol" error.
   *
   * @return a formatted error message
   */
  public static String kindValueNarrow() {
    String body =
        "value() is defined on the concrete transformer (EitherT/OptionalT/MaybeT), not on Kind; "
            + "ReaderT and WriterT expose run(), and StateT runStateT(state). Narrow first, e.g. "
            + "EITHER_T.narrow(kind).value(), or declare the variable as the concrete transformer "
            + "type.";
    return withDocLink(body, "transformers/common_errors.html");
  }

  /**
   * Formats the companion diagnostic for a higher-kinded witness that does not satisfy {@code
   * WitnessArity}.
   *
   * <p>{@code Kind}/{@code Kind2}/{@code Monad}/{@code Functor}/{@code Applicative} all require
   * their witness to be {@code WitnessArity}-bounded. Emitted alongside javac's own "type argument
   * … is not within bounds" error.
   *
   * @param typeVariable whether the offending witness is an (unbounded) type parameter rather than
   *     a concrete class
   * @param witnessName the witness type's name
   * @return a formatted error message
   */
  public static String witnessArity(boolean typeVariable, String witnessName) {
    String body =
        typeVariable
            ? String.format(
                Locale.ROOT,
                "Type parameter %s is used as a higher-kinded witness but is not "
                    + "WitnessArity-bounded. Bound it: <%s extends WitnessArity<TypeArity.Unary>> "
                    + "(use TypeArity.Binary for Kind2).",
                witnessName,
                witnessName)
            : String.format(
                Locale.ROOT,
                "%s is used as a higher-kinded witness but does not implement WitnessArity. Add "
                    + "'implements WitnessArity<TypeArity.Unary>' (use TypeArity.Binary for Kind2).",
                witnessName);
    return body;
  }

  /**
   * Formats the advisory diagnostic for a raw {@code Kind}/{@code Kind2} used as a type.
   *
   * <p>A raw {@code Kind} drops its witness type argument, which is the one compile-silent route to
   * a wrong-witness {@code narrow()} and a runtime {@code KindUnwrapException}. javac accepts the
   * raw use, so this is the sole signal.
   *
   * @param kindName the raw type's simple name ({@code Kind} or {@code Kind2})
   * @return a formatted advisory message
   */
  public static String rawKind(String kindName) {
    return String.format(
        Locale.ROOT,
        "Raw %s drops its witness type argument — the one way to reach a wrong-witness narrow() "
            + "that compiles but throws KindUnwrapException at runtime. Parameterise it: "
            + "%s<XKind.Witness, A> (use %s<XKind.Witness, E, A> for Kind2).",
        kindName,
        kindName,
        kindName);
  }

  /**
   * Formats the companion diagnostic for {@code via}/{@code flatMap}/{@code then} given a function
   * that returns a plain value instead of a {@code Chainable} ({@code effect/compiler_errors.md}
   * section 3).
   *
   * <p>{@code via} is the Path equivalent of {@code flatMap}: the function must return a Path. A
   * function returning a plain {@code B} should be passed to {@code map} instead. Emitted alongside
   * javac's own "method … cannot be applied" error.
   *
   * @param methodName the chain method (e.g. "via")
   * @param returnTypeName the (non-Path) return type's simple name
   * @return a formatted error message
   */
  public static String viaNonPath(String methodName, String returnTypeName) {
    String body =
        String.format(
            Locale.ROOT,
            "%s() needs a function that returns a Path, but this one returns %s. For a plain "
                + "transformation use map() instead; use %s() only when the function itself "
                + "returns a Path.",
            methodName,
            returnTypeName,
            methodName);
    return withDocLink(
        body, "effect/compiler_errors.html#3-method-via-is-not-applicable-for-the-arguments");
  }

  /**
   * Formats the diagnostic for {@code map} given a function that returns the same Path type,
   * silently nesting the effect.
   *
   * <p>{@code map} is the functor map ({@code A -> B}); a function returning a {@code Path} makes
   * {@code B} itself a {@code Path}, so the result is {@code Path<Path<…>>}. This compiles — there
   * is no javac error — so without this check the nesting is silent. The user almost always meant
   * {@code via} ({@code flatMap}).
   *
   * @param pathType the (nested) Path type's simple name
   * @return a formatted message
   */
  public static String mapNestsEffect(String pathType) {
    String body =
        String.format(
            Locale.ROOT,
            "map() here nests the effect: the function returns %s, so the result is one %s "
                + "inside another. "
                + "map() is for plain A->B transformations; to chain a Path-returning function use "
                + "via() (the Path flatMap) instead.",
            pathType,
            pathType);
    return withDocLink(body, "effect/compiler_errors.html#map-nests-effect");
  }

  /**
   * Formats the advisory nudge for direct raw {@code Free} construction.
   *
   * <p>This is valid code, not an error — the nudge points at the more ergonomic, type-safe {@code
   * FreePath} fluent API / generated {@code *Ops} smart constructors. Consolidates the {@code
   * ConvertRawFreeToFreePathRecipe} OpenRewrite recipe.
   *
   * @param method the invoked {@code Free} factory ("liftF" or "suspend")
   * @return a formatted message
   */
  public static String rawFreeConstruction(String method) {
    return String.format(
        Locale.ROOT,
        "Free.%s(...) works, but the FreePath fluent API or the generated *Ops smart "
            + "constructors are more ergonomic and type-safe for composing Free programs.",
        method);
  }

  /**
   * Formats the advisory nudge for manual {@code InjectInstances} boilerplate.
   *
   * <p>Valid code, not an error — the nudge points at {@code @ComposeEffects} and its generated
   * Support class, which removes the boilerplate and ensures correct {@code EitherF} nesting.
   * Consolidates the {@code DetectInjectBoilerplateRecipe} OpenRewrite recipe.
   *
   * @param method the invoked factory ("injectLeft"/"injectRight"/"injectRightThen")
   * @return a formatted message
   */
  public static String injectBoilerplate(String method) {
    return String.format(
        Locale.ROOT,
        "InjectInstances.%s(...) works, but @ComposeEffects with its generated Support class "
            + "removes this boilerplate and ensures correct EitherF nesting.",
        method);
  }
}
