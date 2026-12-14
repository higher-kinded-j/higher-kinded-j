// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.openrewrite;

import org.openrewrite.ExecutionContext;
import org.openrewrite.Recipe;
import org.openrewrite.TreeVisitor;
import org.openrewrite.java.JavaParser;
import org.openrewrite.java.JavaTemplate;
import org.openrewrite.java.JavaVisitor;
import org.openrewrite.java.MethodMatcher;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JavaType;
import org.openrewrite.java.tree.TypeUtils;
import org.openrewrite.marker.SearchResult;

/**
 * Rewrites {@code scopeJoiner.joiner()} to {@code StructuredJoiners.of(scopeJoiner)} wherever
 * {@code joiner()} returns the JDK's {@code StructuredTaskScope.Joiner}.
 *
 * <p>Up to 0.6.x {@code ScopeJoiner.joiner()} returns a {@code StructuredTaskScope.Joiner}, for a
 * {@code StructuredTaskScope} the caller opens. From 0.7.0 it returns Higher-Kinded-J's own {@code
 * ScopeEngine.Joiner}, and {@code StructuredJoiners.of}, in the opt-in {@code hkj-structured-jdk25}
 * module, gives the JDK's. The rewritten code builds on 0.7.0 with that module on the path. On
 * 0.7.0 itself the recipe changes nothing, since a {@code joiner()} call there is not for the JDK.
 *
 * <p>A method reference such as {@code policy::joiner} is marked, not rewritten: its replacement is
 * a lambda, whose shape depends on the type the reference is given to.
 */
public class WrapScopeJoinerInStructuredJoinersRecipe extends Recipe {

  private static final String STRUCTURED_JOINERS = "org.higherkindedj.structured.StructuredJoiners";

  private static final MethodMatcher JOINER =
      new MethodMatcher("org.higherkindedj.hkt.vtask.ScopeJoiner joiner()", true);

  // StructuredJoiners as the template needs it: the recipe runs before the module is on the path,
  // and the real signature names a preview type, so this one is typed loosely on purpose
  private static final String STRUCTURED_JOINERS_STUB =
      "package org.higherkindedj.structured;"
          + " public final class StructuredJoiners {"
          + " public static <J> J of(Object joiner) { return null; } }";

  private static final String METHOD_REFERENCE =
      "From 0.7.0 joiner() gives Higher-Kinded-J's own joiner: write a lambda that calls"
          + " StructuredJoiners.of on the ScopeJoiner";

  /** Creates a new instance of this recipe. */
  public WrapScopeJoinerInStructuredJoinersRecipe() {}

  @Override
  public String getDisplayName() {
    return "ScopeJoiner.joiner() -> StructuredJoiners.of(scopeJoiner)";
  }

  @Override
  public String getDescription() {
    return "Rewrites a ScopeJoiner.joiner() call that gives a StructuredTaskScope.Joiner to"
        + " StructuredJoiners.of(scopeJoiner), from the opt-in hkj-structured-jdk25 module. From"
        + " 0.7.0 joiner() returns Higher-Kinded-J's own ScopeEngine.Joiner.";
  }

  @Override
  public TreeVisitor<?, ExecutionContext> getVisitor() {
    return new JavaVisitor<>() {

      private final JavaTemplate wrapped =
          JavaTemplate.builder("StructuredJoiners.of(#{any()})")
              .imports(STRUCTURED_JOINERS)
              .javaParser(JavaParser.fromJavaVersion().dependsOn(STRUCTURED_JOINERS_STUB))
              .build();

      @Override
      public J visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
        J.MethodInvocation call = (J.MethodInvocation) super.visitMethodInvocation(method, ctx);
        if (call.getSelect() == null || !JOINER.matches(call) || !givesJdkJoiner(call)) {
          return call;
        }
        maybeAddImport(STRUCTURED_JOINERS, false);
        return wrapped.apply(updateCursor(call), call.getCoordinates().replace(), call.getSelect());
      }

      @Override
      public J visitMemberReference(J.MemberReference memberRef, ExecutionContext ctx) {
        J.MemberReference ref = (J.MemberReference) super.visitMemberReference(memberRef, ctx);
        JavaType.Method method = ref.getMethodType();
        return method != null && JOINER.matches(method) && givesJdkJoiner(method)
            ? SearchResult.found(ref, METHOD_REFERENCE)
            : ref;
      }
    };
  }

  private static boolean givesJdkJoiner(J.MethodInvocation call) {
    return givesJdkJoiner(call.getMethodType());
  }

  private static boolean givesJdkJoiner(JavaType.Method method) {
    return method != null
        && TypeUtils.isOfClassType(
            method.getReturnType(), "java.util.concurrent.StructuredTaskScope$Joiner");
  }
}
