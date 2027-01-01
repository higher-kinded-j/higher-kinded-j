// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.Processor;
import javax.annotation.processing.RoundEnvironment;
import javax.annotation.processing.SupportedAnnotationTypes;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.TypeElement;
import javax.lang.model.util.ElementFilter;
import javax.tools.Diagnostic;
import javax.tools.JavaFileObject;
import org.assertj.core.api.Assertions;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The optics generators over what another annotation processor writes in the same build: an element
 * naming it waits until it resolves, and is then generated as it would be had it been written by
 * hand. One naming a class an optics generator or an importer writes does not wait for it, and is
 * generated as it would be with that class on the classpath. One naming what no round brings is
 * reported where it is declared.
 */
@DisplayName("Optics generators across rounds")
class OpticsRoundsTest {

  /** A type the writer brings in its first round: its name and its source. */
  private record Source(String name, String text) {

    JavaFileObject byHand() {
      return JavaFileObjects.forSourceString(name, text);
    }
  }

  /** An interface the writer brings, which a compilation with no records can name too. */
  private static final Source TAG =
      new Source("com.gen.Tag", "package com.gen; public interface Tag {}");

  /** What every row may name, in another package than the elements, as an import names it. */
  private static final List<Source> WRITTEN =
      List.of(
          new Source("com.gen.Profile", "package com.gen; public record Profile(String id) {}"),
          TAG,
          new Source(
              "com.gen.Tagged",
              "package com.gen; @java.lang.annotation.Target(java.lang.annotation.ElementType"
                  + ".TYPE_USE) public @interface Tagged {}"),
          new Source(
              "com.gen.Pkgs",
              "package com.gen; public final class Pkgs { private Pkgs() {} public static final"
                  + " String OPTICS = \"com.example.optics\"; public static final String FIELD ="
                  + " \"address\"; public static final int DEPTH = 2; public static final boolean"
                  + " REMOVE = true; public static final boolean KEEP = false; }"));

  /** An interface an element can name a companion in, as a supertype clause's argument. */
  private static final JavaFileObject MARKER =
      JavaFileObjects.forSourceString(
          "com.example.Marker", "package com.example; public interface Marker<T> {}");

  /** A generic Iterable the writer brings, which a fold visits element by element. */
  private static final Source ROWS =
      new Source(
          "com.gen.Rows",
          """
          package com.gen;

          public final class Rows<T> implements Iterable<T> {
            @Override
            public java.util.Iterator<T> iterator() {
              return java.util.Collections.emptyIterator();
            }
          }
          """);

  /** A subtype written into the elements' own package, which only a sum type there can permit. */
  private static final Source CIRCLE =
      new Source(
          "com.example.Circle",
          "package com.example; public record Circle(double radius) implements Shape {}");

  /**
   * Writes the types a row names in its first round or once the type it needs exists. It runs ahead
   * of the optics processors, which claim their own annotations, so javac offers it the round
   * whatever the row declares.
   */
  @SupportedAnnotationTypes("*")
  private static final class TypeWriter extends AbstractProcessor {

    private final List<Source> sources;
    private final String prerequisite;
    private boolean written;

    TypeWriter(List<Source> sources) {
      this(sources, "");
    }

    TypeWriter(List<Source> sources, String prerequisite) {
      this.sources = sources;
      this.prerequisite = prerequisite;
    }

    @Override
    public SourceVersion getSupportedSourceVersion() {
      return SourceVersion.latestSupported();
    }

    @Override
    public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
      if (!written
          && !roundEnv.processingOver()
          && (prerequisite.isEmpty()
              || processingEnv.getElementUtils().getTypeElement(prerequisite) != null)) {
        written = true;
        sources.forEach(this::write);
      }
      return false;
    }

