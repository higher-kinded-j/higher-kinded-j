// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;
import static org.assertj.core.api.Assertions.assertThat;
import static org.higherkindedj.optics.processing.GeneratorTestHelper.classpathWith;
import static org.higherkindedj.optics.processing.GeneratorTestHelper.locationOf;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.Compiler;
import com.google.testing.compile.JavaFileObjects;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;
import javax.tools.JavaFileObject;
import org.higherkindedj.optics.Traversal;
import org.higherkindedj.optics.laws.TraversalLaws;
import org.higherkindedj.optics.processing.RuntimeCompilationHelper.CompiledResult;
import org.higherkindedj.optics.util.Traversals;
import org.higherkindedj.optics.util.TreeTraversals;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@DisplayName("Whole-tree factories for recursive record components")
class TraversalTreeTest {
  private static final String NODE = "com.example.Node";
  private static final String FACTORIES = NODE + "Traversals";
  private static final String SIMPLE = "(String name, List<Node> children)";

  private static Compiler compiler() {
    return javac()
        .withProcessors(new TraversalProcessor(), new CompanionAnnotationProcessor())
        .withOptions("-Xlint:all", "-Werror");
  }

  private static JavaFileObject node(String declaration) {
    return node("", declaration);
  }

  private static JavaFileObject node(String annotation, String declaration) {
    return JavaFileObjects.forSourceString(
        NODE,
        """
        package com.example;
        import java.util.*;
        import org.jspecify.annotations.Nullable;
        import org.higherkindedj.optics.Lens;
        import org.higherkindedj.optics.annotations.GenerateTraversals;
        %s@GenerateTraversals
        public record Node%s
        """
            .formatted(annotation, declaration));
  }

  private static Compilation factories(String components, String... expected) throws Exception {
    Compilation compilation = compiler().compile(node(components + " {}"));
    checkFactories(compilation, expected);
    return compilation;
  }

  private static void checkFactories(Compilation compilation, String... expected) throws Exception {
    assertThat(compilation).succeededWithoutWarnings();
    Class<?> holder = new CompiledResult(compilation).loadClass(FACTORIES);
    assertThat(
            Arrays.stream(holder.getDeclaredMethods())
                .filter(method -> Modifier.isPublic(method.getModifiers()))
                .map(Method::getName))
        .containsExactlyInAnyOrder(expected);
  }

  // The generated record is visible only to the compilation's class loader.
  @SuppressWarnings("unchecked")
  private static Traversal<Object, Object> traversal(CompiledResult result, String method)
      throws Exception {
    return (Traversal<Object, Object>) result.invokeStatic(FACTORIES, method);
  }

  @Test
  void visitsRootBeforeDescendantsWithoutGenerateLenses() throws Exception {
    var result = new CompiledResult(factories(SIMPLE, "children", "childrenNested"));
    var ctor = result.loadClass(NODE).getConstructor(String.class, List.class);
    Object d = ctor.newInstance("D", List.of());
    Object b = ctor.newInstance("B", List.of(d));
    Object c = ctor.newInstance("C", List.of());
    Object a = ctor.newInstance("A", List.of(b, c));
    var tree = traversal(result, "childrenNested");
    assertThat(Traversals.getAll(traversal(result, "children"), a)).containsExactly(b, c);
    assertThat(Traversals.getAll(tree, a)).containsExactly(a, b, d, c);
    assertThat(Traversals.modify(tree, Function.identity(), a)).isEqualTo(a);
  }

  @Test
  @SuppressWarnings(
      "unchecked") // The fixture exposes its composed traversal over its String names.
  void obeysTraversalLawsAndRebuildsThroughTheCompactConstructor() throws Exception {
    Compilation compilation =
        compiler()
            .compile(
                node(
                    SIMPLE
                        + """
                        {
                          public Node { children = List.copyOf(children); }
                          public static org.higherkindedj.optics.Traversal<Node, String> names() {
                            return NodeTraversals.childrenNested().andThen(
                                Lens.of(Node::name, (node, name) -> new Node(name, node.children())));
                          }
                        }
                        """));
    assertThat(compilation).succeededWithoutWarnings();
    var result = new CompiledResult(compilation);
    var names = (Traversal<Object, String>) result.invokeStatic(NODE, "names");
    var ctor = result.loadClass(NODE).getConstructor(String.class, List.class);
    Object leaf = ctor.newInstance("leaf", List.of());
    Object root = ctor.newInstance("root", List.of(leaf));
    TraversalLaws.assertTraversalLaws(names, root, s -> s + "!", s -> "[" + s + "]");
    Object changed = Traversals.modify(names, s -> s + "!", root);
    assertThat(Traversals.getAll(names, changed)).containsExactly("root!", "leaf!");
    assertThat(Traversals.getAll(names, root)).containsExactly("root", "leaf");
  }

