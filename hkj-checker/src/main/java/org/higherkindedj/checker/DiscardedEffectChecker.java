// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.checker;

import com.sun.source.tree.ExpressionStatementTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.Trees;
import java.util.List;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.TypeVariable;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import javax.tools.Diagnostic;

/**
 * Detects a lazy HKJ effect that is built then discarded as a bare statement.
 *
 * <p>A {@code Deferred} path describes a computation that has not run: {@code IOPath}, {@code
 * VTaskPath}, {@code LazyPath}, {@code FreePath} and the rest of the {@code Deferred} permits
 * clause. Composing one and then dropping it on the floor — {@code Path.io(() -> x).map(f);} as a
 * statement — compiles cleanly but does nothing at all. The library ships no
 * {@code @CheckReturnValue}, so this whole class of silent no-op is otherwise invisible.
 *
 * <p>Eager paths are deliberately out of scope. {@code Path.just(x).map(f)} discards its result
 * too, but {@code f} has already run, so the statement is not a no-op and the diagnostic's advice
 * ("nothing happened") would be false. {@code Deferred} draws that line as a type-level fact, so a
 * newly added path type has to choose a side.
 *
 * <p>The check also recognises {@code VTask} by name. Methods such as {@code Ref.set} and {@code
 * Promise.complete} build a task whose work waits until it runs.
 *
 * <h2>Rule</h2>
 *
 * <p>Two syntactic sites drop an effect on the floor:
 *
 * <ol>
 *   <li>An {@link ExpressionStatementTree} whose expression is a <em>result-producing</em> call (a
 *       {@link MethodInvocationTree} or {@link NewClassTree}) and whose attributed type is
 *       erase-assignable to {@code org.higherkindedj.hkt.effect.capability.Deferred} or {@code
 *       org.higherkindedj.hkt.vtask.VTask}.
 *   <li>An expression-bodied {@link LambdaExpressionTree} or a {@link MemberReferenceTree} whose
 *       target functional interface's single abstract method (declared or inherited) returns {@code
 *       void} and declares no thrown types ({@code sam.getThrownTypes().isEmpty()}), and whose body
 *       or referenced method/constructor produces such an unrun effect.
 * </ol>
 *
 * <p>Three consequences keep this false-positive-free:
 *
 * <ul>
 *   <li><b>Readers, runners and keepers return an enclosing type parameter.</b> A method whose
 *       declared return type is a type variable declared on its enclosing class or interface (such
 *       as {@code VTask<A>.run()}, {@code VTask<A>.execute()}, {@code Effectful<P, A>.unsafeRun()},
 *       {@code Supplier<T>.get()}, {@code CompletableFuture<T>.join()} or {@code Map<K, V>.put})
 *       reads, runs or keeps an existing value rather than constructing a new effect, and is
 *       skipped for both {@code Deferred} and {@code VTask}. Methods declaring a concrete effect
 *       return type (such as {@code VTaskPath.run()} or {@code Ref.set}) or their own method-level
 *       type parameter (such as {@code Either.fold}) remain checked.
 *   <li><b>Only genuine discards are considered.</b> Assignments, compound assignments and {@code
 *       i++} are expression statements too, but the value is consumed; restricting to
 *       invocation/constructor expressions excludes them. Returned/passed effects are not
 *       statements at all.
 *   <li><b>Pass-through calls build nothing.</b> A guard such as {@code
 *       Objects.requireNonNull(path, "…")} hands back the very effect it was given, so its value is
 *       not a discard: the effect already exists and is used further down. Any method whose return
 *       type is one of its own type variables, used again among its parameters, is pass-through by
 *       signature and is skipped. A method that returns its class's type variable is not one:
 *       {@code map.put(key, task())} keeps the task and returns the value it replaced, so the
 *       readers, runners and keepers rule skips it.
 * </ul>
 *
 * <p><b>Accepted scope boundaries:</b>
 *
 * <ul>
 *   <li>A local declared and never run ({@code EitherPath<…> x = Path.right(1);}) is a {@code
 *       VariableTree}, not an expression statement, and is deliberately out of reach — detecting it
 *       needs dataflow and would risk flagging legitimate "build now, run later" code, violating
 *       the no-false-positives policy.
 *   <li>An indirect factory invocation through a generic functional interface whose SAM returns an
 *       enclosing type parameter (such as {@code Function<Integer, VTask<Unit>> save = ref::set;
 *       save.apply(7);}, or the equivalent {@code BiFunction.apply} / {@code UnaryOperator.apply})
 *       is indistinguishable by signature from a reader such as {@code Supplier.get()} and is
 *       skipped without dataflow.
 *   <li>An effect built as the argument of a call that returns its class's type variable and does
 *       not keep it, such as {@code optional.orElse(task())} or {@code map.getOrDefault(key,
 *       task())}, is indistinguishable by signature from {@code map.put(key, task())} and is
 *       skipped.
 *   <li><b>False-positive limitation on {@code Runnable} assertion helpers:</b> exception-testing
 *       APIs whose functional interface declares {@code throws Throwable} (such as AssertJ's {@code
 *       ThrowingCallable} and JUnit's {@code Executable}) are skipped by the empty-{@code throws}
 *       condition. A custom assertion helper taking plain {@link Runnable} — for example {@code
 *       assertRefused(() -> ref.set(null))} — declares no thrown types and is indistinguishable by
 *       signature from {@code CompletableFuture.runAsync(() -> ref.set(7))}, so it is flagged;
 *       place {@code @SuppressWarnings("discarded-effect")} on the narrowest applicable declaration
 *       surrounding the call (such as the containing method), or type the helper on a {@code throws
 *       Throwable} functional interface.
 * </ul>
 */
