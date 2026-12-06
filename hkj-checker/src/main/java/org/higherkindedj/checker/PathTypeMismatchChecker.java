// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.checker;

import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreeScanner;
import com.sun.source.util.Trees;
import com.sun.tools.javac.code.Symbol;
import com.sun.tools.javac.code.Type;
import com.sun.tools.javac.tree.JCTree;
import com.sun.tools.javac.tree.TreeInfo;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import javax.tools.Diagnostic;
import org.higherkindedj.checker.DiagnosticMessages.Conversion;

/**
 * A {@link TreeScanner} that detects Path type mismatches in method invocations.
 *
 * <p>This scanner visits method invocation nodes in the AST and checks whether the receiver's
 * concrete Path type matches the type returned by lambda arguments or passed as parameters. It
 * targets the following methods:
 *
 * <ul>
 *   <li>{@code via(Function)} and {@code flatMap(Function)} - checks the lambda's return type
 *   <li>{@code then(Supplier)} - checks the supplier's return type
 *   <li>{@code zipWith(Combinable, BiFunction)} - checks the first argument's type
 *   <li>{@code zipWith3(Combinable, Combinable, Function3)} - checks the first two arguments' types
 *   <li>{@code zipWithAccum}, {@code zipWith3Accum}, {@code andAlso} and {@code andThen} - check
 *       the other paths' types
 *   <li>{@code recoverWith(Function)} - checks the lambda's return type
 *   <li>{@code orElse(Supplier)} - checks the supplier's return type
 * </ul>
 *
 * <p>This checker follows a <b>no false positives</b> policy: if a type cannot be resolved, the
 * check is silently skipped. Its note names the conversion into the expected type only when the
 * received Path has it, read from that Path's own members, and writes {@code ()} after it only when
 * an overload takes no arguments.
 */
public class PathTypeMismatchChecker implements CheckVisitor {

  /** Methods where the first argument is the "other" Path to check. */
  private static final Set<String> ARGUMENT_TYPE_METHODS =
      Set.of("zipWith", "zipWith3", "zipWithAccum", "zipWith3Accum", "andAlso", "andThen");

  /** Methods where the second argument is a Path to check too. */
  private static final Set<String> TWO_PATH_METHODS = Set.of("zipWith3", "zipWith3Accum");

  /** Methods where we check the return type of the lambda/supplier argument. */
  private static final Set<String> LAMBDA_RETURN_METHODS =
      Set.of("via", "flatMap", "then", "recoverWith", "orElse");

  /** A resolved Path type: its registry category and the class or interface that declares it. */
  private record PathType(String category, TypeElement element) {}

  private final Trees trees;
  private final Elements elements;
  private final Diagnostic.Kind severity;

  /**
   * Creates a new checker that reports at {@link Diagnostic.Kind#ERROR}.
   *
   * @param trees the Trees utility from the javac task; must not be null
   * @param elements the {@link Elements} utility for element operations
   */
  public PathTypeMismatchChecker(Trees trees, Elements elements) {
    this(trees, elements, Diagnostic.Kind.ERROR);
  }

  /**
   * Creates a new checker reporting at the given severity.
   *
   * @param trees the Trees utility from the javac task; must not be null
   * @param elements the model Elements utility from the javac task
   * @param severity the severity at which mismatches are reported
   */
  public PathTypeMismatchChecker(Trees trees, Elements elements, Diagnostic.Kind severity) {
    this.trees = trees;
    this.elements = elements;
    this.severity = severity;
  }

  @Override
  public void onMethodInvocation(MethodInvocationTree node, TreePath path) {
    String methodName = extractMethodName(node);
    if (methodName != null
        && (ARGUMENT_TYPE_METHODS.contains(methodName)
            || LAMBDA_RETURN_METHODS.contains(methodName))) {
      checkPathTypeMismatch(node, methodName, path.getCompilationUnit());
    }
  }

  private void checkPathTypeMismatch(
      MethodInvocationTree node, String methodName, CompilationUnitTree unit) {
    // Resolve the receiver type
    Optional<PathType> receiverType = resolveReceiverPathType(node);
    if (receiverType.isEmpty()) {
      return; // Cannot resolve receiver; skip silently (no false positives)
    }

    String receiverCategory = receiverType.get().category();
    if (ARGUMENT_TYPE_METHODS.contains(methodName)) {
      checkArgumentTypes(node, methodName, receiverCategory, unit);
    } else if (LAMBDA_RETURN_METHODS.contains(methodName)) {
      checkLambdaReturnType(node, methodName, receiverCategory, unit);
    }
  }

