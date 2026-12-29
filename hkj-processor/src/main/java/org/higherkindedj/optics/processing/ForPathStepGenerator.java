// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing;

import com.palantir.javapoet.ClassName;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.stream.IntStream;
import org.higherkindedj.optics.processing.internal.GeneratedNames;

/**
 * Generates {@code *PathStepsN} classes for all 11 ForPath effect types.
 *
 * <p>Each path type follows the same structural pattern as the hand-written ForPath inner classes
 * but is generated as a top-level public final class with a package-private constructor. A step
 * holds a {@code Kind} and the path type's monad, except a {@code VResultPath} step, which holds
 * the path itself and composes with its {@code via} and {@code map}, so that no {@code Kind} type
 * appears in its methods. A {@code par} step runs its paths at once on {@code VTaskPath}, through
 * {@code Par}, and on {@code VResultPath}, through {@code ForPath.parallel}; on the other path
 * types it combines them through the monad, one after the other.
 */
final class ForPathStepGenerator {

  private static final String PACKAGE = "org.higherkindedj.hkt.expression";
  private static final String[] TYPE_PARAMS = {
    "A", "B", "C", "D", "E", "F", "G", "H", "I", "J", "K", "L"
  };

  /** The highest arity the type-parameter table reaches. */
  static final int MAX_ARITY = TYPE_PARAMS.length;

  private static final String YIELD_NULL_MSG = "The yield function must not return null.";

  // Value type params for types with extra type param that would collide.
  // Either has extra E, so skip E: A, B, C, D, F, G, H, I, J, K, L, N
  // Note: M is skipped because 'm' is used as the local monad variable name in generated code,
  // which would collide with the lambda parameter derived from M.toLowerCase().
  private static final String[] EITHER_VALUE_PARAMS = {
    "A", "B", "C", "D", "F", "G", "H", "I", "J", "K", "L", "N"
  };
  // Generic has extra F, so skip F: A, B, C, D, E, G, H, I, J, K, L, M
  private static final String[] GENERIC_VALUE_PARAMS = {
    "A", "B", "C", "D", "E", "G", "H", "I", "J", "K", "L", "M"
  };

  private ForPathStepGenerator() {}

  /**
   * Returns the value type parameters for a descriptor, avoiding collision with extra type params.
   */
  private static String[] valueParams(PathTypeDescriptor desc) {
    if ("E".equals(desc.extraTypeParamName)) return EITHER_VALUE_PARAMS;
    if (desc.isGeneric || desc.isFree) return GENERIC_VALUE_PARAMS;
    return TYPE_PARAMS;
  }

  // =========================================================================
  // Descriptor for each path type
  // =========================================================================

  private record PathTypeDescriptor(
      String pathTypeName, // e.g. "MaybePath"
      String stepsPrefix, // e.g. "MaybePathSteps"
      String witnessType, // e.g. "MaybeKind.Witness"
      String monadType, // e.g. "MaybeMonad"
      String monadAccess, // e.g. "MaybeMonad.INSTANCE" or "EitherMonad.instance()"
      boolean isStaticMonad, // true if monad is static field
      String kindHelperField, // e.g. "MaybeKindHelper.MAYBE"
      String pathFactoryExpr, // e.g. "Path.maybe" -- will be combined with narrow/runKind
      boolean filterable, // true for Maybe, Optional, NonDet
      boolean hasExtraTypeParam, // true for Either (E), VResult (E), Generic (F), and Free (F)
      String extraTypeParamName, // "E" for Either/VResult, "F" for Generic/Free, null otherwise
      String extraTypeParamBound, // null for Either (unbounded), bound for Generic/Free
      boolean isGeneric, // true only for Generic (uses runKind, instance monad)
      boolean isNonDet, // true only for NonDet (uses NonDetPath.of)
      boolean isFree, // true only for Free (uses runKind, instance monad + functor)
      int currentMaxArity, // current hand-written max arity
      StepShape shape // what a step holds, and how its par runs
      ) {

    boolean holdsPath() {
      return shape == StepShape.HELD_PATH;
    }

    boolean parAtOnce() {
      return shape == StepShape.KIND_PAR_AT_ONCE;
    }
  }

  /** What a step holds, and how its {@code par} runs the paths it names. */
  private enum StepShape {
    /** Holds a {@code Kind}; {@code par} combines its paths through the monad, in order. */
    KIND,
    /** Holds a {@code Kind}; {@code par} runs its paths at once, through {@code Par}. */
    KIND_PAR_AT_ONCE,
    /** Holds the path itself; {@code par} runs its paths at once, through {@code ForPath}. */
    HELD_PATH
  }

  private static final PathTypeDescriptor[] PATH_TYPES = {
    new PathTypeDescriptor(
        "MaybePath",
        "MaybePathSteps",
        "MaybeKind.Witness",
        "MaybeMonad",
        "MaybeMonad.INSTANCE",
        true,
        "MaybeKindHelper.MAYBE",
        "Path.maybe",
        true,
        false,
        null,
        null,
        false,
        false,
        false,
        1,
        StepShape.KIND),
    new PathTypeDescriptor(
        "OptionalPath",
        "OptionalPathSteps",
        "OptionalKind.Witness",
        "OptionalMonad",
        "OptionalMonad.INSTANCE",
        true,
        "OptionalKindHelper.OPTIONAL",
        "Path.optional",
        true,
        false,
        null,
        null,
        false,
        false,
        false,
        1,
        StepShape.KIND),
    new PathTypeDescriptor(
        "EitherPath",
        "EitherPathSteps",
        "EitherKind.Witness<E>",
        "EitherMonad",
        "EitherMonad.instance()",
        false,
        "EitherKindHelper.EITHER",
        "Path.either",
        false,
        true,
        "E",
        null,
        false,
        false,
        false,
        1,
        StepShape.KIND),
    new PathTypeDescriptor(
        "TryPath",
        "TryPathSteps",
        "TryKind.Witness",
        "TryMonad",
        "TryMonad.INSTANCE",
        true,
        "TryKindHelper.TRY",
        "Path.tryPath",
        false,
        false,
        null,
        null,
        false,
        false,
        false,
        1,
        StepShape.KIND),
    new PathTypeDescriptor(
        "IOPath",
        "IOPathSteps",
        "IOKind.Witness",
        "IOMonad",
        "IOMonad.INSTANCE",
        true,
        "IOKindHelper.IO_OP",
        "Path.ioPath",
        false,
        false,
        null,
        null,
        false,
        false,
        false,
        1,
        StepShape.KIND),
    new PathTypeDescriptor(
        "VTaskPath",
        "VTaskPathSteps",
        "VTaskKind.Witness",
        "VTaskMonad",
        "VTaskMonad.INSTANCE",
        true,
        "VTaskKindHelper.VTASK",
        "Path.vtaskPath",
        false,
        false,
        null,
        null,
        false,
        false,
        false,
        1,
        StepShape.KIND_PAR_AT_ONCE),
    new PathTypeDescriptor(
        "VResultPath",
        "VResultPathSteps",
        null, // witnessType: the step holds the path, so it has no Kind
        null, // monadType
        null, // monadAccess
        false, // isStaticMonad
        null, // kindHelperField
        null, // pathFactoryExpr
        false, // filterable
        true, // hasExtraTypeParam
        "E", // extraTypeParamName
        null, // extraTypeParamBound
        false, // isGeneric
        false, // isNonDet
        false, // isFree
        1, // currentMaxArity
        StepShape.HELD_PATH),
    new PathTypeDescriptor(
        "IdPath",
        "IdPathSteps",
        "IdKind.Witness",
        "IdMonad",
        "IdMonad.instance()",
        false,
        "IdKindHelper.ID",
        "Path.idPath",
        false,
        false,
        null,
        null,
        false,
        false,
        false,
        1,
        StepShape.KIND),
    new PathTypeDescriptor(
        "NonDetPath",
        "NonDetPathSteps",
        "ListKind.Witness",
        "ListMonad",
        "ListMonad.INSTANCE",
        true,
        "ListKindHelper.LIST",
        "NonDetPath.of",
        true,
        false,
        null,
        null,
        false,
        true,
        false,
        1,
        StepShape.KIND),
    new PathTypeDescriptor(
        "FreePath",
        "FreePathSteps",
        "FreeKind.Witness<F>",
        "FreeMonad",
        null,
        false,
        "FreeKindHelper.FREE",
        "FreePath.of",
        false,
        true,
        "F",
        "F extends WitnessArity<TypeArity.Unary>",
        false,
        false,
        true,
        1,
        StepShape.KIND),
    new PathTypeDescriptor(
        "GenericPath",
        "GenericPathSteps",
        "F",
        "Monad",
        null,
        false,
        null,
        "GenericPath.of",
        false,
        true,
        "F",
        "F extends WitnessArity<TypeArity.Unary>",
        true,
        false,
        false,
        1,
        StepShape.KIND),
  };