public final class DiscardedEffectChecker implements CheckVisitor {

  private final Trees trees;
  private final Types types;
  private final Elements elements;
  private final Diagnostic.Kind severity;

  /**
   * Creates a checker reporting at {@link Diagnostic.Kind#ERROR}.
   *
   * @param trees the {@link Trees} utility for AST and type resolution
   * @param types the {@link Types} utility for type operations
   * @param elements the {@link Elements} utility for element operations
   */
  public DiscardedEffectChecker(Trees trees, Types types, Elements elements) {
    this(trees, types, elements, Diagnostic.Kind.ERROR);
  }

  /**
   * Creates a checker reporting at the given severity.
   *
   * @param trees the Trees utility from the javac task; must not be null
   * @param types the model Types utility from the javac task
   * @param elements the model Elements utility from the javac task
   * @param severity the severity at which the diagnostic is reported
   */
  public DiscardedEffectChecker(
      Trees trees, Types types, Elements elements, Diagnostic.Kind severity) {
    this.trees = trees;
    this.types = types;
    this.elements = elements;
    this.severity = severity;
  }

  @Override
  public void onExpressionStatement(ExpressionStatementTree node, TreePath path) {
    TreePath builtPath = constructedExpression(new TreePath(path, node.getExpression()));
    if (builtPath != null && isUnrun(builtPath)) {
      trees.printMessage(
          severity,
          DiagnosticMessages.discardedEffect(simpleName(typeOf(builtPath))),
          node,
          path.getCompilationUnit());
    }
  }

  @Override
  public void onLambdaExpression(LambdaExpressionTree node, TreePath path) {
    if (node.getBodyKind() != LambdaExpressionTree.BodyKind.EXPRESSION
        || !(node.getBody() instanceof ExpressionTree body)) {
      return;
    }
    String targetMethod = voidTargetMethod(path);
    if (targetMethod == null) {
      return;
    }
    TreePath builtPath = constructedExpression(new TreePath(path, body));
    if (builtPath != null && isUnrun(builtPath)) {
      trees.printMessage(
          severity,
          DiagnosticMessages.discardedEffectInVoidCallback(
              simpleName(typeOf(builtPath)), targetMethod),
          node,
          path.getCompilationUnit());
    }
  }

  @Override
  public void onMemberReference(MemberReferenceTree node, TreePath path) {
    String targetMethod = voidTargetMethod(path);
    if (targetMethod == null) {
      return;
    }
    if (!(elementOf(path) instanceof ExecutableElement target)) {
      return;
    }
    TypeMirror producedType;
    if (node.getMode() == MemberReferenceTree.ReferenceMode.INVOKE) {
      if (returnsEnclosingTypeParameter(target)) {
        return;
      }
      producedType = target.getReturnType();
    } else {
      producedType = target.getEnclosingElement().asType();
    }
    if (isEffectType(producedType)) {
      trees.printMessage(
          severity,
          DiagnosticMessages.discardedEffectInVoidCallback(simpleName(producedType), targetMethod),
          node,
          path.getCompilationUnit());
    }
  }