  /**
   * For zipWith/zipWith3, check the concrete type of the first argument (and second for zipWith3).
   */
  private void checkArgumentTypes(
      MethodInvocationTree node,
      String methodName,
      String receiverCategory,
      CompilationUnitTree unit) {
    List<? extends ExpressionTree> args = node.getArguments();
    if (args.isEmpty()) {
      return;
    }

    // Check the first argument (the "other" Combinable)
    checkArgumentType(node, args.getFirst(), methodName, receiverCategory, unit);

    // For zipWith3 and zipWith3Accum, also check the second argument
    if (TWO_PATH_METHODS.contains(methodName) && args.size() >= 2) {
      checkArgumentType(node, args.get(1), methodName, receiverCategory, unit);
    }
  }

  private void checkArgumentType(
      MethodInvocationTree node,
      ExpressionTree arg,
      String methodName,
      String receiverCategory,
      CompilationUnitTree unit) {
    Optional<PathType> argType = resolveExpressionPathType(arg);
    if (argType.isEmpty()) {
      return;
    }

    if (!argType.get().category().equals(receiverCategory)) {
      reportMismatch(node, methodName, receiverCategory, argType.get(), unit);
    }
  }

  /** For via/flatMap/then/recoverWith/orElse, check the return type of the lambda/supplier. */
  private void checkLambdaReturnType(
      MethodInvocationTree node,
      String methodName,
      String receiverCategory,
      CompilationUnitTree unit) {
    List<? extends ExpressionTree> args = node.getArguments();
    if (args.isEmpty()) {
      return;
    }

    ExpressionTree lambdaArg = args.getFirst();

    // Try to resolve the lambda's return type from its body
    Optional<PathType> returnType = resolveLambdaReturnPathType(lambdaArg, unit);
    if (returnType.isEmpty()) {
      return; // Cannot resolve; skip silently
    }

    if (!returnType.get().category().equals(receiverCategory)) {
      reportMismatch(node, methodName, receiverCategory, returnType.get(), unit);
    }
  }

  /**
   * Resolves the concrete Path type of the receiver expression.
   *
   * @return the Path type, or empty if not a known Path type
   */
  private Optional<PathType> resolveReceiverPathType(MethodInvocationTree node) {
    ExpressionTree methodSelect = node.getMethodSelect();
    ExpressionTree receiver = null;

    if (methodSelect instanceof MemberSelectTree memberSelect) {
      receiver = memberSelect.getExpression();
    }

    if (receiver == null) {
      return Optional.empty();
    }

    return resolveExpressionPathType(receiver);
  }

  /**
   * Resolves the concrete Path type of an expression by examining its attributed type from javac.
   *
   * <p>javac attributes a step it rejects against the type it expected, a capability interface, so
   * for a method call the declared return type of the method is the fallback: {@code
   * Path.valid(...)} returns a {@code ValidationPath} whatever javac inferred for its arguments.
   */
  private Optional<PathType> resolveExpressionPathType(ExpressionTree expr) {
    try {
      Type type = getAttributedType(expr);
      Optional<PathType> attributed =
          type == null ? Optional.empty() : resolvePathTypeFromType(type);
      return attributed.isPresent() ? attributed : resolveDeclaredReturnPathType(expr);
    } catch (Exception e) {
      // If type resolution fails for any reason, skip silently (no false positives)
      return Optional.empty();
    }
  }

  /** The Path type a method call is declared to return, whatever javac inferred for the call. */
  private Optional<PathType> resolveDeclaredReturnPathType(ExpressionTree expr) {
    if (expr instanceof JCTree.JCMethodInvocation invocation
        && TreeInfo.symbol(invocation.meth) instanceof Symbol.MethodSymbol method) {
      return resolvePathTypeFromType(method.getReturnType());
    }
    return Optional.empty();
  }

  /** Attempts to resolve the return type of a lambda expression or supplier. */
  private Optional<PathType> resolveLambdaReturnPathType(
      ExpressionTree lambdaArg, CompilationUnitTree unit) {
    if (lambdaArg instanceof LambdaExpressionTree lambda) {
      return resolveLambdaBodyReturnType(lambda, unit);
    }
    // A method reference returns what the referenced method is declared to return
    if (lambdaArg instanceof JCTree.JCMemberReference reference
        && reference.sym instanceof Symbol.MethodSymbol method
        && !method.isConstructor()) {
      return resolvePathTypeFromType(method.getReturnType());
    }
    return Optional.empty();
  }