  // =========================================================================
  // Entry point
  // =========================================================================

  static List<GeneratedNames.Source> generate(int minArity, int maxArity) {
    // Always generate from the next arity after the hand-written max, regardless of minArity.
    // Each path type has its own current max arity (e.g. Maybe=5, Optional=3, Either=3).
    return Arrays.stream(PATH_TYPES)
        .flatMap(
            desc ->
                IntStream.rangeClosed(desc.currentMaxArity + 1, maxArity)
                    .mapToObj(n -> generatePathSteps(desc, n, n == maxArity)))
        .toList();
  }

  // =========================================================================
  // Generate a single *PathStepsN class
  // =========================================================================

  private static GeneratedNames.Source generatePathSteps(
      PathTypeDescriptor desc, int n, boolean terminal) {
    String className = desc.stepsPrefix + n;

    StringBuilder sb = new StringBuilder();

    // Header
    sb.append("// Generated by hkj-processor. Do not edit.\n");
    sb.append("package ").append(PACKAGE).append(";\n\n");

    // Imports
    appendImports(sb, desc, n, terminal);

    // Class javadoc
    sb.append("/** Step ")
        .append(n)
        .append(" in a ")
        .append(desc.pathTypeName)
        .append(" comprehension. */\n");
    sb.append("@Generated\n");

    // Class declaration
    sb.append("public final class ").append(className);
    sb.append("<");
    appendClassTypeParams(sb, desc, n);
    sb.append("> {\n\n");

    if (desc.holdsPath()) {
      appendHeldPathBody(sb, desc, className, n, terminal);
      sb.append("}\n");
      return new GeneratedNames.Source(ClassName.get(PACKAGE, className), sb.toString());
    }

    // Fields
    appendFields(sb, desc, n);

    // Constructor
    appendConstructor(sb, desc, className, n);

    // from(), let(), focus() -- only if not terminal
    if (!terminal) {
      appendFromMethod(sb, desc, n);
      appendLetMethod(sb, desc, n);
      appendFocusMethod(sb, desc, n);
    }

    // when() -- only for filterable
    if (desc.filterable) {
      appendWhenMethod(sb, desc, className, n);
    }

    // match() -- only for filterable and not terminal
    if (desc.filterable && !terminal) {
      appendMatchMethod(sb, desc, n);
    }

    // par() methods
    appendParMethods(sb, desc, n, terminal);

    // traverse/sequence/flatTraverse -- only if not terminal
    if (!terminal) {
      appendTraverseMethods(sb, desc, n);
    }

    // yield spread function
    appendYieldSpread(sb, desc, n);

    // yield Function<TupleN, R>
    appendYieldTuple(sb, desc, n);

    sb.append("}\n");

    return new GeneratedNames.Source(ClassName.get(PACKAGE, className), sb.toString());
  }

  // =========================================================================
  // Imports
  // =========================================================================

  private static void appendImports(
      StringBuilder sb, PathTypeDescriptor desc, int n, boolean terminal) {
    if (desc.holdsPath()) {
      appendHeldPathImports(sb, desc, n);
      return;
    }
    sb.append("import java.util.Objects;\n");
    if (desc.filterable) {
      sb.append("import java.util.Optional;\n");
    }
    sb.append("import java.util.function.Function;\n");
    if (n == 2) {
      sb.append("import java.util.function.BiFunction;\n");
    }
    if (desc.filterable) {
      sb.append("import java.util.function.Predicate;\n");
    }

    // HKT imports
    sb.append("import org.higherkindedj.hkt.Kind;\n");
    if (desc.isGeneric || desc.isFree) {
      sb.append("import org.higherkindedj.hkt.Monad;\n");
    } else if (!terminal) {
      sb.append("import org.higherkindedj.hkt.Monad;\n");
    }
    if (desc.isFree) {
      sb.append("import org.higherkindedj.hkt.Functor;\n");
    }
    if (!terminal) {
      sb.append("import org.higherkindedj.hkt.Traverse;\n");
    }
    if (desc.isGeneric || desc.isFree) {
      sb.append("import org.higherkindedj.hkt.TypeArity;\n");
      sb.append("import org.higherkindedj.hkt.WitnessArity;\n");
    } else if (!terminal) {
      sb.append("import org.higherkindedj.hkt.TypeArity;\n");
      sb.append("import org.higherkindedj.hkt.WitnessArity;\n");
    }

    // Path effect imports
    if (desc.isFree) {
      sb.append("import org.higherkindedj.hkt.effect.FreePath;\n");
      sb.append("import org.higherkindedj.hkt.free.FreeKind;\n");
      sb.append("import org.higherkindedj.hkt.free.FreeKindHelper;\n");
      sb.append("import org.higherkindedj.hkt.free.FreeMonad;\n");
    } else if (desc.isGeneric) {
      sb.append("import org.higherkindedj.hkt.effect.GenericPath;\n");
    } else if (desc.isNonDet) {
      sb.append("import org.higherkindedj.hkt.effect.NonDetPath;\n");
    } else {
      sb.append("import org.higherkindedj.hkt.effect.").append(desc.pathTypeName).append(";\n");
      sb.append("import org.higherkindedj.hkt.effect.Path;\n");
    }

    // Monad/KindHelper imports (for non-Generic, non-Free)
    if (!desc.isGeneric && !desc.isFree) {
      appendMonadKindHelperImports(sb, desc);
    }

    // match() reads its matcher's Optional through a Maybe
    if (desc.filterable && !terminal) {
      sb.append("import org.higherkindedj.hkt.maybe.Maybe;\n");
    }

    // Function imports
    if (n >= 3) {
      sb.append("import org.higherkindedj.hkt.function.Function").append(n).append(";\n");
    }

    appendTupleImports(sb, n);

    sb.append("import org.higherkindedj.optics.annotations.Generated;\n");
    sb.append("\n");
  }