  /**
   * Resolves {@code "<Interface>.<method>"} when {@code path} targets a functional interface whose
   * single abstract method returns {@code void} and declares no thrown types; {@code null}
   * otherwise.
   *
   * <p>Limitation: a custom test helper taking {@link Runnable} (e.g. {@code assertRefused(() ->
   * ref.set(null))}) satisfies both conditions and will be flagged, because {@code Runnable.run()}
   * is indistinguishable by signature from a side-effect runner such as {@code
   * CompletableFuture.runAsync}.
   */
  private String voidTargetMethod(TreePath path) {
    TypeMirror targetType = typeOf(path);
    if (!(targetType instanceof DeclaredType dt)
        || !(dt.asElement() instanceof TypeElement te)
        || te.getKind() != ElementKind.INTERFACE) {
      return null;
    }
    ExecutableElement sam = findSingleAbstractMethod(te);
    if (sam == null
        || sam.getReturnType().getKind() != TypeKind.VOID
        || !sam.getThrownTypes().isEmpty()) {
      return null;
    }
    return te.getSimpleName() + "." + sam.getSimpleName();
  }

  private ExecutableElement findSingleAbstractMethod(TypeElement te) {
    List<? extends Element> members;
    try {
      members = elements.getAllMembers(te);
    } catch (RuntimeException e) {
      return null;
    }
    List<ExecutableElement> abstractMethods =
        ElementFilter.methodsIn(members).stream()
            .filter(m -> m.getModifiers().contains(Modifier.ABSTRACT))
            .filter(m -> !isObjectMethod(m))
            .toList();
    return abstractMethods.size() == 1 ? abstractMethods.getFirst() : null;
  }

  private static boolean isObjectMethod(ExecutableElement method) {
    if (method.getEnclosingElement() instanceof TypeElement owner
        && "java.lang.Object".contentEquals(owner.getQualifiedName())) {
      return true;
    }
    String name = method.getSimpleName().toString();
    List<? extends VariableElement> params = method.getParameters();
    return switch (name) {
      case "equals" ->
          params.size() == 1
              && params.getFirst().asType() instanceof DeclaredType dt
              && dt.asElement() instanceof TypeElement paramType
              && "java.lang.Object".contentEquals(paramType.getQualifiedName());
      case "hashCode", "toString" -> params.isEmpty();
      default -> false;
    };
  }

  /**
   * Resolves the path to the expression that actually produced the discarded value, looking through
   * pass-through calls, or null when the statement built nothing.
   *
   * <p>A guard such as {@code Objects.requireNonNull(path, "…")} hands back the argument it was
   * given, so what the statement discards is whatever that argument was. Unwrapping rather than
   * skipping keeps both readings right: the argument is a name, so {@code
   * Objects.requireNonNull(existing, "…")} built nothing and is silent, while {@code
   * Objects.requireNonNull(Path.io(() -> 1))} did build an effect and is still reported. Nested
   * pass-throughs unwrap the whole way down.
   */
  private TreePath constructedExpression(TreePath exprPath) {
    TreePath current = exprPath;
    // Bounded by the nesting depth of the expression, which is finite.
    while (current.getLeaf() instanceof MethodInvocationTree
        || current.getLeaf() instanceof NewClassTree) {
      ExpressionTree forwarded = passedThroughArgument(current);
      if (forwarded == null) {
        return current; // this call is what produced the value
      }
      current = new TreePath(current, forwarded);
    }
    return null; // a name, a field read, a literal: nothing was constructed here
  }

