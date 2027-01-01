// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;
import static org.higherkindedj.optics.processing.GeneratorTestHelper.assertGeneratedCodeContains;
import static org.junit.jupiter.params.provider.Arguments.arguments;

import com.google.testing.compile.JavaFileObjects;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import javax.tools.Diagnostic;
import javax.tools.JavaFileObject;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

public class FoldProcessorIntegrationTest {

  @Test
  void shouldGenerateFoldsForRecord() {
    final var sourceFile =
        JavaFileObjects.forSourceString(
            "com.example.User",
            """
            package com.example;

            import org.higherkindedj.optics.annotations.GenerateFolds;
            import org.higherkindedj.optics.Fold;

            @GenerateFolds
            public record User(String name, int age) {}
            """);

    final String expectedNameFold =
        """
        @Generated
        private static final class NameFold implements Fold<User, String> {
          @Override
          public <M> M foldMap(Monoid<M> monoid, Function<? super String, ? extends M> f, User source) {
            return f.apply(source.name());
          }
        }
        """;

    final String expectedAgeFold =
        """
        @Generated
        private static final class AgeFold implements Fold<User, Integer> {
          @Override
          public <M> M foldMap(Monoid<M> monoid, Function<? super Integer, ? extends M> f, User source) {
            return f.apply(source.age());
          }
        }
        """;

    var compilation = javac().withProcessors(new FoldProcessor()).compile(sourceFile);

    assertThat(compilation).succeeded();

    final String generatedClassName = "com.example.UserFolds";
    assertGeneratedCodeContains(
        compilation,
        generatedClassName,
        "public static Fold<User, String> name() { return new NameFold(); }");

    assertGeneratedCodeContains(compilation, generatedClassName, expectedNameFold);
    assertGeneratedCodeContains(
        compilation,
        generatedClassName,
        "public static Fold<User, Integer> age() { return new AgeFold(); }");

    assertGeneratedCodeContains(compilation, generatedClassName, expectedAgeFold);
  }

  @Test
  void shouldGenerateFoldsForRecordWithCollections() {
    final var sourceFile =
        JavaFileObjects.forSourceString(
            "com.example.Order",
            """
            package com.example;

            import org.higherkindedj.optics.annotations.GenerateFolds;
            import org.higherkindedj.optics.Fold;
            import java.util.List;

            @GenerateFolds
            public record Order(String id, List<String> items) {}
            """);

    final String expectedIdFold =
        """
        @Generated
        private static final class IdFold implements Fold<Order, String> {
          @Override
          public <M> M foldMap(Monoid<M> monoid, Function<? super String, ? extends M> f, Order source) {
            return f.apply(source.id());
          }
        }
        """;

    final String expectedItemsFold =
        """
        @Generated
        private static final class ItemsFold implements Fold<Order, String> {
          @Override
          public <M> M foldMap(Monoid<M> monoid, Function<? super String, ? extends M> f, Order source) {
            return monoid.<String>combineMapped(source.items(), f);
          }
        }
        """;

    var compilation = javac().withProcessors(new FoldProcessor()).compile(sourceFile);

    assertThat(compilation).succeeded();

    final String generatedClassName = "com.example.OrderFolds";
    assertGeneratedCodeContains(
        compilation,
        generatedClassName,
        "public static Fold<Order, String> id() { return new IdFold(); }");

    assertGeneratedCodeContains(compilation, generatedClassName, expectedIdFold);
    assertGeneratedCodeContains(
        compilation,
        generatedClassName,
        "public static Fold<Order, String> items() { return new ItemsFold(); }");

    assertGeneratedCodeContains(compilation, generatedClassName, expectedItemsFold);
  }

  @Test
  void shouldGenerateFoldsForParameterizedRecord() {
    final var sourceFile =
        JavaFileObjects.forSourceString(
            "com.example.Container",
            """
            package com.example;

            import org.higherkindedj.optics.annotations.GenerateFolds;
            import org.higherkindedj.optics.Fold;

            @GenerateFolds
            public record Container<T>(T value, String label) {}
            """);

    final String expectedValueFold =
        """
        @Generated
        private static final class ValueFold<T> implements Fold<Container<T>, T> {
          @Override
          public <M> M foldMap(Monoid<M> monoid, Function<? super T, ? extends M> f, Container<T> source) {
            return f.apply(source.value());
          }
        }
        """;

    final String expectedLabelFold =
        """
        @Generated
        private static final class LabelFold<T> implements Fold<Container<T>, String> {
          @Override
          public <M> M foldMap(Monoid<M> monoid, Function<? super String, ? extends M> f, Container<T> source) {
            return f.apply(source.label());
          }
        }
        """;

    var compilation = javac().withProcessors(new FoldProcessor()).compile(sourceFile);

    assertThat(compilation).succeeded();

    final String generatedClassName = "com.example.ContainerFolds";
    assertGeneratedCodeContains(
        compilation,
        generatedClassName,
        "public static <T> Fold<Container<T>, T> value() { return new ValueFold<>(); }");

    assertGeneratedCodeContains(compilation, generatedClassName, expectedValueFold);
    assertGeneratedCodeContains(
        compilation,
        generatedClassName,
        "public static <T> Fold<Container<T>, String> label() { return new LabelFold<>(); }");

    assertGeneratedCodeContains(compilation, generatedClassName, expectedLabelFold);
  }