  private static void appendMonadKindHelperImports(StringBuilder sb, PathTypeDescriptor desc) {
    // Determine the witness/monad/helper packages based on the path type
    switch (desc.stepsPrefix) {
      case "MaybePathSteps" -> {
        sb.append("import org.higherkindedj.hkt.maybe.MaybeKind;\n");
        sb.append("import org.higherkindedj.hkt.maybe.MaybeKindHelper;\n");
        sb.append("import org.higherkindedj.hkt.maybe.MaybeMonad;\n");
      }
      case "OptionalPathSteps" -> {
        sb.append("import org.higherkindedj.hkt.optional.OptionalKind;\n");
        sb.append("import org.higherkindedj.hkt.optional.OptionalKindHelper;\n");
        sb.append("import org.higherkindedj.hkt.optional.OptionalMonad;\n");
      }
      case "EitherPathSteps" -> {
        sb.append("import org.higherkindedj.hkt.either.EitherKind;\n");
        sb.append("import org.higherkindedj.hkt.either.EitherKindHelper;\n");
        sb.append("import org.higherkindedj.hkt.either.EitherMonad;\n");
      }
      case "TryPathSteps" -> {
        sb.append("import org.higherkindedj.hkt.trymonad.TryKind;\n");
        sb.append("import org.higherkindedj.hkt.trymonad.TryKindHelper;\n");
        sb.append("import org.higherkindedj.hkt.trymonad.TryMonad;\n");
      }
      case "IOPathSteps" -> {
        sb.append("import org.higherkindedj.hkt.io.IOKind;\n");
        sb.append("import org.higherkindedj.hkt.io.IOKindHelper;\n");
        sb.append("import org.higherkindedj.hkt.io.IOMonad;\n");
      }
      case "VTaskPathSteps" -> {
        sb.append("import org.higherkindedj.hkt.vtask.Par;\n");
        sb.append("import org.higherkindedj.hkt.vtask.VTaskKind;\n");
        sb.append("import org.higherkindedj.hkt.vtask.VTaskKindHelper;\n");
        sb.append("import org.higherkindedj.hkt.vtask.VTaskMonad;\n");
      }
      case "IdPathSteps" -> {
        sb.append("import org.higherkindedj.hkt.id.IdKind;\n");
        sb.append("import org.higherkindedj.hkt.id.IdKindHelper;\n");
        sb.append("import org.higherkindedj.hkt.id.IdMonad;\n");
      }
      case "NonDetPathSteps" -> {
        sb.append("import org.higherkindedj.hkt.list.ListKind;\n");
        sb.append("import org.higherkindedj.hkt.list.ListKindHelper;\n");
        sb.append("import org.higherkindedj.hkt.list.ListMonad;\n");
      }
      default -> {}
    }
  }

  // =========================================================================
  // Class type parameters
  // =========================================================================

  private static void appendClassTypeParams(StringBuilder sb, PathTypeDescriptor desc, int n) {
    String[] vp = valueParams(desc);
    if (desc.isGeneric || desc.isFree) {
      sb.append("F extends WitnessArity<TypeArity.Unary>");
      for (int i = 0; i < n; i++) {
        sb.append(", ").append(vp[i]);
      }
    } else if (desc.hasExtraTypeParam) {
      // Either: E, A, B, C, ...
      sb.append(desc.extraTypeParamName);
      for (int i = 0; i < n; i++) {
        sb.append(", ").append(vp[i]);
      }
    } else {
      for (int i = 0; i < n; i++) {
        if (i > 0) sb.append(", ");
        sb.append(vp[i]);
      }
    }
  }

  /** Appends only the value type params (A, B, C, ...) for use in TupleN<> references. */
  private static void appendValueTypeParams(StringBuilder sb, PathTypeDescriptor desc, int n) {
    String[] vp = valueParams(desc);
    for (int i = 0; i < n; i++) {
      if (i > 0) sb.append(", ");
      sb.append(vp[i]);
    }
  }

  // =========================================================================
  // Fields
  // =========================================================================

  private static void appendFields(StringBuilder sb, PathTypeDescriptor desc, int n) {
    if (desc.isFree) {
      // Instance monad and functor fields for Free
      sb.append("  private final Monad<FreeKind.Witness<F>> monad;\n");
      sb.append("  private final Functor<F> functor;\n");
    } else if (desc.isGeneric) {
      // Instance monad field
      sb.append("  private final Monad<F> monad;\n");
    } else if (desc.hasExtraTypeParam) {
      // Either: no static field, uses private static method
      // Nothing here for field; monad() method added below
    } else if (desc.isStaticMonad) {
      sb.append("  private static final ")
          .append(desc.monadType)
          .append(" MONAD = ")
          .append(desc.monadAccess)
          .append(";\n");
    } else {
      // Id: static final from factory method
      sb.append("  private static final ")
          .append(desc.monadType)
          .append(" MONAD = ")
          .append(desc.monadAccess)
          .append(";\n");
    }

    sb.append("  private final Kind<")
        .append(desc.witnessType)
        .append(", Tuple")
        .append(n)
        .append("<");
    appendValueTypeParams(sb, desc, n);
    sb.append(">> computation;\n\n");

    // Either: private static monad() helper method
    if (needsLocalMonad(desc)) {
      sb.append("  private static <E> EitherMonad<E> monad() {\n");
      sb.append("    return EitherMonad.instance();\n");
      sb.append("  }\n\n");
    }
  }

  // =========================================================================
  // Constructor
  // =========================================================================

  private static void appendConstructor(
      StringBuilder sb, PathTypeDescriptor desc, String className, int n) {
    sb.append("  ").append(className).append("(");
    if (desc.isFree) {
      sb.append("Monad<FreeKind.Witness<F>> monad, Functor<F> functor, ");
    } else if (desc.isGeneric) {
      sb.append("Monad<F> monad, ");
    }
    sb.append("Kind<").append(desc.witnessType).append(", Tuple").append(n).append("<");
    appendValueTypeParams(sb, desc, n);
    sb.append(">> computation) {\n");
    if (desc.isFree) {
      sb.append("    this.monad = monad;\n");
      sb.append("    this.functor = functor;\n");
    } else if (desc.isGeneric) {
      sb.append("    this.monad = monad;\n");
    }
    sb.append("    this.computation = computation;\n");
    sb.append("  }\n\n");
  }

  // =========================================================================
  // from() method
  // =========================================================================

