// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.openrewrite;

import java.util.List;
import java.util.Set;
import org.openrewrite.ExecutionContext;
import org.openrewrite.Recipe;
import org.openrewrite.TreeVisitor;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.MethodMatcher;
import org.openrewrite.java.search.SemanticallyEqual;
import org.openrewrite.java.tree.Expression;
import org.openrewrite.java.tree.Flag;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JavaType;
import org.openrewrite.java.tree.TypeUtils;
import org.openrewrite.marker.SearchResult;

/**
 * Rewrites each call to the three-argument {@code of} or {@code pure} of a {@code RECOVERABLE}
 * {@code @PathSource} Path to its one-instance form, dropping the {@code Monad} passed beside the
 * {@code MonadError}.
 *
 * <p>From 0.6.0 a Path generated at {@code RECOVERABLE} has {@code of(kind, monadError)} and {@code
 * pure(value, monadError)}: a {@code MonadError} is a {@code Monad}, so the one instance composes
 * the Path and recovers it. The forms that take a {@code Monad} as well are deprecated for removal
 * in 0.7.0. The Path's class is generated, so a call is matched by its shape on any class: a
 * static, deprecated {@code of(Kind, Monad, MonadError)} or {@code pure(A, Monad, MonadError)}, on
 * a class that declares the one-instance form beside it. Before 0.6.0 neither holds, so the recipe
 * changes nothing there.
 *
 * <p>The {@code Monad} is dropped only where the call passes one instance twice, written the same
 * way as a variable or a field, such as {@code OutcomeMonad.INSTANCE}. Where the two arguments are
 * written differently, or are computed, the call is marked instead: the one-instance form composes
 * the Path with the {@code MonadError}, so check that the two are the same instance first. A method
 * reference to a deprecated form is marked too, since the one-instance form takes one argument
 * fewer: write a lambda.
 */
public class DropPathSourceMonadArgumentRecipe extends Recipe {

  /** Creates a new instance of this recipe. */
  public DropPathSourceMonadArgumentRecipe() {}

  private static final String MONAD_ERROR = "org.higherkindedj.hkt.MonadError";

  private static final MethodMatcher OF =
      new MethodMatcher(
          "*..* of(org.higherkindedj.hkt.Kind, org.higherkindedj.hkt.Monad, " + MONAD_ERROR + ")");
  private static final MethodMatcher PURE =
      new MethodMatcher("*..* pure(*, org.higherkindedj.hkt.Monad, " + MONAD_ERROR + ")");

  private static final String DIFFERENT_INSTANCES =
      "Not rewritten: the Monad and the MonadError are written differently, or computed, and the"
          + " one-instance form composes the Path with the MonadError; once they are the same"
          + " instance, drop the Monad";
  private static final String METHOD_REFERENCE =
      "Not rewritten: a method reference to a deprecated three-argument form; call the"
          + " one-instance form, which takes the MonadError alone, in a lambda instead";

  @Override
  public String getDisplayName() {
    return "@PathSource RECOVERABLE of and pure: pass the MonadError alone";
  }

  @Override
  public String getDescription() {
    return "Rewrites calls to the deprecated `of(kind, monad, monadError)` and "
        + "`pure(value, monad, monadError)` of a Path that `@PathSource` generates at RECOVERABLE "
        + "to `of(kind, monadError)` and `pure(value, monadError)`, since a MonadError is a Monad. "
        + "A call that passes two different instances, or computes them, is marked instead.";
  }

  @Override
  public Set<String> getTags() {
    return Set.of("higher-kinded-j", "deprecation", "migration");
  }

  @Override
  public TreeVisitor<?, ExecutionContext> getVisitor() {
    return new JavaIsoVisitor<>() {

      @Override
      public J.MethodInvocation visitMethodInvocation(
          J.MethodInvocation method, ExecutionContext ctx) {
        J.MethodInvocation mi = super.visitMethodInvocation(method, ctx);
        JavaType.Method called = mi.getMethodType();
        if (!hasOneInstanceForm(called)) {
          return mi;
        }
        List<Expression> arguments = mi.getArguments();
        Expression monad = arguments.get(1);
        Expression monadError = arguments.get(2);
        if (!readsOnly(unwrapped(monad))
            || !SemanticallyEqual.areEqual(unwrapped(monad), unwrapped(monadError))) {
          return SearchResult.found(mi, DIFFERENT_INSTANCES);
        }
        JavaType.Method oneInstance = withoutTheMonad(called);
        return mi.withArguments(List.of(arguments.get(0), monadError))
            .withName(mi.getName().withType(oneInstance))
            .withMethodType(oneInstance);
      }

      @Override
      public J.MemberReference visitMemberReference(
          J.MemberReference memberRef, ExecutionContext ctx) {
        J.MemberReference ref = super.visitMemberReference(memberRef, ctx);
        return hasOneInstanceForm(ref.getMethodType())
            ? SearchResult.found(ref, METHOD_REFERENCE)
            : ref;
      }
    };
  }

  /**
   * Whether the method is a deprecated, static three-argument {@code of} or {@code pure} whose
   * class declares the one-instance form beside it, as a Path generated at {@code RECOVERABLE} from
   * 0.6.0 does.
   */
  private static boolean hasOneInstanceForm(JavaType.Method method) {
    return method != null
        && method.hasFlags(Flag.Static)
        && (OF.matches(method) || PURE.matches(method))
        && isDeprecated(method)
        && method.getDeclaringType().getMethods().stream()
            .anyMatch(
                declared ->
                    declared.getName().equals(method.getName())
                        && declared.hasFlags(Flag.Static)
                        && declared.getParameterTypes().size() == 2
                        && TypeUtils.isOfClassType(declared.getParameterTypes().get(1), MONAD_ERROR)
                        && !isDeprecated(declared));
  }

  private static boolean isDeprecated(JavaType.Method method) {
    return method.getAnnotations().stream()
        .anyMatch(annotation -> TypeUtils.isOfClassType(annotation, "java.lang.Deprecated"));
  }

  /**
   * An argument that reads a variable or a field, such as {@code monad} or {@code
   * OutcomeMonad.INSTANCE}, so reading it twice reads one instance. A call could return a new
   * instance each time.
   */
  private static boolean readsOnly(Expression argument) {
    return switch (argument) {
      case J.Identifier _ -> true;
      case J.FieldAccess access -> readsOnly(access.getTarget());
      default -> false;
    };
  }

  private static Expression unwrapped(Expression expression) {
    Expression current = expression;
    while (current instanceof J.Parentheses<?> parentheses
        && parentheses.getTree() instanceof Expression inner) {
      current = inner;
    }
    return current;
  }

  /** The one-instance form's type: the call's own, without the Monad, and not deprecated. */
  private static JavaType.Method withoutTheMonad(JavaType.Method called) {
    List<JavaType> parameters = called.getParameterTypes();
    List<String> names = called.getParameterNames();
    return called
        .withParameterTypes(List.of(parameters.get(0), parameters.get(2)))
        .withParameterNames(List.of(names.get(0), names.get(2)))
        .withAnnotations(List.of());
  }
}