    private void write(Source source) {
      try (Writer writer = processingEnv.getFiler().createSourceFile(source.name()).openWriter()) {
        writer.write(source.text());
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      }
    }
  }

  /** Notes the simple names of the types each round brings, round by round. */
  @SupportedAnnotationTypes("*")
  private static final class RoundRoots extends AbstractProcessor {

    private final List<Set<String>> rounds = new ArrayList<>();

    @Override
    public SourceVersion getSupportedSourceVersion() {
      return SourceVersion.latestSupported();
    }

    @Override
    public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
      rounds.add(
          ElementFilter.typesIn(roundEnv.getRootElements()).stream()
              .map(type -> type.getSimpleName().toString())
              .collect(Collectors.toUnmodifiableSet()));
      return false;
    }

    /** The round, counted from one, that first brings a type of this simple name. */
    int first(String simpleName) {
      return IntStream.range(0, rounds.size())
              .filter(round -> rounds.get(round).contains(simpleName))
              .findFirst()
              .orElseThrow()
          + 1;
    }
  }

  /** An optics processor, with the tag its diagnostics carry. */
  enum Generator {
    LENSES("@GenerateLenses", LensProcessor::new),
    FOCUS("@GenerateFocus", FocusProcessor::new),
    GETTERS("@GenerateGetters", GetterProcessor::new),
    SETTERS("@GenerateSetters", SetterProcessor::new),
    FOLDS("@GenerateFolds", FoldProcessor::new),
    TRAVERSALS("@GenerateTraversals", TraversalProcessor::new),
    ISOS("@GenerateIsos", IsoProcessor::new),
    PRISMS("@GeneratePrisms", PrismProcessor::new);

    private final String tag;
    private final Supplier<Processor> processor;

    Generator(String tag, Supplier<Processor> processor) {
      this.tag = tag;
      this.processor = processor;
    }
  }

  /**
   * One shape an element can name what the writer brings in its first round, with the processor
   * that generates for it, and what the last round reports where no round brings it.
   */
  enum LaterRound {
    LENSES_COMPONENT(
        "@GenerateLenses over a component's type",
        Generator.LENSES,
        "Person",
        "Profile",
        record("Person", "@GenerateLenses", "Profile profile, String name")),
    FOCUS_COMPONENT(
        "@GenerateFocus over a component's type",
        Generator.FOCUS,
        "Person",
        "Profile",
        record("Person", "@GenerateFocus", "Profile profile, String name")),
    GETTERS_COMPONENT(
        "@GenerateGetters over a component's type",
        Generator.GETTERS,
        "Person",
        "Profile",
        record("Person", "@GenerateGetters", "Profile profile, String name")),
    SETTERS_COMPONENT(
        "@GenerateSetters over a component's type",
        Generator.SETTERS,
        "Person",
        "Profile",
        record("Person", "@GenerateSetters", "Profile profile, String name")),
    FOLDS_COMPONENT(
        "@GenerateFolds over a component's type, which a fold would take for one to iterate",
        Generator.FOLDS,
        "Person",
        "Profile",
        record("Person", "@GenerateFolds", "Profile profile, String name")),
    TRAVERSALS_ELEMENT(
        "@GenerateTraversals over a list's element type",
        Generator.TRAVERSALS,
        "Person",
        "Profile",
        record("Person", "@GenerateTraversals", "List<Profile> profiles, String name")),
    ISOS_RETURN(
        "@GenerateIsos over the iso a method returns, beside an overload it does not mark",
        Generator.ISOS,
        "profileId",
        "Profile",
        source(
            "com.example.Wrap",
            """
            package com.example;

            import com.gen.Profile;
            import org.higherkindedj.optics.Iso;
            import org.higherkindedj.optics.annotations.GenerateIsos;

            public final class Wrap {
              private Wrap() {}

              @GenerateIsos
              public static Iso<Profile, String> profileId() {
                return Iso.of(Profile::id, Profile::new);
              }

              public static String profileId(Profile profile) {
                return profile.id();
              }

              public static String name() {
                return "wrap";
              }
            }
            """)),
    PRISMS_BOUND(
        "@GeneratePrisms over a sum type's type-parameter bound",
        Generator.PRISMS,
        "Shape",
        "Tag, Tag in Square",
        source(
            "com.example.Shape",
            """
            package com.example;

            import com.gen.Tag;
            import org.higherkindedj.optics.annotations.GeneratePrisms;

            @GeneratePrisms
            public sealed interface Shape<T extends Tag> permits Shape.Square {
              record Square<T extends Tag>(T tag) implements Shape<T> {}
            }
            """)),
    PRISMS_PERMITTED(
        "@GeneratePrisms over a permitted subtype, its prisms written into another package",
        Generator.PRISMS,
        "Shape",
        "Circle",
        List.of(CIRCLE),
        source(
            "com.example.Shape",
            """
            package com.example;

            import org.higherkindedj.optics.annotations.GeneratePrisms;

            @GeneratePrisms(targetPackage = "com.example.optics")
            public sealed interface Shape permits Circle, Square {}
            """),
        source(
            "com.example.Square",
            """
            package com.example;

            public record Square(double side) implements Shape {}
            """)),
    TYPE_ARGUMENTS(
        "a type argument, an array component and a wildcard's bounds",
        Generator.LENSES,
        "Person",
        "Profile",
        record(
            "Person",
            "@GenerateLenses",
            "Optional<Profile> profile, Profile[] history, List<? extends Profile> readers,"
                + " List<? super Profile> writers, List<?> others")),
    RECORD_BOUND(
        "a record's type-parameter bound",
        Generator.LENSES,
        "Box",
        "Tag",
        source(
            "com.example.Box",
            """
            package com.example;

            import com.gen.Tag;
            import org.higherkindedj.optics.annotations.GenerateLenses;

            @GenerateLenses
            public record Box<T extends Tag>(T value, String name) {}
            """)),
    TYPE_USE_COMPONENT(
        "a type-use annotation on a component, which would be left off",
        Generator.LENSES,
        "Person",
        "Tagged",
        record("Person", "@GenerateLenses", "@Tagged String name, int age")),
    TYPE_USE_ARGUMENT(
        "a type-use annotation on a type argument, which would be left off",
        Generator.LENSES,
        "Person",
        "Tagged",
        record("Person", "@GenerateLenses", "Optional<@Tagged String> name, int age")),
    TYPE_USE_VALUE(
        "a constant a type-use annotation sets, which would leave the annotation off",
        Generator.LENSES,
        "Person",
        "a value of @Sized's value() on name",
        record("Person", "@GenerateLenses", "@Sized(Pkgs.DEPTH) String name"),
        source(
            "com.example.Sized",
            """
            package com.example;

            import java.lang.annotation.ElementType;
            import java.lang.annotation.Target;

            @Target(ElementType.TYPE_USE)
            public @interface Sized {
              int value();
            }
            """)),
    OWN_CONSTANT(
        "a constant the element's own annotation sets, which could not be read",
        Generator.LENSES,
        "Person",
        "a value of @GenerateLenses's targetPackage()",
        record(
            "Person",
            "@SuppressWarnings(\"unused\") @GenerateLenses(targetPackage = Pkgs.OPTICS)",
            "String name")),
    ISOS_CONSTANT(
        "a constant a method's own annotation sets, which could not be read",
        Generator.ISOS,
        "same",
        "a value of @GenerateIsos's targetPackage()",
        source(
            "com.example.Wrap",
            """
            package com.example;

            import com.gen.Pkgs;
            import org.higherkindedj.optics.Iso;
            import org.higherkindedj.optics.annotations.GenerateIsos;

            public final class Wrap {
              private Wrap() {}

              @GenerateIsos(targetPackage = Pkgs.OPTICS)
              public static Iso<String, String> same() {
                return Iso.of(text -> text, text -> text);
              }
            }
            """)),
    FOCUS_SETTINGS(
        "a constant in the list of components a record's navigators are kept to",
        Generator.FOCUS,
        "Person",
        "a value of @GenerateFocus's includeFields()",
        record(
            "Person",
            "@GenerateFocus(includeFields = {Pkgs.FIELD})",
            "Address address, String name"),
        record("Address", "@GenerateFocus", "String street")),
    NAVIGATED_COMPONENT(
        "a component of a record a navigator steps into",
        Generator.FOCUS,
        "Person",
        "Profile in Address",
        record(
            "Person",
            "@GenerateFocus(includeFields = {\"address\"})",
            "Address address, String name"),
        record("Address", "@GenerateFocus", "Profile owner, String street")),
    NAVIGATED_SETTINGS(
        "a constant the settings of a record a navigator steps into set",
        Generator.FOCUS,
        "Person",
        "a value of @GenerateFocus's targetPackage() on Address",
        record("Person", "@GenerateFocus", "Address address, String name"),
        record("Address", "@GenerateFocus(targetPackage = Pkgs.OPTICS)", "String street")),
    NAVIGATED_COMPONENT_VALUE(
        "a constant a type-use annotation sets on a component of a record a navigator steps into",
        Generator.FOCUS,
        "Person",
        "a value of @Sized's value() on street in Address",
        record("Person", "@GenerateFocus", "Address address, String name"),
        record("Address", "@GenerateFocus", "@Sized(Pkgs.DEPTH) String street"),
        source(
            "com.example.Sized",
            """
            package com.example;

            import java.lang.annotation.ElementType;
            import java.lang.annotation.Target;

            @Target(ElementType.TYPE_USE)
            public @interface Sized {
              int value();
            }
            """)),
    TYPE_USE_NESTED(
        "a class literal an annotation nested in a type-use annotation sets",
        Generator.LENSES,
        "Holder",
        "a value of @Outer's value() on name",
        record("Holder", "@GenerateLenses", "@Outer(@Inner(Profile.class)) String name, int n"),
        source(
            "com.example.Outer",
            """
            package com.example;

            import java.lang.annotation.ElementType;
            import java.lang.annotation.Target;

            @Target(ElementType.TYPE_USE)
            public @interface Outer {
              Inner value();
            }
            """),
        source(
            "com.example.Inner",
            """
            package com.example;

            public @interface Inner {
              Class<?> value();
            }
            """));

    private final String description;
    private final Generator generator;
    private final String element;
    private final String awaited;
    private final List<Source> written;
    private final List<JavaFileObject> sources;

    LaterRound(
        String description,
        Generator generator,
        String element,
        String awaited,
        JavaFileObject... sources) {
      this(description, generator, element, awaited, List.of(), sources);
    }

    LaterRound(
        String description,
        Generator generator,
        String element,
        String awaited,
        List<Source> extra,
        JavaFileObject... sources) {
      this.description = description;
      this.generator = generator;
      this.element = element;
      this.awaited = awaited;
      this.written = Stream.concat(WRITTEN.stream(), extra.stream()).toList();
      this.sources = List.of(sources);
    }

    @Override
    public String toString() {
      return description;
    }
  }

  /**
   * A record in {@code com.example} with the given annotations and components, importing what the
   * writer brings.
   */
  private static JavaFileObject record(String name, String annotations, String components) {
    return source(
        "com.example." + name,
        """
        package com.example;

        import com.gen.Pkgs;
        import com.gen.Profile;
        import com.gen.Tagged;
        import java.util.List;
        import java.util.Optional;
        import org.higherkindedj.optics.annotations.GenerateFocus;
        import org.higherkindedj.optics.annotations.GenerateFolds;
        import org.higherkindedj.optics.annotations.GenerateGetters;
        import org.higherkindedj.optics.annotations.GenerateLenses;
        import org.higherkindedj.optics.annotations.GenerateSetters;
        import org.higherkindedj.optics.annotations.GenerateTraversals;

        %s
        public record %s(%s) {}
        """
            .formatted(annotations, name, components));
  }

  private static JavaFileObject source(String name, String body) {
    return JavaFileObjects.forSourceString(name, body);
  }

  /**
   * Whether a diagnostic carries a report, read without {@code com.gen}, the package the sources
   * import their unresolved names from. JDK 27's javac gives an unresolved import its package
   * ({@code com.gen.Profile}); earlier releases give the name as written, and both are the name the
   * report is meant to give.
   */
  private static boolean reports(String diagnostic, String report) {
    return diagnostic.replace("com.gen.", "").contains(report.replace("com.gen.", ""));
  }

  /** The optics sources a compilation generated, by file name, leaving out what was written. */
  private static Map<String, String> opticsSourcesOf(
      Compilation compilation, List<Source> written) {
    Set<String> writtenFiles =
        written.stream()
            .map(source -> "/SOURCE_OUTPUT/" + source.name().replace('.', '/') + ".java")
            .collect(Collectors.toSet());
    return compilation.generatedSourceFiles().stream()
        .filter(file -> !writtenFiles.contains(file.getName()))
        .collect(Collectors.toMap(JavaFileObject::getName, OpticsRoundsTest::contents));
  }

  private static String contents(JavaFileObject file) {
    try {
      return file.getCharContent(true).toString();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  @Nested
  @DisplayName("Each shape an element can name what a later round brings")
  class LaterRounds {

    @ParameterizedTest(name = "{0}")
    @EnumSource(LaterRound.class)
    @DisplayName("an element waits for the round that brings what it names")
    void anElementWaitsForWhatALaterRoundBrings(LaterRound later) {
      Compilation compilation =
          javac()
              .withProcessors(new TypeWriter(later.written), later.generator.processor.get())
              .withOptions("-Xlint:unchecked,rawtypes", "-Werror")
              .compile(later.sources);
      Compilation byHand =
          javac()
              .withProcessors(later.generator.processor.get())
              .withOptions("-Xlint:unchecked,rawtypes", "-Werror")
              .compile(
                  Stream.concat(later.sources.stream(), later.written.stream().map(Source::byHand))
                      .toList());

      assertThat(compilation).succeededWithoutWarnings();
      assertThat(byHand).succeededWithoutWarnings();
      Map<String, String> generated = opticsSourcesOf(compilation, later.written);
      Assertions.assertThat(generated).isNotEmpty().isEqualTo(opticsSourcesOf(byHand, List.of()));
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(LaterRound.class)
    @DisplayName(
        "an element reports what it names that no round brings, not errors in generated code")
    void anElementReportsWhatNoRoundBrings(LaterRound later) {
      Compilation compilation =
          javac().withProcessors(later.generator.processor.get()).compile(later.sources);

      assertThat(compilation).failed();
      String report =
          later.generator.tag
              + ": generated nothing for '"
              + later.element
              + "', as no round of this compilation resolved what it names: "
              + later.awaited
              + ".";
      Assertions.assertThat(compilation.errors())
          .filteredOn(error -> reports(error.getMessage(null), report))
          .singleElement()
          .extracting(error -> error.getSource().getName())
          .isEqualTo(later.sources.getFirst().getName());
      Assertions.assertThat(compilation.errors())
          .noneMatch(
              error ->
                  error.getSource() != null
                      && error.getSource().getName().startsWith("/SOURCE_OUTPUT/"));
    }
  }

  /**
   * A record or an imported class whose generated optics turn on what a class another element
   * generates is. Where that element is built beside it, javac's error type for the class passes
   * for any type, so what is generated is held to what it is with the class on the classpath.
   */
  enum CompanionShape {
    FOLD_OF_A_COMPANION(
        "a fold of another record's companion",
        "BasketFolds",
        "Fold<Basket, ItemGetters> held()",
        true,
        record("Basket", "@GenerateFolds", "String id, ItemGetters held")),
    FOLD_OF_AN_IMPORTED_CLASS(
        "a fold of a class an importer writes",
        "BasketFolds",
        "Fold<Basket, AddressLenses> held()",
        true,
        record("Basket", "@GenerateFolds", "String id, AddressLenses held")),
    FOLD_OVER_A_LIST(
        "a fold over a list of another record's companion",
        "BasketFolds",
        "Fold<Basket, ItemGetters> held()",
        true,
        record("Basket", "@GenerateFolds", "String id, List<ItemGetters> held")),
    FOLD_OF_A_NAVIGATOR(
        "a fold of a navigator nested in another record's companion",
        "BasketFolds",
        "Fold<Basket, OrderFocus.TownNavigator<Order>> held()",
        true,
        record("Basket", "@GenerateFolds", "OrderFocus.TownNavigator<Order> held")),
    LENS_OF_A_NAVIGATOR(
        "a lens of a navigator nested in another record's companion",
        "BasketLenses",
        "Lens<Basket, OrderFocus.TownNavigator<Order>> held()",
        true,
        record("Basket", "@GenerateLenses", "OrderFocus.TownNavigator<Order> held")),
    TAKES_STRING("a wither taking a String", false, "AddressLenses", "String"),
    TAKES_THE_CLASS("a wither taking the class", true, "AddressLenses", "AddressLenses"),
    TAKES_IT_IN_FULL(
        "a wither naming the class in full", true, "AddressLenses", "com.example.AddressLenses"),
    READS_IT_IN_FULL(
        "an accessor naming the class in full", true, "com.example.AddressLenses", "AddressLenses"),
    TAKES_ANOTHER(
        "a wither taking another class not written yet", false, "AddressLenses", "StreetLenses"),
    LIST_OF_STRING(
        "a list of the class, and one of String", false, "List<AddressLenses>", "List<String>"),
    LIST_OF_IT("a list of the class", true, "List<AddressLenses>", "List<AddressLenses>"),
    OTHER_CONTAINER(
        "a list of the class, and an Optional",
        false,
        "List<AddressLenses>",
        "Optional<AddressLenses>"),
    CONTAINED("the class, and a list of it", false, "AddressLenses", "List<AddressLenses>"),
    SAME_BOUND(
        "a wildcard the class bounds",
        true,
        "List<? extends AddressLenses>",
        "List<? extends AddressLenses>"),
    SAME_LOWER_BOUND(
        "a wildcard the class bounds below",
        true,
        "List<? super AddressLenses>",
        "List<? super AddressLenses>"),
    OTHER_BOUND(
        "a wildcard the class bounds above, and one it bounds below",
        false,
        "List<? extends AddressLenses>",
        "List<? super AddressLenses>"),
    BOUND_AND_NONE(
        "a wildcard the class bounds, and one nothing does",
        false,
        "List<? extends AddressLenses>",
        "List<?>"),
    LOWER_BOUND_AND_NONE(
        "a wildcard nothing bounds, and one the class bounds below",
        false,
        "List<?>",
        "List<? super AddressLenses>"),
    BOUNDED_BY_OBJECT(
        "a wildcard nothing bounds, and one Object does, beside the class",
        true,
        "Map<?, AddressLenses>",
        "Map<? extends Object, AddressLenses>"),
    BOUNDED_AS_THE_PARAMETER_IS(
        "a wildcard nothing bounds, and one its type parameter's bound does, beside the class",
        true,
        "Box<?, AddressLenses>",
        "Box<? extends Number, AddressLenses>"),
    BOUNDED_MORE_TIGHTLY(
        "a wildcard nothing bounds, and one bounded more tightly, beside the class",
        false,
        "Box<?, AddressLenses>",
        "Box<? extends Integer, AddressLenses>"),
    BOUNDED_BY_A_VARIABLE(
        "a wildcard a type variable bounds, beside the class",
        true,
        "Map<? extends T, AddressLenses>",
        "Map<? extends T, AddressLenses>"),
    RAW("a raw list, and one of the class", false, "List", "List<AddressLenses>"),
    ENCLOSED_BY_IT(
        "an inner class of a class over the class, and over String",
        false,
        "Outer<AddressLenses>.Inner",
        "Outer<String>.Inner"),
    INNER_OVER_IT(
        "a generic inner class of a generic class, over the class",
        true,
        "Outer<String>.Holding<AddressLenses>",
        "Outer<String>.Holding<AddressLenses>"),
    INNER_ENCLOSED_BY_IT(
        "a generic inner class of a class over the class",
        true,
        "Outer<AddressLenses>.Holding<String>",
        "Outer<AddressLenses>.Holding<String>"),
    ARRAY("an array of the class", true, "AddressLenses[]", "AddressLenses[]"),
    TYPE_VARIABLE(
        "a type variable beside the class", true, "Map<T, AddressLenses>", "Map<T, AddressLenses>"),
    RETURNS_THE_CLASS(
        "a wither handing back the class", false, "String", "String", "AddressLenses"),
    RETURNS_ITS_OWN_CLASS_OF_IT(
        "a wither handing back its own class, over the class",
        false,
        "String",
        "String",
        "Person<AddressLenses>"),
    RETURNS_A_SUBTYPE_OF_IT(
        "a wither handing back a subtype over the class",
        false,
        "String",
        "String",
        "Sub<AddressLenses>"),
    RETURNS_A_SUBTYPE("a wither handing back a subtype", true, "String", "String", "Sub<T>"),
    RETURNS_A_VARIABLE_BOUNDED_BY_IT(
        "a wither handing back a type variable the class bounds",
        false,
        "String",
        "String",
        "<S extends AddressLenses> S"),
    RETURNS_A_VARIABLE_BOUNDED_THROUGH_ANOTHER(
        "a wither handing back a type variable the class bounds through another",
        false,
        "String",
        "String",
        "<R extends AddressLenses, S extends R> S"),
    RETURNS_A_VARIABLE_BOUNDED_BY_ITS_OWN_CLASS_OF_IT(
        "a wither handing back a type variable its own class bounds, over the class",
        false,
        "String",
        "String",
        "<S extends Person<AddressLenses>> S"),
    RETURNS_A_VARIABLE(
        "a wither handing back a type variable its own class bounds",
        true,
        "String",
        "String",
        "<S extends Person<T>> S"),
    RETURNS_NOTHING("a wither handing back nothing", false, "String", "String", "void");

    private final String description;
    private final String generated;
    private final String optic;
    private final boolean written;
    private final List<JavaFileObject> sources;

    CompanionShape(
        String description,
        String generated,
        String optic,
        boolean written,
        JavaFileObject... sources) {
      this.description = description;
      this.generated = generated;
      this.optic = optic;
      this.written = written;
      this.sources = List.of(sources);
    }

    CompanionShape(String description, boolean written, String read, String taken) {
      this(description, written, read, taken, "Person<T>");
    }

    /** An imported class with a {@code name} lens, and one for {@code held} where it pairs. */
    CompanionShape(
        String description, boolean written, String read, String taken, String returned) {
      this(
          "an import: " + description,
          "PersonLenses",
          " held()",
          written,
          source(
              "com.example.Person",
              """
              package com.example;

              import java.util.List;
              import java.util.Map;
              import java.util.Optional;

              public abstract class Person<T> {
                public abstract String name();
                public abstract Person<T> withName(String name);
                public abstract %s held();
                public abstract %s withHeld(%s held);
              }

              abstract class Sub<T> extends Person<T> {}

              class Box<N extends Number, A> {}

              class Outer<T> {
                class Inner {}

                class Holding<U> {}
              }
              """
                  .formatted(read, returned, taken)),
          source(
              "com.example.PersonImports",
              """
              package com.example;

              import org.higherkindedj.optics.annotations.ImportOptics;

              @ImportOptics({Person.class})
              class PersonImports {}
              """));
    }

    @Override
    public String toString() {
      return description;
    }
  }

  @Nested
  @DisplayName("A companion is never waited for")
  class Companions {

    @Test
    @DisplayName("a record naming its own companions does not wait for them")
    void aRecordNamingItsOwnCompanionsDoesNotWait() {
      // The companions are written once the record is generated, so waiting for them would never
      // end. Each is named in the package its annotation writes it into, and each processor takes
      // the other's for one the round generates too, as another optics annotation asks for it.
      Compilation compilation =
          javac()
              .withProcessors(new LensProcessor(), new FocusProcessor(), new GetterProcessor())
              .compile(
                  source(
                      "com.example.Person",
                      """
                      package com.example;

                      import org.higherkindedj.optics.annotations.GenerateFocus;
                      import org.higherkindedj.optics.annotations.GenerateGetters;
                      import org.higherkindedj.optics.annotations.GenerateLenses;

                      @GenerateLenses
                      @GenerateFocus(targetPackage = "com.example.optics")
                      @GenerateGetters(targetPackage = "")
                      public record Person(
                          String name,
                          com.example.PersonLenses lenses,
                          com.example.optics.PersonFocus focus,
                          com.example.PersonGetters getters) {}
                      """));

      assertThat(compilation).succeeded();
      assertThat(compilation).generatedSourceFile("com.example.PersonLenses").isNotNull();
      assertThat(compilation).generatedSourceFile("com.example.optics.PersonFocus").isNotNull();
      assertThat(compilation).generatedSourceFile("com.example.PersonGetters").isNotNull();
    }

    @Test
    @DisplayName("a record bounded by a type that names a companion still gets its navigator")
    void aRecordBoundedByATypeNamingACompanionGetsItsNavigator() {
      // PersonFocus is not written yet when Order's navigator is, so it reads as unresolved there.
      Compilation compilation =
          javac()
              .withProcessors(new FocusProcessor())
              .compile(
                  MARKER,
                  source(
                      "com.example.Person",
                      """
                      package com.example;

                      import org.higherkindedj.optics.annotations.GenerateFocus;

                      @GenerateFocus
                      public record Person(String name) {}
                      """),
                  source(
                      "com.example.Tag",
                      """
                      package com.example;

                      public interface Tag extends Marker<PersonFocus> {}
                      """),
                  source(
                      "com.example.Box",
                      """
                      package com.example;

                      import org.higherkindedj.optics.annotations.GenerateFocus;

                      @GenerateFocus
                      public record Box<T extends Tag>(String label) {}
                      """),
                  source(
                      "com.example.Order",
                      """
                      package com.example;

                      import org.higherkindedj.optics.annotations.GenerateFocus;

                      @GenerateFocus
                      public record Order(Box<Tag> box) {}
                      """));

      assertThat(compilation).succeededWithoutWarnings();
      assertThat(compilation)
          .generatedSourceFile("com.example.OrderFocus")
          .contentsAsUtf8String()
          .contains("BoxNavigator<Order, Tag> box()");
    }

    @Test
    @DisplayName("a record and an importer naming each other's companions are each generated")
    void aRecordAndAnImporterNamingEachOthersCompanionsAreEachGenerated() {
      // Person names, in full, the AddressLenses the importer writes, and Address names the
      // PersonLenses the lens generator writes. The generator takes what an importer writes for a
      // class it need not wait for, so PersonLenses is written, and the importer then finds it.
      Compilation compilation =
          javac()
              .withProcessors(new LensProcessor(), new ImportOpticsProcessor())
              .compile(
                  source(
                      "com.example.Person",
                      """
                      package com.example;

                      import org.higherkindedj.optics.annotations.GenerateLenses;

                      @GenerateLenses
                      public record Person(String name)
                          implements Marker<com.example.AddressLenses> {}
                      """),
                  source(
                      "com.example.Address",
                      """
                      package com.example;

                      public record Address(String street) implements Marker<PersonLenses> {}
                      """),
                  source(
                      "com.example.Imports",
                      """
                      package com.example;

                      import org.higherkindedj.optics.annotations.ImportOptics;

                      @ImportOptics({Address.class})
                      public interface Imports {}
                      """),
                  MARKER);

      assertThat(compilation).succeededWithoutWarnings();
      assertThat(compilation).generatedSourceFile("com.example.PersonLenses").isNotNull();
      assertThat(compilation).generatedSourceFile("com.example.AddressLenses").isNotNull();
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(CompanionShape.class)
    @DisplayName(
        "optics naming another element's generated class are the same as with it on the classpath")
    void whatNamesAnotherElementsClassIsGeneratedAsOnTheClasspath(
        CompanionShape shape, @TempDir Path temp) throws IOException {
      List<JavaFileObject> others =
          List.of(
              record("Item", "@GenerateGetters", "String name"),
              record("Address", "", "String street"),
              record("Street", "", "String name"),
              record("Town", "@GenerateFocus", "String name"),
              record("Order", "@GenerateFocus(generateNavigators = true)", "Town town"),
              source(
                  "com.example.Imports",
                  """
                  package com.example;

                  import org.higherkindedj.optics.annotations.ImportOptics;

                  @ImportOptics({Address.class, Street.class})
                  public interface Imports {}
                  """));

      Compilation beside =
          compileOptics(List.of(), Stream.concat(others.stream(), shape.sources.stream()).toList());
      Compilation library = compileOptics(List.of(), others);
      assertThat(library).succeededWithoutWarnings();
      Compilation onClasspath =
          compileOptics(
              List.of(GeneratorTestHelper.classDirectory(library, temp.resolve("library"))),
              shape.sources);

      assertThat(beside).succeededWithoutWarnings();
      assertThat(onClasspath).succeededWithoutWarnings();
      String generated = generatedSource(beside, shape.generated);
      Assertions.assertThat(generated).isEqualTo(generatedSource(onClasspath, shape.generated));
      Assertions.assertThat(generated.contains(shape.optic)).isEqualTo(shape.written);
    }

    private static Compilation compileOptics(List<Path> classes, List<JavaFileObject> sources) {
      return javac()
          .withProcessors(
              new TypeWriter(WRITTEN),
              new GetterProcessor(),
              new FoldProcessor(),
              new LensProcessor(),
              new FocusProcessor(),
              new ImportOpticsProcessor())
          .withClasspath(GeneratorTestHelper.classpathWith(classes.toArray(Path[]::new)))
          .compile(sources);
    }

    private static String generatedSource(Compilation compilation, String name) {
      return contents(compilation.generatedSourceFile("com.example." + name).orElseThrow());
    }

    @Test
    @DisplayName("a type of another package named like a companion, written in full, is waited for")
    void aTypeOfAnotherPackageNamedLikeACompanionIsWaitedFor() {
      // com.gen.ItemGetters is named like Item's companion, but names another package than the
      // one that companion is written into. So Basket waits for it, and folds it as the class it
      // is, rather than as something to iterate.
      Source itemGetters =
          new Source("com.gen.ItemGetters", "package com.gen; public final class ItemGetters {}");
      Compilation compilation =
          javac()
              .withProcessors(
                  new TypeWriter(Stream.concat(WRITTEN.stream(), Stream.of(itemGetters)).toList()),
                  new GetterProcessor(),
                  new FoldProcessor())
              .compile(
                  record("Item", "@GenerateGetters", "String name"),
                  record("Basket", "@GenerateFolds", "com.gen.ItemGetters item"));

      assertThat(compilation).succeededWithoutWarnings();
      assertThat(compilation)
          .generatedSourceFile("com.example.BasketFolds")
          .contentsAsUtf8String()
          .contains("Fold<Basket, ItemGetters> item()");
    }

    @Test
    @DisplayName("a record naming its own navigator, nested in its companion, does not wait for it")
    void aRecordNamingItsOwnNavigatorDoesNotWait() {
      Compilation compilation =
          javac()
              .withProcessors(new FocusProcessor())
              .compile(
                  source(
                      "com.example.Person",
                      """
                      package com.example;

                      import org.higherkindedj.optics.annotations.GenerateFocus;

                      @GenerateFocus
                      public record Person(Address address, String name)
                          implements Marker<PersonFocus.AddressNavigator<Person>> {}
                      """),
                  source(
                      "com.example.Address",
                      """
                      package com.example;

                      import org.higherkindedj.optics.annotations.GenerateFocus;

                      @GenerateFocus
                      public record Address(String street) {}
                      """),
                  MARKER);

      assertThat(compilation).succeeded();
      assertThat(compilation).generatedSourceFile("com.example.PersonFocus").isNotNull();
    }

    @Test
    @DisplayName(
        "two records naming each other's companions from two processors wait for nothing else")
    void twoRecordsNamingEachOthersCompanionsDoNotWait() {
      // Each processor takes the companion the other annotation asks for as one it need not wait
      // for, in the first round, where both wait for Profile, and in the second, as each keeps the
      // companions of every element it has met.
      Compilation compilation =
          javac()
              .withProcessors(new TypeWriter(WRITTEN), new LensProcessor(), new FocusProcessor())
              .compile(
                  source(
                      "com.example.A",
                      """
                      package com.example;

                      import com.gen.Profile;
                      import org.higherkindedj.optics.annotations.GenerateLenses;

                      @GenerateLenses
                      public record A(Profile profile) implements Marker<BFocus> {}
                      """),
                  source(
                      "com.example.B",
                      """
                      package com.example;

                      import com.gen.Profile;
                      import org.higherkindedj.optics.annotations.GenerateFocus;

                      @GenerateFocus
                      public record B(Profile profile) implements Marker<ALenses> {}
                      """),
                  MARKER);

      assertThat(compilation).succeeded();
      assertThat(compilation).generatedSourceFile("com.example.ALenses").isNotNull();
      assertThat(compilation).generatedSourceFile("com.example.BFocus").isNotNull();
    }

    @Test
    @DisplayName("a class's @GenerateIsos methods wait together and land in one iso class")
    void aClassesIsoMethodsWaitTogether() throws IOException {
      // 'same' resolves in the first round and 'profileId' only once Profile is written, so 'same'
      // is held with it: written alone, it would take the iso class's name from its sibling.
      Compilation compilation =
          javac()
              .withProcessors(new TypeWriter(WRITTEN), new IsoProcessor())
              .compile(
                  source(
                      "com.example.Conv",
                      """
                      package com.example;

                      import com.gen.Profile;
                      import org.higherkindedj.optics.Iso;
                      import org.higherkindedj.optics.annotations.GenerateIsos;

                      public final class Conv {
                        private Conv() {}

                        @GenerateIsos
                        public static Iso<String, String> same() {
                          return Iso.of(text -> text, text -> text);
                        }

                        @GenerateIsos
                        public static Iso<Profile, String> profileId() {
                          return Iso.of(Profile::id, Profile::new);
                        }
                      }
                      """));

      assertThat(compilation).succeeded();
      String isos =
          compilation
              .generatedSourceFile("com.example.ConvIsos")
              .orElseThrow()
              .getCharContent(true)
              .toString();
      Assertions.assertThat(isos)
          .containsSubsequence(
              "public static final Iso<Profile, String> profileId",
              "public static final Iso<String, String> same");
    }

    @Test
    @DisplayName("a held @GenerateIsos method is not reported beside the one it waited with")
    void aHeldIsoMethodIsNotReported() {
      Compilation compilation =
          javac()
              .withProcessors(new IsoProcessor())
              .compile(
                  source(
                      "com.example.Conv",
                      """
                      package com.example;

                      import org.higherkindedj.optics.Iso;
                      import org.higherkindedj.optics.annotations.GenerateIsos;

                      public final class Conv {
                        private Conv() {}

                        @GenerateIsos
                        public static Iso<String, String> same() {
                          return Iso.of(text -> text, text -> text);
                        }

                        @GenerateIsos
                        public static Iso<Missing, String> nowhere() {
                          return null;
                        }
                      }
                      """));

      assertThat(compilation).failed();
      assertThat(compilation).hadErrorContaining("generated nothing for 'nowhere'");
      Assertions.assertThat(compilation.errors())
          .noneMatch(error -> error.getMessage(null).contains("generated nothing for 'same'"));
    }

    @Test
    @DisplayName(
        "two records naming each other's companions in full, in a later-round package, do not wait")
    void twoRecordsNamingEachOthersCompanionsInALaterRoundPackageDoNotWait() {
      // Neither processor can read where the other's companion is written until Pkgs resolves, and
      // neither meets the other's record again once it does, so each takes any part of a name
      // matching that companion's simple name for it.
      Compilation compilation =
          javac()
              .withProcessors(new TypeWriter(WRITTEN), new LensProcessor(), new FocusProcessor())
              .compile(
                  source(
                      "com.example.A",
                      """
                      package com.example;

                      import com.gen.Pkgs;
                      import org.higherkindedj.optics.annotations.GenerateLenses;

                      @GenerateLenses(targetPackage = Pkgs.OPTICS)
                      public record A(String name) implements Marker<com.example.optics.BFocus> {}
                      """),
                  source(
                      "com.example.B",
                      """
                      package com.example;

                      import com.gen.Pkgs;
                      import org.higherkindedj.optics.annotations.GenerateFocus;

                      @GenerateFocus(targetPackage = Pkgs.OPTICS)
                      public record B(String name) implements Marker<com.example.optics.ALenses> {}
                      """),
                  MARKER);

      assertThat(compilation).succeeded();
      assertThat(compilation).generatedSourceFile("com.example.optics.ALenses").isNotNull();
      assertThat(compilation).generatedSourceFile("com.example.optics.BFocus").isNotNull();
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Generator.class)
    @DisplayName("an element naming its own companion does not wait for it, whichever generator")
    void anElementNamingItsOwnCompanionDoesNotWait(Generator generator) {
      // Each generator's companion is named as that generator names it, so a name its element
      // writes for it is taken for one this round generates.
      String suffix = generator.tag.substring("@Generate".length());
      JavaFileObject element =
          switch (generator) {
            case ISOS ->
                source(
                    "com.example.Wrap",
                    """
                    package com.example;

                    import org.higherkindedj.optics.Iso;
                    import org.higherkindedj.optics.annotations.GenerateIsos;

                    public final class Wrap {
                      private Wrap() {}

                      @GenerateIsos
                      public static Iso<String, WrapIsos> same() {
                        return Iso.of(text -> null, isos -> "");
                      }
                    }
                    """);
            case PRISMS ->
                source(
                    "com.example.Shape",
                    """
                    package com.example;

                    import org.higherkindedj.optics.annotations.GeneratePrisms;

                    @GeneratePrisms
                    public sealed interface Shape extends Marker<ShapePrisms> permits Shape.Square {
                      record Square(double side) implements Shape {}
                    }
                    """);
            default ->
                source(
                    "com.example.Person",
                    """
                    package com.example;

                    import org.higherkindedj.optics.annotations.Generate%s;

                    @Generate%s
                    public record Person(String name) implements Marker<Person%s> {}
                    """
                        .formatted(suffix, suffix, suffix));
          };
      String owner =
          switch (generator) {
            case ISOS -> "Wrap";
            case PRISMS -> "Shape";
            default -> "Person";
          };

      Compilation compilation =
          javac().withProcessors(generator.processor.get()).compile(element, MARKER);

      assertThat(compilation).succeeded();
      assertThat(compilation).generatedSourceFile("com.example." + owner + suffix).isNotNull();
    }

    @Test
    @DisplayName(
        "a record importing its own companion from the package it is written into does not wait")
    void aRecordImportingItsOwnCompanionDoesNotWait() {
      // The simple name is a companion's, however it was imported, so the record does not wait
      // for it.
      Compilation compilation =
          javac()
              .withProcessors(new LensProcessor())
              .compile(
                  source(
                      "com.example.Person",
                      """
                      package com.example;

                      import com.example.optics.PersonLenses;
                      import org.higherkindedj.optics.annotations.GenerateLenses;

                      @GenerateLenses(targetPackage = "com.example.optics")
                      public record Person(String name) implements Marker<PersonLenses> {}
                      """),
                  MARKER);

      assertThat(compilation).succeeded();
      assertThat(compilation).generatedSourceFile("com.example.optics.PersonLenses").isNotNull();
    }

    @Test
    @DisplayName(
        "a companion a reached record imports from the element's target package is not awaited")
    void aCompanionImportedInAReachedRecordIsNotAwaited() {
      // Address names Person's companion by the simple name it imports from the package Person's
      // companion is written into, and Person, reaching Address, does not wait for it there.
      Compilation compilation =
          javac()
              .withProcessors(new LensProcessor())
              .compile(
                  source(
                      "com.example.Person",
                      """
                      package com.example;

                      import org.higherkindedj.optics.annotations.GenerateLenses;

                      @GenerateLenses(targetPackage = "com.example.optics")
                      public record Person(String name, Address address) {}
                      """),
                  source(
                      "com.example.Address",
                      """
                      package com.example;

                      import com.example.optics.PersonLenses;

                      public record Address(String street) implements Marker<PersonLenses> {}
                      """),
                  MARKER);

      assertThat(compilation).succeeded();
      assertThat(compilation).generatedSourceFile("com.example.optics.PersonLenses").isNotNull();
    }

    @Test
    @DisplayName("records reaching each other, each importing its own companion, do not wait")
    void recordsReachingEachOtherImportingTheirOwnCompanionsDoNotWait() {
      Compilation compilation =
          javac()
              .withProcessors(new LensProcessor())
              .compile(
                  source(
                      "com.example.Person",
                      """
                      package com.example;

                      import com.example.optics.PersonLenses;
                      import org.higherkindedj.optics.annotations.GenerateLenses;

                      @GenerateLenses(targetPackage = "com.example.optics")
                      public record Person(String name, Team team) implements Marker<PersonLenses> {}
                      """),
                  source(
                      "com.example.Team",
                      """
                      package com.example;

                      import com.example.optics.TeamLenses;
                      import java.util.List;
                      import org.higherkindedj.optics.annotations.GenerateLenses;

                      @GenerateLenses(targetPackage = "com.example.optics")
                      public record Team(List<Person> members) implements Marker<TeamLenses> {}
                      """),
                  MARKER);

      assertThat(compilation).succeeded();
      assertThat(compilation).generatedSourceFile("com.example.optics.PersonLenses").isNotNull();
      assertThat(compilation).generatedSourceFile("com.example.optics.TeamLenses").isNotNull();
    }

    @Test
    @DisplayName("two records importing each other's companions from a target package do not wait")
    void twoRecordsImportingEachOthersCompanionsDoNotWait() {
      Compilation compilation =
          javac()
              .withProcessors(new LensProcessor())
              .compile(
                  source(
                      "com.example.A",
                      """
                      package com.example;

                      import com.example.optics.BLenses;
                      import org.higherkindedj.optics.annotations.GenerateLenses;

                      @GenerateLenses(targetPackage = "com.example.optics")
                      public record A(String x) implements Marker<BLenses> {}
                      """),
                  source(
                      "com.example.B",
                      """
                      package com.example;

                      import com.example.optics.ALenses;
                      import org.higherkindedj.optics.annotations.GenerateLenses;

                      @GenerateLenses(targetPackage = "com.example.optics")
                      public record B(String y) implements Marker<ALenses> {}
                      """),
                  MARKER);

      assertThat(compilation).succeeded();
      assertThat(compilation).generatedSourceFile("com.example.optics.ALenses").isNotNull();
      assertThat(compilation).generatedSourceFile("com.example.optics.BLenses").isNotNull();
    }

    @Test
    @DisplayName("a field list naming a component of a companion's type draws no warning")
    void aFieldListNamingACompanionTypedComponentDrawsNoWarning() {
      // The companion is not waited for, so the component's type has not resolved when the field
      // list is checked, and nothing can be said of a navigator into it.
      Compilation compilation =
          javac()
              .withProcessors(new LensProcessor(), new FocusProcessor())
              .withOptions("-Xlint:all,-processing", "-Werror")
              .compile(
                  source(
                      "com.example.Person",
                      """
                      package com.example;

                      import java.util.List;
                      import org.higherkindedj.optics.annotations.GenerateFocus;
                      import org.higherkindedj.optics.annotations.GenerateLenses;

                      @GenerateLenses
                      @GenerateFocus(includeFields = {"address", "lenses"})
                      public record Person(String name, Address address, List<PersonLenses> lenses) {}
                      """),
                  source(
                      "com.example.Address",
                      """
                      package com.example;

                      import org.higherkindedj.optics.annotations.GenerateFocus;

                      @GenerateFocus
                      public record Address(String street) {}
                      """));

      assertThat(compilation).succeededWithoutWarnings();
    }
  }

  @Nested
  @DisplayName("What an element's wait reads")
  class Reading {

    /**
     * An imported builder whose setter adds to a collection, and whose clear method empties it
     * first, each with the deprecation given.
     */
    private static List<JavaFileObject> archive(String setter, String clear) {
      return List.of(
          source(
              "com.example.Archive",
              """
              package com.example;

              import com.gen.Pkgs;
              import java.util.Collection;
              import java.util.List;

              public final class Archive {
                public List<String> getGones() { return List.of(); }
                public Builder toBuilder() { return new Builder(); }

                public static final class Builder {
                  %s public Builder gones(Collection<? extends String> more) { return this; }
                  %s public Builder clearGones() { return this; }
                  public Archive build() { return new Archive(); }
                }
              }
              """
                  .formatted(setter, clear)),
          source(
              "com.example.ArchiveOpticsSpec",
              """
              package com.example;

              import java.util.List;
              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ViaBuilder;

              @ImportOptics
              public interface ArchiveOpticsSpec extends OpticsSpec<Archive> {
                @ViaBuilder(getter = "getGones")
                Lens<Archive, List<String>> gones();
              }
              """));
    }

    /**
     * Imports the archive's optics. An imported lens calling a deprecated builder method draws
     * javac's warning, written by hand too, so the compilation is not run with {@code -Werror}.
     */
    private static Compilation importing(List<Source> written, List<JavaFileObject> sources) {
      return javac()
          .withProcessors(new TypeWriter(written), new ImportOpticsProcessor())
          .compile(sources);
    }

    @ParameterizedTest(name = "setter {0}, clear {1}")
    @org.junit.jupiter.params.provider.CsvSource(
        delimiter = '|',
        value = {
          "@Deprecated | @Deprecated(forRemoval = Pkgs.KEEP)",
          "@Deprecated(forRemoval = Pkgs.REMOVE) | @Deprecated(forRemoval = true)"
        })
    @DisplayName(
        "a builder's clear method deprecated by a constant a later round brings is chosen as it is"
            + " once the constant resolves")
    void aLaterForRemovalChoosesTheClearAsResolved(String setter, String clear) {
      List<JavaFileObject> sources = archive(setter, clear);
      Compilation compilation = importing(WRITTEN, sources);
      Compilation byHand =
          importing(
              List.of(),
              Stream.concat(sources.stream(), WRITTEN.stream().map(Source::byHand)).toList());

      assertThat(compilation).succeeded();
      assertThat(byHand).succeeded();
      Map<String, String> generated = opticsSourcesOf(compilation, WRITTEN);
      Assertions.assertThat(generated)
          .isNotEmpty()
          .isEqualTo(opticsSourcesOf(byHand, List.of()))
          .allSatisfy((name, text) -> Assertions.assertThat(text).contains("clearGones()"));
    }

    @Test
    @DisplayName("a clear method a later-round constant deprecates for removal is still called")
    void aLaterRemovalClearIsCalled() {
      // Until the constant resolves it may be false, which calls the clear, so the clear is called.
      Compilation compilation =
          importing(WRITTEN, archive("@Deprecated", "@Deprecated(forRemoval = Pkgs.REMOVE)"));

      assertThat(compilation).succeeded();
      Assertions.assertThat(opticsSourcesOf(compilation, WRITTEN))
          .isNotEmpty()
          .allSatisfy((name, text) -> Assertions.assertThat(text).contains("clearGones()"));
    }

    @Test
    @DisplayName(
        "a component deprecated for removal by a constant a later round brings is suppressed"
            + " whichever way it resolves")
    void aLaterForRemovalIsSuppressedBothWays() {
      // The generators do not wait for another library's annotation, so the lens reads the
      // component in the round its forRemoval is still javac's mark.
      Compilation compilation =
          javac()
              .withProcessors(new TypeWriter(WRITTEN), new LensProcessor())
              .withOptions("-Xlint:unchecked,rawtypes", "-Werror")
              .compile(
                  record(
                      "Point",
                      "@GenerateLenses",
                      "@Deprecated(forRemoval = Pkgs.REMOVE) int x, int y"));

      assertThat(compilation).succeededWithoutWarnings();
      Assertions.assertThat(
              contents(compilation.generatedSourceFile("com.example.PointLenses").orElseThrow()))
          .contains("@SuppressWarnings({\"deprecation\", \"removal\"})");
    }

    @Test
    @DisplayName("a value of another library's annotation on a declaration does not hold it back")
    void anotherLibrarysDeclarationAnnotationDoesNotHoldARecordBack() {
      // The generators neither read nor copy what @Ref sets, so its value is not read: the record's
      // own companion, which it names, cannot hold it back.
      Compilation compilation =
          javac()
              .withProcessors(new LensProcessor())
              .compile(
                  source(
                      "com.example.Person",
                      """
                      package com.example;

                      import org.higherkindedj.optics.annotations.GenerateLenses;

                      @GenerateLenses
                      @Ref(PersonLenses.class)
                      public record Person(String name) {}
                      """),
                  source(
                      "com.example.Ref",
                      """
                      package com.example;

                      public @interface Ref {
                        Class<?> value();
                      }
                      """));

      assertThat(compilation).succeeded();
      assertThat(compilation).generatedSourceFile("com.example.PersonLenses").isNotNull();
    }

    @Test
    @DisplayName("an iso method that waits holds an overload of its name, and each is met once")
    void anIsoMethodThatWaitsHoldsItsOverload(@TempDir Path temp) throws IOException {
      // same(int) waits for Profile, so same() is held with it, keyed apart from it, and written
      // once Profile resolves, when same(int) is refused for its parameter. compile-testing shows
      // no generated file of a failed compilation, so the harness compiles it.
      Reprocessing.Run run =
          Reprocessing.fromSource(
              temp,
              List.of(
                  source(
                      "com.example.Wrap",
                      """
                          package com.example;

                          import com.gen.Profile;
                          import org.higherkindedj.optics.Iso;
                          import org.higherkindedj.optics.annotations.GenerateIsos;

                          public final class Wrap {
                            private Wrap() {}

                            @GenerateIsos
                            public static Iso<String, String> same() {
                              return Iso.of(text -> text, text -> text);
                            }

                            @GenerateIsos
                            public static Iso<Profile, String> same(int unused) {
                              return Iso.of(Profile::id, Profile::new);
                            }
                          }
                          """)),
              List.of(),
              () -> List.of(new TypeWriter(WRITTEN)));

      Assertions.assertThat(run.diagnostics())
          .singleElement(InstanceOfAssertFactories.STRING)
          .startsWith("ERROR: @GenerateIsos: 'same' takes parameters.");
      Assertions.assertThat(run.generated().get("com/example/WrapIsos.java"))
          .contains("Iso<String, String> same = Wrap.same();")
          .doesNotContain("Profile");
    }

    @Test
    @DisplayName(
        "an element reaching a long chain of records reads it without overflowing the stack")
    void anElementReachingALongChainOfRecordsReadsIt() {
      // Each record holds the next, so the first reaches every one of them, as a generated schema
      // model can; each is read once, from a queue, rather than from the one before it.
      int length = 3000;
      StringBuilder chain = new StringBuilder("package com.example;\n\nfinal class Chain {}\n");
      chain.append("@org.higherkindedj.optics.annotations.GenerateLenses\n");
      for (int index = 0; index < length - 1; index++) {
        chain.append("record R%d(R%d next, String name) {}%n".formatted(index, index + 1));
      }
      chain.append("record R%d(String name) {}%n".formatted(length - 1));

      Compilation compilation =
          javac()
              .withProcessors(new LensProcessor())
              .compile(source("com.example.Chain", chain.toString()));

      assertThat(compilation).succeeded();
      assertThat(compilation).generatedSourceFile("com.example.R0Lenses").isNotNull();
    }

    @Test
    @DisplayName("records reaching one later-round type through each other are each generated")
    void recordsReachingOneLaterRoundTypeThroughEachOtherAreEachGenerated() {
      // Head reaches Middle, which reaches Tail, which names Profile: Head's walk notes each of
      // them as reaching it, so Middle's own walk stops at Tail, and each waits for Profile.
      RoundRoots roots = new RoundRoots();
      Compilation compilation =
          javac()
              .withProcessors(roots, new TypeWriter(WRITTEN), new LensProcessor())
              .compile(
                  record("Head", "@GenerateLenses", "Middle middle"),
                  record("Middle", "@GenerateLenses", "Tail tail"),
                  record("Tail", "@GenerateLenses", "Profile profile"));

      assertThat(compilation).succeededWithoutWarnings();
      assertThat(compilation).generatedSourceFile("com.example.HeadLenses").isNotNull();
      assertThat(compilation).generatedSourceFile("com.example.MiddleLenses").isNotNull();
      assertThat(compilation)
          .generatedSourceFile("com.example.TailLenses")
          .contentsAsUtf8String()
          .contains("import com.gen.Profile;");
      // Each is written in the round Profile resolves in, so each is brought by the round after.
      Assertions.assertThat(Stream.of("HeadLenses", "MiddleLenses", "TailLenses").map(roots::first))
          .containsOnly(roots.first("Profile") + 1);
    }
  }

  @Nested
  @DisplayName("What the last round reports")
  class Reports {

    @Test
    @DisplayName("an element waiting when an error ends the rounds early is left to that error")
    void anElementWaitingWhenAnErrorEndsTheRoundsIsLeftToThatError() {
      // The misplaced annotation is refused in the first round, so javac makes the next round the
      // last, and the record waiting for Profile is not generated for that error.
      Compilation compilation =
          javac()
              .withProcessors(new TypeWriter(WRITTEN), new LensProcessor())
              .compile(
                  record("Person", "@GenerateLenses", "Profile profile"),
                  source(
                      "com.example.Misplaced",
                      """
                      package com.example;

                      import org.higherkindedj.optics.annotations.GenerateLenses;

                      @GenerateLenses
                      public final class Misplaced {}
                      """));

      assertThat(compilation).failed();
      assertThat(compilation).hadErrorContaining("can only be applied to records");
      Assertions.assertThat(compilation.diagnostics())
          .filteredOn(diagnostic -> diagnostic.getKind() == Diagnostic.Kind.ERROR)
          .noneMatch(diagnostic -> diagnostic.getMessage(null).contains("generated nothing"));
    }

    @Test
    @DisplayName("a report names only what never resolved, not a companion the record names")
    void aReportNamesOnlyWhatNeverResolved() {
      Compilation compilation =
          javac()
              .withProcessors(new LensProcessor())
              .compile(
                  source(
                      "com.example.Person",
                      """
                      package com.example;

                      import org.higherkindedj.optics.annotations.GenerateLenses;

                      @GenerateLenses
                      public record Person(Missing missing, PersonLenses lenses) {}
                      """));

      assertThat(compilation)
          .hadErrorContaining(
              "@GenerateLenses: generated nothing for 'Person', as no round of this compilation"
                  + " resolved what it names: Missing.");
    }

    @Test
    @DisplayName("a report lists ten of what never resolved, and counts the rest")
    void aReportListsTenNamesAndCountsTheRest() {
      String components =
          IntStream.rangeClosed(1, 12)
              .mapToObj(index -> "Missing" + index + " missing" + index)
              .collect(Collectors.joining(", "));
      Compilation compilation =
          javac()
              .withProcessors(new LensProcessor())
              .compile(
                  source(
                      "com.example.Many",
                      "package com.example; @org.higherkindedj.optics.annotations.GenerateLenses"
                          + " public record Many("
                          + components
                          + ") {}"));

      assertThat(compilation)
          .hadErrorContaining(
              "resolved what it names: Missing1, Missing2, Missing3, Missing4, Missing5, Missing6,"
                  + " Missing7, Missing8, Missing9, Missing10, and 2 more.");
    }
  }

  @Nested
  @DisplayName("Gradle's incremental build")
  class IncrementalBuilds {

    @Test
    @DisplayName("an element Gradle's incremental build reads from its class file is generated so")
    void anElementReadFromItsClassFileIsGeneratedAsFromSource(@TempDir Path temp)
        throws IOException {
      // javac does not resolve again, in a later round, a type a class file names, so an element
      // read from one does not wait for what its own class file names: that names the type in full,
      // and the companion is written importing it, as from source.
      List<JavaFileObject> sources =
          List.of(record("Person", "@GenerateLenses", "Profile profile, String name"));

      Reprocessing.Run fromSource =
          Reprocessing.fromSource(
              temp.resolve("source"), sources, List.of(), () -> List.of(new TypeWriter(WRITTEN)));
      Reprocessing.Run fromClassFiles =
          Reprocessing.fromClassNames(
              temp.resolve("class-files"),
              sources,
              List.of(),
              () -> List.of(new TypeWriter(WRITTEN)));

      Assertions.assertThat(fromSource.succeeded()).isTrue();
      Assertions.assertThat(fromSource.generated()).containsKey("com/example/PersonLenses.java");
      Assertions.assertThat(fromClassFiles).isEqualTo(fromSource);
    }

    @Test
    @DisplayName(
        "an imported wither handing back a subtype another processor writes keeps its lens")
    void anImportedWitherHandingBackAWrittenSubtypeKeepsItsLens(@TempDir Path temp)
        throws IOException {
      // Holder's class file names FullPerson, which Gradle deleted, so javac hides it from the
      // importer once it is written again. Its error type may be a subtype, unlike a companion's.
      Source fullPerson =
          new Source(
              "com.gen.FullPerson",
              """
              package com.gen;

              public final class FullPerson extends com.example.Person {}
              """);
      JavaFileObject imports =
          source(
              "com.example.Imports",
              """
              package com.example;

              import org.higherkindedj.optics.annotations.ImportOptics;

              @ImportOptics({Person.class})
              public interface Imports {}
              """);
      JavaFileObject person =
          source(
              "com.example.Person",
              """
              package com.example;

              public class Person {
                public String name() {
                  return "";
                }

                public com.gen.FullPerson withName(String name) {
                  return new com.gen.FullPerson();
                }
              }
              """);
      JavaFileObject holder =
          record("Holder", "@GenerateLenses", "com.gen.FullPerson person, String name");
      List<JavaFileObject> sources = List.of(person, imports, holder);
      List<Source> written = Stream.concat(WRITTEN.stream(), Stream.of(fullPerson)).toList();

      Reprocessing.Run fromSource =
          Reprocessing.fromSource(
              temp.resolve("source"), sources, List.of(), () -> List.of(new TypeWriter(written)));
      Reprocessing.Run recompiled =
          Reprocessing.fromClassNames(
              temp.resolve("recompiled"),
              sources,
              List.of(person, imports),
              List.of(),
              () -> List.of(new TypeWriter(written)));

      Assertions.assertThat(fromSource.succeeded()).isTrue();
      Assertions.assertThat(fromSource.generated().get("com/example/PersonLenses.java"))
          .contains("Lens<Person, String> name()");
      Assertions.assertThat(recompiled).isEqualTo(fromSource);
    }

    @ParameterizedTest(name = "a getter of Rows<?>, and a wither taking Rows<{0}>")
    @CsvSource({
      "?, true",
      "? extends Object, true",
      "? extends Number, false",
      "? super Integer, false"
    })
    @DisplayName("an imported wither over a wildcard of a type javac hides pairs as from source")
    void anImportedWitherOverAWildcardOfAHiddenTypePairsAsFromSource(
        String taken, boolean paired, @TempDir Path temp) throws IOException {
      List<JavaFileObject> sources =
          List.of(
              source(
                  "com.example.Person",
                  """
                  package com.example;

                  import com.gen.Rows;

                  public abstract class Person {
                    public abstract String name();
                    public abstract Person withName(String name);
                    public abstract Rows<?> held();
                    public abstract Person withHeld(Rows<%s> held);
                  }
                  """
                      .formatted(taken)),
              source(
                  "com.example.Imports",
                  """
                  package com.example;

                  import org.higherkindedj.optics.annotations.ImportOptics;

                  @ImportOptics({Person.class})
                  public interface Imports {}
                  """));

      Reprocessing.Run fromSource =
          Reprocessing.fromSource(
              temp.resolve("source"),
              sources,
              List.of(),
              () -> List.of(new TypeWriter(List.of(ROWS))));
      Reprocessing.Run fromClassFiles =
          Reprocessing.fromClassNames(
              temp.resolve("class-files"),
              sources,
              List.of(),
              () -> List.of(new TypeWriter(List.of(ROWS))));

      Assertions.assertThat(fromSource.succeeded()).isTrue();
      Assertions.assertThat(
              fromSource.generated().get("com/example/PersonLenses.java").contains(" held()"))
          .isEqualTo(paired);
      Assertions.assertThat(fromClassFiles).isEqualTo(fromSource);
    }

    @Test
    @DisplayName("a fold of a type javac hides that is no Iterable takes it as one value")
    void aFoldOfAHiddenTypeTakesItAsOneValue(@TempDir Path temp) throws IOException {
      Reprocessing.Run fromClassFiles =
          Reprocessing.fromClassNames(
              temp,
              List.of(record("Basket", "@GenerateFolds", "Profile owner, String name")),
              List.of(),
              () -> List.of(new TypeWriter(WRITTEN)));

      Assertions.assertThat(fromClassFiles.succeeded()).isTrue();
      Assertions.assertThat(fromClassFiles.generated().get("com/example/BasketFolds.java"))
          .contains("Fold<Basket, Profile> owner()");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"Rows", "Rows<String>"})
    @DisplayName("a fold of a type javac hides that is an Iterable does not compile")
    void aFoldOfAHiddenIterableDoesNotCompile(String component, @TempDir Path temp)
        throws IOException {
      // From source the fold visits each row. javac shows no supertype of the Rows it hides, so
      // the fold would visit the whole of it once, were the generated class to compile.
      List<Source> written = Stream.concat(WRITTEN.stream(), Stream.of(ROWS)).toList();
      List<JavaFileObject> sources =
          List.of(record("Basket", "@GenerateFolds", "com.gen." + component + " rows"));

      Reprocessing.Run fromSource =
          Reprocessing.fromSource(
              temp.resolve("source"), sources, List.of(), () -> List.of(new TypeWriter(written)));
      Reprocessing.Run fromClassFiles =
          Reprocessing.fromClassNames(
              temp.resolve("class-files"),
              sources,
              List.of(),
              () -> List.of(new TypeWriter(written)));

      Assertions.assertThat(fromSource.succeeded()).isTrue();
      Assertions.assertThat(fromClassFiles.succeeded()).isFalse();
      Assertions.assertThat(fromClassFiles.diagnostics())
          .containsExactly("ERROR: 'void' type not allowed here");
    }

    @Test
    @DisplayName("a record read from its class file waits for a recompiled record it steps into")
    void aClassFileRecordWaitsForARecompiledRecordItStepsInto(@TempDir Path temp)
        throws IOException {
      // Gradle recompiles Address and Street and hands Person and Hub over by name. Address and
      // Street wait for Profile; Person, from its class file, steps into Address, and so waits with
      // it, and Hub steps into Street through Person's class file, and waits too.
      JavaFileObject person = record("Person", "@GenerateFocus", "Address address, String name");
      JavaFileObject address = record("Address", "@GenerateFocus", "Profile owner, String street");
      JavaFileObject hub = record("Hub", "@GenerateFocus", "Desk desk, String name");
      JavaFileObject desk = record("Desk", "@GenerateFocus", "Street street, int floor");
      JavaFileObject street = record("Street", "@GenerateFocus", "Profile owner, String name");
      List<JavaFileObject> sources = List.of(person, address, hub, desk, street);

      Reprocessing.Run fromSource =
          Reprocessing.fromSource(
              temp.resolve("source"), sources, List.of(), () -> List.of(new TypeWriter(WRITTEN)));
      Reprocessing.Run recompiled =
          Reprocessing.fromClassNames(
              temp.resolve("recompiled"),
              sources,
              List.of(address, street),
              List.of(),
              () -> List.of(new TypeWriter(WRITTEN)));

      Assertions.assertThat(fromSource.succeeded()).isTrue();
      Assertions.assertThat(fromSource.generated().get("com/example/PersonFocus.java"))
          .contains("AddressNavigator<Person> address()");
      Assertions.assertThat(recompiled).isEqualTo(fromSource);
    }

    @Test
    @DisplayName("an element read from its class file is named in full where it is reported")
    void anElementReadFromItsClassFileIsReportedInFull(@TempDir Path temp) throws IOException {
      // The second build runs no writer, so the Profile the recompiled Address names never comes.
      // Person and Wrap, read from their class files, reach Address, and wait with it; a class file
      // gives neither a position to be reported at.
      Deque<List<Processor>> writers =
          new ArrayDeque<>(List.of(List.of(new TypeWriter(WRITTEN)), List.of()));
      JavaFileObject address = record("Address", "@GenerateFocus", "Profile owner, String street");
      JavaFileObject wrap =
          source(
              "com.example.Wrap",
              """
              package com.example;

              import org.higherkindedj.optics.Iso;
              import org.higherkindedj.optics.annotations.GenerateIsos;

              public final class Wrap {
                private Wrap() {}

                @GenerateIsos
                public static Iso<Address, String> street() {
                  return Iso.of(Address::street, street -> new Address(null, street));
                }
              }
              """);

      Reprocessing.Run recompiled =
          Reprocessing.fromClassNames(
              temp,
              List.of(
                  record("Person", "@GenerateFocus", "Address address, String name"),
                  address,
                  wrap),
              List.of(address),
              List.of(),
              writers::removeFirst);

      Assertions.assertThat(recompiled.succeeded()).isFalse();
      Assertions.assertThat(recompiled.diagnostics())
          .anyMatch(
              line ->
                  reports(
                      line,
                      "@GenerateFocus: generated nothing for 'com.example.Person', as no round of"
                          + " this compilation resolved what it names: Profile in Address."))
          .anyMatch(
              line ->
                  reports(
                      line,
                      "@GenerateIsos: generated nothing for 'com.example.Wrap.street', as no round"
                          + " of this compilation resolved what it names: Profile in Address."));
    }

    @Test
    @DisplayName(
        "a recompiled record naming a type a class file names too is generated once written")
    void aRecompiledRecordNamingATypeAClassFileNamesIsGenerated(@TempDir Path temp)
        throws IOException {
      // Person's class file names Profile, which Gradle deleted, so javac keeps its failure to find
      // Profile for the whole compilation, and Address, recompiled, never sees Profile resolve,
      // though the first round brings it: Address is generated once a round has brought it.
      JavaFileObject address = record("Address", "@GenerateLenses", "Profile owner, String street");
      List<JavaFileObject> sources =
          List.of(record("Person", "@GenerateLenses", "Profile profile, Address address"), address);

      Reprocessing.Run fromSource =
          Reprocessing.fromSource(
              temp.resolve("source"), sources, List.of(), () -> List.of(new TypeWriter(WRITTEN)));
      Reprocessing.Run recompiled =
          Reprocessing.fromClassNames(
              temp.resolve("recompiled"),
              sources,
              List.of(address),
              List.of(),
              () -> List.of(new TypeWriter(WRITTEN)));

      Assertions.assertThat(fromSource.succeeded()).isTrue();
      Assertions.assertThat(recompiled).isEqualTo(fromSource);
    }

    @Test
    @DisplayName("a recompiled record whose annotation a class file carries too is generated")
    void aRecompiledRecordWhoseAnnotationAClassFileCarriesIsGenerated(@TempDir Path temp)
        throws IOException {
      // Person's class file carries @Tagged, which Gradle deleted, so javac keeps its failure to
      // find Tagged, and Address, recompiled, never sees its own @Tagged resolve: Address is
      // generated once a round has brought Tagged, and the annotation is left off, as from the
      // class file.
      JavaFileObject address = record("Address", "@GenerateLenses", "@Tagged String street");
      List<JavaFileObject> sources =
          List.of(
              record("Person", "@GenerateLenses", "@Tagged String nick, Address address"), address);

      Reprocessing.Run recompiled =
          Reprocessing.fromClassNames(
              temp.resolve("recompiled"),
              sources,
              List.of(address),
              List.of(),
              () -> List.of(new TypeWriter(WRITTEN)));

      Assertions.assertThat(recompiled.succeeded()).isTrue();
      Assertions.assertThat(recompiled.generated()).containsKey("com/example/AddressLenses.java");
    }
  }

  @Nested
  @DisplayName("Compilers that place types otherwise")
  class Compilers {

    @Test
    @DisplayName("an element waits where the compilation has no modules")
    void anElementWaitsWhereTheCompilationHasNoModules() {
      // Under -source 8 javac places a type in no module, and an element is held by its name alone.
      // Records are not Java 8, so the iso is over an interface the writer brings.
      Compilation compilation =
          javac()
              .withProcessors(new TypeWriter(List.of(TAG)), new IsoProcessor())
              .withOptions("-source", "8", "-target", "8", "-Xlint:-options")
              .compile(
                  source(
                      "com.example.Wrap",
                      """
                      package com.example;

                      import com.gen.Tag;
                      import org.higherkindedj.optics.Iso;
                      import org.higherkindedj.optics.annotations.GenerateIsos;

                      public final class Wrap {
                        private Wrap() {}

                        @GenerateIsos
                        public static Iso<Tag, String> tagName() {
                          return Iso.of(tag -> "tag", name -> new Tag() {});
                        }
                      }
                      """));

      assertThat(compilation).succeeded();
      assertThat(compilation)
          .generatedSourceFile("com.example.WrapIsos")
          .contentsAsUtf8String()
          .contains("import com.gen.Tag;");
    }

    @Test
    @DisplayName("an element waits where the compiler cannot say which file a type came from")
    void anElementWaitsWhereTheCompilerCannotPlaceATypesFile() {
      // Such a compiler places no type in source or a class file, so nothing the element reaches
      // is read, and the element itself is read as source: it waits for what it names.
      Compilation compilation =
          javac()
              .withProcessors(
                  GeneratorTestHelper.withoutFileObjectLookup(
                      new TypeWriter(WRITTEN), new LensProcessor()))
              .compile(
                  record("Person", "@GenerateLenses", "Profile profile, Address address"),
                  record("Address", "", "String street"));

      assertThat(compilation).succeeded();
      assertThat(compilation)
          .generatedSourceFile("com.example.PersonLenses")
          .contentsAsUtf8String()
          .contains("import com.gen.Profile;");
    }
  }

  @Nested
  @DisplayName("A component whose class file leads back to source")
  class BinaryParents {
    @TempDir Path classes;
    private static final String GENERATORS =
        "@GenerateLenses @GenerateFocus @GenerateFolds @GenerateGetters @GenerateSetters @GenerateTraversals";
    private static final Source GEN_BAG =
        new Source(
            "com.gen.GenBag",
            """
            package com.gen;
            public class GenBag implements Iterable<String> {
                public java.util.Iterator<String> iterator() { return java.util.Collections.emptyIterator(); }
            }
            """);
    private static final JavaFileObject BASE =
        source(
            "com.myapp.BagBase",
            "package com.myapp; public class BagBase extends com.gen.GenBag {}");
    private static final JavaFileObject BAG =
        source("com.myapp.Bag", "package com.myapp; public final class Bag extends BagBase {}");

    private JavaFileObject basket(String annotations, String items) {
      return source(
          "com.myapp.Basket",
          """
          package com.myapp;
          import org.higherkindedj.optics.annotations.*;
          %s public record Basket(String id, %s) {}
          """
              .formatted(annotations, items));
    }

    private void retain(Source generated, JavaFileObject base, JavaFileObject bag, boolean keepBase)
        throws IOException {
      var library = javac().withOptions("-proc:none").compile(generated.byHand(), base, bag);
      assertThat(library).succeeded();
      GeneratorTestHelper.classDirectoryWithout(
          library,
          classes,
          keepBase
              ? new String[] {generated.name()}
              : new String[] {generated.name(), "com.myapp.BagBase"});
    }

    private Compilation generate(TypeWriter writer, List<JavaFileObject> inputs) {
      return javac()
          .withClasspath(GeneratorTestHelper.classpathWith(classes))
          .withProcessors(
              writer,
              new LensProcessor(),
              new FocusProcessor(),
              new FoldProcessor(),
              new GetterProcessor(),
              new SetterProcessor(),
              new TraversalProcessor())
          .withOptions("-Xlint:unchecked,rawtypes", "-Werror")
          .compile(inputs);
    }

    @ParameterizedTest
    @ValueSource(
        strings = {
          "superclass",
          "interface",
          "nested class",
          "type argument",
          "static method",
          "binary base",
          "direct component"
        })
    @DisplayName(
        "The fold visits each element when a declaration in source makes the generator wait")
    void foldsThroughParents(String path) throws IOException {
      boolean binary = path.equals("binary base");
      boolean direct = path.equals("direct component");
      Source generated = GEN_BAG;
      JavaFileObject base = BASE;
      JavaFileObject bag = BAG;
      if (path.equals("interface")) {
        generated =
            new Source(
                "com.gen.GenBag",
                "package com.gen; public interface GenBag extends Iterable<String> {}");
        base =
            source(
                "com.myapp.BagBase",
                "package com.myapp; public interface BagBase extends com.gen.GenBag {}");
        bag =
            source(
                "com.myapp.Bag",
                """
                package com.myapp;
                public final class Bag implements BagBase {
                    public java.util.Iterator<String> iterator() { return java.util.Collections.emptyIterator(); }
                }
                """);
      } else if (path.equals("nested class")) {
        base =
            source(
                "com.myapp.BagBase",
                "package com.myapp; public class BagBase { static class Nested extends com.gen.GenBag {} }");
        bag =
            source(
                "com.myapp.Bag",
                "package com.myapp; public final class Bag extends BagBase.Nested {}");
      } else if (path.equals("type argument")) {
        base =
            source(
                "com.myapp.BagBase",
                "package com.myapp; public class BagBase extends java.util.ArrayList<com.gen.GenBag> {}");
      } else if (path.equals("static method")) {
        bag =
            source(
                "com.myapp.Bag",
                """
                package com.myapp;
                public final class Bag extends BagBase {
                    public static com.gen.GenBag other() { return null; }
                }
                """);
      }
      retain(generated, base, bag, binary || direct);
      List<JavaFileObject> inputs = new ArrayList<>();
      if (!binary && !direct) {
        inputs.add(base);
      }
      if (direct) {
        // Its parent is unresolved, so the class files are crossed, though none leads to it.
        inputs.add(
            source(
                "com.myapp.Crate",
                "package com.myapp; public class Crate extends com.gen.GenBag {}"));
      }
      inputs.add(
          direct
              ? basket("@GenerateFolds", "com.gen.GenBag items, Bag other")
              : basket(GENERATORS, "Bag items"));
      var written = generate(new TypeWriter(List.of(generated)), inputs);
      inputs.add(generated.byHand());
      var hand = generate(new TypeWriter(List.of()), inputs);
      assertThat(hand).succeededWithoutWarnings();
      assertThat(written).succeededWithoutWarnings();
      for (var suffix :
          direct
              ? List.of("Folds")
              : List.of("Lenses", "Focus", "Folds", "Getters", "Setters", "Traversals")) {
        String name = "com.myapp.Basket" + suffix;
        String expected = contents(hand.generatedSourceFile(name).orElseThrow());
        String actual = contents(written.generatedSourceFile(name).orElseThrow());
        if (suffix.equals("Folds")) {
          Assertions.assertThat(expected)
              .contains(
                  path.equals("type argument")
                      ? "Fold<Basket, GenBag> items()"
                      : "Fold<Basket, String> items()",
                  "combineMapped(source.items(), f)");
          if (direct) {
            Assertions.assertThat(actual).contains("combineMapped(source.other(), f)");
          }
          if (binary) {
            // With no declaration in source to wait for, javac still remembers its first answer
            // (#2056).
            Assertions.assertThat(actual).contains("Fold<Basket, Bag> items()");
            continue;
          }
        }
        Assertions.assertThat(actual).as(name).isEqualTo(expected);
      }
    }

    @Test
    @DisplayName("The fold keeps an annotation another processor writes, set inside a parent")
    void foldsKeepAnAnnotationSetInsideAParent() throws IOException {
      var tag =
          new Source(
              "com.gen.Tag",
              """
              package com.gen;
              @java.lang.annotation.Target(java.lang.annotation.ElementType.TYPE_USE)
              public @interface Tag {}
              """);
      var base =
          source(
              "com.myapp.BagBase",
              "package com.myapp; public interface BagBase extends Iterable<@com.gen.Tag String> {}");
      retain(
          tag,
          base,
          source("com.myapp.Bag", "package com.myapp; public interface Bag extends BagBase {}"),
          false);
      var compilation =
          generate(
              new TypeWriter(List.of(tag)), List.of(base, basket("@GenerateFolds", "Bag items")));
      assertThat(compilation).succeededWithoutWarnings();
      Assertions.assertThat(
              contents(compilation.generatedSourceFile("com.myapp.BasketFolds").orElseThrow()))
          .contains("Fold<Basket, @Tag String> items()");
    }

    @ParameterizedTest
    @ValueSource(
        strings = {
          "bound",
          "annotation",
          "record argument",
          "source path",
          "round before the first",
          "component in source"
        })
    @DisplayName(
        "Folds and traversals wait for a parent in source however it names the type, and wherever javac finds it")
    void foldsAndTraversalsAskOnlyOnceTheirSupertypesResolve(String path, @TempDir Path sources)
        throws IOException {
      // Reading Bag as an Iterable or a Collection before GenBag is written makes javac keep that
      // answer, for the loop too.
      boolean aside = List.of("bound", "annotation", "record argument").contains(path);
      var generated =
          path.equals("annotation")
              ? new Source(
                  "com.gen.GenBag",
                  """
                  package com.gen;
                  public @interface GenBag {
                      interface Rows extends Iterable<String> {}
                  }
                  """)
              : new Source(
                  "com.gen.GenBag",
                  "package com.gen; public interface GenBag extends Iterable<String> {}");
      String rows = path.equals("annotation") ? "com.gen.GenBag.Rows" : "com.gen.GenBag";
      var base =
          source(
              "com.myapp.BagBase",
              "package com.myapp; "
                  + switch (path) {
                    case "bound" -> "public interface BagBase<T extends com.gen.GenBag> {}";
                    case "annotation" -> "@com.gen.GenBag public interface BagBase {}";
                    case "record argument" ->
                        "public interface BagBase extends java.util.function.Supplier<BagBase.Held> { record Held(com.gen.GenBag bag) {} }";
                    default -> "public interface BagBase extends com.gen.GenBag {}";
                  });
      var library =
          javac()
              .withOptions("-proc:none")
              .compile(
                  generated.byHand(),
                  base,
                  source(
                      "com.myapp.Rows",
                      "package com.myapp; public interface Rows extends %s {}".formatted(rows)),
                  source(
                      "com.myapp.Bag",
                      "package com.myapp; public interface Bag extends BagBase%s {}"
                          .formatted(aside ? ", Rows" : "")));
      assertThat(library).succeeded();
      List<String> absent = new ArrayList<>(List.of(generated.name(), "com.myapp.BagBase"));
      if (path.equals("annotation")) {
        absent.add("com.gen.GenBag$Rows");
      } else if (path.equals("record argument")) {
        absent.add("com.myapp.BagBase$Held");
      }
      GeneratorTestHelper.classDirectoryWithout(library, classes, absent.toArray(String[]::new));
      boolean inSource = path.equals("component in source");
      var basket =
          basket("@GenerateFolds @GenerateTraversals", (inSource ? "Sack" : "Bag") + " items");
      var loop =
          source(
              "com.myapp.Loop",
              """
              package com.myapp;
              class Loop {
                  static void visit(Basket basket) { for (String item : basket.items()) {} }
              }
              """);
      List<JavaFileObject> inputs = new ArrayList<>(List.of(basket, loop));
      List<Processor> processors = new ArrayList<>();
      List<String> options = new ArrayList<>(List.of("-Xlint:unchecked,rawtypes", "-Werror"));
      if (path.equals("source path") || inSource) {
        Path file = Files.createDirectories(sources.resolve("com/myapp")).resolve("BagBase.java");
        Files.writeString(file, contents(base));
        options.addAll(List.of("-implicit:class", "-sourcepath", sources.toString()));
      } else {
        inputs.add(base);
      }
      if (inSource) {
        inputs.add(
            source("com.myapp.Sack", "package com.myapp; public interface Sack extends Bag {}"));
      }
      if (path.equals("round before the first")) {
        // The first round brings no optics annotation, so no generator is called in it.
        inputs.removeAll(List.of(basket, loop));
        processors.add(
            new TypeWriter(
                List.of(
                    new Source("com.myapp.Basket", contents(basket)),
                    new Source("com.myapp.Loop", contents(loop)))));
        processors.add(new TypeWriter(List.of(generated), "com.myapp.Basket"));
      } else {
        processors.add(new TypeWriter(List.of(generated)));
      }
      processors.addAll(List.of(new TraversalProcessor(), new FoldProcessor()));
      var compilation =
          javac()
              .withClasspath(GeneratorTestHelper.classpathWith(classes))
              .withProcessors(processors)
              .withOptions(options)
              .compile(inputs);
      assertThat(compilation).succeededWithoutWarnings();
      Assertions.assertThat(
              contents(compilation.generatedSourceFile("com.myapp.BasketFolds").orElseThrow()))
          .contains("Fold<Basket, String> items()");
    }

    @Test
    @DisplayName("The fold visits each element when a later round writes the parent")
    void foldsThroughAParentALaterRoundWrites() throws IOException {
      retain(GEN_BAG, BASE, BAG, false);
      var plain =
          source(
              "com.myapp.Plain",
              """
              package com.myapp;
              @org.higherkindedj.optics.annotations.GenerateLenses public record Plain(String id) {}
              """);
      // The first round writes PlainLenses, and the second the parent.
      var compilation =
          generate(
              new TypeWriter(List.of(GEN_BAG), "com.myapp.PlainLenses"),
              List.of(BASE, plain, basket("@GenerateFolds", "Bag items")));
      assertThat(compilation).succeededWithoutWarnings();
      Assertions.assertThat(
              contents(compilation.generatedSourceFile("com.myapp.BasketFolds").orElseThrow()))
          .contains("Fold<Basket, String> items()");
    }

    @Test
    @DisplayName(
        "A component in an annotated class file does not hold back the lenses its writer needs")
    void reachedRecordDoesNotWaitForItsOwnComponent() throws IOException {
      var bag =
          source(
              "com.myapp.Bag",
              """
          package com.myapp;
          import org.higherkindedj.optics.annotations.GenerateLenses;
          @GenerateLenses public record Bag(com.gen.GenBag value) {}
          """);
      var library = javac().withOptions("-proc:none").compile(GEN_BAG.byHand(), bag);
      assertThat(library).succeeded();
      GeneratorTestHelper.classDirectoryWithout(library, classes, GEN_BAG.name());
      var record = basket("@GenerateLenses", "Bag items");
      var hand = generate(new TypeWriter(List.of()), List.of(record, GEN_BAG.byHand()));
      var written =
          generate(new TypeWriter(List.of(GEN_BAG), "com.myapp.BasketLenses"), List.of(record));
      assertThat(hand).succeededWithoutWarnings();
      assertThat(written).succeededWithoutWarnings();
      String name = "com.myapp.BasketLenses";
      Assertions.assertThat(contents(written.generatedSourceFile(name).orElseThrow()))
          .isEqualTo(contents(hand.generatedSourceFile(name).orElseThrow()));
    }

    @ParameterizedTest
    @CsvSource({
      "@GenerateLenses, Bag",
      "@GenerateFocus, Bag",
      "@GenerateGetters, Bag",
      "@GenerateSetters, Bag",
      "@GenerateFolds, java.util.List<Bag>",
      "@GenerateFolds, Sleeve",
      "@GenerateTraversals, Hamper",
      "@GenerateTraversals, com.google.common.collect.ImmutableList<String>",
      "@GenerateTraversals, java.util.Optional<Bag>"
    })
    @DisplayName(
        "A library type's supertypes are left unread where no source type a class file may extend has an unresolved parent")
    void leavesLibrarySupertypesUnread(String generator, String type) throws IOException {
      // javac warns of the annotation as it reads LibraryBase, and -Werror makes that an error.
      var library =
          javac()
              .withOptions("-proc:none")
              .compile(
                  source(
                      "com.gone.Status",
                      "package com.gone; public @interface Status { Level value(); enum Level { STABLE } }"),
                  source(
                      "com.myapp.LibraryBase",
                      "package com.myapp; @com.gone.Status(com.gone.Status.Level.STABLE) public class LibraryBase {}"),
                  source(
                      "com.myapp.Bag",
                      "package com.myapp; public final class Bag extends LibraryBase {}"),
                  // javac finds Collection above ArrayList and never reads Marked, unless a fold
                  // asks.
                  source(
                      "com.myapp.Marked",
                      "package com.myapp; @com.gone.Status(com.gone.Status.Level.STABLE) public interface Marked {}"),
                  source(
                      "com.myapp.Hamper",
                      "package com.myapp; public class Hamper extends java.util.ArrayList<String> implements Marked {}"),
                  // A traversal generator supports it by name, so its supertypes are not asked for.
                  source(
                      "com.google.common.collect.ImmutableList",
                      "package com.google.common.collect; public abstract class ImmutableList<E> extends com.myapp.LibraryBase implements java.util.List<E> {}"));
      assertThat(library).succeeded();
      GeneratorTestHelper.classDirectoryWithout(
          library, classes, "com.gone.Status", "com.gone.Status$Level");
      // Each names the type written, but not as the parent of a type a class file may extend.
      var naming =
          source(
              "com.myapp.Shape",
              """
              package com.myapp;
              sealed interface Shape permits Circle {}
              record Circle(com.gen.GenBag bag) implements Shape {}
              final class Crate extends com.gen.GenBag {}
              class Rack<T extends com.gen.GenBag> {}
              record Sleeve(Bag bag) {}
              """);
      assertThat(
              generate(
                  new TypeWriter(List.of(GEN_BAG)),
                  List.of(basket(generator, type + " items"), naming)))
          .succeededWithoutWarnings();
    }

    @Test
    @DisplayName(
        "A nested type another processor writes, which only a class file implements, is folded as in a clean build")
    void aNestedTypeOnlyAClassFileImplementsFoldsAsFromSource(@TempDir Path temp)
        throws IOException {
      var shelves =
          new Source(
              "com.gen.Shelves",
              "package com.gen; public class Shelves { public interface Shelf extends Iterable<String> {} }");
      var order =
          source(
              "com.myapp.Order",
              """
              package com.myapp;
              @org.higherkindedj.optics.annotations.GenerateLenses
              public record Order(String id) {
                  abstract static class Lines implements com.gen.Shelves.Shelf {}
              }
              """);
      var basket = basket("@GenerateFolds", "com.gen.Shelves.Shelf items");
      var sources = List.of(order, basket);

      Reprocessing.Run fromSource =
          Reprocessing.fromSource(
              temp.resolve("source"),
              sources,
              List.of(),
              () -> List.of(new TypeWriter(List.of(shelves))));
      Reprocessing.Run recompiled =
          Reprocessing.fromClassNames(
              temp.resolve("recompiled"),
              sources,
              List.of(basket),
              List.of(),
              () -> List.of(new TypeWriter(List.of(shelves))));

      Assertions.assertThat(fromSource.succeeded()).isTrue();
      Assertions.assertThat(fromSource.generated().get("com/myapp/BasketFolds.java"))
          .contains("Fold<Basket, String> items()");
      Assertions.assertThat(recompiled).isEqualTo(fromSource);
    }

    @Test
    @DisplayName("No round brings the superclass named in source behind a class file")
    void missingSuperclass() throws IOException {
      retain(GEN_BAG, BASE, BAG, false);
      var compilation =
          generate(new TypeWriter(List.of()), List.of(BASE, basket(GENERATORS, "Bag items")));
      assertThat(compilation).failed();
      assertThat(compilation).hadErrorContaining("package com.gen does not exist");
      assertThat(compilation).hadErrorCount(7);
      for (String annotation : GENERATORS.split(" ")) {
        assertThat(compilation)
            .hadErrorContaining(
                annotation
                    + ": generated nothing for 'Basket', as no round of this compilation resolved what it names: com.gen.GenBag in BagBase");
      }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("A writer waiting for BasketLenses cannot bring the type those lenses wait for")
    void lensesAndWriterWaitForEachOther(boolean fromSource) throws IOException {
      var record = basket("@GenerateLenses", "Bag items");
      if (!fromSource) {
        retain(GEN_BAG, BASE, BAG, false);
      }
      var inputs = fromSource ? List.of(BASE, BAG, record) : List.of(BASE, record);
      var compilation =
          generate(new TypeWriter(List.of(GEN_BAG), "com.myapp.BasketLenses"), inputs);
      assertThat(compilation).failed();
      assertThat(compilation).hadErrorCount(2);
      assertThat(compilation).hadErrorContaining("package com.gen does not exist");
      assertThat(compilation)
          .hadErrorContaining(
              "@GenerateLenses: generated nothing for 'Basket', as no round of this compilation resolved what it names: com.gen.GenBag in BagBase");
    }
  }
}