  private static void appendFromMethod(StringBuilder sb, PathTypeDescriptor desc, int n) {
    String[] vp = valueParams(desc);
    int next = n + 1;
    String nextType = vp[n];
    String nextClassName = desc.stepsPrefix + next;

    // Method signature
    sb.append("  public <").append(nextType).append("> ").append(nextClassName).append("<");
    appendNextClassTypeArgs(sb, desc, next);
    sb.append("> from(\n");
    sb.append("      Function<Tuple").append(n).append("<");
    appendValueTypeParams(sb, desc, n);
    sb.append(">, ").append(fromReturnPathType(desc, nextType)).append("> next) {\n");

    // Method body
    if (needsLocalMonad(desc)) {
      sb.append("    EitherMonad<E> m = monad();\n");
      appendFromBody(sb, desc, n, next, nextType, "m");
    } else if (desc.isGeneric || desc.isFree) {
      appendFromBody(sb, desc, n, next, nextType, "monad");
    } else {
      appendFromBody(sb, desc, n, next, nextType, "MONAD");
    }

    // Return
    sb.append("    return new ").append(nextClassName).append("<>(");
    appendConstructorArgs(sb, desc);
    sb.append("newComp);\n");
    sb.append("  }\n\n");
  }

  private static void appendFromBody(
      StringBuilder sb,
      PathTypeDescriptor desc,
      int n,
      int next,
      String nextType,
      String monadVar) {
    sb.append("    Kind<").append(desc.witnessType).append(", Tuple").append(next).append("<");
    appendValueTypeParams(sb, desc, next);
    sb.append(">> newComp =\n");
    sb.append("        ").append(monadVar).append(".flatMap(\n");
    sb.append("            t -> ").append(monadVar).append(".map(\n");
    sb.append("                ").append(nextType.toLowerCase(Locale.ROOT)).append(" -> Tuple.of(");
    for (int i = 0; i < n; i++) {
      sb.append("t._").append(i + 1).append("(), ");
    }
    sb.append(nextType.toLowerCase(Locale.ROOT)).append("),\n");

    // The widen/runKind expression
    sb.append("                ");
    if (desc.isGeneric || desc.isFree) {
      sb.append("next.apply(t).runKind()");
    } else if (needsLocalMonad(desc)) {
      sb.append("ForPath.eitherStep(next.apply(t))");
    } else {
      sb.append(desc.kindHelperField).append(".widen(next.apply(t).run())");
    }
    sb.append("),\n");
    sb.append("            computation);\n");
  }

  // =========================================================================
  // let() method
  // =========================================================================

  private static void appendLetMethod(StringBuilder sb, PathTypeDescriptor desc, int n) {
    String[] vp = valueParams(desc);
    int next = n + 1;
    String nextType = vp[n];
    String nextClassName = desc.stepsPrefix + next;

    // Method signature
    sb.append("  public <").append(nextType).append("> ").append(nextClassName).append("<");
    appendNextClassTypeArgs(sb, desc, next);
    sb.append("> let(\n");
    sb.append("      Function<Tuple").append(n).append("<");
    appendValueTypeParams(sb, desc, n);
    sb.append(">, ").append(nextType).append("> f) {\n");

    // Method body
    String m = monadVar(desc, sb);
    sb.append("    Kind<").append(desc.witnessType).append(", Tuple").append(next).append("<");
    appendValueTypeParams(sb, desc, next);
    sb.append(">> newComp =\n");
    sb.append("        ").append(m).append(".map(\n");
    sb.append("            t -> Tuple.of(");
    for (int i = 0; i < n; i++) {
      sb.append("t._").append(i + 1).append("(), ");
    }
    sb.append("f.apply(t)),\n");
    sb.append("            computation);\n");

    // Return
    sb.append("    return new ").append(nextClassName).append("<>(");
    appendConstructorArgs(sb, desc);
    sb.append("newComp);\n");
    sb.append("  }\n\n");
  }

  // =========================================================================
  // focus() method (non-terminal only)
  // =========================================================================

  private static void appendFocusMethod(StringBuilder sb, PathTypeDescriptor desc, int n) {
    String[] vp = valueParams(desc);
    int next = n + 1;
    String nextType = vp[n];
    String nextClassName = desc.stepsPrefix + next;

    // Method signature
    sb.append("  public <").append(nextType).append("> ").append(nextClassName).append("<");
    appendNextClassTypeArgs(sb, desc, next);
    sb.append("> focus(\n");
    sb.append("      Function<Tuple").append(n).append("<");
    appendValueTypeParams(sb, desc, n);
    sb.append(">, ").append(nextType).append("> extractor) {\n");
    sb.append("    Objects.requireNonNull(extractor, \"extractor must not be null\");\n");
    sb.append("    return let(extractor);\n");
    sb.append("  }\n\n");
  }

  // =========================================================================
  // when() method (filterable only)
  // =========================================================================

  private static void appendWhenMethod(
      StringBuilder sb, PathTypeDescriptor desc, String className, int n) {
    sb.append("  public ").append(className).append("<");
    appendClassTypeParams(sb, desc, n);
    sb.append("> when(\n");
    sb.append("      Predicate<Tuple").append(n).append("<");
    appendValueTypeParams(sb, desc, n);
    sb.append(">> predicate) {\n");

    String m = monadVar(desc, sb);
    sb.append("    Kind<").append(desc.witnessType).append(", Tuple").append(n).append("<");
    appendValueTypeParams(sb, desc, n);
    sb.append(">> newComp =\n");
    sb.append("        ").append(m).append(".flatMap(\n");
    sb.append("            t -> predicate.test(t) ? ")
        .append(m)
        .append(".of(t) : ")
        .append(m)
        .append(".zero(),\n");
    sb.append("            computation);\n");
    sb.append("    return new ").append(className).append("<>(");
    appendConstructorArgs(sb, desc);
    sb.append("newComp);\n");
    sb.append("  }\n\n");
  }

  // =========================================================================
  // match() method (filterable + non-terminal)
  // =========================================================================

  private static void appendMatchMethod(StringBuilder sb, PathTypeDescriptor desc, int n) {
    String[] vp = valueParams(desc);
    int next = n + 1;
    String nextType = vp[n];
    String nextClassName = desc.stepsPrefix + next;

    sb.append("  public <").append(nextType).append("> ").append(nextClassName).append("<");
    appendNextClassTypeArgs(sb, desc, next);
    sb.append("> match(\n");
    sb.append("      Function<Tuple").append(n).append("<");
    appendValueTypeParams(sb, desc, n);
    sb.append(">, Optional<").append(nextType).append(">> matcher) {\n");
    sb.append("    Objects.requireNonNull(matcher, \"matcher must not be null\");\n");

    String m = monadVar(desc, sb);
    sb.append("    Kind<").append(desc.witnessType).append(", Tuple").append(next).append("<");
    appendValueTypeParams(sb, desc, next);
    sb.append(">> newComp =\n");
    sb.append("        ").append(m).append(".flatMap(\n");
    sb.append("            t ->\n");
    sb.append("                Maybe.fromOptional(matcher.apply(t))\n");
    sb.append("                    .fold(")
        .append(m)
        .append("::zero, ")
        .append(nextType.toLowerCase(Locale.ROOT))
        .append(" -> ")
        .append(m)
        .append(".of(Tuple.of(");
    for (int i = 0; i < n; i++) {
      sb.append("t._").append(i + 1).append("(), ");
    }
    sb.append(nextType.toLowerCase(Locale.ROOT)).append("))),\n");
    sb.append("            this.computation);\n");

    sb.append("    return new ").append(nextClassName).append("<>(");
    appendConstructorArgs(sb, desc);
    sb.append("newComp);\n");
    sb.append("  }\n\n");
  }