  @Test
  @DisplayName("a record whose own type parameter is named M keeps the monoid's variable apart")
  void shouldNameTheMonoidVariablePastOneTheRecordClaimed() {
    // foldMap declares the monoid's type variable inside the record's own, so a record that took
    // M for itself would have the monoid shadow its element type; the variable takes the first
    // free name instead, as a traversal's effect variable does when the record has claimed F.
    final var sourceFile =
        JavaFileObjects.forSourceString(
            "com.example.Box",
            """
            package com.example;

            import org.higherkindedj.optics.annotations.GenerateFolds;
            import java.util.List;

            @GenerateFolds
            public record Box<M>(List<M> items, M single) {}
            """);

    var compilation = javac().withProcessors(new FoldProcessor()).compile(sourceFile);

    assertThat(compilation).succeeded();
    final String generatedClassName = "com.example.BoxFolds";
    assertGeneratedCodeContains(
        compilation, generatedClassName, "public static <M> Fold<Box<M>, M> items()");
    assertGeneratedCodeContains(
        compilation,
        generatedClassName,
        "public <M1> M1 foldMap(Monoid<M1> monoid, Function<? super M, ? extends M1> f, Box<M> source)");
    assertGeneratedCodeContains(
        compilation, generatedClassName, "return monoid.<M>combineMapped(source.items(), f);");
  }

  @Test
  @DisplayName("a wildcard element is folded as the type it stands for")
  void shouldFoldTheTypeAWildcardStandsFor() {
    // A wildcard cannot be written into the generated fold's signature, so the element type named
    // is the one it resolves to: an upper bound where there is one, and Object where the wildcard
    // stands for anything at all, as the traversal over the same component already does.
    final var sourceFile =
        JavaFileObjects.forSourceString(
            "com.example.Ranked",
            """
            package com.example;

            import org.higherkindedj.optics.annotations.GenerateFolds;
            import java.util.List;

            @GenerateFolds
            public record Ranked(
                List<? extends CharSequence> bounded,
                List<?> unbounded,
                List<? super String> superBounded) {}
            """);

    var compilation = javac().withProcessors(new FoldProcessor()).compile(sourceFile);

    assertThat(compilation).succeeded();
    final String generatedClassName = "com.example.RankedFolds";
    assertGeneratedCodeContains(
        compilation, generatedClassName, "public static Fold<Ranked, CharSequence> bounded()");
    assertGeneratedCodeContains(
        compilation, generatedClassName, "public static Fold<Ranked, Object> unbounded()");
    assertGeneratedCodeContains(
        compilation, generatedClassName, "public static Fold<Ranked, Object> superBounded()");
  }

  @Test
  void shouldFailIfAnnotationIsNotOnRecord() {
    final var sourceFile =
        JavaFileObjects.forSourceString(
            "com.example.NotARecord",
            """
            package com.example;

            import org.higherkindedj.optics.annotations.GenerateFolds;

            @GenerateFolds
            public class NotARecord {
                private String field;
            }
            """);

    var compilation = javac().withProcessors(new FoldProcessor()).compile(sourceFile);

    assertThat(compilation).failed();
    assertThat(compilation)
        .hadErrorContaining("The @GenerateFolds annotation can only be applied to records.");
  }

  @Test
  @DisplayName("a type-variable component bound to Iterable is a plain fold, not a crash")
  void typeVariableComponentBoundToIterableIsNotTreatedAsIterable() {
    // A TypeVariable never passes isIterableType's DeclaredType gate, so getElementType's
    // documented cast invariant holds even for T extends Iterable<String>.
    final var sourceFile =
        JavaFileObjects.forSourceString(
            "com.example.GenericHolder",
            """
            package com.example;

            import org.higherkindedj.optics.annotations.GenerateFolds;

            @GenerateFolds
            public record GenericHolder<T extends Iterable<String>>(T items) {}
            """);

    var compilation = javac().withProcessors(new FoldProcessor()).compile(sourceFile);

    assertThat(compilation).succeeded();
    assertThat(compilation).generatedSourceFile("com.example.GenericHolderFolds").isNotNull();
  }