  /**
   * For a call that returns one of its own arguments, the argument it returns; null for any other
   * call. {@code <T> T requireNonNull(T, String)} is the archetype: the return type is a type
   * variable of the method that also types a parameter, so the result is necessarily that argument.
   *
   * <p>The type variable must not be the class's. {@code V Map.put(K, V)} returns the map's {@code
   * V}, and what it hands back is the value it replaced, not the argument it stored, so a class's
   * type variable says nothing about the argument. Such a call is left to {@link
   * #returnsEnclosingTypeParameter}, which skips it.
   *
   * <p>When several parameters share the returned type variable the first is followed. Guards take
   * one value, so the distinction has no practical instance; a wrong guess here can only make the
   * check quieter, never noisier.
   */
  private ExpressionTree passedThroughArgument(TreePath invocationPath) {
    if (!(invocationPath.getLeaf() instanceof MethodInvocationTree invocation)) {
      return null;
    }
    Element invoked = elementOf(invocationPath);
    if (!(invoked instanceof ExecutableElement method)
        || !(method.getReturnType() instanceof TypeVariable returned)) {
      return null;
    }
    Element returnedDeclaration = returned.asElement();
    if (returnsEnclosingTypeParameter(method)) {
      return null;
    }
    List<? extends VariableElement> parameters = method.getParameters();
    List<? extends ExpressionTree> arguments = invocation.getArguments();
    int positions = Math.min(parameters.size(), arguments.size());
    for (int i = 0; i < positions; i++) {
      if (parameters.get(i).asType() instanceof TypeVariable given
          && given.asElement().equals(returnedDeclaration)) {
        return arguments.get(i);
      }
    }
    return null;
  }

  private boolean isUnrun(TreePath builtPath) {
    TypeMirror t = typeOf(builtPath);
    if (!isEffectType(t)) {
      return false;
    }
    return !(builtPath.getLeaf() instanceof MethodInvocationTree
        && elementOf(builtPath) instanceof ExecutableElement method
        && returnsEnclosingTypeParameter(method));
  }

  private boolean isEffectType(TypeMirror t) {
    if (t == null
        || t.getKind() == TypeKind.VOID
        || t.getKind() == TypeKind.NONE
        || t.getKind() == TypeKind.ERROR
        || t.getKind().isPrimitive()) {
      return false;
    }
    TypeMirror erased = types.erasure(t);
    return isAssignableTo(erased, PathTypeRegistry.DEFERRED_FQN)
        || isAssignableTo(erased, PathTypeRegistry.VTASK_FQN);
  }

  private boolean isAssignableTo(TypeMirror erased, String qualifiedName) {
    TypeElement target = elements.getTypeElement(qualifiedName);
    return target != null && types.isAssignable(erased, types.erasure(target.asType()));
  }

  /**
   * Reports whether a method's declared return type is a type variable belonging to its enclosing
   * class or interface rather than the method itself or a concrete type.
   */
  private static boolean returnsEnclosingTypeParameter(ExecutableElement method) {
    return method.getReturnType() instanceof TypeVariable returned
        && returned.asElement().getEnclosingElement() instanceof TypeElement;
  }

  private TypeMirror typeOf(TreePath path) {
    try {
      return trees.getTypeMirror(path);
    } catch (RuntimeException e) {
      return null; // cannot resolve: skip silently (no false positives)
    }
  }

  private Element elementOf(TreePath path) {
    try {
      return trees.getElement(path);
    } catch (RuntimeException e) {
      return null;
    }
  }

  private String simpleName(TypeMirror t) {
    if (t == null) {
      return "effect";
    }
    TypeMirror erased = types.erasure(t);
    if (erased instanceof DeclaredType dt && dt.asElement() instanceof TypeElement te) {
      if (!te.getSimpleName().isEmpty()) {
        return te.getSimpleName().toString();
      }
      for (TypeMirror iface : te.getInterfaces()) {
        String name = declaredSimpleName(iface);
        if (name != null) {
          return name;
        }
      }
      String superName = declaredSimpleName(te.getSuperclass());
      if (superName != null) {
        return superName;
      }
    }
    return "effect";
  }

  private String declaredSimpleName(TypeMirror type) {
    if (type != null
        && types.erasure(type) instanceof DeclaredType dt
        && dt.asElement() instanceof TypeElement te
        && !te.getSimpleName().isEmpty()
        && !"java.lang.Object".contentEquals(te.getQualifiedName())) {
      return te.getSimpleName().toString();
    }
    return null;
  }
}