  // =========================================================================
  // par() methods
  // =========================================================================

  /**
   * Generates par() methods on a path step class. For step N, generates par() with K parallel
   * bindings where N + K <= MAX_ARITY. K ranges from 2 to 4.
   */
  private static void appendParMethods(
      StringBuilder sb, PathTypeDescriptor desc, int n, boolean terminal) {
    // par() requires at least N+2 target arity, so skip if we'd exceed MAX_ARITY
    for (int k = 2; k <= 4; k++) {
      int targetArity = n + k;
      if (targetArity > MAX_ARITY) break;
      appendParMethod(sb, desc, n, k, targetArity);
    }
  }

  /**
   * Generates a single par() method that adds k parallel bindings to step n, producing step
   * targetArity.
   */
  private static void appendParMethod(
      StringBuilder sb, PathTypeDescriptor desc, int n, int k, int targetArity) {
    String[] vp = valueParams(desc);
    String targetClassName = desc.stepsPrefix + targetArity;

    // New type parameters for the parallel bindings
    String[] newTypes = new String[k];
    for (int i = 0; i < k; i++) {
      newTypes[i] = vp[n + i];
    }

    // Method signature
    sb.append("  public <");
    for (int i = 0; i < k; i++) {
      if (i > 0) sb.append(", ");
      sb.append(newTypes[i]);
    }
    sb.append("> ").append(targetClassName).append("<");
    // Type args for target class
    if (desc.isGeneric || desc.isFree) {
      sb.append("F");
      for (int i = 0; i < targetArity; i++) {
        sb.append(", ").append(vp[i]);
      }
    } else if (desc.hasExtraTypeParam) {
      sb.append(desc.extraTypeParamName);
      for (int i = 0; i < targetArity; i++) {
        sb.append(", ").append(vp[i]);
      }
    } else {
      for (int i = 0; i < targetArity; i++) {
        if (i > 0) sb.append(", ");
        sb.append(vp[i]);
      }
    }
    sb.append("> par(\n");

    // Parameters: Function<TupleN<...>, PathType<NewTypeI>> fI
    for (int i = 0; i < k; i++) {
      sb.append("      Function<Tuple").append(n).append("<");
      appendValueTypeParams(sb, desc, n);
      sb.append(">, ");
      sb.append(fromReturnPathType(desc, newTypes[i]));
      sb.append("> f").append(i + 1);
      if (i < k - 1) sb.append(",\n");
    }
    sb.append(") {\n");

    // Body: flatMap over current computation, then mapK to combine parallel results
    String m = monadRef(desc);
    if (needsLocalMonad(desc)) {
      sb.append("    EitherMonad<E> m = monad();\n");
    }

    sb.append("    Kind<")
        .append(desc.witnessType)
        .append(", Tuple")
        .append(targetArity)
        .append("<");
    appendValueTypeParams(sb, desc, targetArity);
    sb.append(">> next =\n");
    sb.append("        ").append(m).append(".flatMap(\n");
    if (desc.parAtOnce()) {
      sb.append("            t -> ")
          .append(desc.kindHelperField)
          .append(".widen(Par.map")
          .append(k)
          .append("(\n");
    } else {
      sb.append("            t -> ").append(m).append(".map").append(k).append("(\n");
    }

    // map arguments: widen(fI.apply(t).run())
    for (int i = 0; i < k; i++) {
      sb.append("                ");
      if (desc.isGeneric || desc.isFree) {
        sb.append("f").append(i + 1).append(".apply(t).runKind()");
      } else if (needsLocalMonad(desc)) {
        sb.append("ForPath.eitherStep(f").append(i + 1).append(".apply(t))");
      } else if (desc.parAtOnce()) {
        sb.append("f").append(i + 1).append(".apply(t).run()");
      } else {
        sb.append(desc.kindHelperField).append(".widen(f").append(i + 1).append(".apply(t).run())");
      }
      sb.append(",\n");
    }

    // combiner: (r1, r2, ...) -> Tuple.of(t._1(), ..., t._N(), r1, r2, ...)
    sb.append("                (");
    for (int i = 0; i < k; i++) {
      if (i > 0) sb.append(", ");
      sb.append("r").append(i + 1);
    }
    sb.append(") -> Tuple.of(");
    for (int i = 0; i < n; i++) {
      sb.append("t._").append(i + 1).append("(), ");
    }
    for (int i = 0; i < k; i++) {
      if (i > 0) sb.append(", ");
      sb.append("r").append(i + 1);
    }
    sb.append(desc.parAtOnce() ? "))),\n" : ")),\n");
    sb.append("            this.computation);\n");

    // Return
    sb.append("    return new ").append(targetClassName).append("<>(");
    appendConstructorArgs(sb, desc);
    sb.append("next);\n");
    sb.append("  }\n\n");
  }

  // =========================================================================
  // traverse/sequence/flatTraverse methods (non-terminal only)
  // =========================================================================