  @Test
  @DisplayName("a raw type is answered on the fold factory and on the class that implements it")
  void rawTypesCompileUnderWerror() {
    // The factory names the fold type, and the private implementation both names it in its
    // superinterface clause and redeclares the record's type parameters with their bounds.
    var nested =
        JavaFileObjects.forSourceString(
            "com.example.RawBag",
            """
            package com.example;
            import java.util.List;
            import java.util.Optional;
            import org.higherkindedj.optics.annotations.GenerateFolds;
            @GenerateFolds
            @SuppressWarnings("rawtypes")
            public record RawBag(String id, Optional<List> contacts) {}
            """);
    var bounded =
        JavaFileObjects.forSourceString(
            "com.example.BoundedBag",
            """
            package com.example;
            import java.util.List;
            import org.higherkindedj.optics.annotations.GenerateFolds;
            @GenerateFolds
            @SuppressWarnings("rawtypes")
            public record BoundedBag<T extends List>(T value, String id) {}
            """);
    var compilation =
        javac()
            .withProcessors(new FoldProcessor())
            .withOptions("-Xlint:unchecked,rawtypes", "-Werror")
            .compile(nested, bounded);

    assertThat(compilation).succeededWithoutWarnings();
    assertGeneratedCodeContains(
        compilation,
        "com.example.BoundedBagFolds",
        "@SuppressWarnings(\"rawtypes\") private static final class ValueFold<T extends List>");
  }

  private static final String INDEXED = "abstract class Indexed<K, V> implements Iterable<V> {}";

  private static final String KINDS =
      "abstract class Kinds<T> implements Iterable<Class<? extends T>> {}";

  private static final String HANDLERS =
      "abstract class Handlers<T> implements Iterable<Consumer<? super T>> {}";

  private static final String GRID = "abstract class Grid<T> implements Iterable<List<List<T>>> {}";