  /**
   * Resolves the return type from a lambda body: the first resolvable return in the lambda's own
   * scope, so a {@code return} inside a nested lambda or anonymous class is not read as its own.
   */
  private Optional<PathType> resolveLambdaBodyReturnType(
      LambdaExpressionTree lambda, CompilationUnitTree unit) {
    return LambdaReturns.lambdaReturnPaths(new TreePath(unit), lambda).stream()
        .map(returned -> resolveExpressionPathType((ExpressionTree) returned.getLeaf()))
        .flatMap(Optional::stream)
        .findFirst();
  }

  /**
   * Gets the attributed type from a javac expression tree node.
   *
   * <p>After the ANALYZE phase, javac attaches resolved types to expression nodes via the internal
   * {@code JCTree.JCExpression.type} field. This method accesses that field through the internal
   * javac API (accessible via {@code --add-exports}).
   */
  private Type getAttributedType(ExpressionTree expr) {
    if (expr instanceof JCTree.JCExpression jcExpr) {
      return jcExpr.type;
    }
    return null;
  }

  /** Resolves a javac Type to a Path type if its class or interface is a known Path type. */
  private Optional<PathType> resolvePathTypeFromType(Type type) {
    if (!(type.tsym instanceof TypeElement element)) {
      return Optional.empty();
    }
    return PathTypeRegistry.getPathCategory(element.getQualifiedName().toString())
        .map(category -> new PathType(category, element));
  }

  /** Extracts the method name from a method invocation. */
  private String extractMethodName(MethodInvocationTree node) {
    ExpressionTree methodSelect = node.getMethodSelect();
    if (methodSelect instanceof MemberSelectTree memberSelect) {
      return memberSelect.getIdentifier().toString();
    }
    return null;
  }

  /**
   * Reports a Path type mismatch at the node's source location. The compilation unit is what gives
   * the diagnostic its {@code file:line:} prefix and caret; without it javac prints the message
   * alone, unanchored.
   */
  private void reportMismatch(
      MethodInvocationTree node,
      String methodName,
      String expectedType,
      PathType actualType,
      CompilationUnitTree unit) {
    String message =
        DiagnosticMessages.pathTypeMismatch(
            methodName,
            expectedType,
            actualType.category(),
            conversion(actualType.element(), expectedType));
    trees.printMessage(severity, message, node, unit);
  }

  /**
   * What the received Path has as the conversion into the expected type, read from its public
   * instance methods, declared or inherited, so the note never names a conversion the step's Path
   * lacks: {@code ListPath} has no {@code toEitherPath}. It is {@link
   * DiagnosticMessages.Conversion#NO_ARGUMENTS} when one overload can be called with no arguments,
   * because it takes no parameters or a lone varargs one, and {@link
   * DiagnosticMessages.Conversion#NEEDS_ARGUMENTS} when every overload needs some: {@code
   * MaybePath} has only {@code toEitherPath(E)} and {@code toEitherPath(Supplier)}. A member javac
   * cannot read leaves the note general rather than losing the report.
   */
  private Conversion conversion(TypeElement actualType, String expectedType) {
    String conversion = PathTypeRegistry.conversionMethodName(expectedType);
    try {
      List<ExecutableElement> overloads =
          ElementFilter.methodsIn(elements.getAllMembers(actualType)).stream()
              .filter(method -> method.getSimpleName().contentEquals(conversion))
              .filter(
                  method ->
                      method.getModifiers().contains(Modifier.PUBLIC)
                          && !method.getModifiers().contains(Modifier.STATIC))
              .toList();
      if (overloads.isEmpty()) {
        return Conversion.NONE;
      }
      return overloads.stream().anyMatch(PathTypeMismatchChecker::callableWithNoArguments)
          ? Conversion.NO_ARGUMENTS
          : Conversion.NEEDS_ARGUMENTS;
    } catch (RuntimeException e) {
      return Conversion.NONE;
    }
  }

  /** Whether a call can pass no arguments: the method takes none, or only a varargs parameter. */
  private static boolean callableWithNoArguments(ExecutableElement method) {
    return method.getParameters().isEmpty()
        || (method.isVarArgs() && method.getParameters().size() == 1);
  }
}