  /**
   * Generates traverse(), sequence(), and flatTraverse() methods on a ForPath step class. Uses TT,
   * TC, TR as type parameter names to avoid collision with class-level value type params.
   */
  private static void appendTraverseMethods(StringBuilder sb, PathTypeDescriptor desc, int n) {
    String[] vp = valueParams(desc);
    int next = n + 1;
    String nextClassName = desc.stepsPrefix + next;

    // traverse()
    sb.append("  public <TT extends WitnessArity<TypeArity.Unary>, TC, TR> ")
        .append(nextClassName)
        .append("<");
    // Type args for next class: extra params + value params + Kind<TT, TR>
    if (desc.isGeneric || desc.isFree) {
      sb.append("F");
      for (int i = 0; i < n; i++) {
        sb.append(", ").append(vp[i]);
      }
      sb.append(", Kind<TT, TR>");
    } else if (desc.hasExtraTypeParam) {
      sb.append(desc.extraTypeParamName);
      for (int i = 0; i < n; i++) {
        sb.append(", ").append(vp[i]);
      }
      sb.append(", Kind<TT, TR>");
    } else {
      for (int i = 0; i < n; i++) {
        sb.append(vp[i]).append(", ");
      }
      sb.append("Kind<TT, TR>");
    }
    sb.append("> traverse(\n");
    sb.append("      Traverse<TT> traversable,\n");
    sb.append("      Function<Tuple").append(n).append("<");
    appendValueTypeParams(sb, desc, n);
    sb.append(">, Kind<TT, TC>> extractor,\n");
    sb.append("      Function<TC, Kind<").append(desc.witnessType).append(", TR>> f) {\n");
    sb.append("    Objects.requireNonNull(traversable, \"traversable must not be null\");\n");
    sb.append("    Objects.requireNonNull(extractor, \"extractor must not be null\");\n");
    sb.append("    Objects.requireNonNull(f, \"function must not be null\");\n");

    String m = monadVar(desc, sb);
    sb.append("    Kind<").append(desc.witnessType).append(", Tuple").append(next).append("<");
    appendValueTypeParams(sb, desc, n);
    sb.append(", Kind<TT, TR>>> newComp =\n");
    sb.append("        ").append(m).append(".flatMap(\n");
    sb.append("            t ->\n");
    sb.append("                ").append(m).append(".map(\n");
    sb.append("                    tb -> Tuple.of(");
    for (int i = 0; i < n; i++) {
      sb.append("t._").append(i + 1).append("(), ");
    }
    sb.append("tb),\n");
    sb.append("                    traversable.traverse(")
        .append(m)
        .append(", f, extractor.apply(t))),\n");
    sb.append("            computation);\n");
    sb.append("    return new ").append(nextClassName).append("<>(");
    appendConstructorArgs(sb, desc);
    sb.append("newComp);\n");
    sb.append("  }\n\n");

    // sequence()
    sb.append("  public <TT extends WitnessArity<TypeArity.Unary>, TR> ")
        .append(nextClassName)
        .append("<");
    if (desc.isGeneric || desc.isFree) {
      sb.append("F");
      for (int i = 0; i < n; i++) {
        sb.append(", ").append(vp[i]);
      }
      sb.append(", Kind<TT, TR>");
    } else if (desc.hasExtraTypeParam) {
      sb.append(desc.extraTypeParamName);
      for (int i = 0; i < n; i++) {
        sb.append(", ").append(vp[i]);
      }
      sb.append(", Kind<TT, TR>");
    } else {
      for (int i = 0; i < n; i++) {
        sb.append(vp[i]).append(", ");
      }
      sb.append("Kind<TT, TR>");
    }
    sb.append("> sequence(\n");
    sb.append("      Traverse<TT> traversable,\n");
    sb.append("      Function<Tuple").append(n).append("<");
    appendValueTypeParams(sb, desc, n);
    sb.append(">, Kind<TT, Kind<").append(desc.witnessType).append(", TR>>> extractor) {\n");
    sb.append("    Objects.requireNonNull(traversable, \"traversable must not be null\");\n");
    sb.append("    Objects.requireNonNull(extractor, \"extractor must not be null\");\n");

    // Re-declare monad variable for sequence (monadVar may have already emitted it for traverse,
    // but these are separate methods in the generated code)
    String m2 = monadRef(desc);
    if (needsLocalMonad(desc)) {
      sb.append("    EitherMonad<E> m = monad();\n");
    }
    sb.append("    Kind<").append(desc.witnessType).append(", Tuple").append(next).append("<");
    appendValueTypeParams(sb, desc, n);
    sb.append(", Kind<TT, TR>>> newComp =\n");
    sb.append("        ").append(m2).append(".flatMap(\n");
    sb.append("            t ->\n");
    sb.append("                ").append(m2).append(".map(\n");
    sb.append("                    tb -> Tuple.of(");
    for (int i = 0; i < n; i++) {
      sb.append("t._").append(i + 1).append("(), ");
    }
    sb.append("tb),\n");
    sb.append("                    traversable.sequenceA(")
        .append(m2)
        .append(", extractor.apply(t))),\n");
    sb.append("            computation);\n");
    sb.append("    return new ").append(nextClassName).append("<>(");
    appendConstructorArgs(sb, desc);
    sb.append("newComp);\n");
    sb.append("  }\n\n");

    // flatTraverse()
    sb.append("  public <TT extends WitnessArity<TypeArity.Unary>, TC, TR> ")
        .append(nextClassName)
        .append("<");
    if (desc.isGeneric || desc.isFree) {
      sb.append("F");
      for (int i = 0; i < n; i++) {
        sb.append(", ").append(vp[i]);
      }
      sb.append(", Kind<TT, TR>");
    } else if (desc.hasExtraTypeParam) {
      sb.append(desc.extraTypeParamName);
      for (int i = 0; i < n; i++) {
        sb.append(", ").append(vp[i]);
      }
      sb.append(", Kind<TT, TR>");
    } else {
      for (int i = 0; i < n; i++) {
        sb.append(vp[i]).append(", ");
      }
      sb.append("Kind<TT, TR>");
    }
    sb.append("> flatTraverse(\n");
    sb.append("      Traverse<TT> traversable,\n");
    sb.append("      Monad<TT> innerMonad,\n");
    sb.append("      Function<Tuple").append(n).append("<");
    appendValueTypeParams(sb, desc, n);
    sb.append(">, Kind<TT, TC>> extractor,\n");
    sb.append("      Function<TC, Kind<")
        .append(desc.witnessType)
        .append(", Kind<TT, TR>>> f) {\n");
    sb.append("    Objects.requireNonNull(traversable, \"traversable must not be null\");\n");
    sb.append("    Objects.requireNonNull(innerMonad, \"innerMonad must not be null\");\n");
    sb.append("    Objects.requireNonNull(extractor, \"extractor must not be null\");\n");
    sb.append("    Objects.requireNonNull(f, \"function must not be null\");\n");

    String m3 = monadRef(desc);
    if (needsLocalMonad(desc)) {
      sb.append("    EitherMonad<E> m = monad();\n");
    }
    sb.append("    Kind<").append(desc.witnessType).append(", Tuple").append(next).append("<");
    appendValueTypeParams(sb, desc, n);
    sb.append(", Kind<TT, TR>>> newComp =\n");
    sb.append("        ").append(m3).append(".flatMap(\n");
    sb.append("            t -> {\n");
    sb.append("              Kind<")
        .append(desc.witnessType)
        .append(", Kind<TT, Kind<TT, TR>>> traversed =\n");
    sb.append("                  traversable.traverse(")
        .append(m3)
        .append(", f, extractor.apply(t));\n");
    sb.append("              return ").append(m3).append(".map(\n");
    sb.append("                  ttb -> Tuple.of(");
    for (int i = 0; i < n; i++) {
      sb.append("t._").append(i + 1).append("(), ");
    }
    sb.append("innerMonad.flatMap(Function.identity(), ttb)),\n");
    sb.append("                  traversed);\n");
    sb.append("            },\n");
    sb.append("            computation);\n");
    sb.append("    return new ").append(nextClassName).append("<>(");
    appendConstructorArgs(sb, desc);
    sb.append("newComp);\n");
    sb.append("  }\n\n");
  }

  // =========================================================================
  // yield with spread function
  // =========================================================================

  private static void appendYieldSpread(StringBuilder sb, PathTypeDescriptor desc, int n) {
    String funcType = spreadFunctionType(n);
    String returnType = yieldReturnType(desc);

    sb.append("  public <R> ").append(returnType).append(" yield(").append(funcType).append("<");
    appendValueTypeParams(sb, desc, n);
    sb.append(", R> f) {\n");

    String m = monadVar(desc, sb);
    sb.append("    Kind<").append(desc.witnessType).append(", R> result =\n");
    sb.append("        ").append(m).append(".map(\n");
    sb.append("            t -> Objects.requireNonNull(\n");
    sb.append("                f.apply(");
    for (int i = 0; i < n; i++) {
      if (i > 0) sb.append(", ");
      sb.append("t._").append(i + 1).append("()");
    }
    sb.append("),\n");
    sb.append("                \"").append(YIELD_NULL_MSG).append("\"),\n");
    sb.append("            computation);\n");

    appendReturnPath(sb, desc);
    sb.append("  }\n\n");
  }