  static Stream<Arguments> elementTypes() {
    return Stream.of(
        arguments(
            "record Basket(Names items)",
            "class Names extends ArrayList<String> {}",
            "public static Fold<Basket, String> items()"),
        arguments(
            "record Basket(Indexed<Integer, String> items)",
            INDEXED,
            "public static Fold<Basket, String> items()"),
        arguments(
            "record Basket(Tagged<Integer> items)",
            "abstract class Tagged<T> implements Iterable<String> {}",
            "public static Fold<Basket, String> items()"),
        arguments(
            "record Basket(Wrapper<String> items)",
            "class Wrapper<T> extends ArrayList<List<T>> {}",
            "public static Fold<Basket, List<String>> items()"),
        arguments(
            "record Basket<T>(Indexed<String, T> items)",
            INDEXED,
            "public static <T> Fold<Basket<T>, T> items()"),
        arguments(
            "record Basket(Holder<String>.Row items)",
            "class Holder<T> { abstract class Row implements Iterable<T> {} }",
            "public static Fold<Basket, String> items()"),
        arguments(
            "record Basket(Indexed<Integer, ? extends Number> items)",
            INDEXED,
            "public static Fold<Basket, Number> items()"),
        arguments(
            "record Basket(Indexed<Integer, ? super Integer> items)",
            INDEXED,
            "public static Fold<Basket, Object> items()"),
        arguments(
            "record Basket(Indexed<Integer, @Mark String> items)",
            INDEXED + " @Target(ElementType.TYPE_USE) @interface Mark {}",
            "public static Fold<Basket, @Mark String> items()"),
        arguments(
            "record Basket(Indexed items)", INDEXED, "public static Fold<Basket, Object> items()"),
        arguments(
            "record Basket(Raw items)",
            "class Raw extends ArrayList {}",
            "public static Fold<Basket, Object> items()"),
        arguments(
            "record Basket(Rows<String> items)",
            "abstract class Rows<T> implements Iterable<T[]> {}",
            "public static Fold<Basket, String[]> items()"),
        arguments(
            "record Basket(Rows<?> items)",
            "abstract class Rows<T> implements Iterable<T[]> {}",
            "public static Fold<Basket, Object> items()"),
        arguments(
            "record Basket(Handlers<String> items)",
            HANDLERS,
            "public static Fold<Basket, Consumer<? super String>> items()"),
        arguments(
            "record Basket(Handlers<?> items)",
            HANDLERS,
            "public static Fold<Basket, Object> items()"),
        arguments(
            "record Basket(Handlers<? extends Number> items)",
            HANDLERS,
            "public static Fold<Basket, Object> items()"),
        arguments(
            "record Basket(Handlers<? super Integer> items)",
            HANDLERS,
            "public static Fold<Basket, Object> items()"),
        arguments(
            "record Basket(Sorters<? super Integer> items)",
            "abstract class Sorters<T> implements Iterable<Comparator<? super T>> {}",
            "public static Fold<Basket, Object> items()"),
        arguments(
            "record Basket(Kinds<?> items)", KINDS, "public static Fold<Basket, Class<?>> items()"),
        arguments(
            "record Basket(Kinds<? extends Number> items)",
            KINDS,
            "public static Fold<Basket, Class<? extends Number>> items()"),
        arguments(
            "record Basket(Kinds<? super Integer> items)",
            KINDS,
            "public static Fold<Basket, Object> items()"),
        arguments(
            "record Basket(Grid<?> items)", GRID, "public static Fold<Basket, Object> items()"),
        arguments(
            "record Basket(Grid<? extends Number> items)",
            GRID,
            "public static Fold<Basket, Object> items()"),
        arguments(
            "record Basket(Sinks<?> items)",
            "abstract class Sinks<T> implements Iterable<Consumer<List<T>>> {}",
            "public static Fold<Basket, Object> items()"),
        arguments(
            "record Basket(Sinks<?> items)",
            "abstract class Sinks<T> implements Iterable<Consumer<? super List<T>>> {}",
            "public static Fold<Basket, Object> items()"),
        arguments(
            "record Basket(Lists<?> items)",
            "abstract class Lists<U> extends Handlers<List<U>> {} " + HANDLERS,
            "public static Fold<Basket, Object> items()"),
        arguments(
            "record Basket(Ranked<?> items)",
            "abstract class Ranked<T extends Comparable<T>> implements Iterable<Class<? extends T>> {}",
            "public static Fold<Basket, Object> items()"),
        arguments(
            "record Basket(Pairs<?, String> items)",
            "abstract class Pairs<A extends List<B>, B> implements Iterable<Class<? extends A>> {}",
            "public static Fold<Basket, Object> items()"),
        arguments(
            "record Basket(Grid<String> items)",
            GRID,
            "public static Fold<Basket, List<List<String>>> items()"),
        arguments(
            "record Basket(Cells<?> items)",
            "abstract class Cells<T> implements Iterable<List<T>> {}",
            "public static Fold<Basket, List<?>> items()"),
        arguments(
            "record Basket(Cells<?> items)",
            "abstract class Cells<T> implements Iterable<List<T>[]> {}",
            "public static Fold<Basket, List<?>[]> items()"),
        arguments(
            "record Basket(Suppliers<?> items)",
            "abstract class Suppliers<T> implements Iterable<Supplier<? extends List<T>>> {}",
            "public static Fold<Basket, Supplier<? extends List<?>>> items()"),
        arguments(
            "record Basket(Numbers<?> items)",
            "abstract class Numbers<T extends Number> implements Iterable<Class<? extends T>> {}",
            "public static Fold<Basket, Class<? extends Number>> items()"));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("elementTypes")
  @DisplayName("an Iterable component is folded as the element its Iterable hands out")
  void shouldFoldTheElementTheIterableHandsOut(String record, String beside, String expected) {
    final var sourceFile =
        JavaFileObjects.forSourceString(
            "com.example.Basket",
            """
            package com.example;

            import java.lang.annotation.ElementType;
            import java.lang.annotation.Target;
            import java.util.ArrayList;
            import java.util.Comparator;
            import java.util.List;
            import java.util.function.Consumer;
            import java.util.function.Supplier;
            import org.higherkindedj.optics.annotations.GenerateFolds;

            @GenerateFolds
            public %s {}

            %s
            """
                .formatted(record, beside));

    var compilation = javac().withProcessors(new FoldProcessor()).compile(sourceFile);

    assertThat(compilation).succeeded();
    assertGeneratedCodeContains(compilation, "com.example.BasketFolds", expected);
  }

  @Test
  @DisplayName("an element type the generated class cannot name is folded as Object")
  void shouldFoldAnElementItCannotNameAsObject() {
    final var sourceFile =
        JavaFileObjects.forSourceString(
            "com.example.Outer",
            """
            package com.example;

            import java.util.ArrayList;
            import org.higherkindedj.optics.annotations.GenerateFolds;

            public final class Outer {
              private record Sku(String code) {}

              static final class Grid extends ArrayList<Sku> {}

              @GenerateFolds
              record Basket(Grid grid) {}
            }
            """);

    var compilation = javac().withProcessors(new FoldProcessor()).compile(sourceFile);

    assertThat(compilation).succeeded();
    assertGeneratedCodeContains(
        compilation, "com.example.BasketFolds", "public static Fold<Outer.Basket, Object> grid()");
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"List", "Old", "Going"})
  @DisplayName("an element only the Iterable names raises no lint in the generated class")
  void shouldSuppressTheLintsOfAnElementTheComponentDoesNotName(String element) {
    final var old =
        JavaFileObjects.forSourceString(
            "com.example.Old", "package com.example; @Deprecated public class Old {}");
    final var going =
        JavaFileObjects.forSourceString(
            "com.example.Going",
            "package com.example; @Deprecated(forRemoval = true) public class Going {}");
    final var names =
        JavaFileObjects.forSourceString(
            "com.example.Names",
            """
            package com.example;

            import java.util.ArrayList;
            import java.util.List;

            @SuppressWarnings({"rawtypes", "deprecation", "removal"})
            public class Names extends ArrayList<%s> {}
            """
                .formatted(element));
    final var basket =
        JavaFileObjects.forSourceString(
            "com.example.Basket",
            """
            package com.example;

            import org.higherkindedj.optics.annotations.GenerateFolds;

            @GenerateFolds
            public record Basket(Names items) {}
            """);

    var compilation =
        javac()
            .withProcessors(new FoldProcessor())
            .withOptions("-Xlint:rawtypes,deprecation,removal", "-Werror")
            .compile(old, going, names, basket);

    assertThat(compilation).succeededWithoutWarnings();
    assertGeneratedCodeContains(
        compilation,
        "com.example.BasketFolds",
        "public static Fold<Basket, %s> items()".formatted(element));
  }