  @Test
  void rebuildsThroughADeprecatedConstructor() throws Exception {
    checkFactories(
        compiler().compile(node(SIMPLE + " { @Deprecated public Node {} }")),
        "children",
        "childrenNested");
  }

  @Test
  void namesADeprecatedRecord() throws Exception {
    checkFactories(
        compiler().compile(node("@Deprecated ", SIMPLE + " {}")), "children", "childrenNested");
  }

  @Test
  void redeclaresARawBound() throws Exception {
    checkFactories(
        compiler()
            .compile(
                node(
                    "@SuppressWarnings(\"rawtypes\") ",
                    "<T extends Comparable>(T value, List<Node<T>> children) {}")),
        "children",
        "childrenNested");
  }

  @Test
  void matchesGenericSelf() throws Exception {
    factories("<T>(T value, List<Node<T>> children)", "children", "childrenNested");
  }

  @Test
  void retainsRecursiveBounds() throws Exception {
    factories(
        "<T extends Number & Comparable<T>>(T value, List<Node<T>> children)",
        "children",
        "childrenNested");
  }

  @Test
  void matchesMultipleParameters() throws Exception {
    factories("<A,B>(A a, B b, List<Node<A,B>> kids)", "kids", "kidsNested");
  }

  @Test
  void followsEachEdgeIndependently() throws Exception {
    var result =
        new CompiledResult(
            factories(
                "(String name, List<Node> left, List<Node> right)",
                "left",
                "right",
                "leftNested",
                "rightNested"));
    var ctor = result.loadClass(NODE).getConstructor(String.class, List.class, List.class);
    Object left = ctor.newInstance("L", List.of(), List.of());
    Object right = ctor.newInstance("R", List.of(), List.of());
    Object root = ctor.newInstance("root", List.of(left), List.of(right));
    var l = traversal(result, "leftNested");
    var r = traversal(result, "rightNested");
    assertThat(Traversals.getAll(l, root)).containsExactly(root, left);
    assertThat(Traversals.getAll(r, root)).containsExactly(root, right);
    assertThat(Traversals.modify(l, Function.identity(), root)).isEqualTo(root);
    assertThat(Traversals.modify(r, Function.identity(), root)).isEqualTo(root);
  }

  @Test
  void preservesExistingNamesWithoutNumbering() throws Exception {
    var compilation =
        factories(
            "(List<Node> children, List<String> childrenNested, List<String> everyNode)",
            "children",
            "childrenNested",
            "everyNode");
    assertThat(compilation)
        .hadNoteContaining(
            "component 'Node.children'. The method childrenNested() is already generated. Call"
                + " TreeTraversals.nested with a lens for children.");
  }

  @Test
  void reservesOtherContainerFactories() throws Exception {
    var compilation =
        factories(
            "(List<Node> items, Set<String> itemsNested, Optional<String> itemsNested2)",
            "items",
            "itemsNested",
            "itemsNested2");
    assertThat(compilation).hadNoteContaining("Call TreeTraversals.nested with a lens for items.");
  }

  @Test
  void skipsOnlyTheConflictingEdge() throws Exception {
    factories(
        "(List<Node> first, List<Node> firstNested)", "first", "firstNested", "firstNestedNested");
  }

  @Test
  void ignoresScalarNames() throws Exception {
    factories("(List<Node> children, String childrenNested)", "children", "childrenNested");
  }

  @Test
  void skipsNullableListButKeepsImmediateTraversal() throws Exception {
    var compilation = factories("(String name, @Nullable List<Node> children)", "children");
    assertThat(compilation)
        .hadNoteContaining(
            "component 'Node.children'. The list may be null. Use a non-null List and represent"
                + " leaves with an empty list.");
    var result = new CompiledResult(compilation);
    Object leaf =
        result.loadClass(NODE).getConstructor(String.class, List.class).newInstance("leaf", null);
    var immediate = traversal(result, "children");
    assertThat(Traversals.getAll(immediate, leaf)).isEmpty();
    assertThat(Traversals.modify(immediate, Function.identity(), leaf)).isSameAs(leaf);
  }

  @Test
  void skipsWhenOnlyTheAccessorDeclaresTheListNullable() throws Exception {
    var compilation =
        compiler()
            .compile(
                node(
                    """
                    (String name, List<Node> children) {
                      public @Nullable List<Node> children() {
                        return children;
                      }
                    }"""));
    checkFactories(compilation, "children");
    assertThat(compilation).hadNoteContaining("The list may be null.");
  }