  // =========================================================================
  // yield with Function<TupleN, R>
  // =========================================================================

  private static void appendYieldTuple(StringBuilder sb, PathTypeDescriptor desc, int n) {
    String returnType = yieldReturnType(desc);

    sb.append("  public <R> ")
        .append(returnType)
        .append(" yield(Function<Tuple")
        .append(n)
        .append("<");
    appendValueTypeParams(sb, desc, n);
    sb.append(">, R> f) {\n");

    String m = monadVar(desc, sb);
    sb.append("    Kind<").append(desc.witnessType).append(", R> result =\n");
    sb.append("        ").append(m).append(".map(\n");
    sb.append("            t -> Objects.requireNonNull(f.apply(t), \"")
        .append(YIELD_NULL_MSG)
        .append("\"),\n");
    sb.append("            computation);\n");

    appendReturnPath(sb, desc);
    sb.append("  }\n");
  }

  // =========================================================================
  // Return path expression in yield
  // =========================================================================

  private static void appendReturnPath(StringBuilder sb, PathTypeDescriptor desc) {
    if (desc.isFree) {
      sb.append("    return FreePath.of(FreeKindHelper.FREE.narrow(result), functor);\n");
    } else if (desc.isGeneric) {
      sb.append("    return GenericPath.of(result, monad);\n");
    } else if (desc.isNonDet) {
      sb.append("    return NonDetPath.of(")
          .append(desc.kindHelperField)
          .append(".narrow(result));\n");
    } else {
      sb.append("    return ")
          .append(desc.pathFactoryExpr)
          .append("(")
          .append(desc.kindHelperField)
          .append(".narrow(result));\n");
    }
  }

  // =========================================================================
  // A step that holds its path (VResultPath)
  // =========================================================================

  private static void appendHeldPathImports(StringBuilder sb, PathTypeDescriptor desc, int n) {
    sb.append("import java.util.Objects;\n");
    sb.append("import java.util.function.Function;\n");
    if (n == 2) {
      sb.append("import java.util.function.BiFunction;\n");
    }
    sb.append("import org.higherkindedj.hkt.effect.").append(desc.pathTypeName).append(";\n");
    if (n >= 3) {
      sb.append("import org.higherkindedj.hkt.function.Function").append(n).append(";\n");
    }
    appendTupleImports(sb, n);
    sb.append("import org.higherkindedj.optics.annotations.Generated;\n");
    sb.append("\n");
  }

  /** Imports Tuple and TupleN up to TupleN+4, the widest a par() step on step N can reach. */
  private static void appendTupleImports(StringBuilder sb, int n) {
    sb.append("import org.higherkindedj.hkt.tuple.Tuple;\n");
    int maxTuple = Math.min(n + 4, MAX_ARITY);
    for (int i = n; i <= maxTuple; i++) {
      sb.append("import org.higherkindedj.hkt.tuple.Tuple").append(i).append(";\n");
    }
  }

  /**
   * Appends the fields, constructor and methods of a step that holds its path: each method composes
   * with the path's own {@code via} and {@code map}, and {@code par} joins through {@code
   * ForPath.parallel}. Such a step has no {@code traverse}, {@code sequence} or {@code
   * flatTraverse}, since those take {@code Kind} values.
   */
  private static void appendHeldPathBody(
      StringBuilder sb, PathTypeDescriptor desc, String className, int n, boolean terminal) {
    String tuple = heldTupleType(desc, n);

    sb.append("  private final ").append(heldPathType(desc, tuple)).append(" computation;\n\n");
    sb.append("  ").append(className).append("(").append(heldPathType(desc, tuple));
    sb.append(" computation) {\n");
    sb.append("    this.computation = computation;\n");
    sb.append("  }\n\n");

    if (!terminal) {
      appendHeldPathFrom(sb, desc, n);
      appendHeldPathLet(sb, desc, n);
      appendFocusMethod(sb, desc, n);
    }
    for (int k = 2; k <= 4 && n + k <= MAX_ARITY; k++) {
      appendHeldPathPar(sb, desc, n, k);
    }
    appendHeldPathYield(sb, desc, n, true);
    sb.append("\n");
    appendHeldPathYield(sb, desc, n, false);
  }

  private static void appendHeldPathFrom(StringBuilder sb, PathTypeDescriptor desc, int n) {
    String nextType = valueParams(desc)[n];
    String nextClassName = desc.stepsPrefix + (n + 1);
    String value = nextType.toLowerCase(Locale.ROOT);

    sb.append("  public <").append(nextType).append("> ").append(nextClassName).append("<");
    appendNextClassTypeArgs(sb, desc, n + 1);
    sb.append("> from(\n");
    sb.append("      Function<").append(heldTupleType(desc, n)).append(", ");
    sb.append(fromReturnPathType(desc, nextType)).append("> next) {\n");
    sb.append("    ").append(heldPathType(desc, heldTupleType(desc, n + 1))).append(" newComp =\n");
    sb.append("        computation.via(\n");
    sb.append("            t -> ForPath.<")
        .append(desc.extraTypeParamName)
        .append(", ")
        .append(nextType)
        .append(">vresultStep(next.apply(t)).map(")
        .append(value)
        .append(" -> ");
    appendTupleOfPrevious(sb, n, value);
    sb.append("));\n");
    sb.append("    return new ").append(nextClassName).append("<>(newComp);\n");
    sb.append("  }\n\n");
  }

  private static void appendHeldPathLet(StringBuilder sb, PathTypeDescriptor desc, int n) {
    String nextType = valueParams(desc)[n];
    String nextClassName = desc.stepsPrefix + (n + 1);

    sb.append("  public <").append(nextType).append("> ").append(nextClassName).append("<");
    appendNextClassTypeArgs(sb, desc, n + 1);
    sb.append("> let(\n");
    sb.append("      Function<").append(heldTupleType(desc, n)).append(", ");
    sb.append(nextType).append("> f) {\n");
    sb.append("    ").append(heldPathType(desc, heldTupleType(desc, n + 1))).append(" newComp =\n");
    sb.append("        computation.map(t -> ");
    appendTupleOfPrevious(sb, n, "f.apply(t)");
    sb.append(");\n");
    sb.append("    return new ").append(nextClassName).append("<>(newComp);\n");
    sb.append("  }\n\n");
  }