  private static final JavaFileObject LIBRARY_NAMES =
      JavaFileObjects.forSourceString(
          "com.library.Names",
          """
          package com.library;

          import com.library.internal.Thing;
          import java.util.ArrayList;

          public class Names extends ArrayList<Thing> {}
          """);

  private static final JavaFileObject LIBRARY_THING =
      JavaFileObjects.forSourceString(
          "com.library.internal.Thing", "package com.library.internal; public class Thing {}");

  private static final JavaFileObject LIBRARY_BASKET =
      JavaFileObjects.forSourceString(
          "com.example.Basket",
          """
          package com.example;

          import com.library.Names;
          import org.higherkindedj.optics.annotations.GenerateFolds;

          @GenerateFolds
          public record Basket(Names items) {}
          """);

  @Test
  @DisplayName("an element type missing from the classpath is folded as Object")
  void shouldFoldAnElementMissingFromTheClasspathAsObject(@TempDir Path dir) throws IOException {
    var library = javac().compile(LIBRARY_NAMES, LIBRARY_THING);
    assertThat(library).succeeded();

    var compilation =
        javac()
            .withProcessors(new FoldProcessor())
            .withClasspath(
                GeneratorTestHelper.classpathWith(
                    GeneratorTestHelper.classDirectoryWithout(
                        library, dir, "com.library.internal.Thing")))
            .compile(LIBRARY_BASKET);

    assertThat(compilation).succeeded();
    assertGeneratedCodeContains(
        compilation, "com.example.BasketFolds", "public static Fold<Basket, Object> items()");
  }

  @Test
  @DisplayName("an element type in a package its module does not export is folded as Object")
  void shouldFoldAnElementItsModuleDoesNotExportAsObject(@TempDir Path dir) throws IOException {
    var diagnostics =
        GeneratorTestHelper.compileModules(
            dir,
            List.of(new FoldProcessor()),
            Map.of(
                "library", List.of(LIBRARY_NAMES, LIBRARY_THING),
                "app", List.of(LIBRARY_BASKET)),
            Map.of("library", List.of("com.library")),
            List.of("--add-reads", "app=library"));

    Assertions.assertThat(diagnostics)
        .noneMatch(diagnostic -> diagnostic.getKind() == Diagnostic.Kind.ERROR);
    Assertions.assertThat(dir.resolve("out/app/com/example/BasketFolds.java"))
        .content()
        .contains("Fold<Basket, Object> items()");
  }
}
