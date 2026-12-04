// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.openrewrite;

import java.util.List;
import java.util.Optional;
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
 * way as a local variable, a parameter or a final field, such as {@code OutcomeMonad.INSTANCE}.
 * Where the two arguments are written differently, are computed, or read a field that is not final,
 * which another thread could assign between the reads, the call is marked instead: the one-instance
 * form composes the Path with the {@code MonadError}, so check that the two are the same instance
 * first. A method reference to a deprecated form is marked too, since the one-instance form takes
 * one argument fewer: write a lambda.
 */
public class RemovePathSourceMonadArgumentRecipe extends Recipe {

  /** Creates a new instance of this recipe. */
  public RemovePathSourceMonadArgumentRecipe() {}

  private static final String MONAD_ERROR = "org.higherkindedj.hkt.MonadError";

  private static final MethodMatcher OF =
      new MethodMatcher(
          "*..* of(org.higherkindedj.hkt.Kind, org.higherkindedj.hkt.Monad, " + MONAD_ERROR + ")");
  private static final MethodMatcher PURE =
      new MethodMatcher("*..* pure(*, org.higherkindedj.hkt.Monad, " + MONAD_ERROR + ")");

  private static final String NOT_ONE_INSTANCE =
      "Not rewritten: the recipe cannot tell that the Monad and the MonadError are one instance,"
          + " and the one-instance form uses the MonadError for both; if they are the same, drop"
          + " the Monad, and if not, pass a MonadError that also does what the Monad did";
  private static final String METHOD_REFERENCE =
      "Not rewritten: a method reference to a deprecated three-argument form; call the"
          + " one-instance form, which takes the MonadError alone, in a lambda instead";

  @Override
  public String getDisplayName() {
    return "Remove the Monad argument from a RECOVERABLE @PathSource Path's of and pure";
  }

  @Override
  public String getDescription() {
    return "Rewrites calls to the deprecated `of(kind, monad, monadError)` and "
        + "`pure(value, monad, monadError)` of a Path that `@PathSource` generates at RECOVERABLE "
        + "to `of(kind, monadError)` and `pure(value, monadError)`, since a MonadError is a Monad. "
        + "A call whose two instances are written differently, computed or read from a field that "
        + "is not final, and a method reference to a deprecated form, are marked instead.";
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
        Optional<JavaType.Method> oneInstanceForm = oneInstanceForm(called);
        if (oneInstanceForm.isEmpty()) {
          return mi;
        }
        List<Expression> arguments = mi.getArguments();
        Expression monad = arguments.get(1);
        Expression monadError = arguments.get(2);
        if (!readsOnly(monad.unwrap())
            || !SemanticallyEqual.areEqual(monad.unwrap(), monadError.unwrap())) {
          return SearchResult.found(mi, NOT_ONE_INSTANCE);
        }
        JavaType.Method oneInstance = withoutTheMonad(called, oneInstanceForm.get());
        return mi.withArguments(List.of(arguments.get(0), monadError))
            .withName(mi.getName().withType(oneInstance))
            .withMethodType(oneInstance);
      }

      @Override
      public J.MemberReference visitMemberReference(
          J.MemberReference memberRef, ExecutionContext ctx) {
        J.MemberReference ref = super.visitMemberReference(memberRef, ctx);
        return oneInstanceForm(ref.getMethodType()).isPresent()
            ? SearchResult.found(ref, METHOD_REFERENCE)
            : ref;
      }
    };
  }

  /**
   * The one-instance form beside a deprecated, static three-argument {@code of} or {@code pure}, as
   * a Path generated at {@code RECOVERABLE} from 0.6.0 declares it: static, not deprecated, of the
   * same name, taking the three-argument form's first and last parameters. The class declares one
   * deprecated three-argument form of the name, so it is the one the call resolved to; a class with
   * several is no generated Path, and is left alone. Empty for any other method, a 0.5.x Path's
   * included.
   */
  private static Optional<JavaType.Method> oneInstanceForm(JavaType.Method method) {
    if (method == null
        || !method.hasFlags(Flag.Static)
        || !(OF.matches(method) || PURE.matches(method))
        || !isDeprecated(method)) {
      return Optional.empty();
    }
    List<JavaType.Method> declared = method.getDeclaringType().getMethods();
    List<JavaType.Method> threeArgumentForms =
        declared.stream()
            .filter(
                three ->
                    three.getName().equals(method.getName())
                        && three.getParameterTypes().size() == 3
                        && isDeprecated(three))
            .toList();
    if (threeArgumentForms.size() != 1) {
      return Optional.empty();
    }
    JavaType.Method called = threeArgumentForms.getFirst();
    return declared.stream().filter(two -> isOneInstanceFormOf(two, called)).findFirst();
  }

  private static boolean isOneInstanceFormOf(JavaType.Method two, JavaType.Method three) {
    List<JavaType> parameters = two.getParameterTypes();
    return two.getName().equals(three.getName())
        && two.hasFlags(Flag.Static)
        && !isDeprecated(two)
        && parameters.size() == 2
        && TypeUtils.isOfType(parameters.get(0), three.getParameterTypes().get(0))
        && TypeUtils.isOfType(parameters.get(1), three.getParameterTypes().get(2));
  }

  private static boolean isDeprecated(JavaType.Method method) {
    return method.getAnnotations().stream()
        .anyMatch(annotation -> TypeUtils.isOfClassType(annotation, "java.lang.Deprecated"));
  }

  /**
   * An argument whose two reads give one instance: a local variable or a parameter, which nothing
   * between the reads can assign, or a final field, such as {@code OutcomeMonad.INSTANCE}, reached
   * through a type or through such reads. A call could return a new instance each time, and another
   * thread could assign a field that is not final between the reads.
   */
  private static boolean readsOnly(Expression argument) {
    return switch (argument) {
      case J.Identifier name -> cannotChange(name.getFieldType());
      case J.FieldAccess access ->
          cannotChange(access.getName().getFieldType())
              && (namesNoVariable(access.getTarget()) || readsOnly(access.getTarget()));
      default -> false;
    };
  }

  /** A local variable or a parameter, owned by its method, or a final field. */
  private static boolean cannotChange(JavaType.Variable variable) {
    return variable != null
        && (variable.getOwner() instanceof JavaType.Method || variable.hasFlags(Flag.Final));
  }

  /** A type's name, or {@code this}, neither of which reads a variable. */
  private static boolean namesNoVariable(Expression target) {
    return switch (target) {
      case J.Identifier name -> name.getFieldType() == null;
      case J.FieldAccess access -> access.getName().getFieldType() == null;
      default -> false;
    };
  }

  /**
   * The rewritten call's type: the call's own parameter types, as the call instantiates them,
   * without the Monad, with the one-instance form's parameter names and annotations.
   */
  private static JavaType.Method withoutTheMonad(
      JavaType.Method called, JavaType.Method oneInstanceForm) {
    List<JavaType> parameters = called.getParameterTypes();
    return called
        .withParameterTypes(List.of(parameters.get(0), parameters.get(2)))
        .withParameterNames(oneInstanceForm.getParameterNames())
        .withAnnotations(oneInstanceForm.getAnnotations());
  }
}