  private static void appendHeldPathPar(StringBuilder sb, PathTypeDescriptor desc, int n, int k) {
    String[] vp = valueParams(desc);
    int targetArity = n + k;
    String targetClassName = desc.stepsPrefix + targetArity;
    String targetTuple = heldTupleType(desc, targetArity);

    sb.append("  public <");
    for (int i = 0; i < k; i++) {
      if (i > 0) sb.append(", ");
      sb.append(vp[n + i]);
    }
    sb.append("> ").append(targetClassName).append("<");
    appendNextClassTypeArgs(sb, desc, targetArity);
    sb.append("> par(\n");
    for (int i = 0; i < k; i++) {
      sb.append("      Function<").append(heldTupleType(desc, n)).append(", ");
      sb.append(fromReturnPathType(desc, vp[n + i])).append("> f").append(i + 1);
      sb.append(i < k - 1 ? ",\n" : ") {\n");
    }
    sb.append("    ").append(heldPathType(desc, targetTuple)).append(" next =\n");
    sb.append("        computation.via(\n");
    sb.append("            t ->\n");
    sb.append("                ForPath.<").append(desc.extraTypeParamName);
    for (int i = 0; i < k; i++) {
      sb.append(", ").append(vp[n + i]);
    }
    sb.append(", ").append(targetTuple).append(">parallel(\n");
    for (int i = 0; i < k; i++) {
      sb.append("                    f").append(i + 1).append(".apply(t),\n");
    }
    sb.append("                    (");
    for (int i = 0; i < k; i++) {
      if (i > 0) sb.append(", ");
      sb.append("r").append(i + 1);
    }
    sb.append(") -> Tuple.of(");
    for (int i = 0; i < n; i++) {
      sb.append("t._").append(i + 1).append("(), ");
    }
    for (int i = 0; i < k; i++) {
      if (i > 0) sb.append(", ");
      sb.append("r").append(i + 1);
    }
    sb.append(")));\n");
    sb.append("    return new ").append(targetClassName).append("<>(next);\n");
    sb.append("  }\n\n");
  }

  /** Appends a yield taking one argument per value (spread) or the whole tuple. */
  private static void appendHeldPathYield(
      StringBuilder sb, PathTypeDescriptor desc, int n, boolean spread) {
    sb.append("  public <R> ").append(yieldReturnType(desc)).append(" yield(");
    if (spread) {
      sb.append(spreadFunctionType(n)).append("<");
      appendValueTypeParams(sb, desc, n);
      sb.append(", R> f) {\n");
    } else {
      sb.append("Function<").append(heldTupleType(desc, n)).append(", R> f) {\n");
    }
    sb.append("    return computation.map(\n");
    sb.append("        t -> Objects.requireNonNull(f.apply(");
    if (spread) {
      for (int i = 0; i < n; i++) {
        if (i > 0) sb.append(", ");
        sb.append("t._").append(i + 1).append("()");
      }
    } else {
      sb.append("t");
    }
    sb.append("), \"").append(YIELD_NULL_MSG).append("\"));\n");
    sb.append("  }\n");
  }

  /** Appends {@code Tuple.of(t._1(), ..., t._n(), last)}. */
  private static void appendTupleOfPrevious(StringBuilder sb, int n, String last) {
    sb.append("Tuple.of(");
    for (int i = 0; i < n; i++) {
      sb.append("t._").append(i + 1).append("(), ");
    }
    sb.append(last).append(")");
  }

  /** The tuple a step holds, e.g. "Tuple2<A, B>". */
  private static String heldTupleType(PathTypeDescriptor desc, int n) {
    StringBuilder tuple = new StringBuilder("Tuple").append(n).append("<");
    appendValueTypeParams(tuple, desc, n);
    return tuple.append(">").toString();
  }

  /** The path a step holds, e.g. "VResultPath<E, Tuple2<A, B>>". */
  private static String heldPathType(PathTypeDescriptor desc, String tuple) {
    return desc.pathTypeName + "<" + desc.extraTypeParamName + ", " + tuple + ">";
  }

  // =========================================================================
  // Helper methods
  // =========================================================================

  /** Gets the return type for yield methods, e.g. "MaybePath<R>" or "EitherPath<E, R>". */
  private static String yieldReturnType(PathTypeDescriptor desc) {
    if (desc.isFree) {
      return "FreePath<F, R>";
    } else if (desc.isGeneric) {
      return "GenericPath<F, R>";
    } else if (desc.hasExtraTypeParam) {
      return desc.pathTypeName + "<" + desc.extraTypeParamName + ", R>";
    } else {
      return desc.pathTypeName + "<R>";
    }
  }

  /**
   * Gets the path type a from() or par() step returns, e.g. "MaybePath<G>". An EitherPath step may
   * fail with a subtype of the comprehension's error type, as in {@code EitherPath.via}, so its
   * type is "? extends EitherPath<? extends E, G>".
   */
  private static String fromReturnPathType(PathTypeDescriptor desc, String nextType) {
    if (desc.isFree) {
      return "FreePath<F, " + nextType + ">";
    } else if (desc.isGeneric) {
      return "GenericPath<F, " + nextType + ">";
    } else if (desc.hasExtraTypeParam) {
      return "? extends "
          + desc.pathTypeName
          + "<? extends "
          + desc.extraTypeParamName
          + ", "
          + nextType
          + ">";
    } else {
      return desc.pathTypeName + "<" + nextType + ">";
    }
  }

  private static String spreadFunctionType(int n) {
    if (n == 2) return "BiFunction";
    return "Function" + n;
  }

  /** Returns a reference to the monad, and emits a local variable if needed (for Either). */
  private static String monadVar(PathTypeDescriptor desc, StringBuilder sb) {
    if (needsLocalMonad(desc)) {
      sb.append("    EitherMonad<E> m = monad();\n");
      return "m";
    } else if (desc.isGeneric || desc.isFree) {
      return "monad";
    } else {
      return "MONAD";
    }
  }

  /** Returns the monad reference string without emitting code. */
  private static String monadRef(PathTypeDescriptor desc) {
    if (needsLocalMonad(desc)) return "m";
    if (desc.isGeneric || desc.isFree) return "monad";
    return "MONAD";
  }

  /** Whether an Either step needs a local {@code EitherMonad}; a held-path step never asks. */
  private static boolean needsLocalMonad(PathTypeDescriptor desc) {
    return desc.hasExtraTypeParam && !desc.isGeneric && !desc.isFree;
  }

  /**
   * Appends constructor args prefix for the next step class (e.g. "monad, " or "monad, functor, ").
   */
  private static void appendConstructorArgs(StringBuilder sb, PathTypeDescriptor desc) {
    if (desc.isFree) {
      sb.append("monad, functor, ");
    } else if (desc.isGeneric) {
      sb.append("monad, ");
    }
  }

  /** Appends the type args for the next step class reference. */
  private static void appendNextClassTypeArgs(StringBuilder sb, PathTypeDescriptor desc, int next) {
    String[] vp = valueParams(desc);
    if (desc.isGeneric || desc.isFree) {
      sb.append("F");
      for (int i = 0; i < next; i++) {
        sb.append(", ").append(vp[i]);
      }
    } else if (desc.hasExtraTypeParam) {
      sb.append(desc.extraTypeParamName);
      for (int i = 0; i < next; i++) {
        sb.append(", ").append(vp[i]);
      }
    } else {
      for (int i = 0; i < next; i++) {
        if (i > 0) sb.append(", ");
        sb.append(vp[i]);
      }
    }
  }
}