  @Test
  void skipsListThatAnyAnnotationNamedNullableMarks() throws Exception {
    // Not one of the recognised libraries: a nullness checker still reads it as nullable
    JavaFileObject checkerNullable =
        JavaFileObjects.forSourceString(
            "com.example.checker.Nullable",
            """
            package com.example.checker;
            import java.lang.annotation.*;
            @Target(ElementType.TYPE_USE)
            public @interface Nullable {}
            """);
    var compilation =
        compiler()
            .compile(
                node("(String name, @com.example.checker.Nullable List<Node> children) {}"),
                checkerNullable);
    checkFactories(compilation, "children");
    assertThat(compilation).hadNoteContaining("The list may be null.");
  }

  @Test
  void skipsListOfNullableNodesButKeepsImmediateTraversal() throws Exception {
    var compilation = factories("(String name, List<@Nullable Node> children)", "children");
    assertThat(compilation)
        .hadNoteContaining(
            "component 'Node.children'. The list may hold a null node. Use a List of non-null"
                + " nodes.");
  }

  @Test
  void skipsWhenOnlyTheAccessorDeclaresNullableNodes() throws Exception {
    var compilation =
        compiler()
            .compile(
                node(
                    """
                    (String name, List<Node> children) {
                      public List<@Nullable Node> children() {
                        return children;
                      }
                    }"""));
    checkFactories(compilation, "children");
    assertThat(compilation).hadNoteContaining("The list may hold a null node.");
  }

  @Test
  void skipsOverloadedMethodNamedAfterComponent() throws Exception {
    var compilation =
        compiler()
            .compile(
                node(
                    """
                    (String name, List<Node> children) {
                      public List<Node> children(int depth) {
                        return children;
                      }

                      public List<@Nullable Node> children() {
                        return children;
                      }
                    }"""));
    checkFactories(compilation, "children");
    assertThat(compilation).hadNoteContaining("The list may hold a null node.");
  }

  @Test
  void leavesAnAccessorOfAnotherTypeToJavac() {
    // A raw List has no element type to read, and an int is no List: javac reports both
    assertThat(
            compiler()
                .compile(
                    node("(List<Node> children) { public List children() { return children; } }")))
        .hadErrorContaining("invalid accessor method in record");
    assertThat(
            compiler()
                .compile(node("(List<Node> children) { public int children() { return 0; } }")))
        .hadErrorContaining("invalid accessor method in record");
  }

  @Test
  void skipsWhenConsumerLacksTreeTraversals(@TempDir Path dir) throws Exception {
    // Keep the list helper used by children(), but omit TreeTraversals from javac's classpath.
    String resource = "org/higherkindedj/optics/util/Traversals.class";
    Path target = dir.resolve(resource);
    Files.createDirectories(target.getParent());
    try (var bytes = Traversals.class.getResourceAsStream("/" + resource)) {
      Files.copy(bytes, target);
    }
    var path = classpathWith(dir);
    Path core = locationOf(TreeTraversals.class);
    assertThat(path.removeIf(entry -> entry.toPath().toAbsolutePath().normalize().equals(core)))
        .isTrue();
    Compilation compilation = compiler().withClasspath(path).compile(node(SIMPLE + " {}"));
    checkFactories(compilation, "children");
    assertThat(compilation)
        .hadNoteContaining(
            "component 'Node.children'. TreeTraversals is missing from the compilation classpath."
                + " Use a version of hkj-core that includes TreeTraversals.");
  }

  @Test
  void excludesSpecialisedArgument() throws Exception {
    factories("<T>(T value, List<Node<String>> others)", "others");
  }

  @Test
  void excludesSwappedParameters() throws Exception {
    factories("<A,B>(List<Node<B,A>> kids)", "kids");
  }

  @Test
  void excludesWildcard() throws Exception {
    factories("(String name, List<? extends Node> children)", "children");
  }

  @Test
  void excludesSet() throws Exception {
    factories("(String name, Set<Node> children)", "children");
  }

  @Test
  void excludesArrayList() throws Exception {
    factories("(String name, ArrayList<Node> children)");
  }

  @Test
  void excludesOptional() throws Exception {
    factories("(String name, Optional<Node> next)", "next");
  }

  @Test
  void excludesArray() throws Exception {
    factories("(Node[] children)", "children");
  }

  @Test
  void excludesUnrelatedElements() throws Exception {
    factories("(String name, List<String> tags)", "tags");
  }
}
