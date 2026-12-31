// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing;

import static com.google.testing.compile.Compiler.javac;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.CompilationSubject;
import com.google.testing.compile.JavaFileObjects;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.Processor;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.TypeElement;
import javax.tools.JavaFileObject;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.higherkindedj.optics.processing.Reprocessing.Run;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * hkj-processor's generators are registered with Gradle as aggregating, so in an incremental build
 * Gradle hands them each unchanged annotated type of the compilation by name, and javac reads that
 * type from the class file the last build wrote. A generator must write from the class file what it
 * writes from source, or the build after an unrelated change differs from a clean build.
 * compile-testing compiles from source alone, so none of its tests can see the difference.
 */
@DisplayName("Generating from the class files Gradle's incremental build hands over")
class ClassFileReprocessingTest {

  private static final List<String> PARAMETERS = List.of("-parameters");

  private static final JavaFileObject RECORDS =
      JavaFileObjects.forSourceString(
          "com.example.Records",
          """
          package com.example;

          public final class Records {
            public record User(String name, String email) {}

            public record Account(String iban, int balance) {}

            public record Settings(boolean darkMode) {}

            public record EmailAddress(String value) {}

            public record Dashboard(String name, String iban, boolean darkMode) {}

            public record TypedDashboard(String name, EmailAddress email, int balance) {}

            public record Customer(String id, String name) {}

            public record CustomerDto(String id, String fullName) {}
          }
          """);

  private static final JavaFileObject MAPPING =
      JavaFileObjects.forSourceString(
          "com.example.CustomerMapping",
          """
          package com.example;

          import org.higherkindedj.optics.annotations.GenerateMapping;
          import org.higherkindedj.optics.annotations.MapField;
          import org.higherkindedj.optics.annotations.MappingSpec;

          @GenerateMapping
          public interface CustomerMapping
              extends MappingSpec<Records.Customer, Records.CustomerDto> {
            @MapField(to = "fullName")
            String name();
          }
          """);

  private static final JavaFileObject MERGE =
      JavaFileObjects.forSourceString(
          "com.example.DashboardAssembly",
          """
          package com.example;

          import org.higherkindedj.optics.annotations.GenerateMerge;

          @GenerateMerge
          public interface DashboardAssembly {
            Records.Dashboard assemble(
                Records.User owner, Records.Account account, Records.Settings settings);
          }
          """);

  /** A fallible merge: its leaf is a default method, which the class file carries too. */
  private static final JavaFileObject FALLIBLE_MERGE =
      JavaFileObjects.forSourceString(
          "com.example.TypedAssembly",
          """
          package com.example;

          import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
          import org.higherkindedj.hkt.validated.FieldError;
          import org.higherkindedj.hkt.validated.Validated;
          import org.higherkindedj.optics.annotations.GenerateMerge;
          import org.higherkindedj.optics.validated.ValidatedPrism;

          @GenerateMerge
          public interface TypedAssembly {
            Validated<NonEmptyList<FieldError>, Records.TypedDashboard> assemble(
                Records.User user, Records.Account account);

            default ValidatedPrism<String, Records.EmailAddress> email() {
              return ValidatedPrism.of(
                  raw ->
                      raw.contains("@")
                          ? Validated.validNel(new Records.EmailAddress(raw))
                          : Validated.invalidNel(FieldError.of("not an email address")),
                  Records.EmailAddress::value);
            }
          }
          """);

  /**
   * A record whose containers are declared nullable, JSpecify's way and JSR-305's, so that each
   * traversal checks for a null container before its body, and a container that is not; and a
   * record whose list of itself holds nullable nodes, so that it draws no whole-tree traversal.
   */
  private static final List<JavaFileObject> NULLABLE_TRAVERSALS =
      List.of(
          Jsr305NullableStub.SOURCE,
          JavaFileObjects.forSourceString(
              "com.example.Shelf",
              """
              package com.example;

              import java.util.List;
              import java.util.Map;
              import org.higherkindedj.optics.annotations.GenerateTraversals;
              import org.jspecify.annotations.Nullable;

              @GenerateTraversals
              public record Shelf(
                  @Nullable List<String> titles,
                  String @Nullable [] labels,
                  @javax.annotation.Nullable Map<String, String> notes,
                  List<String> plain) {}
              """),
          JavaFileObjects.forSourceString(
              "com.example.Branch",
              """
              package com.example;

              import java.util.List;
              import org.higherkindedj.optics.annotations.GenerateTraversals;
              import org.jspecify.annotations.Nullable;

              @GenerateTraversals
              public record Branch(List<@Nullable Branch> children) {}
              """));

  /**
   * A record with a list of itself whose accessor also implements an interface method returning
   * {@code Object}, so its class file holds a bridge method of the accessor's name.
   */
  private static final List<JavaFileObject> BRIDGED_TREE =
      List.of(
          JavaFileObjects.forSourceString(
              "com.example.HasChildren",
              """
              package com.example;

              public interface HasChildren {
                Object children();
              }
              """),
          JavaFileObjects.forSourceString(
              "com.example.Bridged",
              """
              package com.example;

              import java.util.List;
              import org.higherkindedj.optics.annotations.GenerateTraversals;

              @GenerateTraversals
              public record Bridged(List<Bridged> children) implements HasChildren {}
              """),
          JavaFileObjects.forSourceString(
              "com.example.Explicit",
              """
              package com.example;

              import java.util.List;
              import org.higherkindedj.optics.annotations.GenerateTraversals;
              import org.jspecify.annotations.Nullable;

              @GenerateTraversals
              public record Explicit(List<Explicit> children) implements HasChildren {
                @Override
                public List<@Nullable Explicit> children() {
                  return children;
                }
              }
              """));

  /**
   * Mappings between records that implement a generic interface, so each record's class file holds
   * a bridge method of its accessor's name. The second converts the values of a map, whose keys the
   * processor reads off the accessor.
   */
  private static final List<JavaFileObject> BRIDGED_MAPPING =
      List.of(
          JavaFileObjects.forSourceString(
              "com.example.Keyed",
              """
              package com.example;

              public interface Keyed<K> {
                K key();
              }
              """),
          JavaFileObjects.forSourceString(
              "com.example.KeyedDomain",
              """
              package com.example;

              public record KeyedDomain(String key) implements Keyed<String> {}
              """),
          JavaFileObjects.forSourceString(
              "com.example.KeyedDto",
              """
              package com.example;

              public record KeyedDto(String key) implements Keyed<String> {}
              """),
          JavaFileObjects.forSourceString(
              "com.example.KeyedMapping",
              """
              package com.example;

              import org.higherkindedj.optics.annotations.GenerateMapping;
              import org.higherkindedj.optics.annotations.MappingSpec;

              @GenerateMapping
              public interface KeyedMapping extends MappingSpec<KeyedDomain, KeyedDto> {}
              """),
          JavaFileObjects.forSourceString(
              "com.example.KeyedMapDomain",
              """
              package com.example;

              import java.util.Map;

              public record KeyedMapDomain(Map<String, KeyedDomain> key)
                  implements Keyed<Map<String, KeyedDomain>> {}
              """),
          JavaFileObjects.forSourceString(
              "com.example.KeyedMapDto",
              """
              package com.example;

              import java.util.Map;

              public record KeyedMapDto(Map<String, KeyedDto> key)
                  implements Keyed<Map<String, KeyedDto>> {}
              """),
          JavaFileObjects.forSourceString(
              "com.example.KeyedMapMapping",
              """
              package com.example;

              import org.higherkindedj.optics.annotations.GenerateMapping;
              import org.higherkindedj.optics.annotations.MappingSpec;

              @GenerateMapping
              public interface KeyedMapMapping extends MappingSpec<KeyedMapDomain, KeyedMapDto> {}
              """));

  private static final JavaFileObject ISO =
      JavaFileObjects.forSourceString(
          "com.example.PointConverters",
          """
          package com.example;

          import org.higherkindedj.hkt.tuple.Tuple;
          import org.higherkindedj.hkt.tuple.Tuple2;
          import org.higherkindedj.optics.Iso;
          import org.higherkindedj.optics.annotations.GenerateIsos;

          public class PointConverters {
            public record Point(int x, int y) {}

            @GenerateIsos(targetPackage = "com.example.isos")
            public static Iso<Point, Tuple2<Integer, Integer>> pointToTuple() {
              return Iso.of(
                  point -> Tuple.of(point.x(), point.y()),
                  tuple -> new Point(tuple._1(), tuple._2()));
            }

            @GenerateIsos(targetPackage = "com.example.isos")
            public static Iso<Point, Point> mirror() {
              return Iso.of(
                  point -> new Point(point.y(), point.x()),
                  point -> new Point(point.y(), point.x()));
            }
          }
          """);

  /**
   * An iso in the unnamed package, whose generated class has a simple name for its canonical one.
   */
  private static final JavaFileObject UNNAMED_ISO =
      JavaFileObjects.forSourceString(
          "Unnamed",
          """
          import org.higherkindedj.optics.Iso;
          import org.higherkindedj.optics.annotations.GenerateIsos;

          public class Unnamed {
            public record Celsius(double value) {}

            @GenerateIsos
            public static Iso<Celsius, Double> celsius() {
              return Iso.of(Celsius::value, Celsius::new);
            }
          }
          """);

  private static final List<JavaFileObject> ENVELOPE =
      List.of(
          JavaFileObjects.forSourceString(
              "com.example.FooErrorContext",
              """
              package com.example;

              public record FooErrorContext(String orderId, String traceId) {}
              """),
          JavaFileObjects.forSourceString(
              "com.example.FooError",
              """
              package com.example;

              import java.util.List;
              import java.util.function.UnaryOperator;
              import org.higherkindedj.hkt.error.ErrorEnvelope;
              import org.higherkindedj.optics.annotations.GenerateErrorEnvelope;

              @GenerateErrorEnvelope
              public sealed interface FooError {
                ErrorEnvelope<FooErrorContext> envelope();

                default FooError editContext(UnaryOperator<FooErrors.ContextBuilder> edit) {
                  return FooErrors.editContext(this, edit);
                }

                record OutOfStock(List<String> products, ErrorEnvelope<FooErrorContext> envelope)
                    implements FooError {}

                record PaymentDeclined(
                    ErrorEnvelope<FooErrorContext> envelope, String card, String reason)
                    implements FooError {}

                record SystemHalted(ErrorEnvelope<FooErrorContext> envelope) implements FooError {}
              }
              """));

  private static final List<JavaFileObject> PATH_SOURCE =
      List.of(
          JavaFileObjects.forSourceString(
              "com.example.ApiResultKind",
              """
              package com.example;

              import org.higherkindedj.hkt.Kind;
              import org.higherkindedj.hkt.TypeArity;
              import org.higherkindedj.hkt.WitnessArity;

              public interface ApiResultKind<A> extends Kind<ApiResultKind.Witness, A> {
                final class Witness implements WitnessArity<TypeArity.Unary> {}
              }
              """),
          JavaFileObjects.forSourceString(
              "com.example.ApiResult",
              """
              package com.example;

              import java.util.function.Function;
              import org.higherkindedj.hkt.effect.annotation.PathSource;

              @PathSource(witness = ApiResultKind.Witness.class, suffix = "Steps")
              public sealed interface ApiResult<A> permits ApiSuccess, ApiFailure {
                <B> ApiResult<B> map(Function<? super A, ? extends B> f);
              }
              """),
          JavaFileObjects.forSourceString(
              "com.example.ApiSuccess",
              """
              package com.example;

              import java.util.function.Function;

              public record ApiSuccess<A>(A value) implements ApiResult<A> {
                @Override
                public <B> ApiResult<B> map(Function<? super A, ? extends B> f) {
                  return new ApiSuccess<>(f.apply(value));
                }
              }
              """),
          JavaFileObjects.forSourceString(
              "com.example.ApiFailure",
              """
              package com.example;

              import java.util.function.Function;

              public record ApiFailure<A>(String error) implements ApiResult<A> {
                @Override
                public <B> ApiResult<B> map(Function<? super A, ? extends B> f) {
                  return new ApiFailure<>(error);
                }
              }
              """));

  private static JavaFileObject source(String qualifiedName, String text) {
    return JavaFileObjects.forSourceString(qualifiedName, text);
  }

  private static final JavaFileObject LENSES =
      source(
          "com.example.Point",
          """
          package com.example;

          import org.higherkindedj.optics.annotations.GenerateLenses;

          @GenerateLenses
          public record Point(int x, int y) {}
          """);

  private static final JavaFileObject PRISMS =
      source(
          "com.example.Shape",
          """
          package com.example;

          import org.higherkindedj.optics.annotations.GeneratePrisms;

          @GeneratePrisms
          public sealed interface Shape permits Shape.Circle, Shape.Square {
            record Circle(double radius) implements Shape {}

            record Square(double side) implements Shape {}
          }
          """);

  private static final List<JavaFileObject> FOCUS =
      List.of(
          source(
              "com.example.Person",
              """
              package com.example;

              import java.util.List;
              import java.util.Optional;
              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus
              public record Person(
                  String name, Address address, Optional<Address> previous, List<Address> others) {}
              """),
          source(
              "com.example.Address",
              """
              package com.example;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus
              public record Address(String street, String city) {}
              """));

  private static final JavaFileObject TRAVERSALS =
      source(
          "com.example.Team",
          """
          package com.example;

          import java.util.List;
          import java.util.Map;
          import java.util.Optional;
          import org.higherkindedj.optics.annotations.GenerateTraversals;

          @GenerateTraversals
          public record Team(
              String name,
              List<String> members,
              Optional<String> lead,
              Map<String, Integer> scores) {}
          """);

  private static final JavaFileObject GETTERS =
      source(
          "com.example.Account",
          """
          package com.example;

          import org.higherkindedj.optics.annotations.GenerateGetters;

          @GenerateGetters
          public record Account(String id, int balance) {}
          """);

  private static final JavaFileObject SETTERS =
      source(
          "com.example.Settings",
          """
          package com.example;

          import org.higherkindedj.optics.annotations.GenerateSetters;

          @GenerateSetters
          public record Settings(boolean darkMode, int volume) {}
          """);

  private static final JavaFileObject FOLDS =
      source(
          "com.example.Basket",
          """
          package com.example;

          import java.util.List;
          import org.higherkindedj.optics.annotations.GenerateFolds;

          @GenerateFolds
          public record Basket(String owner, List<String> items) {}
          """);

  private static final List<JavaFileObject> IMPORT_OPTICS =
      List.of(
          source(
              "com.example.ext.Coordinate",
              """
              package com.example.ext;

              public record Coordinate(double lat, double lon) {}
              """),
          source(
              "com.example.ext.Status",
              """
              package com.example.ext;

              public enum Status { ACTIVE, INACTIVE }
              """),
          source(
              "com.example.Imports",
              """
              package com.example;

              import com.example.ext.Coordinate;
              import com.example.ext.Status;
              import org.higherkindedj.optics.annotations.ImportOptics;

              @ImportOptics({Coordinate.class, Status.class})
              public final class Imports {}
              """),
          source(
              "com.example.Fee",
              """
              package com.example;

              public final class Fee {
                private final long amount;
                private final String currency;

                public Fee(long amount, String currency) {
                  this.amount = amount;
                  this.currency = currency;
                }

                public long amount() {
                  return amount;
                }

                public String currency() {
                  return currency;
                }

                public Fee withAmount(long amount) {
                  return new Fee(amount, currency);
                }
              }
              """),
          source(
              "com.example.FeeOpticsSpec",
              """
              package com.example;

              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.Wither;

              @ImportOptics
              public interface FeeOpticsSpec extends OpticsSpec<Fee> {
                @Wither("withAmount")
                Lens<Fee, Long> amount();
              }
              """),
          // Gradle hands the spec over by name and not its mix-in, which carries no annotation the
          // processors claim, so javac reads each from its class file by another way.
          source(
              "com.example.Amounts",
              """
              package com.example;

              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.Wither;

              public interface Amounts<S> extends OpticsSpec<S> {
                @Wither("withAmount")
                Lens<S, Long> amount();
              }
              """),
          source(
              "com.example.MixedFeeOpticsSpec",
              """
              package com.example;

              import org.higherkindedj.optics.annotations.ImportOptics;

              @ImportOptics
              public interface MixedFeeOpticsSpec extends Amounts<Fee> {}
              """));

  private static final JavaFileObject ASSEMBLY =
      source(
          "com.example.Signup",
          """
          package com.example;

          import org.higherkindedj.optics.annotations.GenerateAssembly;

          @GenerateAssembly
          public record Signup(String name, String email, int age) {}
          """);

  private static final JavaFileObject ACCUMULATORS =
      source(
          "com.example.trigger.package-info",
          """
          @GenerateAccumulators(minArity = 1, maxArity = 2)
          package com.example.trigger;

          import org.higherkindedj.optics.annotations.GenerateAccumulators;
          """);

  /**
   * An arity past the For-comprehension tuples, so the accumulators write a tuple of their own
   * where no generator has written it.
   */
  private static final JavaFileObject WIDE_ACCUMULATORS =
      source(
          "com.example.wide.package-info",
          """
          @GenerateAccumulators(minArity = 13, maxArity = 13)
          package com.example.wide;

          import org.higherkindedj.optics.annotations.GenerateAccumulators;
          """);

  private static final JavaFileObject FOR_COMPREHENSIONS =
      source(
          "org.higherkindedj.hkt.expression.package-info",
          """
          @GenerateForComprehensions(minArity = 2, maxArity = 3)
          package org.higherkindedj.hkt.expression;

          import org.higherkindedj.optics.annotations.GenerateForComprehensions;
          """);

  private static JavaFileObject algebra(String name) {
    return source(
        "com.example." + name,
        """
        package com.example;

        import java.util.function.Function;
        import org.higherkindedj.hkt.Unit;
        import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;

        @EffectAlgebra
        public sealed interface %1$s<A> permits %1$s.Say, %1$s.Ask {
          <B> %1$s<B> mapK(Function<? super A, ? extends B> f);

          record Say<A>(String text, Function<Unit, A> k) implements %1$s<A> {
            @Override
            public <B> %1$s<B> mapK(Function<? super A, ? extends B> f) {
              return new Say<>(text, k.andThen(f));
            }
          }

          record Ask<A>(String prompt, int retries, Function<String, A> k) implements %1$s<A> {
            @Override
            public <B> %1$s<B> mapK(Function<? super A, ? extends B> f) {
              return new Ask<>(prompt, retries, k.andThen(f));
            }
          }
        }
        """
            .formatted(name));
  }

  private static final List<JavaFileObject> EFFECT_ALGEBRA = List.of(algebra("ConsoleOp"));

  private static final List<JavaFileObject> COMPOSE_EFFECTS =
      List.of(
          algebra("ConsoleOp"),
          algebra("DbOp"),
          source(
              "com.example.AppEffects",
              """
              package com.example;

              import org.higherkindedj.hkt.effect.annotation.ComposeEffects;

              @ComposeEffects
              public record AppEffects(Class<ConsoleOp<?>> console, Class<DbOp<?>> db) {}
              """));

  private static final JavaFileObject PATH_BRIDGE =
      source(
          "com.example.UserService",
          """
          package com.example;

          import java.util.Optional;
          import org.higherkindedj.hkt.either.Either;
          import org.higherkindedj.hkt.effect.annotation.GeneratePathBridge;
          import org.higherkindedj.hkt.effect.annotation.PathVia;

          @GeneratePathBridge
          public interface UserService {
            @PathVia
            Optional<String> findById(Long id);

            @PathVia
            Either<String, Integer> rename(String id, String name);
          }
          """);

  @TempDir Path tmp;

  /** A source another processor writes, in the round it writes it, counting from 1. */
  private record Written(int round, String qualifiedName, String text) {}

  /**
   * Writes each of its sources in its round, standing in for any processor whose output an HKJ
   * annotation names or carries.
   */
  private static final class TypeWriter extends AbstractProcessor {

    private final List<Written> sources;
    private int round;

    TypeWriter(List<Written> sources) {
      this.sources = List.copyOf(sources);
    }

    @Override
    public Set<String> getSupportedAnnotationTypes() {
      return Set.of("*");
    }

    @Override
    public SourceVersion getSupportedSourceVersion() {
      return SourceVersion.latestSupported();
    }

    @Override
    public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
      round++;
      sources.stream().filter(source -> source.round() == round).forEach(this::write);
      return false;
    }

    private void write(Written source) {
      try (Writer out =
          processingEnv.getFiler().createSourceFile(source.qualifiedName()).openWriter()) {
        out.write(source.text());
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      }
    }
  }

  /**
   * A processor that writes the type named as each build's text in turn, the clean build's first,
   * in its first round.
   */
  private static Supplier<List<Processor>> writing(String qualifiedName, String... builds) {
    Iterator<String> texts = List.of(builds).iterator();
    return () -> List.of(new TypeWriter(List.of(new Written(1, qualifiedName, texts.next()))));
  }

  /** A processor that writes the same sources in each build, each in its round. */
  private static Supplier<List<Processor>> writingEach(List<Written> sources) {
    return () -> List.of(new TypeWriter(sources));
  }

  /** The generators that write no parameter name, with the sources each generates from. */
  static Stream<Arguments> generatorsWritingNoParameterName() {
    return Stream.of(
        arguments("@GenerateMapping, every golden case", MappingGoldenFileTest.fixtures()),
        arguments("@GenerateMapping, records behind a bridge method", BRIDGED_MAPPING),
        arguments("@GenerateIsos", List.of(ISO)),
        arguments("@GenerateTraversals, nullable containers", NULLABLE_TRAVERSALS),
        arguments("@GenerateTraversals, a list of itself behind a bridge method", BRIDGED_TREE),
        arguments("@GenerateErrorEnvelope", ENVELOPE),
        arguments("@PathSource", PATH_SOURCE),
        arguments("@GenerateLenses", List.of(LENSES)),
        arguments("@GeneratePrisms", List.of(PRISMS)),
        arguments("@GenerateFocus", FOCUS),
        arguments("@GenerateTraversals", List.of(TRAVERSALS)),
        arguments("@GenerateGetters", List.of(GETTERS)),
        arguments("@GenerateSetters", List.of(SETTERS)),
        arguments("@GenerateFolds", List.of(FOLDS)),
        arguments("@ImportOptics", IMPORT_OPTICS),
        arguments("@GenerateAssembly", List.of(ASSEMBLY)),
        arguments("@GenerateAccumulators", List.of(ACCUMULATORS)),
        arguments("@GenerateForComprehensions", List.of(FOR_COMPREHENSIONS)),
        arguments("@EffectAlgebra", EFFECT_ALGEBRA),
        arguments("@ComposeEffects", COMPOSE_EFFECTS));
  }

  /**
   * Every generator, with the sources it generates from: those writing no parameter name, and the
   * merge, in both its shapes, and the path bridge, which write one (see {@link ParameterNames}).
   * {@link #everyGeneratorHasACase} holds each generator to a row here.
   */
  static Stream<Arguments> generators() {
    return Stream.concat(
        generatorsWritingNoParameterName(),
        Stream.of(
            arguments("@GenerateMerge, plain and fallible", merges()),
            arguments("@GeneratePathBridge", List.of(PATH_BRIDGE))));
  }

  private static List<JavaFileObject> merges() {
    return List.of(RECORDS, MERGE, FALLIBLE_MERGE);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("generators")
  @DisplayName(
      "each generator writes from class files compiled with -parameters what it writes from source")
  void writesFromClassFilesWhatItWritesFromSource(String generator, List<JavaFileObject> sources)
      throws Exception {
    Run fromSource = Reprocessing.fromSource(tmp.resolve("source"), sources, PARAMETERS);
    Run fromClassFiles =
        Reprocessing.fromClassNames(tmp.resolve("class-files"), sources, PARAMETERS);

    assertThat(fromSource.succeeded()).isTrue();
    assertThat(fromSource.generated()).isNotEmpty();
    assertThat(fromClassFiles).isEqualTo(fromSource);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("generatorsWritingNoParameterName")
  @DisplayName("a generator writing no parameter name needs no -parameters to write it again")
  void needsNoParameterNames(String generator, List<JavaFileObject> sources) throws Exception {
    Run fromSource = Reprocessing.fromSource(tmp.resolve("source"), sources, List.of());
    Run fromClassFiles =
        Reprocessing.fromClassNames(tmp.resolve("class-files"), sources, List.of());

    assertThat(fromSource.generated()).isNotEmpty();
    assertThat(fromClassFiles).isEqualTo(fromSource);
  }

  @Test
  @DisplayName(
      "a traversal read from a class file reads each nullable container and node, as from source")
  void aTraversalReadFromAClassFileReadsEachNullableContainerAndNode() throws Exception {
    Run fromClassFiles =
        Reprocessing.fromClassNames(tmp.resolve("class-files"), NULLABLE_TRAVERSALS, PARAMETERS);

    String traversals = fromClassFiles.generated().get("com/example/ShelfTraversals.java");
    assertThat(traversals)
        .contains("if (source.titles() == null)")
        .contains("if (source.labels() == null)")
        .contains("if (source.notes() == null)")
        .doesNotContain("if (source.plain() == null)");
    // A list of nullable nodes keeps its traversal and draws no whole-tree one
    assertThat(fromClassFiles.generated().get("com/example/BranchTraversals.java"))
        .contains("children()")
        .doesNotContain("childrenNested");
  }

  @Test
  @DisplayName("a mapping reads the null elements a dependency's accessor declares behind a bridge")
  void aMappingReadsNullElementsBehindADependencysBridge() throws Exception {
    Path library =
        Reprocessing.unprocessed(
            tmp.resolve("library"),
            List.of(
                JavaFileObjects.forSourceString(
                    "lib.Holder",
                    """
                    package lib;

                    public interface Holder<T> {
                      T value();
                    }
                    """),
                JavaFileObjects.forSourceString(
                    "lib.Scores",
                    """
                    package lib;

                    import java.util.List;
                    import org.jspecify.annotations.Nullable;

                    public record Scores(List<Integer> value) implements Holder<List<Integer>> {
                      @Override
                      public List<@Nullable Integer> value() {
                        return value;
                      }
                    }
                    """)));

    Run run =
        Reprocessing.fromSource(
            tmp.resolve("build"),
            List.of(library),
            List.of(
                JavaFileObjects.forSourceString(
                    "com.example.ScoresMapping",
                    """
                    package com.example;

                    import java.util.List;
                    import lib.Scores;
                    import org.higherkindedj.optics.annotations.GenerateMapping;
                    import org.higherkindedj.optics.annotations.MappingSpec;
                    import org.higherkindedj.optics.validated.StandardCodecs;
                    import org.higherkindedj.optics.validated.ValidatedPrism;

                    record ScoresDto(List<String> value) {}

                    @GenerateMapping
                    interface ScoresMapping extends MappingSpec<Scores, ScoresDto> {
                      default ValidatedPrism<String, Integer> value() {
                        return StandardCodecs.intFromString();
                      }
                    }
                    """)),
            PARAMETERS,
            List::of);

    assertThat(run.succeeded()).isFalse();
    assertThat(run.diagnostics())
        .singleElement(InstanceOfAssertFactories.STRING)
        .contains("'Scores.value()', which declares its elements @Nullable");
  }

  /** Each generator's annotation, the sources it generates from, and the class it writes. */
  static Stream<Arguments> generatedNames() {
    return Stream.of(
        arguments("@GenerateMapping", List.of(RECORDS, MAPPING), "com.example.CustomerMappingImpl"),
        arguments("@GenerateMerge", List.of(RECORDS, MERGE), "com.example.DashboardAssemblyImpl"),
        arguments("@GenerateErrorEnvelope", ENVELOPE, "com.example.FooErrors"),
        arguments("@GenerateIsos", List.of(ISO), "com.example.isos.PointConvertersIsos"),
        arguments("@GenerateIsos", List.of(UNNAMED_ISO), "UnnamedIsos"),
        arguments("@PathSource", PATH_SOURCE, "com.example.ApiResultSteps"),
        arguments("@PathSource", inTheUnnamedPackage(PATH_SOURCE), "ApiResultSteps"),
        arguments("@GenerateLenses", List.of(LENSES), "com.example.PointLenses"),
        arguments("@GenerateLenses", inTheUnnamedPackage(List.of(LENSES)), "PointLenses"),
        arguments("@GeneratePrisms", List.of(PRISMS), "com.example.ShapePrisms"),
        arguments("@GenerateFocus", FOCUS, "com.example.PersonFocus"),
        arguments("@GenerateTraversals", List.of(TRAVERSALS), "com.example.TeamTraversals"),
        arguments("@GenerateGetters", List.of(GETTERS), "com.example.AccountGetters"),
        arguments("@GenerateSetters", List.of(SETTERS), "com.example.SettingsSetters"),
        arguments("@GenerateFolds", List.of(FOLDS), "com.example.BasketFolds"),
        arguments("@ImportOptics", IMPORT_OPTICS, "com.example.CoordinateLenses"),
        arguments("@ImportOptics", IMPORT_OPTICS, "com.example.StatusPrisms"),
        arguments("@ImportOptics", IMPORT_OPTICS, "com.example.FeeOptics"),
        arguments("@ImportOptics", IMPORT_OPTICS, "com.example.MixedFeeOptics"),
        arguments("@GenerateAssembly", List.of(ASSEMBLY), "com.example.SignupAssembly"),
        arguments(
            "@GenerateAccumulators",
            List.of(ACCUMULATORS),
            "org.higherkindedj.hkt.validated.ValidatedAccum1"),
        arguments(
            "@GenerateAccumulators",
            List.of(WIDE_ACCUMULATORS),
            "org.higherkindedj.hkt.tuple.Tuple13"),
        arguments(
            "@GenerateForComprehensions",
            List.of(FOR_COMPREHENSIONS),
            "org.higherkindedj.hkt.tuple.Tuple3"),
        arguments("@EffectAlgebra", EFFECT_ALGEBRA, "com.example.ConsoleOpKind"),
        arguments("@EffectAlgebra", EFFECT_ALGEBRA, "com.example.ConsoleOpInterpreter"),
        arguments("@ComposeEffects", COMPOSE_EFFECTS, "com.example.AppEffectsSupport"),
        arguments("@GeneratePathBridge", List.of(PATH_BRIDGE), "com.example.UserServicePaths"));
  }

  /** The same sources moved into the unnamed package, each named by its simple name. */
  private static List<JavaFileObject> inTheUnnamedPackage(List<JavaFileObject> sources) {
    return sources.stream()
        .map(
            source -> {
              String file = source.getName();
              String simpleName =
                  file.substring(file.lastIndexOf('/') + 1, file.length() - ".java".length());
              try {
                return JavaFileObjects.forSourceString(
                    simpleName,
                    source
                        .getCharContent(true)
                        .toString()
                        .replaceFirst("package [\\w.]+;\\s*", ""));
              } catch (IOException unreadable) {
                throw new UncheckedIOException(unreadable);
              }
            })
        .toList();
  }

  /** A hand-written class of the given canonical name, a simple name in the unnamed package. */
  private static JavaFileObject handWritten(String qualifiedName) {
    int dot = qualifiedName.lastIndexOf('.');
    String declaration = "public class " + qualifiedName.substring(dot + 1) + " {}\n";
    return JavaFileObjects.forSourceString(
        qualifiedName,
        dot < 0
            ? declaration
            : "package " + qualifiedName.substring(0, dot) + ";\n\n" + declaration);
  }

  @Nested
  @DisplayName("Generated names")
  class GeneratedNameChecks {

    @ParameterizedTest(name = "{0} writing {2}")
    @MethodSource("org.higherkindedj.optics.processing.ClassFileReprocessingTest#generatedNames")
    @DisplayName("a hand-written class file of the generated name is refused, not replaced")
    void aHandWrittenClassFileIsRefused(String tag, List<JavaFileObject> sources, String generated)
        throws Exception {
      Run run =
          Reprocessing.againstClassFiles(
              tmp, List.of(handWritten(generated)), false, sources, PARAMETERS);

      assertThat(run.succeeded()).isFalse();
      assertThat(run.generated()).doesNotContainKey(generated.replace('.', '/') + ".java");
      assertThat(run.diagnostics())
          .anySatisfy(
              diagnostic ->
                  assertThat(diagnostic)
                      .startsWith("ERROR: " + tag + ":")
                      .contains("'" + generated + "'"));
    }

    @ParameterizedTest(name = "{0} writing {2}")
    @MethodSource("org.higherkindedj.optics.processing.ClassFileReprocessingTest#generatedNames")
    @DisplayName("the class file a previous build generated is written again, as from source")
    void aPreviouslyGeneratedClassFileIsWrittenAgain(
        String tag, List<JavaFileObject> sources, String generated) throws Exception {
      Run fromSource = Reprocessing.fromSource(tmp.resolve("source"), sources, PARAMETERS);
      Run again =
          Reprocessing.againstClassFiles(tmp.resolve("again"), sources, true, sources, PARAMETERS);

      assertThat(again.succeeded()).isTrue();
      assertThat(again.generated()).isEqualTo(fromSource.generated());
    }

    @ParameterizedTest(name = "{0} writing {2}")
    @MethodSource("org.higherkindedj.optics.processing.ClassFileReprocessingTest#generatedNames")
    @DisplayName(
        "a hand-written class of the generated name in source is refused as its class file")
    void aHandWrittenSourceIsRefusedAsItsClassFileIs(
        String tag, List<JavaFileObject> sources, String generated) throws Exception {
      List<JavaFileObject> withHandWritten =
          Stream.concat(sources.stream(), Stream.of(handWritten(generated))).toList();

      Run clean = Reprocessing.fromSource(tmp.resolve("clean"), withHandWritten, PARAMETERS);
      Run incremental =
          Reprocessing.againstClassFiles(
              tmp.resolve("incremental"),
              List.of(handWritten(generated)),
              false,
              sources,
              PARAMETERS);

      assertThat(clean.succeeded()).isFalse();
      assertThat(clean.diagnostics()).isEqualTo(incremental.diagnostics());
      assertThat(clean.generated()).isEqualTo(incremental.generated());
    }

    @ParameterizedTest(name = "{0} writing {2}")
    @MethodSource("org.higherkindedj.optics.processing.ClassFileReprocessingTest#generatedNames")
    @DisplayName("a class of the generated name another build generated is written over")
    void anotherBuildsGeneratedClassIsWrittenOver(
        String tag, List<JavaFileObject> sources, String generated) throws Exception {
      // As javac's Filer does: a build compiling a type a second time, as a multi-release overlay
      // does, reads its first build's classes as a dependency's.
      Run fromSource = Reprocessing.fromSource(tmp.resolve("source"), sources, PARAMETERS);
      Run again =
          Reprocessing.againstDependency(tmp.resolve("again"), sources, sources, PARAMETERS);

      assertThat(again.succeeded()).isTrue();
      assertThat(again.generated()).isEqualTo(fromSource.generated());
    }

    @Test
    @DisplayName("an algebra with one of its five names taken writes none of its classes")
    void anAlgebraWithOneNameTakenWritesNone() throws Exception {
      Run run =
          Reprocessing.fromSource(
              tmp,
              Stream.concat(
                      EFFECT_ALGEBRA.stream(),
                      Stream.of(handWritten("com.example.ConsoleOpInterpreter")))
                  .toList(),
              PARAMETERS);

      assertThat(run.succeeded()).isFalse();
      assertThat(run.generated()).isEmpty();
      assertThat(run.diagnostics())
          .singleElement(InstanceOfAssertFactories.STRING)
          .isEqualTo(
              "ERROR: @EffectAlgebra: the generated class 'com.example.ConsoleOpInterpreter' has"
                  + " the name of a class no HKJ generator wrote. That class is declared in this"
                  + " compilation, or read from a class file without HKJ's @Generated, such as a"
                  + " dependency's, another processor's output from an earlier build, or a"
                  + " hand-written class Gradle's incremental build did not recompile. A generated"
                  + " class cannot take its name. Rename that class where it is yours, or rebuild"
                  + " from clean where it is an earlier build's output. Otherwise rename"
                  + " 'ConsoleOp', whose generated classes take their names from it, or set"
                  + " @EffectAlgebra(targetPackage) to write them into another package.");
    }
  }

  /**
   * Each generator Gradle registers as aggregating, one of whose annotations names a row of {@link
   * #generators()} and of {@link #generatedNames()}, so that a new generator cannot skip either
   * comparison.
   */
  @Test
  @DisplayName("every generator Gradle registers as aggregating has a case in each comparison")
  void everyGeneratorHasACase() throws IOException {
    Map<String, String> categories = GeneratorTestHelper.gradleRegistrations();
    List<Processor> aggregating =
        GeneratorTestHelper.registeredProcessors()
            .filter(
                processor -> "aggregating".equals(categories.get(processor.getClass().getName())))
            .toList();
    Set<String> compared = tagsOf(generators());
    Set<String> named = tagsOf(generatedNames());

    assertThat(aggregating).isNotEmpty();
    assertThat(aggregating)
        .allSatisfy(
            processor -> {
              Set<String> claimed =
                  processor.getSupportedAnnotationTypes().stream()
                      .map(
                          annotation -> "@" + annotation.substring(annotation.lastIndexOf('.') + 1))
                      .collect(Collectors.toSet());
              assertThat(claimed)
                  .as(
                      "%s reprocesses class files in Gradle's incremental build; give one of its"
                          + " annotations a row in generators(), comparing its output from class"
                          + " files with its output from source",
                      processor.getClass().getSimpleName())
                  .containsAnyElementsOf(compared);
              assertThat(claimed)
                  .as(
                      "%s must refuse a name a class no HKJ generator wrote already has; give one"
                          + " of its annotations a row in generatedNames()",
                      processor.getClass().getSimpleName())
                  .containsAnyElementsOf(named);
            });
  }

  /** The annotation each case names, ahead of any comma describing the case. */
  private static Set<String> tagsOf(Stream<Arguments> cases) {
    return cases
        .map(arguments -> (String) arguments.get()[0])
        .map(tag -> tag.split(",")[0])
        .collect(Collectors.toSet());
  }

  @Nested
  @DisplayName("A record of this compilation, read from its class file")
  class OwnRecords {

    private static final JavaFileObject COMPANY =
        source(
            "com.example.Company",
            """
            package com.example;

            import org.higherkindedj.optics.annotations.GenerateFocus;

            @GenerateFocus(includeFields = {"address"})
            public record Company(String name, Address address) {}
            """);

    private static final JavaFileObject ADDRESS =
        source(
            "com.example.Address",
            """
            package com.example;

            public record Address(String street, String city) {}
            """);

    private static final List<JavaFileObject> SOURCES = List.of(COMPANY, ADDRESS);

    private static final String ANNOTATE =
        "Alternatively, annotate record Address with @GenerateFocus.";

    /** The two records, in a package and in the unnamed package. */
    static Stream<Arguments> packages() {
      return Stream.of(
          arguments("in a package", SOURCES),
          arguments("in the unnamed package", inTheUnnamedPackage(SOURCES)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("packages")
    @DisplayName("a Focus warning offers to annotate it, as from source")
    void aFocusWarningOffersToAnnotateIt(String where, List<JavaFileObject> sources)
        throws Exception {
      Run fromSource = Reprocessing.fromSource(tmp.resolve("source"), sources, PARAMETERS);
      Run fromClassFiles =
          Reprocessing.fromClassNames(tmp.resolve("class-files"), sources, PARAMETERS);

      assertThat(fromSource.diagnostics())
          .singleElement(InstanceOfAssertFactories.STRING)
          .startsWith("WARNING: @GenerateFocus: includeFields on Company names \"address\"")
          .endsWith(ANNOTATE);
      assertThat(fromClassFiles).isEqualTo(fromSource);
    }

    @Test
    @DisplayName("a Focus warning offers to annotate it where only the Focus record is recompiled")
    void aFocusWarningOffersToAnnotateItBesideARecompiledRecord() throws Exception {
      Run fromSource = Reprocessing.fromSource(tmp.resolve("source"), SOURCES, PARAMETERS);
      Run recompiled =
          Reprocessing.fromClassNames(
              tmp.resolve("recompiled"), SOURCES, List.of(COMPANY), PARAMETERS, List::of);

      assertThat(recompiled).isEqualTo(fromSource);
    }

    @Test
    @DisplayName("a Focus warning offers no annotating a dependency's record")
    void aFocusWarningOffersNoAnnotatingADependencysRecord() throws Exception {
      Run run = Reprocessing.againstDependency(tmp, List.of(ADDRESS), List.of(COMPANY), PARAMETERS);

      assertThat(run.diagnostics())
          .singleElement(InstanceOfAssertFactories.STRING)
          .startsWith("WARNING: @GenerateFocus: includeFields on Company names \"address\"")
          .doesNotContain("Alternatively");
    }
  }

  @Nested
  @DisplayName("Parameter names")
  class ParameterNames {

    @Test
    @DisplayName(
        "a bridge from a class file without -parameters names its parameters by position, as"
            + " Manual Setup says, and compiles")
    void aBridgeWithoutParameterNamesNamesThemByPosition() throws Exception {
      Run fromSource =
          Reprocessing.fromSource(tmp.resolve("source"), List.of(PATH_BRIDGE), List.of());
      Run fromClassFiles =
          Reprocessing.fromClassNames(tmp.resolve("class-files"), List.of(PATH_BRIDGE), List.of());

      assertThat(fromSource.generated().get("com/example/UserServicePaths.java"))
          .contains("public OptionalPath<String> findById(Long id)");
      assertThat(fromClassFiles.succeeded()).isTrue();
      assertThat(fromClassFiles.diagnostics()).isEqualTo(fromSource.diagnostics());
      assertThat(fromClassFiles.generated().get("com/example/UserServicePaths.java"))
          .contains("public OptionalPath<String> findById(Long arg0)")
          .contains("Path.optional(this.delegate.findById(arg0))")
          .contains("rename(String arg0, String arg1)");
    }

    @Test
    @DisplayName("a merge whose class file records no parameter names is refused, not written")
    void aMergeWithoutParameterNamesIsRefused() throws Exception {
      Run fromClassFiles = Reprocessing.fromClassNames(tmp, merges(), List.of());

      assertThat(fromClassFiles.succeeded()).isFalse();
      assertThat(fromClassFiles.generated())
          .doesNotContainKeys("com/example/DashboardAssemblyImpl.java")
          .doesNotContainKeys("com/example/TypedAssemblyImpl.java");
      assertThat(fromClassFiles.diagnostics())
          .contains(
              "ERROR: @GenerateMerge: merge method 'com.example.DashboardAssembly.assemble' was"
                  + " read from a class file that records no parameter names. Gradle's incremental"
                  + " build reads an unchanged spec from the class file its last build wrote, and"
                  + " without -parameters javac names the sources 'arg0', 'arg1', so the Impl's"
                  + " null checks would say 'arg0 must not be null' where a build from source names"
                  + " each source. Compile the source set with -parameters, as the HKJ Gradle"
                  + " plugin does.");
    }

    @Test
    @DisplayName("the null check names the source as the spec does, from source or class file")
    void theNullCheckNamesTheSourceAsTheSpecDoes() throws Exception {
      Run fromClassFiles = Reprocessing.fromClassNames(tmp, merges(), PARAMETERS);

      assertThat(fromClassFiles.generated().get("com/example/DashboardAssemblyImpl.java"))
          .contains("Objects.requireNonNull(owner, \"owner must not be null\");");
    }
  }

  @Nested
  @DisplayName("Suppressed warnings")
  class SuppressedWarnings {

    @Test
    @DisplayName("a warning suppressed on a spec is not reported once the spec is a class file")
    void aSuppressedImplConstantStaysQuiet() throws Exception {
      List<JavaFileObject> sources =
          List.of(
              RECORDS,
              JavaFileObjects.forSourceString(
                  "com.example.QuietMapping",
                  """
                  package com.example;

                  import org.higherkindedj.optics.annotations.GenerateMapping;
                  import org.higherkindedj.optics.annotations.MapField;
                  import org.higherkindedj.optics.annotations.MappingSpec;

                  @GenerateMapping
                  public interface QuietMapping
                      extends MappingSpec<Records.Customer, Records.CustomerDto> {
                    @SuppressWarnings("impl-constant")
                    QuietMappingImpl MAPPER = QuietMappingImpl.INSTANCE;

                    @MapField(to = "fullName")
                    String name();
                  }
                  """));

      Run fromSource = Reprocessing.fromSource(tmp.resolve("source"), sources, List.of());
      Run fromClassFiles =
          Reprocessing.fromClassNames(tmp.resolve("class-files"), sources, List.of());

      assertThat(fromSource.diagnostics()).isEmpty();
      assertThat(fromClassFiles).isEqualTo(fromSource);
    }

    @Test
    @DisplayName("a dropped-result warning suppressed on an @ImportOptics lens stays quiet")
    void aSuppressedDroppedResultStaysQuiet() throws Exception {
      List<JavaFileObject> sources =
          List.of(
              JavaFileObjects.forSourceString(
                  "com.example.SprigBase",
                  """
                  package com.example;

                  public class SprigBase {
                    protected String title;

                    public SprigBase withTitle(String title) {
                      SprigBase copy = new SprigBase();
                      copy.title = title;
                      return copy;
                    }
                  }
                  """),
              JavaFileObjects.forSourceString(
                  "com.example.Twig",
                  """
                  package com.example;

                  public class Twig extends SprigBase {
                    public Twig() {}

                    public Twig(Twig other) {
                      title = other.title;
                    }

                    public String getTitle() {
                      return title;
                    }
                  }
                  """),
              JavaFileObjects.forSourceString(
                  "com.example.TwigOpticsSpec",
                  """
                  package com.example;

                  import org.higherkindedj.optics.Lens;
                  import org.higherkindedj.optics.annotations.ImportOptics;
                  import org.higherkindedj.optics.annotations.OpticsSpec;
                  import org.higherkindedj.optics.annotations.ViaCopyAndSet;

                  @ImportOptics
                  public interface TwigOpticsSpec extends OpticsSpec<Twig> {
                    @SuppressWarnings("dropped-result")
                    @ViaCopyAndSet(setter = "withTitle")
                    Lens<Twig, String> getTitle();
                  }
                  """));

      Run fromSource = Reprocessing.fromSource(tmp.resolve("source"), sources, List.of());
      Run fromClassFiles =
          Reprocessing.fromClassNames(tmp.resolve("class-files"), sources, List.of());

      assertThat(fromSource.diagnostics()).isEmpty();
      assertThat(fromSource.generated()).containsKey("com/example/TwigOptics.java");
      assertThat(fromClassFiles).isEqualTo(fromSource);
    }

    @Test
    @DisplayName("a warning the build that compiled a spec reported is not reported again")
    void aReportedWarningIsNotRepeated() throws Exception {
      // javac repeats none of its own lint warnings for a class it does not recompile either.
      List<JavaFileObject> sources =
          List.of(
              RECORDS,
              JavaFileObjects.forSourceString(
                  "com.example.LoudMapping",
                  """
                  package com.example;

                  import org.higherkindedj.optics.annotations.GenerateMapping;
                  import org.higherkindedj.optics.annotations.MapField;
                  import org.higherkindedj.optics.annotations.MappingSpec;

                  @GenerateMapping
                  public interface LoudMapping
                      extends MappingSpec<Records.Customer, Records.CustomerDto> {
                    LoudMappingImpl MAPPER = LoudMappingImpl.INSTANCE;

                    @MapField(to = "fullName")
                    String name();
                  }
                  """));

      Run fromSource = Reprocessing.fromSource(tmp.resolve("source"), sources, List.of());
      Run fromClassFiles =
          Reprocessing.fromClassNames(tmp.resolve("class-files"), sources, List.of());

      assertThat(fromSource.diagnostics())
          .singleElement(InstanceOfAssertFactories.STRING)
          .startsWith("WARNING: @GenerateMapping: 'LoudMapping.MAPPER' holds the generated");
      assertThat(fromClassFiles.diagnostics()).isEmpty();
      assertThat(fromClassFiles.generated()).isEqualTo(fromSource.generated());
    }

    @Test
    @DisplayName("a warning suppressed on an @ImportOptics lens stays quiet from its class file")
    void aSuppressedShorterConstructorStaysQuiet() throws Exception {
      List<JavaFileObject> sources =
          List.of(
              JavaFileObjects.forSourceString(
                  "com.example.Fee",
                  """
                  package com.example;

                  public final class Fee {
                    private final long amount;
                    private final String currency;

                    public Fee(long amount, String currency) {
                      this.amount = amount;
                      this.currency = currency;
                    }

                    public Fee(long amount) {
                      this(amount, "GBP");
                    }

                    public long amount() {
                      return amount;
                    }

                    public String currency() {
                      return currency;
                    }
                  }
                  """),
              JavaFileObjects.forSourceString(
                  "com.example.FeeOpticsSpec",
                  """
                  package com.example;

                  import org.higherkindedj.optics.Lens;
                  import org.higherkindedj.optics.annotations.ImportOptics;
                  import org.higherkindedj.optics.annotations.OpticsSpec;
                  import org.higherkindedj.optics.annotations.ViaConstructor;

                  @ImportOptics
                  public interface FeeOpticsSpec extends OpticsSpec<Fee> {
                    // The shorter constructor fills the currency in, so the lens stays lawful.
                    @SuppressWarnings("shorter-constructor")
                    @ViaConstructor(parameterOrder = {"amount"})
                    Lens<Fee, Long> amount();
                  }
                  """));

      Run fromSource = Reprocessing.fromSource(tmp.resolve("source"), sources, List.of());
      Run fromClassFiles =
          Reprocessing.fromClassNames(tmp.resolve("class-files"), sources, List.of());

      assertThat(fromSource.diagnostics()).isEmpty();
      assertThat(fromSource.generated()).containsKey("com/example/FeeOptics.java");
      assertThat(fromClassFiles).isEqualTo(fromSource);
    }

    @Test
    @DisplayName("a warning suppressed on a mix-in stays quiet where only the spec is recompiled")
    void aWarningSuppressedOnAMixinStaysQuiet() throws Exception {
      // The mix-in is read from the class file the last build wrote, which kept no
      // @SuppressWarnings, so a warning here would be one the source keeps quiet.
      JavaFileObject spec =
          source(
              "com.example.FeeOpticsSpec",
              """
              package com.example;

              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;

              @ImportOptics
              public interface FeeOpticsSpec extends OpticsSpec<Fee>, Amounts<Fee> {}
              """);
      List<JavaFileObject> sources =
          List.of(
              source(
                  "com.example.Fee",
                  """
                  package com.example;

                  public final class Fee {
                    private final long amount;
                    private final String currency;

                    public Fee(long amount, String currency) {
                      this.amount = amount;
                      this.currency = currency;
                    }

                    public Fee(long amount) {
                      this(amount, "GBP");
                    }

                    public long amount() {
                      return amount;
                    }

                    public String currency() {
                      return currency;
                    }
                  }
                  """),
              source(
                  "com.example.Amounts",
                  """
                  package com.example;

                  import org.higherkindedj.optics.Lens;
                  import org.higherkindedj.optics.annotations.ViaConstructor;

                  public interface Amounts<S> {
                    @SuppressWarnings("shorter-constructor")
                    @ViaConstructor(parameterOrder = {"amount"})
                    Lens<S, Long> amount();
                  }
                  """),
              spec);

      Run fromSource = Reprocessing.fromSource(tmp.resolve("source"), sources, List.of());
      Run recompiled =
          Reprocessing.fromClassNames(
              tmp.resolve("class-files"), sources, List.of(spec), List.of(), List::of);

      assertThat(fromSource.diagnostics()).isEmpty();
      assertThat(fromSource.generated()).containsKey("com/example/FeeOptics.java");
      assertThat(recompiled).isEqualTo(fromSource);
    }
  }

  @Nested
  @DisplayName(
      "Effect annotations over a library whose class files name a type the classpath lacks")
  class EffectLibraries {

    /** A type-use annotation of a dependency the consumer's classpath lacks. */
    private static final JavaFileObject NIL =
        JavaFileObjects.forSourceString(
            "dep.Nil",
            """
            package dep;

            import java.lang.annotation.ElementType;
            import java.lang.annotation.Target;

            @Target(ElementType.TYPE_USE)
            public @interface Nil {}
            """);

    private static JavaFileObject source(String qualifiedName, String text) {
      return JavaFileObjects.forSourceString(qualifiedName, text);
    }

    /** The consumer's {@code app.Api}, bridging a library interface it extends. */
    private static JavaFileObject api(String extended) {
      return source(
          "app.Api",
          """
          package app;

          import org.higherkindedj.hkt.effect.annotation.GeneratePathBridge;

          @GeneratePathBridge
          public interface Api extends %s {}
          """
              .formatted(extended));
    }

    /** The consumer's {@code app.Box}, a Path over the library's witness. */
    private static final JavaFileObject BOX =
        source(
            "app.Box",
            """
            package app;

            import org.higherkindedj.hkt.effect.annotation.PathSource;

            @PathSource(witness = lib.BoxKind.Witness.class)
            public interface Box<A> {}
            """);

    /** A library witness implementing {@code implemented}. */
    private static JavaFileObject boxKind(String implemented) {
      return source(
          "lib.BoxKind",
          """
          package lib;

          import org.higherkindedj.hkt.Kind;
          import org.higherkindedj.hkt.TypeArity;
          import org.higherkindedj.hkt.WitnessArity;

          public interface BoxKind<A> extends Kind<BoxKind.Witness, A> {
            final class Witness implements %s {}
          }
          """
              .formatted(implemented));
    }

    /** The consumer's {@code app.AppEffects}, composing the library's two algebras. */
    private static final JavaFileObject APP_EFFECTS =
        source(
            "app.AppEffects",
            """
            package app;

            import org.higherkindedj.hkt.effect.annotation.ComposeEffects;

            @ComposeEffects
            public record AppEffects(Class<lib.LogOp<?>> log, Class<lib.DbOp<?>> db) {}
            """);

    /** A supertype of a library witness that the consumer's classpath lacks. */
    private static final JavaFileObject MARKER =
        source("dep.Marker", "package dep;\n\npublic interface Marker {}\n");

    /**
     * Two library interfaces passing an arity on to {@code WitnessArity}, each through a type
     * parameter of its own.
     */
    private static final List<JavaFileObject> ARITIES =
        List.of(
            source(
                "lib.Arity",
                """
                package lib;

                import org.higherkindedj.hkt.TypeArity;
                import org.higherkindedj.hkt.WitnessArity;

                public interface Arity<A extends TypeArity> extends WitnessArity<A> {}
                """),
            source(
                "lib.HasArity",
                """
                package lib;

                import org.higherkindedj.hkt.TypeArity;

                public interface HasArity<B extends TypeArity> extends Arity<B> {}
                """));

    /** A library effect algebra whose one operation holds {@code component}. */
    private static JavaFileObject algebra(String name, String component) {
      return source(
          "lib." + name,
          """
          package lib;

          import java.util.function.Function;
          import org.higherkindedj.hkt.Unit;
          import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;

          @EffectAlgebra
          public sealed interface %1$s<A> permits %1$s.Only {
            <B> %1$s<B> mapK(Function<? super A, ? extends B> f);

            record Only<A>(%2$s, Function<Unit, A> k) implements %1$s<A> {
              @Override
              public <B> %1$s<B> mapK(Function<? super A, ? extends B> f) {
                return new Only<>(text, k.andThen(f));
              }
            }
          }
          """
              .formatted(name, component));
    }

    static Stream<Arguments> libraries() {
      return Stream.of(
          arguments(
              "an inherited @PathVia method's parameter annotation",
              "dep.Nil",
              List.of(
                  NIL,
                  source(
                      "lib.UserApi",
                      """
                      package lib;

                      import java.util.Optional;
                      import org.higherkindedj.hkt.effect.annotation.PathVia;

                      public interface UserApi {
                        @PathVia
                        Optional<String> findById(@dep.Nil Long id);
                      }
                      """)),
              List.of(api("lib.UserApi")),
              "app.ApiPaths"),
          arguments(
              "a type argument of a supertype's clause",
              "dep.Nil",
              List.of(
                  NIL,
                  source(
                      "lib.Named",
                      """
                      package lib;

                      import java.util.Optional;
                      import java.util.function.Supplier;
                      import org.higherkindedj.hkt.effect.annotation.PathVia;

                      public interface Named extends Supplier<@dep.Nil String> {
                        @PathVia
                        Optional<String> findByName(String name);
                      }
                      """)),
              List.of(api("lib.Named")),
              "app.ApiPaths"),
          arguments(
              "an operation's component annotation, in an algebra a composition names",
              "dep.Nil",
              List.of(
                  NIL, algebra("LogOp", "@dep.Nil String text"), algebra("DbOp", "String text")),
              List.of(APP_EFFECTS),
              "app.AppEffectsSupport"),
          arguments(
              "an operation an algebra a composition names permits",
              "lib.Extra",
              List.of(
                  source(
                      "lib.LogOp",
                      """
                      package lib;

                      import java.util.function.Function;
                      import org.higherkindedj.hkt.Unit;
                      import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;

                      @EffectAlgebra
                      public sealed interface LogOp<A> permits LogOp.Only, Extra {
                        <B> LogOp<B> mapK(Function<? super A, ? extends B> f);

                        record Only<A>(String text, Function<Unit, A> k) implements LogOp<A> {
                          @Override
                          public <B> LogOp<B> mapK(Function<? super A, ? extends B> f) {
                            return new Only<>(text, k.andThen(f));
                          }
                        }
                      }
                      """),
                  source(
                      "lib.Extra",
                      """
                      package lib;

                      import java.util.function.Function;
                      import org.higherkindedj.hkt.Unit;

                      public record Extra<A>(String text, Function<Unit, A> k) implements LogOp<A> {
                        @Override
                        public <B> LogOp<B> mapK(Function<? super A, ? extends B> f) {
                          return new Extra<>(text, k.andThen(f));
                        }
                      }
                      """),
                  algebra("DbOp", "String text")),
              List.of(APP_EFFECTS),
              "app.AppEffectsSupport"),
          arguments(
              "a type argument of a @PathSource witness's supertype",
              "dep.Nil",
              List.of(
                  NIL,
                  source("lib.Tagged", "package lib;\n\npublic interface Tagged<T> {}\n"),
                  boxKind("WitnessArity<TypeArity.Unary>, Tagged<@dep.Nil String>")),
              List.of(BOX),
              "app.BoxPath"),
          arguments(
              "a @PathSource witness's supertype",
              "dep.Marker",
              List.of(MARKER, boxKind("WitnessArity<TypeArity.Unary>, dep.Marker")),
              List.of(BOX),
              "app.BoxPath"),
          arguments(
              "a @PathSource witness's supertype, beside the interfaces passing its arity on",
              "dep.Marker",
              Stream.concat(
                      ARITIES.stream(),
                      Stream.of(MARKER, boxKind("HasArity<TypeArity.Unary>, dep.Marker")))
                  .toList(),
              List.of(BOX),
              "app.BoxPath"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("libraries")
    @DisplayName(
        "a type a library's class file names that the classpath lacks is not waited for, and the"
            + " class is generated as where the classpath has it")
    void aMissingTypeALibraryNamesIsNotWaitedFor(
        String shape,
        String missing,
        List<JavaFileObject> library,
        List<JavaFileObject> app,
        String generated)
        throws IOException {
      // A dependency declared compile-only, such as an annotation library, is missing from the
      // consumer's classpath, and no round of its compilation brings what the library names.
      Compilation lib =
          javac()
              .withProcessors(GeneratorTestHelper.registeredProcessors().toList())
              .compile(library);
      CompilationSubject.assertThat(lib).succeeded();
      // Deleting a class file that is not there throws, so the missing class was compiled first.
      Path classes = GeneratorTestHelper.classDirectoryWithout(lib, tmp.resolve("lib"), missing);
      Compilation compilation =
          javac()
              .withClasspath(GeneratorTestHelper.classpathWith(classes))
              .withProcessors(GeneratorTestHelper.registeredProcessors().toList())
              .compile(app);

      CompilationSubject.assertThat(compilation).succeeded();
      CompilationSubject.assertThat(compilation).generatedSourceFile(generated);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = {
          "WitnessArity<TypeArity.Binary>, dep.Marker",
          "HasArity<TypeArity.Binary>, dep.Marker"
        })
    @DisplayName(
        "a library witness of another arity, with a supertype the classpath lacks, is refused as"
            + " where the classpath has it")
    void aWitnessOfAnotherArityIsRefused(String implemented) throws IOException {
      // The supertype it lacks cannot be the one giving the witness one type parameter, as the
      // arity it implements can be given only once.
      Compilation lib =
          javac()
              .compile(
                  Stream.concat(ARITIES.stream(), Stream.of(MARKER, boxKind(implemented)))
                      .toList());
      Path classes =
          GeneratorTestHelper.classDirectoryWithout(lib, tmp.resolve("lib"), "dep.Marker");
      Compilation compilation =
          javac()
              .withClasspath(GeneratorTestHelper.classpathWith(classes))
              .withProcessors(GeneratorTestHelper.registeredProcessors().toList())
              .compile(BOX);

      CompilationSubject.assertThat(compilation)
          .hadErrorContaining("is not a witness of one type parameter")
          .inFile(BOX);
    }

    @Test
    @DisplayName(
        "an inherited @PathVia method naming a class the classpath lacks is bridged, and javac"
            + " reports the class")
    void anInheritedMethodNamingAMissingClassIsBridged() throws IOException {
      Compilation lib =
          javac()
              .compile(
                  source("dep.Missing", "package dep;\n\npublic final class Missing {}\n"),
                  source(
                      "lib.UserApi",
                      """
                      package lib;

                      import java.util.Optional;
                      import org.higherkindedj.hkt.effect.annotation.PathVia;

                      public interface UserApi {
                        @PathVia
                        Optional<dep.Missing> findMissing(Long id);
                      }
                      """));
      Path classes =
          GeneratorTestHelper.classDirectoryWithout(lib, tmp.resolve("lib"), "dep.Missing");
      Compilation compilation =
          javac()
              .withClasspath(GeneratorTestHelper.classpathWith(classes))
              .withProcessors(GeneratorTestHelper.registeredProcessors().toList())
              .compile(api("lib.UserApi"));

      // The bridge names it as the class file does, so javac reports it there, not nothing.
      CompilationSubject.assertThat(compilation).failed();
      assertThat(compilation.errors())
          .anySatisfy(
              error -> {
                assertThat(error.getSource().getName()).endsWith("/app/ApiPaths.java");
                assertThat(error.getMessage(null)).contains("package dep does not exist");
              });
    }
  }

  @Nested
  @DisplayName("Effect annotation values")
  class EffectValues {

    @Test
    @DisplayName(
        "a @PathSource witness or error type, a @Handles algebra or a @ComposeEffects algebra that a"
            + " class file names and the classpath lacks generates and reports nothing")
    void aClassTheClasspathLacksGeneratesAndReportsNothing() throws IOException {
      // A class literal a class file names reaches the processors as an error type, where a source
      // reference leaves javac's mark, and no later round resolves it. Each processor waits for it
      // all the same, as a round may bring it (see EffectTypesWritten), and none here does.
      Compilation clean =
          javac()
              .withProcessors(GeneratorTestHelper.registeredProcessors().toList())
              .compile(
                  JavaFileObjects.forSourceString(
                      "com.example.BoxKind",
                      """
                      package com.example;

                      import org.higherkindedj.hkt.Kind;
                      import org.higherkindedj.hkt.TypeArity;
                      import org.higherkindedj.hkt.WitnessArity;

                      public interface BoxKind<A> extends Kind<BoxKind.Witness, A> {
                        final class Witness implements WitnessArity<TypeArity.Unary> {}
                      }
                      """),
                  JavaFileObjects.forSourceString(
                      "com.example.Box",
                      """
                      package com.example;

                      import org.higherkindedj.hkt.effect.annotation.PathSource;

                      @PathSource(witness = BoxKind.Witness.class)
                      public interface Box<A> {}
                      """),
                  JavaFileObjects.forSourceString(
                      "com.example.Failure",
                      """
                      package com.example;

                      public record Failure(String reason) {}
                      """),
                  JavaFileObjects.forSourceString(
                      "com.example.Recovering",
                      """
                      package com.example;

                      import org.higherkindedj.hkt.effect.annotation.PathSource;

                      @PathSource(
                          witness = ApiResultKind.Witness.class,
                          errorType = Failure.class,
                          capability = PathSource.Capability.RECOVERABLE)
                      public interface Recovering<A> {}
                      """),
                  JavaFileObjects.forSourceString(
                      "com.example.ApiResultKind",
                      """
                      package com.example;

                      import org.higherkindedj.hkt.Kind;
                      import org.higherkindedj.hkt.TypeArity;
                      import org.higherkindedj.hkt.WitnessArity;

                      public interface ApiResultKind<A> extends Kind<ApiResultKind.Witness, A> {
                        final class Witness implements WitnessArity<TypeArity.Unary> {}
                      }
                      """),
                  JavaFileObjects.forSourceString(
                      "com.example.GoneOp",
                      """
                      package com.example;

                      import java.util.function.Function;
                      import org.higherkindedj.hkt.Unit;
                      import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;

                      @EffectAlgebra
                      public sealed interface GoneOp<A> permits GoneOp.Only {
                        <B> GoneOp<B> mapK(Function<? super A, ? extends B> f);

                        record Only<A>(String text, Function<Unit, A> k) implements GoneOp<A> {
                          @Override
                          public <B> GoneOp<B> mapK(Function<? super A, ? extends B> f) {
                            return new Only<>(text, k.andThen(f));
                          }
                        }
                      }
                      """),
                  JavaFileObjects.forSourceString(
                      "com.example.KeptOp",
                      """
                      package com.example;

                      import java.util.function.Function;
                      import org.higherkindedj.hkt.Unit;
                      import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;

                      @EffectAlgebra
                      public sealed interface KeptOp<A> permits KeptOp.Only {
                        <B> KeptOp<B> mapK(Function<? super A, ? extends B> f);

                        record Only<A>(String text, Function<Unit, A> k) implements KeptOp<A> {
                          @Override
                          public <B> KeptOp<B> mapK(Function<? super A, ? extends B> f) {
                            return new Only<>(text, k.andThen(f));
                          }
                        }
                      }
                      """),
                  JavaFileObjects.forSourceString(
                      "com.example.AppEffects",
                      """
                      package com.example;

                      import org.higherkindedj.hkt.effect.annotation.ComposeEffects;

                      @ComposeEffects
                      public record AppEffects(Class<GoneOp<?>> gone, Class<KeptOp<?>> kept) {}
                      """),
                  JavaFileObjects.forSourceString(
                      "com.example.LaterOp",
                      """
                      package com.example;

                      public sealed interface LaterOp<A> permits LaterOp.Only {
                        record Only<A>(String text) implements LaterOp<A> {}
                      }
                      """),
                  JavaFileObjects.forSourceString(
                      "com.example.LaterInterpreter",
                      """
                      package com.example;

                      import org.higherkindedj.hkt.effect.annotation.Handles;

                      @Handles(LaterOp.class)
                      public final class LaterInterpreter {
                        public void handleOnly(LaterOp.Only<?> op) {}
                      }
                      """));
      CompilationSubject.assertThat(clean).succeeded();
      CompilationSubject.assertThat(clean).generatedSourceFile("com.example.BoxPath");
      CompilationSubject.assertThat(clean).generatedSourceFile("com.example.RecoveringPath");
      CompilationSubject.assertThat(clean).generatedSourceFile("com.example.AppEffectsSupport");

      // The clean build's class files, less those of a witness, an error type, two algebras and the
      // Paths.
      Path classes =
          GeneratorTestHelper.classDirectoryWithout(
              clean,
              tmp.resolve("classes"),
              "com.example.BoxKind",
              "com.example.BoxKind$Witness",
              "com.example.Failure",
              "com.example.GoneOp",
              "com.example.GoneOp$Only",
              "com.example.LaterOp",
              "com.example.LaterOp$Only",
              "com.example.BoxPath",
              "com.example.RecoveringPath");
      Run byName =
          Reprocessing.byName(
              tmp.resolve("by-name"),
              classes,
              List.of(
                  "com.example.Box",
                  "com.example.Recovering",
                  "com.example.LaterInterpreter",
                  "com.example.AppEffects"),
              GeneratorTestHelper.registeredProcessors().toList());

      assertThat(byName.succeeded()).isTrue();
      assertThat(byName.generated()).isEmpty();
      assertThat(byName.diagnostics()).isEmpty();
    }
  }

  @Nested
  @DisplayName("Effect types a processor writes")
  class EffectTypesWritten {

    /** One operation, as a plain sealed interface and as an effect algebra. */
    private static final String LATER_OP =
        """
        package com.example;

        public sealed interface LaterOp<A> permits LaterOp.Only {
          record Only<A>(String text) implements LaterOp<A> {}
        }
        """;

    /** The same, gaining a second operation. */
    private static final String LATER_OP_EXTENDED =
        """
        package com.example;

        public sealed interface LaterOp<A> permits LaterOp.Only, LaterOp.Extra {
          record Only<A>(String text) implements LaterOp<A> {}

          record Extra<A>(String text) implements LaterOp<A> {}
        }
        """;

    private static final String LATER_ALGEBRA =
        """
        package com.example;

        import java.util.function.Function;
        import org.higherkindedj.hkt.Unit;
        import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;

        @EffectAlgebra
        public sealed interface LaterOp<A> permits LaterOp.Only {
          <B> LaterOp<B> mapK(Function<? super A, ? extends B> f);

          record Only<A>(String text, Function<Unit, A> k) implements LaterOp<A> {
            @Override
            public <B> LaterOp<B> mapK(Function<? super A, ? extends B> f) {
              return new Only<>(text, k.andThen(f));
            }
          }
        }
        """;

    private static final JavaFileObject CONSOLE =
        JavaFileObjects.forSourceString(
            "com.example.Console",
            """
            package com.example;

            import org.higherkindedj.hkt.effect.annotation.PathSource;

            @PathSource(witness = ConsoleOpKind.Witness.class)
            public interface Console<A> {}
            """);

    private static final JavaFileObject LATER_INTERPRETER =
        JavaFileObjects.forSourceString(
            "com.example.LaterInterpreter",
            """
            package com.example;

            import org.higherkindedj.hkt.effect.annotation.Handles;

            @Handles(LaterOp.class)
            public final class LaterInterpreter {
              public void handleOnly(LaterOp.Only<?> op) {}
            }
            """);

    private static final JavaFileObject APP_EFFECTS =
        JavaFileObjects.forSourceString(
            "com.example.AppEffects",
            """
            package com.example;

            import org.higherkindedj.hkt.effect.annotation.ComposeEffects;

            @ComposeEffects
            public record AppEffects(Class<LaterOp<?>> later, Class<ConsoleOp<?>> console) {}
            """);

    /** A type-use annotation, for another processor to write. */
    private static final String TAG =
        """
        package com.example.gen;

        import java.lang.annotation.ElementType;
        import java.lang.annotation.Target;

        @Target(ElementType.TYPE_USE)
        public @interface Tag {}
        """;

    /** The effect algebra ConsoleOp, carrying {@code annotation} beside its own. */
    private static JavaFileObject consoleOp(String annotation) {
      return JavaFileObjects.forSourceString(
          "com.example.ConsoleOp",
          """
          package com.example;

          import java.util.function.Function;
          import org.higherkindedj.hkt.Unit;
          import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;
          import org.higherkindedj.hkt.effect.annotation.PathSource;

          @EffectAlgebra
          %s
          public sealed interface ConsoleOp<A> permits ConsoleOp.Only {
            <B> ConsoleOp<B> mapK(Function<? super A, ? extends B> f);

            record Only<A>(String text, Function<Unit, A> k) implements ConsoleOp<A> {
              @Override
              public <B> ConsoleOp<B> mapK(Function<? super A, ? extends B> f) {
                return new Only<>(text, k.andThen(f));
              }
            }
          }
          """
              .formatted(annotation));
    }

    private static Supplier<List<Processor>> writingLaterOp(String... builds) {
      return writing("com.example.LaterOp", builds);
    }

    /** A source in {@code com.example}, declaring {@code body} after the effect imports. */
    private static JavaFileObject example(String simpleName, String body) {
      return JavaFileObjects.forSourceString(
          "com.example." + simpleName,
          """
          package com.example;

          import java.util.Optional;
          import java.util.function.Function;
          import org.higherkindedj.hkt.Kind;
          import org.higherkindedj.hkt.Unit;
          import org.higherkindedj.hkt.effect.annotation.ComposeEffects;
          import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;
          import org.higherkindedj.hkt.effect.annotation.GeneratePathBridge;
          import org.higherkindedj.hkt.effect.annotation.Handles;
          import org.higherkindedj.hkt.effect.annotation.PathSource;
          import org.higherkindedj.hkt.effect.annotation.PathVia;

          """
              + body);
    }

    static Stream<Arguments> pathSources() {
      JavaFileObject annotated = consoleOp("@PathSource(witness = ConsoleOpKind.Witness.class)");
      return Stream.of(
          arguments(
              "on the algebra itself",
              List.of(annotated),
              List.of(),
              List.of("com/example/ConsoleOpPath.java")),
          arguments(
              "on a separate type",
              List.of(consoleOp(""), CONSOLE),
              List.of(),
              List.of("com/example/ConsolePath.java")),
          arguments(
              "on a separate type compiled from source beside it",
              List.of(annotated, CONSOLE),
              List.of(CONSOLE),
              List.of("com/example/ConsoleOpPath.java", "com/example/ConsolePath.java")));
    }

    @ParameterizedTest(name = "@PathSource {0}")
    @MethodSource("pathSources")
    @DisplayName(
        "a @PathSource over the witness @EffectAlgebra writes generates and reports what a clean"
            + " build does")
    void aPathSourceOverAWrittenWitness(
        String shape,
        List<JavaFileObject> sources,
        List<JavaFileObject> recompiled,
        List<String> paths)
        throws IOException {
      // The class file names the witness, missing until @EffectAlgebra writes it, so javac answers
      // every processor from its failed lookup there for the rest of the build.
      Run fromSource = Reprocessing.fromSource(tmp.resolve("source"), sources, List.of());
      Run fromClassFiles =
          Reprocessing.fromClassNames(
              tmp.resolve("class-files"), sources, recompiled, List.of(), List::of);

      assertThat(fromSource.generated()).containsKeys(paths.toArray(String[]::new));
      assertThat(fromSource.diagnostics())
          .hasSize(paths.size())
          .allSatisfy(note -> assertThat(note).startsWith("NOTE: @PathSource: '"));
      assertThat(fromClassFiles).isEqualTo(fromSource);
    }

    @Test
    @DisplayName(
        "a @Handles over an algebra another processor writes reports a missing handler as a clean"
            + " build does")
    void aHandlesOverAWrittenAlgebra() throws IOException {
      List<JavaFileObject> sources = List.of(LATER_INTERPRETER);
      Run fromSource =
          Reprocessing.fromSource(
              tmp.resolve("source"), sources, List.of(), writingLaterOp(LATER_OP_EXTENDED));
      // The other processor's output gains an operation between the two builds.
      Run fromClassFiles =
          Reprocessing.fromClassNames(
              tmp.resolve("class-files"),
              sources,
              List.of(),
              writingLaterOp(LATER_OP, LATER_OP_EXTENDED));

      assertThat(fromSource.diagnostics())
          .containsExactly(
              "ERROR: No handler for operation: Extra. Expected method:"
                  + " handleExtra(LaterOp.Extra)");
      assertThat(fromClassFiles).isEqualTo(fromSource);
    }

    @Test
    @DisplayName(
        "a @ComposeEffects naming a type another processor writes, not an algebra, is refused as a"
            + " clean build refuses it")
    void aCompositionOverAWrittenNonAlgebra() throws IOException {
      List<JavaFileObject> sources = List.of(consoleOp(""), APP_EFFECTS);
      Run fromSource =
          Reprocessing.fromSource(
              tmp.resolve("source"), sources, List.of(), writingLaterOp(LATER_OP));
      // The other processor's output stops being an algebra between the two builds.
      Run fromClassFiles =
          Reprocessing.fromClassNames(
              tmp.resolve("class-files"),
              sources,
              List.of(),
              writingLaterOp(LATER_ALGEBRA, LATER_OP));

      assertThat(fromSource.diagnostics())
          .containsExactly(
              "ERROR: @ComposeEffects field 'later' names com.example.LaterOp, which is not"
                  + " annotated @EffectAlgebra. Composition derives the witness and Ops from that"
                  + " annotation.");
      assertThat(fromClassFiles).isEqualTo(fromSource);
    }

    /** An algebra whose one operation, {@code Print}, another processor writes. */
    private static final JavaFileObject PRINT_OP =
        example(
            "PrintOp",
            """
            @EffectAlgebra
            public sealed interface PrintOp<A> permits Print {
              <B> PrintOp<B> mapK(Function<? super A, ? extends B> f);
            }
            """);

    /** Composes {@link #PRINT_OP} with ConsoleOp. */
    private static final JavaFileObject PRINT_EFFECTS =
        example(
            "AppEffects",
            """
            @ComposeEffects
            public record AppEffects(Class<PrintOp<?>> print, Class<ConsoleOp<?>> console) {}
            """);

    /** The operation {@link #PRINT_OP} permits, for another processor to write. */
    private static final String PRINT =
        """
        package com.example;

        import java.util.function.Function;
        import org.higherkindedj.hkt.Unit;

        public record Print<A>(String text, Function<Unit, A> k) implements PrintOp<A> {
          @Override
          public <B> PrintOp<B> mapK(Function<? super A, ? extends B> f) {
            return new Print<>(text, k.andThen(f));
          }
        }
        """;

    static Stream<Arguments> recompiledBesideAHiddenPermit() {
      return Stream.of(
          arguments("the algebra", PRINT_OP), arguments("the composition", PRINT_EFFECTS));
    }

    @ParameterizedTest(name = "recompiling {0}")
    @MethodSource("recompiledBesideAHiddenPermit")
    @DisplayName(
        "an algebra permitting an operation another processor writes, which a class file names, is"
            + " refused with why, as is a composition naming it, where the clean build generates both")
    void aWrittenPermitAClassFileNamesIsRefused(String shape, JavaFileObject recompiled)
        throws IOException {
      // PrintHandler's class file names Print, as PrintOp's does where it is handed over by name,
      // so javac hides Print from the processors.
      List<JavaFileObject> sources =
          List.of(
              PRINT_OP,
              consoleOp(""),
              PRINT_EFFECTS,
              example(
                  "PrintHandler",
                  """
                  @Handles(PrintOp.class)
                  public final class PrintHandler {
                    public void handlePrint(Print<?> op) {}
                  }
                  """));
      Run fromSource =
          Reprocessing.fromSource(
              tmp.resolve("source"), sources, List.of(), writing("com.example.Print", PRINT));
      Run fromClassFiles =
          Reprocessing.fromClassNames(
              tmp.resolve("class-files"),
              sources,
              List.of(recompiled),
              List.of(),
              writing("com.example.Print", PRINT, PRINT));

      assertThat(fromSource.diagnostics()).isEmpty();
      assertThat(fromSource.generated())
          .containsKeys("com/example/PrintOpOps.java", "com/example/AppEffectsSupport.java");
      // Hidden, the operation shows neither its type parameter nor its supertypes, so whether it
      // carries the algebra's result type, as its factory and its case assume, cannot be checked.
      assertThat(fromClassFiles.diagnostics())
          .containsExactlyInAnyOrder(
              "ERROR: @ComposeEffects field 'print' names com.example.PrintOp, which @EffectAlgebra"
                  + " rejects because javac shows annotation processors none of the type"
                  + " parameters or supertypes of its operation 'com.example.Print' in this"
                  + " compilation, so its Kind and Ops are not generated.",
              "ERROR: @EffectAlgebra: the support classes of 'com.example.PrintOp' cannot be"
                  + " generated in this compilation. javac shows annotation processors none of the"
                  + " type parameters or supertypes of its operation 'com.example.Print'. A class"
                  + " file this compilation read, such as one Gradle did not recompile, names it,"
                  + " and another processor writes it. javac looked the name up as the file was"
                  + " written, found nothing, and keeps that answer for every processor until the"
                  + " compilation ends. Build from clean, which compiles every type from source;"
                  + " each incremental build after a change refuses the algebra again. To build"
                  + " incrementally, declare 'Print' in source rather than have a processor write"
                  + " it.");
      assertThat(fromClassFiles.generated())
          .doesNotContainKeys("com/example/PrintOpOps.java", "com/example/AppEffectsSupport.java");
    }

    @Test
    @DisplayName(
        "an algebra handed over by name that permits an operation the classpath lacks, which no"
            + " round brings, generates and reports nothing, as a class literal a class file names")
    void aPermitNoRoundBringsIsWaitedForSilently() throws IOException {
      // The algebra waits for it, as for one another processor writes, and no source names it for
      // javac to report.
      Compilation clean =
          javac()
              .compile(
                  example(
                      "PartOp",
                      """
                      @EffectAlgebra
                      public sealed interface PartOp<A> permits PartOp.Only, Gone {
                        record Only<A>(String text) implements PartOp<A> {}
                      }
                      """),
                  example("Gone", "public record Gone<A>(String text) implements PartOp<A> {}\n"));
      CompilationSubject.assertThat(clean).succeededWithoutWarnings();
      Path classes =
          GeneratorTestHelper.classDirectoryWithout(
              clean, tmp.resolve("classes"), "com.example.Gone");
      Run byName =
          Reprocessing.byName(
              tmp.resolve("by-name"),
              classes,
              List.of("com.example.PartOp"),
              GeneratorTestHelper.registeredProcessors().toList());

      assertThat(byName.succeeded()).isTrue();
      assertThat(byName.generated()).isEmpty();
      assertThat(byName.diagnostics()).isEmpty();
    }

    @Test
    @DisplayName(
        "an algebra another processor writes, which a class file names, is refused with why, where"
            + " the clean build generates it")
    void aWrittenAlgebraAClassFileNamesIsRefused() throws IOException {
      List<JavaFileObject> sources = List.of(consoleOp(""), APP_EFFECTS);
      Run fromSource =
          Reprocessing.fromSource(
              tmp.resolve("source"), sources, List.of(), writingLaterOp(LATER_ALGEBRA));
      Run fromClassFiles =
          Reprocessing.fromClassNames(
              tmp.resolve("class-files"),
              sources,
              List.of(),
              writingLaterOp(LATER_ALGEBRA, LATER_ALGEBRA));

      assertThat(fromSource.diagnostics()).isEmpty();
      assertThat(fromSource.generated())
          .containsKeys("com/example/AppEffectsSupport.java", "com/example/LaterOpFunctor.java");
      // Hidden, the algebra shows neither its type parameter nor its mapK, and a Functor guessed
      // without them could map by a cast where it should call mapK.
      assertThat(fromClassFiles.diagnostics())
          .containsExactly(
              "ERROR: @ComposeEffects field 'later' names com.example.LaterOp, which @EffectAlgebra"
                  + " rejects because javac shows annotation processors none of its type"
                  + " parameters or methods in this compilation, so its Kind and Ops are not"
                  + " generated.",
              "ERROR: @EffectAlgebra: the support classes of 'com.example.LaterOp' cannot be"
                  + " generated in this compilation. javac shows annotation processors none of its"
                  + " type parameters or methods. A class file this compilation read, such as one"
                  + " Gradle did not recompile, names it, and another processor writes it. javac"
                  + " looked the name up as the file was written, found nothing, and keeps that"
                  + " answer for every processor until the compilation ends. Build from clean,"
                  + " which compiles every type from source; each incremental build after a change"
                  + " refuses it again. To build incrementally, declare 'LaterOp' in source rather"
                  + " than have a processor write it.");
      assertThat(fromClassFiles.generated())
          .doesNotContainKeys(
              "com/example/LaterOpFunctor.java", "com/example/AppEffectsSupport.java");
    }

    @Test
    @DisplayName(
        "a @PathSource over an error type another processor writes generates what a clean build"
            + " does")
    void aPathSourceOverAWrittenErrorType() throws IOException {
      List<JavaFileObject> sources =
          List.of(
              JavaFileObjects.forSourceString(
                  "com.example.BoxKind",
                  """
                  package com.example;

                  import org.higherkindedj.hkt.Kind;
                  import org.higherkindedj.hkt.TypeArity;
                  import org.higherkindedj.hkt.WitnessArity;

                  public interface BoxKind<A> extends Kind<BoxKind.Witness, A> {
                    final class Witness implements WitnessArity<TypeArity.Unary> {}
                  }
                  """),
              JavaFileObjects.forSourceString(
                  "com.example.Box",
                  """
                  package com.example;

                  import org.higherkindedj.hkt.effect.annotation.PathSource;

                  @PathSource(
                      witness = BoxKind.Witness.class,
                      errorType = Failure.class,
                      capability = PathSource.Capability.RECOVERABLE)
                  public interface Box<A> {}
                  """));
      String failure =
          """
          package com.example;

          public record Failure(String reason) {}
          """;
      Run fromSource =
          Reprocessing.fromSource(
              tmp.resolve("source"), sources, List.of(), writing("com.example.Failure", failure));
      Run fromClassFiles =
          Reprocessing.fromClassNames(
              tmp.resolve("class-files"),
              sources,
              List.of(),
              writing("com.example.Failure", failure, failure));

      assertThat(fromSource.diagnostics()).isEmpty();
      assertThat(fromSource.generated())
          .hasEntrySatisfying(
              "com/example/BoxPath.java", path -> assertThat(path).contains("recoverWith("));
      assertThat(fromClassFiles).isEqualTo(fromSource);
    }

    @Test
    @DisplayName(
        "a bridged interface extending a type another processor writes, which a class file names,"
            + " is refused with why, where the clean build bridges that type's methods")
    void aBridgeOverAWrittenSupertypeIsRefused() throws IOException {
      List<JavaFileObject> sources =
          List.of(
              example(
                  "UserService",
                  """
                  @GeneratePathBridge
                  public interface UserService extends Lookups {
                    @PathVia
                    Optional<String> findByName(String name);
                  }
                  """));
      String lookups =
          """
          package com.example;

          import java.util.Optional;
          import org.higherkindedj.hkt.effect.annotation.PathVia;

          public interface Lookups {
            @PathVia
            Optional<String> findById(Long id);
          }
          """;
      Run fromSource =
          Reprocessing.fromSource(
              tmp.resolve("source"), sources, List.of(), writing("com.example.Lookups", lookups));
      Run fromClassFiles =
          Reprocessing.fromClassNames(
              tmp.resolve("class-files"),
              sources,
              List.of(),
              writing("com.example.Lookups", lookups, lookups));

      assertThat(fromSource.diagnostics()).isEmpty();
      assertThat(fromSource.generated())
          .hasEntrySatisfying(
              "com/example/UserServicePaths.java",
              bridge -> assertThat(bridge).contains("findById(", "findByName("));
      // Hidden, Lookups shows no methods, and a bridge written without them would compile, short
      // of what the clean build bridges.
      assertThat(fromClassFiles.diagnostics())
          .containsExactly(
              "ERROR: @GeneratePathBridge: the bridge for 'com.example.UserService' cannot be"
                  + " generated in this compilation. javac shows annotation processors none of the"
                  + " methods of its supertype 'com.example.Lookups'. A class file this"
                  + " compilation read, such as one Gradle did not recompile, names it, and another"
                  + " processor writes it. javac looked the name up as the file was written, found"
                  + " nothing, and keeps that answer for every processor until the compilation"
                  + " ends. Build from clean, which compiles every type from source; each"
                  + " incremental build after a change refuses the bridge again. To build"
                  + " incrementally, declare 'Lookups' in source rather than have a processor"
                  + " write it.");
      assertThat(fromClassFiles.generated()).doesNotContainKey("com/example/UserServicePaths.java");
    }

    static Stream<Arguments> writtenTypesNamedInFull() {
      return Stream.of(
          arguments(
              "a bridged signature, with a targetPackage",
              "com.example.UserDto",
              """
              package com.example;

              public record UserDto(String name) {}
              """,
              List.of(
                  example(
                      "UserService",
                      """
                      @GeneratePathBridge(targetPackage = "com.example.paths")
                      public interface UserService {
                        @PathVia
                        Optional<UserDto> findById(Long id);
                      }
                      """)),
              "com/example/paths/UserServicePaths.java"),
          arguments(
              "an operation's component, from another package",
              "com.example.gen.Msg",
              """
              package com.example.gen;

              public record Msg(String text) {}
              """,
              List.of(
                  example(
                      "ConsoleOp",
                      """
                      @EffectAlgebra
                      public sealed interface ConsoleOp<A> permits ConsoleOp.Only {
                        <B> ConsoleOp<B> mapK(Function<? super A, ? extends B> f);

                        record Only<A>(com.example.gen.Msg msg, Function<Unit, A> k)
                            implements ConsoleOp<A> {
                          @Override
                          public <B> ConsoleOp<B> mapK(Function<? super A, ? extends B> f) {
                            return new Only<>(msg, k.andThen(f));
                          }
                        }
                      }
                      """)),
              "com/example/ConsoleOpOps.java"),
          arguments(
              "a supertype of a @PathSource witness",
              "com.example.UnaryWitness",
              """
              package com.example;

              import org.higherkindedj.hkt.TypeArity;
              import org.higherkindedj.hkt.WitnessArity;

              public interface UnaryWitness extends WitnessArity<TypeArity.Unary> {}
              """,
              List.of(
                  example(
                      "BoxKind",
                      """
                      public interface BoxKind<A> extends Kind<BoxKind.Witness, A> {
                        final class Witness implements UnaryWitness {}
                      }
                      """),
                  example(
                      "Box",
                      """
                      @PathSource(witness = BoxKind.Witness.class)
                      public interface Box<A> {}
                      """)),
              "com/example/BoxPath.java"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("writtenTypesNamedInFull")
    @DisplayName(
        "a type another processor writes, which a class file names, is named in full, and"
            + " generates what a clean build does")
    void aWrittenTypeAClassFileNamesGeneratesAsCleanBuildDoes(
        String shape,
        String qualifiedName,
        String text,
        List<JavaFileObject> sources,
        String generated)
        throws IOException {
      // -parameters, as a class file keeps no parameter names without it.
      List<String> options = List.of("-parameters");
      Run fromSource =
          Reprocessing.fromSource(
              tmp.resolve("source"), sources, options, writing(qualifiedName, text));
      Run fromClassFiles =
          Reprocessing.fromClassNames(
              tmp.resolve("class-files"),
              sources,
              List.of(),
              options,
              writing(qualifiedName, text, text));

      assertThat(fromSource.diagnostics()).isEmpty();
      assertThat(fromSource.generated()).containsKey(generated);
      assertThat(fromClassFiles).isEqualTo(fromSource);
    }

    @Test
    @DisplayName(
        "a bridged interface recompiled from source, naming a type another class file hides, waits"
            + " for the round that brings it, then generates what a clean build does")
    void aRecompiledBridgeNamingAHiddenType() throws IOException {
      // OtherService's class file names UserDto, so javac hides it; UserService, recompiled, names
      // it too, and waits only until a round has brought it.
      JavaFileObject userService =
          example(
              "UserService",
              """
              @GeneratePathBridge
              public interface UserService {
                @PathVia
                Optional<UserDto> findById(Long id);
              }
              """);
      List<JavaFileObject> sources =
          List.of(
              userService,
              example(
                  "OtherService",
                  """
                  @GeneratePathBridge
                  public interface OtherService {
                    @PathVia
                    Optional<UserDto> findOther(Long id);
                  }
                  """));
      String userDto =
          """
          package com.example;

          public record UserDto(String name) {}
          """;
      List<String> options = List.of("-parameters");
      Run fromSource =
          Reprocessing.fromSource(
              tmp.resolve("source"), sources, options, writing("com.example.UserDto", userDto));
      Run fromClassFiles =
          Reprocessing.fromClassNames(
              tmp.resolve("class-files"),
              sources,
              List.of(userService),
              options,
              writing("com.example.UserDto", userDto, userDto));

      assertThat(fromSource.diagnostics()).isEmpty();
      assertThat(fromSource.generated())
          .containsKeys("com/example/UserServicePaths.java", "com/example/OtherServicePaths.java");
      assertThat(fromClassFiles).isEqualTo(fromSource);
    }

    static Stream<Arguments> writtenAnnotations() {
      return Stream.of(
          arguments(
              "a bridged signature",
              example(
                  "UserService",
                  """
                  @GeneratePathBridge
                  public interface UserService {
                    @PathVia
                    Optional<@com.example.gen.Tag String> findById(Long id);
                  }
                  """),
              "com/example/UserServicePaths.java",
              "OptionalPath<@Tag String>"),
          arguments(
              "an operation's component",
              example(
                  "ConsoleOp",
                  """
                  @EffectAlgebra
                  public sealed interface ConsoleOp<A> permits ConsoleOp.Only {
                    <B> ConsoleOp<B> mapK(Function<? super A, ? extends B> f);

                    record Only<A>(@com.example.gen.Tag String text, Function<Unit, A> k)
                        implements ConsoleOp<A> {
                      @Override
                      public <B> ConsoleOp<B> mapK(Function<? super A, ? extends B> f) {
                        return new Only<>(text, k.andThen(f));
                      }
                    }
                  }
                  """),
              "com/example/ConsoleOpOps.java",
              "@Tag String text"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("writtenAnnotations")
    @DisplayName(
        "a type-use annotation another processor writes, which a class file names, is left off, as"
            + " an optic leaves it off")
    void aWrittenAnnotationAClassFileNamesIsLeftOff(
        String shape, JavaFileObject source, String generated, String annotated)
        throws IOException {
      // javac never resolves Tag in the second build, so the generated code cannot write it, and
      // the next clean build writes it again.
      List<JavaFileObject> sources = List.of(source);
      List<String> options = List.of("-parameters");
      Run fromSource =
          Reprocessing.fromSource(
              tmp.resolve("source"), sources, options, writing("com.example.gen.Tag", TAG));
      Run fromClassFiles =
          Reprocessing.fromClassNames(
              tmp.resolve("class-files"),
              sources,
              List.of(),
              options,
              writing("com.example.gen.Tag", TAG, TAG));

      assertThat(fromSource.diagnostics()).isEmpty();
      assertThat(fromSource.generated())
          .hasEntrySatisfying(generated, file -> assertThat(file).contains(annotated));
      assertThat(fromClassFiles.succeeded()).isTrue();
      assertThat(fromClassFiles.diagnostics()).isEmpty();
      assertThat(fromClassFiles.generated())
          .hasEntrySatisfying(
              generated,
              file ->
                  assertThat(file).contains(annotated.replace("@Tag ", "")).doesNotContain("@Tag"));
    }

    @Test
    @DisplayName(
        "a misspelt @ComposeEffects algebra is left for javac to report, bare, nested in a type"
            + " the compilation declares, or named like a type of the unnamed package")
    void aMisspeltAlgebraIsLeftForJavac() throws IOException {
      // javac makes a name it cannot find in ConsoleOp an error type belonging to ConsoleOp, which
      // a round brought, and which it shows in full: nothing hides it, so it is waited for. A bare
      // name it cannot find belongs to no package, so the unnamed package's Unnamed, which the
      // other processor writes and a named package cannot see, does not hide it either.
      Run fromSource =
          Reprocessing.fromSource(
              tmp.resolve("source"),
              List.of(
                  consoleOp(""),
                  JavaFileObjects.forSourceString(
                      "com.example.AppEffects",
                      """
                      package com.example;

                      import org.higherkindedj.hkt.effect.annotation.ComposeEffects;

                      @ComposeEffects
                      public record AppEffects(
                          Class<ConsoleOpp<?>> bare,
                          Class<ConsoleOp.Typo<?>> nested,
                          Class<Unnamed<?>> unnamed) {}
                      """)),
              List.of(),
              writing("Unnamed", "public interface Unnamed<A> {}\n"));

      assertThat(fromSource.succeeded()).isFalse();
      assertThat(fromSource.diagnostics())
          .hasSize(3)
          .allSatisfy(error -> assertThat(error).startsWith("ERROR: cannot find symbol"));
    }
  }

  @Nested
  @DisplayName("HKJ-annotated types a processor writes, which a class file names")
  class AnnotatedTypesWritten {

    // A class file of the build after a change names each type below, which another processor
    // writes, so javac hides it from every processor once the first round has looked it up. It
    // keeps its name, kind, modifiers, annotations, permitted subtypes and record components, and
    // nothing else.

    /**
     * A source in {@code com.example} importing the HKJ annotations, then declaring {@code body}.
     */
    private static String written(String body) {
      return """
          package com.example;

          import java.util.function.Function;
          import org.higherkindedj.hkt.Unit;
          import org.higherkindedj.hkt.effect.annotation.*;
          import org.higherkindedj.optics.Lens;
          import org.higherkindedj.optics.annotations.*;

          """
          + body;
    }

    /** A source of this compilation in {@code com.example}, as {@link #written} writes it. */
    private static JavaFileObject declared(String simpleName, String body) {
      return source("com.example." + simpleName, written(body));
    }

    /** What another processor writes in its first round, as {@link #written} writes it. */
    private static Written first(String simpleName, String body) {
      return new Written(1, "com.example." + simpleName, written(body));
    }

    /**
     * A record handed over by name, whose class file names {@code type}: the class file a class the
     * processors generate for has as much reason to name it as any.
     */
    private static JavaFileObject holder(String annotation, String type) {
      return declared("Holder", annotation + "\npublic record Holder(" + type + " held) {}\n");
    }

    /** A {@code @ViaConstructor} lens over a {@code LaterLine<String>} that {@code order} takes. */
    private static Arguments rebuiltOverLaterLine(String shape, String attributes, String order) {
      return arguments(
          "an @ImportOptics @ViaConstructor lens over it, given type arguments, " + shape,
          List.of(first("LaterLine", "public record LaterLine<T>(T id) {}\n")),
          List.of(
              declared("Order", order),
              declared(
                  "OrderOpticsSpec",
                  """
                  @ImportOptics
                  public interface OrderOpticsSpec extends OpticsSpec<Order> {
                    @ViaConstructor%s
                    Lens<Order, LaterLine<String>> line();
                  }
                  """
                      .formatted(attributes))),
          "com/example/OrderOptics.java",
          "Lens<Order, LaterLine<String>> line()");
    }

    private static String algebra(String name) {
      return """
          @EffectAlgebra
          public sealed interface %1$s<A> permits %1$s.Print {
            <B> %1$s<B> mapK(Function<? super A, ? extends B> f);

            record Print<A>(String text, Function<Unit, A> k) implements %1$s<A> {
              @Override
              public <B> %1$s<B> mapK(Function<? super A, ? extends B> f) {
                return new Print<>(text, k.andThen(f));
              }
            }
          }
          """
          .formatted(name);
    }

    private static final JavaFileObject CONSOLE_OP = declared("ConsoleOp", algebra("ConsoleOp"));

    private static final JavaFileObject OTHER_OP = declared("OtherOp", algebra("OtherOp"));

    private static final String CONSOLE =
        """
        @PathSource(witness = ConsoleOpKind.Witness.class)
        public interface Console<A> {}
        """;

    private static final String CONTEXT_FREE_LINE =
        """
        @GenerateLenses
        public record LaterLine(String id) {}
        """;

    /** A type a spec below is over, whose class file names {@code LaterLine}. */
    private static final JavaFileObject HELD =
        declared(
            "Held",
            """
            public record Held(LaterLine line) {
              public Held withLine(LaterLine line) {
                return new Held(line);
              }
            }
            """);

    /** A mix-in with one lens, whose focus is {@code LaterLine}. */
    private static final String LINES =
        """
        public interface Lines<S> {
          @Wither("withLine")
          Lens<S, LaterLine> line();
        }
        """;

    private static final JavaFileObject HELD_SPEC =
        declared(
            "HeldOpticsSpec",
            """
            @ImportOptics
            public interface HeldOpticsSpec extends OpticsSpec<Held>, Lines<Held> {}
            """);

    static Stream<Arguments> generatedAsFromSource() {
      return Stream.of(
          arguments(
              "@GenerateLenses on a record",
              List.of(first("LaterLine", CONTEXT_FREE_LINE)),
              List.of(holder("@GenerateLenses", "LaterLine")),
              "com/example/LaterLineLenses.java",
              "Lens<LaterLine, String> id()"),
          arguments(
              "@GenerateFocus on a record",
              List.of(
                  first(
                      "LaterLine", CONTEXT_FREE_LINE.replace("@GenerateLenses", "@GenerateFocus"))),
              List.of(holder("@GenerateLenses", "LaterLine")),
              "com/example/LaterLineFocus.java",
              "FocusPath<LaterLine, String> id()"),
          arguments(
              "an @ImportOptics @Wither lens over it, given type arguments",
              List.of(first("LaterLine", "public record LaterLine<T>(T id) {}\n")),
              List.of(
                  declared(
                      "Order",
                      """
                      public class Order {
                        private LaterLine<String> line;
                        public Order withLine(LaterLine<String> line) { return this; }
                        public LaterLine<String> line() { return line; }
                      }
                      """),
                  declared(
                      "OrderOpticsSpec",
                      """
                      @ImportOptics
                      public interface OrderOpticsSpec extends OpticsSpec<Order> {
                        @Wither("withLine")
                        Lens<Order, LaterLine<String>> line();
                      }
                      """)),
              "com/example/OrderOptics.java",
              "Lens<Order, LaterLine<String>> line()"),
          arguments(
              "an @ImportOptics @ViaConstructor lens over it, given type arguments",
              List.of(first("LaterLine", "public record LaterLine<T>(T id) {}\n")),
              List.of(
                  declared(
                      "Order",
                      """
                      public class Order {
                        private LaterLine<String> line;
                        public Order(LaterLine<String> line) { this.line = line; }
                        public LaterLine<String> line() { return line; }
                      }
                      """),
                  declared(
                      "OrderOpticsSpec",
                      """
                      @ImportOptics
                      public interface OrderOpticsSpec extends OpticsSpec<Order> {
                        @ViaConstructor(parameterOrder = "line")
                        Lens<Order, LaterLine<String>> line();
                      }
                      """)),
              "com/example/OrderOptics.java",
              "Lens<Order, LaterLine<String>> line()"),
          arguments(
              "an @ImportOptics @ViaCopyAndSet lens over it, given type arguments",
              List.of(first("LaterLine", "public record LaterLine<T>(T id) {}\n")),
              List.of(
                  declared(
                      "Order",
                      """
                      public class Order {
                        private LaterLine<String> line;
                        public Order() {}
                        public Order(Order other) { this.line = other.line; }
                        public void setLine(LaterLine<String> line) { this.line = line; }
                        public LaterLine<String> line() { return line; }
                      }
                      """),
                  declared(
                      "OrderOpticsSpec",
                      """
                      @ImportOptics
                      public interface OrderOpticsSpec extends OpticsSpec<Order> {
                        @ViaCopyAndSet(setter = "setLine")
                        Lens<Order, LaterLine<String>> line();
                      }
                      """)),
              "com/example/OrderOptics.java",
              "Lens<Order, LaterLine<String>> line()"),
          arguments(
              "an @ImportOptics @ViaBuilder lens over it, given type arguments",
              List.of(first("LaterLine", "public record LaterLine<T>(T id) {}\n")),
              List.of(
                  declared(
                      "Order",
                      """
                      public class Order {
                        private LaterLine<String> line;
                        public Builder toBuilder() { return new Builder(); }
                        public static class Builder {
                          public Builder line(LaterLine<String> line) { return this; }
                          public Order build() { return new Order(); }
                        }
                        public LaterLine<String> line() { return line; }
                      }
                      """),
                  declared(
                      "OrderOpticsSpec",
                      """
                      @ImportOptics
                      public interface OrderOpticsSpec extends OpticsSpec<Order> {
                        @ViaBuilder
                        Lens<Order, LaterLine<String>> line();
                      }
                      """)),
              "com/example/OrderOptics.java",
              "Lens<Order, LaterLine<String>> line()"),
          arguments(
              "an @ImportOptics @MatchWhen prism over it, given type arguments",
              List.of(
                  first(
                      "LaterLine",
                      """
                      public record LaterLine<T>(T id) implements Order {
                        public boolean late() { return true; }
                        public LaterLine<String> asLate() { return new LaterLine<>("late"); }
                      }
                      """)),
              List.of(
                  declared(
                      "Order",
                      "public interface Order { boolean late(); LaterLine<String> asLate(); }\n"),
                  declared(
                      "OrderOpticsSpec",
                      """
                      @ImportOptics
                      public interface OrderOpticsSpec extends OpticsSpec<Order> {
                        @MatchWhen(predicate = "late", getter = "asLate")
                        org.higherkindedj.optics.Prism<Order, LaterLine<String>> late();
                      }
                      """)),
              "com/example/OrderOptics.java",
              "Prism<Order, LaterLine<String>> late()"),
          rebuiltOverLaterLine(
              "with no parameterOrder",
              "",
              """
              public record Order(LaterLine<String> line, int quantity) {}
              """),
          rebuiltOverLaterLine(
              "ahead of a variable-arity array passed whole",
              "(parameterOrder = {\"line\", \"quantities\"})",
              """
              public class Order {
                public Order(LaterLine<String> line, int... quantities) {}
                public LaterLine<String> line() { return null; }
                public int[] quantities() { return null; }
              }
              """),
          rebuiltOverLaterLine(
              "as an element of a variable-arity array",
              "(parameterOrder = {\"quantity\", \"line\"})",
              """
              public class Order {
                @SafeVarargs
                public Order(int quantity, LaterLine<String>... line) {}
                public LaterLine<String> line() { return null; }
                public int quantity() { return 0; }
              }
              """),
          rebuiltOverLaterLine(
              "through one of two constructors that take it",
              "(parameterOrder = {\"line\", \"code\"})",
              """
              public class Order {
                public Order(LaterLine<String> line, Object code) {}
                public Order(LaterLine<String> line, String code) {}
                public LaterLine<String> line() { return null; }
                public String code() { return null; }
              }
              """),
          rebuiltOverLaterLine(
              "through one of two variable-arity constructors that take it",
              "(parameterOrder = {\"line\", \"code\"})",
              """
              public class Order {
                public Order(LaterLine<String> line, Object... codes) {}
                public Order(LaterLine<String> line, String... codes) {}
                public LaterLine<String> line() { return null; }
                public String code() { return null; }
              }
              """),
          arguments(
              "@GenerateFocus on a record a navigator steps into",
              List.of(
                  first(
                      "LaterLine", CONTEXT_FREE_LINE.replace("@GenerateLenses", "@GenerateFocus"))),
              List.of(holder("@GenerateFocus", "LaterLine")),
              "com/example/HolderFocus.java",
              "HeldNavigator<Holder> held()"),
          arguments(
              "@GenerateFocus on a record a navigator steps into, which waits a round longer",
              List.of(
                  first(
                      "LaterLine",
                      """
                      @GenerateFocus
                      public record LaterLine(Later later) {}
                      """),
                  new Written(2, "com.example.Later", written("public record Later(int n) {}\n"))),
              List.of(holder("@GenerateFocus", "LaterLine")),
              "com/example/HolderFocus.java",
              "HeldNavigator<Holder> held()"),
          arguments(
              "@GenerateFocus on a record nested in it, which a record a later round writes"
                  + " names",
              // Nothing looks the nested record up before javac enters it, so javac shows it whole,
              // but its annotation scan still passes over it inside the outer type it hides.
              List.of(
                  first(
                      "Outer",
                      """
                      public final class Outer {
                        @GenerateFocus
                        public record Inner(String id) {}
                      }
                      """),
                  new Written(
                      2,
                      "com.example.Pair",
                      written("@GenerateFocus\npublic record Pair(Outer.Inner x) {}\n"))),
              List.of(holder("@GenerateLenses", "Outer")),
              "com/example/InnerFocus.java",
              "FocusPath<Outer.Inner, String> id()"),
          arguments(
              "@GenerateFocus on a record nested in it, which a record a later round writes names,"
                  + " and which waits a round longer",
              // Shown whole, the nested record is still found by name in no later round, so it
              // waits as itself.
              List.of(
                  first(
                      "Outer",
                      """
                      public final class Outer {
                        @GenerateFocus
                        public record Inner(Later later) {}
                      }
                      """),
                  new Written(
                      2,
                      "com.example.Pair",
                      written("@GenerateFocus\npublic record Pair(Outer.Inner x) {}\n")),
                  new Written(3, "com.example.Later", written("public record Later(int n) {}\n"))),
              List.of(holder("@GenerateLenses", "Outer")),
              "com/example/InnerFocus.java",
              "FocusPath<Outer.Inner, Later> later()"),
          arguments(
              "@GenerateLenses on a record nested in it, which only another nested record names",
              List.of(
                  first(
                      "Outer",
                      """
                      public final class Outer {
                        @GenerateLenses
                        public record Inner(Deeper deeper) {}

                        @GenerateLenses
                        public record Deeper(String id) {}
                      }
                      """)),
              List.of(holder("@GenerateLenses", "Outer.Inner")),
              "com/example/DeeperLenses.java",
              "Lens<Outer.Deeper, String> id()"),
          arguments(
              "@GenerateFocus on a record a Focus record a later round generates steps into",
              // LaterLineFocus is written a round before PairFocus, and names LaterLine as javac
              // hides it, so the navigator restates LaterLine from its components.
              List.of(
                  first(
                      "LaterLine", CONTEXT_FREE_LINE.replace("@GenerateLenses", "@GenerateFocus")),
                  new Written(2, "com.example.Later", written("public record Later(int n) {}\n"))),
              List.of(
                  holder("@GenerateLenses", "LaterLine"),
                  declared(
                      "Pair", "@GenerateFocus\npublic record Pair(LaterLine x, Later l) {}\n")),
              "com/example/PairFocus.java",
              "XNavigator<Pair> x()"),
          arguments(
              "@GenerateFocus on a record nested in it, which only a record carrying another"
                  + " annotation names",
              List.of(
                  first(
                      "Outer",
                      """
                      public final class Outer {
                        @GenerateLenses
                        public record Mid(Inner inner) {}

                        @GenerateFocus
                        public record Inner(String id) {}
                      }
                      """)),
              List.of(holder("@GenerateFocus\n@GenerateLenses", "Outer.Mid")),
              "com/example/InnerFocus.java",
              "FocusPath<Outer.Inner, String> id()"),
          arguments(
              "@GenerateLenses on a record nested in it, which a record waiting a round longer"
                  + " names",
              List.of(
                  first(
                      "Outer",
                      """
                      public final class Outer {
                        @GenerateLenses
                        public record Inner(String id) {}
                      }
                      """),
                  new Written(2, "com.example.Later", written("public record Later(int n) {}\n"))),
              List.of(
                  declared(
                      "Holder",
                      "@GenerateLenses\npublic record Holder(Outer.Inner held, Later later) {}\n")),
              "com/example/InnerLenses.java",
              "Lens<Outer.Inner, String> id()"),
          arguments(
              "@GenerateFocus on a record a navigator steps into through a record an earlier round"
                  + " generated",
              // PairFocus is written a round before TopFocus and names LaterLine as javac hides it,
              // so TopFocus's navigator restates Pair from its components.
              List.of(
                  first(
                      "LaterLine", CONTEXT_FREE_LINE.replace("@GenerateLenses", "@GenerateFocus")),
                  new Written(2, "com.example.Later", written("public record Later(int n) {}\n"))),
              List.of(
                  holder("@GenerateLenses", "LaterLine"),
                  declared(
                      "Pair", "@GenerateFocus\npublic record Pair(LaterLine x, String name) {}\n"),
                  declared("Top", "@GenerateFocus\npublic record Top(Pair p, Later l) {}\n")),
              "com/example/TopFocus.java",
              "PNavigator<Top> p()"),
          arguments(
              "@GenerateFocus on a record whose navigator steps into a record that waits, met first"
                  + " through another record",
              // APair reaches S through LaterLine before the round looks at S itself, and S still
              // waits for Later, so LaterLine waits with it, as from source.
              List.of(
                  first(
                      "LaterLine",
                      """
                      @GenerateFocus
                      public record LaterLine(S s) {}
                      """),
                  new Written(2, "com.example.Later", written("public record Later(int n) {}\n"))),
              List.of(
                  declared("APair", "@GenerateFocus\npublic record APair(LaterLine x) {}\n"),
                  declared("S", "@GenerateFocus\npublic record S(Later later) {}\n"),
                  declared(
                      "Pair", "@GenerateFocus\npublic record Pair(LaterLine x, Later l) {}\n")),
              "com/example/LaterLineFocus.java",
              "SNavigator<LaterLine> s()"),
          arguments(
              "@GenerateFocus on a record nested in it, which a record naming itself leads to",
              List.of(
                  first(
                      "Outer",
                      """
                      public final class Outer {
                        @GenerateLenses
                        public record Node(String id, java.util.List<Node> kids, Leaf leaf) {}

                        @GenerateFocus
                        public record Leaf(String id) {}
                      }
                      """)),
              List.of(holder("@GenerateFocus\n@GenerateLenses", "Outer.Node")),
              "com/example/LeafFocus.java",
              "FocusPath<Outer.Leaf, String> id()"),
          arguments(
              "a navigator into a record whose type parameter it bounds",
              List.of(first("LaterLine", "public interface LaterLine {}\n")),
              List.of(
                  declared(
                      "Box",
                      "@GenerateFocus\npublic record Box<T extends LaterLine>(String id) {}\n"),
                  declared("Pair", "@GenerateFocus\npublic record Pair(Box<LaterLine> box) {}\n")),
              "com/example/PairFocus.java",
              "BoxNavigator<Pair, LaterLine> box()"),
          arguments(
              "a navigator into a record whose type parameter is bounded by a subtype of it",
              List.of(first("LaterLine", "public interface LaterLine {}\n")),
              List.of(
                  declared("Tag", "public interface Tag extends LaterLine {}\n"),
                  declared(
                      "Box", "@GenerateFocus\npublic record Box<T extends Tag>(String id) {}\n"),
                  declared("Pair", "@GenerateFocus\npublic record Pair(Box<Tag> box) {}\n")),
              "com/example/PairFocus.java",
              "BoxNavigator<Pair, Tag> box()"),
          arguments(
              "@GenerateFocus on a record nested in a record that is it",
              List.of(
                  first(
                      "Outer",
                      """
                      @GenerateLenses
                      public record Outer(Outer.Inner inner) {
                        @GenerateFocus
                        public record Inner(String id) {}
                      }
                      """)),
              List.of(holder("@GenerateLenses", "Outer")),
              "com/example/InnerFocus.java",
              "FocusPath<Outer.Inner, String> id()"),
          arguments(
              "@GenerateFocus on a record nested in a record that is it and carries nothing",
              List.of(
                  first(
                      "Outer",
                      """
                      public record Outer(Outer.Inner inner) {
                        @GenerateFocus
                        public record Inner(String id) {}
                      }
                      """)),
              List.of(holder("@GenerateLenses", "Outer")),
              "com/example/InnerFocus.java",
              "FocusPath<Outer.Inner, String> id()"),
          arguments(
              "@GeneratePrisms on a sealed interface nested in a record that is it",
              // Nothing names the sealed interface but Outer, so javac shows it whole.
              List.of(
                  first(
                      "Outer",
                      """
                      public record Outer(Outer.Shape shape) {
                        @GeneratePrisms
                        public sealed interface Shape {
                          record Circle(double r) implements Shape {}
                        }
                      }
                      """)),
              List.of(holder("@GenerateLenses", "Outer")),
              "com/example/ShapePrisms.java",
              "circle()"),
          arguments(
              "@GenerateTraversals, @GenerateGetters, @GenerateSetters and @GenerateFolds on a"
                  + " record",
              List.of(
                  first(
                      "LaterLine",
                      """
                      @GenerateTraversals
                      @GenerateGetters
                      @GenerateSetters
                      @GenerateFolds
                      public record LaterLine(String id, java.util.List<String> tags) {}
                      """)),
              List.of(holder("@GenerateLenses", "LaterLine")),
              "com/example/LaterLineTraversals.java",
              "tags()"),
          arguments(
              "@GenerateTraversals on a record with a list of itself",
              List.of(
                  first(
                      "LaterNode",
                      """
                      @GenerateTraversals
                      public record LaterNode(String id, java.util.List<LaterNode> children) {}
                      """)),
              List.of(holder("@GenerateLenses", "LaterNode")),
              "com/example/LaterNodeTraversals.java",
              "childrenNested()"),
          arguments(
              "@GenerateTraversals on a record with a list of nullable nodes",
              List.of(
                  first(
                      "SparseNode",
                      """
                      @GenerateTraversals
                      public record SparseNode(
                          java.util.List<@org.jspecify.annotations.Nullable SparseNode> children) {}
                      """)),
              List.of(holder("@GenerateLenses", "SparseNode")),
              "com/example/SparseNodeTraversals.java",
              "children()"),
          arguments(
              "@GenerateFocus on a record nested in it, which a Focus record names",
              List.of(
                  first(
                      "Outer",
                      """
                      public final class Outer {
                        @GenerateFocus
                        public record Inner(String id) {}
                      }
                      """)),
              List.of(holder("@GenerateFocus", "Outer.Inner")),
              "com/example/InnerFocus.java",
              "FocusPath<Outer.Inner, String> id()"),
          arguments(
              "@GenerateLenses on a record nested in it, which records name, one twice",
              List.of(
                  first(
                      "Outer",
                      """
                      public final class Outer {
                        @GenerateLenses
                        public record Inner(String id) {}
                      }
                      """)),
              // The Focus processor reaches Inner through Pair too, but Inner asks it for nothing.
              List.of(
                  holder("@GenerateLenses", "Outer.Inner"),
                  declared(
                      "Pair",
                      """
                      @GenerateLenses
                      @GenerateFocus
                      public record Pair(Outer.Inner first, Outer.Inner second) {}
                      """)),
              "com/example/InnerLenses.java",
              "Lens<Outer.Inner, String> id()"),
          arguments(
              "@GenerateLenses on a record naming a type a later round writes",
              List.of(
                  first(
                      "LaterLine",
                      """
                      @GenerateLenses
                      public record LaterLine(Later later) {}
                      """),
                  new Written(2, "com.example.Later", written("public record Later(int n) {}\n"))),
              List.of(holder("@GenerateLenses", "LaterLine")),
              "com/example/LaterLineLenses.java",
              "Lens<LaterLine, Later> later()"),
          arguments(
              "@GenerateAssembly on a record",
              List.of(
                  first(
                      "Signup",
                      """
                      @GenerateAssembly
                      public record Signup(String name, String email, int age) {}
                      """)),
              List.of(holder("@GenerateLenses", "Signup")),
              "com/example/SignupAssembly.java",
              "SignupAssembly"),
          arguments(
              "@GenerateErrorEnvelope on a sealed interface",
              List.of(
                  first(
                      "FooError",
                      """
                      @GenerateErrorEnvelope
                      public sealed interface FooError {
                        org.higherkindedj.hkt.error.ErrorEnvelope<FooErrorContext> envelope();

                        record SystemHalted(
                            org.higherkindedj.hkt.error.ErrorEnvelope<FooErrorContext> envelope)
                            implements FooError {}
                      }
                      """)),
              List.of(
                  declared(
                      "FooErrorContext",
                      "public record FooErrorContext(String orderId, String traceId) {}\n"),
                  holder("@GenerateLenses", "FooError")),
              "com/example/FooErrors.java",
              "FooErrors"),
          arguments(
              "@ImportOptics listing it, read from its class file",
              List.of(first("LaterLine", "public record LaterLine(String id) {}\n")),
              List.of(
                  declared(
                      "Imports",
                      """
                      @ImportOptics({LaterLine.class})
                      public final class Imports {}
                      """)),
              "com/example/LaterLineLenses.java",
              "Lens<LaterLine, String> id()"),
          arguments(
              "an @ImportOptics spec whose source type extends it, reading what that type declares",
              List.of(first("Base", BASE)),
              List.of(
                  CUSTOMER,
                  customerSpec("  @Wither(\"withTown\") Lens<Customer, String> town();\n")),
              "com/example/CustomerOptics.java",
              "source.withTown(newValue)"),
          arguments(
              "an @ImportOptics spec whose mix-in names it in an optic",
              List.of(first("LaterLine", "public record LaterLine(String id) {}\n")),
              List.of(HELD, declared("Lines", LINES), HELD_SPEC),
              "com/example/HeldOptics.java",
              "Lens<Held, LaterLine> line()"),
          arguments(
              "@ImportOptics on a class, listing a class",
              List.of(
                  first(
                      "Imports",
                      """
                      @ImportOptics({Records.Customer.class})
                      public final class Imports {}
                      """)),
              List.of(RECORDS, holder("@GenerateLenses", "Imports")),
              "com/example/CustomerLenses.java",
              "Lens<Records.Customer, String> name()"),
          arguments(
              "@ComposeEffects on a record",
              List.of(
                  first(
                      "AppEffects",
                      """
                      @ComposeEffects
                      public record AppEffects(
                          Class<ConsoleOp<?>> console, Class<OtherOp<?>> other) {}
                      """)),
              List.of(CONSOLE_OP, OTHER_OP, holder("@GenerateLenses", "AppEffects")),
              "com/example/AppEffectsSupport.java",
              "BoundSet"),
          arguments(
              "@PathSource on an interface",
              List.of(first("Console", CONSOLE)),
              List.of(CONSOLE_OP, holder("@GenerateLenses", "Console<String>")),
              "com/example/ConsolePath.java",
              "ConsolePath<A>"),
          arguments(
              "@PathSource on an interface whose witness a later round writes",
              // @EffectAlgebra writes the witness in the round after the one bringing ConsoleOp.
              List.of(first("Console", CONSOLE), first("ConsoleOp", algebra("ConsoleOp"))),
              List.of(holder("@GenerateLenses", "Console<String>")),
              "com/example/ConsolePath.java",
              "ConsolePath<A>"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("generatedAsFromSource")
    @DisplayName("generates what a clean build does")
    void generatesAsFromSource(
        String shape,
        List<Written> writes,
        List<JavaFileObject> sources,
        String generated,
        String content)
        throws IOException {
      Run fromSource =
          Reprocessing.fromSource(tmp.resolve("source"), sources, PARAMETERS, writingEach(writes));
      Run fromClassFiles =
          Reprocessing.fromClassNames(
              tmp.resolve("class-files"), sources, PARAMETERS, writingEach(writes));

      assertThat(fromSource.succeeded()).isTrue();
      assertThat(fromSource.diagnostics()).noneMatch(line -> line.startsWith("ERROR"));
      assertThat(fromSource.generated())
          .hasEntrySatisfying(generated, file -> assertThat(file).contains(content));
      assertThat(allowingForNothingHidden(fromClassFiles)).isEqualTo(fromSource);
    }

    /**
     * A run whose generated code is written as where javac hides nothing. javac does not show that
     * a hidden record has no deprecated constructor, no other constructor a boxed argument binds
     * and no method sharing an accessor's name, so code rebuilding or reading one allows for each,
     * where a clean build sees that it need not ({@link #allowsForWhatJavacHides}). None changes
     * what the code does.
     */
    private static Run allowingForNothingHidden(Run run) {
      Map<String, String> generated = new TreeMap<>(run.generated());
      generated.replaceAll(
          (_, file) -> {
            String plain =
                file.replaceAll(
                        "(?m)^ *@SuppressWarnings\\(\\{\"deprecation\", \"removal\"}\\)\\R", "")
                    .replaceAll("\\(([\\w.]+) source\\) -> source\\.(\\w+)\\(\\)", "$1::$2")
                    .replaceAll("\\((?:int|long|double|boolean)\\) (\\w+)", "$1");
            return plain.contains("@SuppressWarnings")
                ? plain
                : plain.replaceFirst("import java\\.lang\\.SuppressWarnings;\\R", "");
          });
      return new Run(run.succeeded(), generated, run.diagnostics());
    }

    /** Options under which an unanswered deprecation, or a cast javac finds redundant, fails. */
    private static final List<String> STRICT =
        List.of("-parameters", "-Xlint:deprecation,removal,cast", "-Werror");

    /** A record with a constructor that a boxed {@code amount} would bind ahead of its own. */
    private static String overloadedLine(String annotation) {
      return annotation
          + """

          public record LaterLine(long amount, String code) {
            public LaterLine(Number amount, String code) {
              this(amount.longValue() + 1, code);
            }
          }
          """;
    }

    private static String deprecatedLine(String annotation, String deprecated) {
      return annotation
          + """

          public record LaterLine(String id, java.util.List<String> tags) {
            %s
            public LaterLine {}
          }
          """
              .formatted(deprecated);
    }

    /** A record whose accessors each share their name with a method one argument reaches. */
    private static String sharedNamesLine(String annotation) {
      return annotation
          + """

          public record LaterLine(String id, java.util.List<String> tags) {
            public static String id(LaterLine line) {
              return line.id;
            }

            public String tags(int at) {
              return tags.get(at);
            }
          }
          """;
    }

    private static Arguments allowedFor(
        String shape, String text, String generated, List<String> contents) {
      return arguments(
          shape,
          List.of(first("LaterLine", text)),
          List.of(holder("@GenerateLenses", "LaterLine")),
          "com/example/" + generated,
          contents);
    }

    static Stream<Arguments> whatJavacHides() {
      String both = "@SuppressWarnings({\"deprecation\", \"removal\"})";
      String cast = "new LaterLine((long) newValue, source.code())";
      return Stream.of(
          allowedFor(
              "a deprecated constructor, @GenerateLenses",
              deprecatedLine("@GenerateLenses", "@Deprecated"),
              "LaterLineLenses.java",
              List.of(both)),
          allowedFor(
              "a constructor deprecated for removal, @GenerateLenses",
              deprecatedLine("@GenerateLenses", "@Deprecated(forRemoval = true)"),
              "LaterLineLenses.java",
              List.of(both)),
          allowedFor(
              "a deprecated constructor, @GenerateFocus",
              deprecatedLine("@GenerateFocus", "@Deprecated"),
              "LaterLineFocus.java",
              List.of(both)),
          allowedFor(
              "a deprecated constructor, @GenerateSetters",
              deprecatedLine("@GenerateSetters", "@Deprecated"),
              "LaterLineSetters.java",
              List.of(both)),
          allowedFor(
              "a deprecated constructor, @GenerateTraversals",
              deprecatedLine("@GenerateTraversals", "@Deprecated"),
              "LaterLineTraversals.java",
              List.of(both)),
          allowedFor(
              "a deprecated constructor, @GenerateTraversals with a recursive list",
              """
              @GenerateTraversals
              public record LaterLine(java.util.List<LaterLine> children) {
                @Deprecated public LaterLine {}
              }
              """,
              "LaterLineTraversals.java",
              List.of(both, "childrenNested()")),
          arguments(
              "a deprecated constructor beside an overload, @ImportOptics",
              List.of(
                  first(
                      "LaterLine",
                      overloadedLine("")
                          .replace(
                              "  public LaterLine(Number",
                              "  @Deprecated public LaterLine {}\n\n  public LaterLine(Number"))),
              List.of(
                  declared(
                      "Imports",
                      "@ImportOptics({LaterLine.class})\npublic final class Imports {}\n")),
              "com/example/LaterLineLenses.java",
              List.of(both, cast)),
          allowedFor(
              "a constructor a boxed component binds, @GenerateLenses",
              overloadedLine("@GenerateLenses"),
              "LaterLineLenses.java",
              List.of(cast)),
          allowedFor(
              "a constructor a boxed component binds, @GenerateFocus",
              overloadedLine("@GenerateFocus"),
              "LaterLineFocus.java",
              List.of(cast)),
          allowedFor(
              "a constructor a boxed component binds, @GenerateSetters",
              overloadedLine("@GenerateSetters"),
              "LaterLineSetters.java",
              List.of(cast)),
          allowedFor(
              "a constructor a boxed component binds, @GenerateAssembly",
              overloadedLine("@GenerateAssembly"),
              "LaterLineAssembly.java",
              List.of("new LaterLine((long) a1, a2)")),
          allowedFor(
              "methods sharing an accessor's name, @GenerateLenses",
              sharedNamesLine("@GenerateLenses"),
              "LaterLineLenses.java",
              List.of("Lens.of((LaterLine source) -> source.id(),")),
          allowedFor(
              "methods sharing an accessor's name, @GenerateGetters",
              sharedNamesLine("@GenerateGetters"),
              "LaterLineGetters.java",
              List.of("Getter.of((LaterLine source) -> source.id())")),
          allowedFor(
              "methods sharing an accessor's name, @GenerateFocus",
              sharedNamesLine("@GenerateFocus"),
              "LaterLineFocus.java",
              List.of(
                  "Lens.of((LaterLine source) -> source.id(),",
                  "Lens.<LaterLine, List<String>>of(")),
          arguments(
              "a wither the source type of an @ImportOptics spec inherits, which a boxed focus"
                  + " binds",
              List.of(first("Base", OVERLOADED_BASE)),
              List.of(
                  OVERLOADING,
                  customerSpec("  @Wither(\"withAge\") Lens<Customer, Integer> age();\n")),
              "com/example/CustomerOptics.java",
              List.of("source.withAge((int) newValue)")),
          arguments(
              "a wither a class @ImportOptics lists inherits, which a boxed focus binds",
              List.of(first("Base", OVERLOADED_BASE)),
              List.of(
                  OVERLOADING,
                  declared(
                      "Imports",
                      "@ImportOptics({Customer.class})\npublic final class Imports {}\n")),
              "com/example/CustomerLenses.java",
              List.of("source.withAge((int) newValue)")),
          arguments(
              "the setters of a builder that is it, one of which a boxed focus binds",
              List.of(
                  first(
                      "CustomerBuilder",
                      """
                      public class CustomerBuilder {
                        private int age;

                        public CustomerBuilder age(int age) {
                          this.age = age;
                          return this;
                        }

                        public CustomerBuilder age(Integer age) {
                          return age(age + 1);
                        }

                        public Customer build() {
                          return new Customer(age);
                        }
                      }
                      """)),
              List.of(
                  declared(
                      "Customer",
                      """
                      public record Customer(int age) {
                        public CustomerBuilder toBuilder() {
                          return new CustomerBuilder().age(age);
                        }
                      }
                      """),
                  customerSpec("  @ViaBuilder Lens<Customer, Integer> age();\n")),
              "com/example/CustomerOptics.java",
              List.of(".age((int) newValue)")));
    }

    private static final String OVERLOADED_BASE =
        """
        public class Base {
          public Customer withAge(Integer age) {
            return new Customer(age + 1);
          }
        }
        """;

    private static final JavaFileObject OVERLOADING =
        declared(
            "Customer",
            """
            public class Customer extends Base {
              private final int age;

              public Customer(int age) {
                this.age = age;
              }

              public int age() {
                return age;
              }

              public Customer withAge(int age) {
                return new Customer(age);
              }
            }
            """);

    @ParameterizedTest(name = "{0}")
    @MethodSource("whatJavacHides")
    @DisplayName("is read and rebuilt by code that compiles and binds alike whatever javac hides")
    void allowsForWhatJavacHides(
        String shape,
        List<Written> writes,
        List<JavaFileObject> sources,
        String generated,
        List<String> contents)
        throws IOException {
      // Where javac shows no member, none of these shapes can be told from a type without it. Left
      // out, a suppression or a lambda fails the generated code under these options, and a cast
      // leaves a lens setting another value than a clean build's.
      Run fromSource =
          Reprocessing.fromSource(tmp.resolve("source"), sources, STRICT, writingEach(writes));
      Run fromClassFiles =
          Reprocessing.fromClassNames(
              tmp.resolve("class-files"), sources, STRICT, writingEach(writes));

      assertThat(fromSource.succeeded()).isTrue();
      assertThat(fromSource.diagnostics()).isEmpty();
      assertThat(fromClassFiles.succeeded()).isTrue();
      assertThat(fromClassFiles.diagnostics()).isEmpty();
      assertThat(fromClassFiles.generated())
          .hasEntrySatisfying(generated, file -> assertThat(file).contains(contents));
    }

    @Test
    @DisplayName("that is deprecated is named by optics that answer for it, as a clean build's do")
    void aDeprecatedTypeIsAnsweredFor() throws IOException {
      List<Written> writes =
          List.of(
              first(
                  "LaterLine",
                  """
                  @Deprecated
                  @GenerateGetters
                  public record LaterLine(String id) {}
                  """));
      List<JavaFileObject> sources =
          List.of(
              declared(
                  "Holder",
                  """
                  @GenerateGetters
                  @SuppressWarnings("deprecation")
                  public record Holder(LaterLine held) {}
                  """));
      Run fromSource =
          Reprocessing.fromSource(tmp.resolve("source"), sources, STRICT, writingEach(writes));
      Run fromClassFiles =
          Reprocessing.fromClassNames(
              tmp.resolve("class-files"), sources, STRICT, writingEach(writes));

      assertThat(fromSource.succeeded()).isTrue();
      assertThat(fromSource.generated())
          .hasEntrySatisfying(
              "com/example/HolderGetters.java",
              file -> assertThat(file).contains("@SuppressWarnings(\"deprecation\")"));
      assertThat(allowingForNothingHidden(fromClassFiles)).isEqualTo(fromSource);
    }

    @Test
    @DisplayName(
        "beside it, a record an earlier round generated for is navigated as that round wrote it")
    void aRecordAnEarlierRoundGeneratedForIsNavigatedAsWritten() throws IOException {
      // Line's module did not run the processor, so round 1 gives Pair's field a plain path. Its
      // Focus class then arrives with Top, and Later is hidden, so Top's navigator restates Pair.
      Path library =
          Reprocessing.unprocessed(
              tmp.resolve("library"),
              List.of(
                  source(
                      "lib.Line",
                      """
                      package lib;

                      import org.higherkindedj.optics.annotations.GenerateFocus;

                      @GenerateFocus
                      public record Line(String id) {}
                      """)));
      List<Written> writes =
          List.of(
              first("Later", "public record Later(int n) {}\n"),
              first("Top", "@GenerateFocus\npublic record Top(Pair pair) {}\n"),
              new Written(
                  1,
                  "lib.LineFocus",
                  """
                  package lib;

                  import org.higherkindedj.optics.Lens;
                  import org.higherkindedj.optics.focus.FocusPath;

                  public final class LineFocus {
                    public static FocusPath<Line, String> id() {
                      return FocusPath.of(Lens.of(Line::id, (line, id) -> new Line(id)));
                    }
                  }
                  """));
      List<JavaFileObject> sources =
          List.of(
              declared("Pair", "@GenerateFocus\npublic record Pair(lib.Line line) {}\n"),
              holder("@GenerateLenses", "Later"));
      Run fromSource =
          Reprocessing.fromSource(
              tmp.resolve("source"), List.of(library), sources, PARAMETERS, writingEach(writes));
      Run fromClassFiles =
          Reprocessing.fromClassNames(
              tmp.resolve("class-files"),
              List.of(library),
              sources,
              List.of(),
              PARAMETERS,
              writingEach(writes));

      assertThat(fromSource.succeeded()).isTrue();
      assertThat(fromSource.generated())
          .hasEntrySatisfying(
              "com/example/TopFocus.java",
              file -> assertThat(file).contains("FocusPath<S, Line> line()"));
      assertThat(fromClassFiles).isEqualTo(fromSource);
    }

    @Test
    @DisplayName("a spec needing a supertype that no round writes is reported in its own words")
    void aSpecNeedingASupertypeNoRoundWritesIsReported() throws IOException {
      // The second build writes no Base, so no round brings it and it is never hidden: the spec
      // waits for it to the last round, which says what the spec could not read.
      Deque<List<Processor>> writers =
          new ArrayDeque<>(
              List.of(List.of(new TypeWriter(List.of(first("Base", BASE)))), List.of()));

      Run fromClassFiles =
          Reprocessing.fromClassNames(
              tmp,
              List.of(
                  CUSTOMER,
                  customerSpec(
                      """
                      @ViaConstructor(parameterOrder = {"name", "age"})
                      Lens<Customer, String> name();
                      """)),
              List.of(),
              PARAMETERS,
              writers::removeFirst);

      assertThat(fromClassFiles.succeeded()).isFalse();
      assertThat(fromClassFiles.generated()).isEmpty();
      assertThat(fromClassFiles.diagnostics())
          .filteredOn(line -> line.startsWith("ERROR"))
          .singleElement()
          .asString()
          .startsWith("ERROR: @ViaConstructor: 'Customer' has no method 'name()'");
    }

    @Test
    @DisplayName("a class list is imported where what makes its importer a spec is hidden")
    void aClassListIsImportedWhereItsSpecIsHidden() throws IOException {
      // The list is added to an interface that built without it. A clean build refuses it. With
      // Base hidden, this importer looks the same as one that is no spec, whose list a clean build
      // imports, so a refusal here would refuse that one too.
      JavaFileObject holder = holder("@GenerateLenses", "Base");
      JavaFileObject unlisted = declared("Imports", "public interface Imports extends Base {}\n");
      JavaFileObject listing =
          declared(
              "Imports",
              """
              @ImportOptics({Named.class})
              public interface Imports extends Base {}
              """);
      List<Written> writes =
          List.of(first("Base", "public interface Base extends OpticsSpec<Named> {}\n"));

      Run fromSource =
          Reprocessing.fromSource(
              tmp.resolve("source"),
              List.of(NAMED, holder, listing),
              PARAMETERS,
              writingEach(writes));
      Run fromClassFiles =
          Reprocessing.fromClassNames(
              tmp.resolve("class-files"),
              List.of(NAMED, holder, unlisted),
              List.of(listing),
              PARAMETERS,
              writingEach(writes));

      assertThat(fromSource.succeeded()).isFalse();
      assertThat(fromSource.diagnostics())
          .anyMatch(line -> line.contains("and also lists classes to import"));
      assertThat(fromClassFiles.succeeded()).isTrue();
      assertThat(fromClassFiles.generated()).containsKey("com/example/NamedLenses.java");
    }

    /**
     * A refusal of a type javac hides, as each says it, with what it refuses and where to declare.
     */
    private static String refusal(String what, String refused, String declare) {
      return "ERROR: "
          + what
          + " A class file this compilation read, such as one Gradle did not recompile, names it,"
          + " and another processor writes it. javac looked the name up as the file was written,"
          + " found nothing, and keeps that answer for every processor until the compilation"
          + " ends. Build from clean, which compiles every type from source; each incremental"
          + " build after a change refuses "
          + refused
          + " again. To build incrementally, declare '"
          + declare
          + "' in source rather than have a processor write it.";
    }

    private static final String GENERIC_LINE =
        """
        @GenerateLenses
        public record LaterLine<T>(T id) {}
        """;

    private static final String SHAPE =
        """
        public sealed interface Shape {
          record Circle(double r) implements Shape {}
        }
        """;

    /** A class another processor writes, whose accessor a class declared in source inherits. */
    private static final String BASE =
        """
        public class Base {
          private final String name;

          public Base(String name) {
            this.name = name;
          }

          public String name() {
            return name;
          }
        }
        """;

    private static final JavaFileObject CUSTOMER =
        declared(
            "Customer",
            """
            public class Customer extends Base {
              private final String town;
              private final int age;

              public Customer(String name, int age) {
                super(name);
                this.town = name;
                this.age = age;
              }

              public int age() {
                return age;
              }

              public String town() {
                return town;
              }

              public Customer withTown(String town) {
                return new Customer(town, age);
              }
            }
            """);

    /** A spec over {@code Customer} declaring {@code optic}. */
    private static JavaFileObject customerSpec(String optic) {
      return declared(
          "CustomerOpticsSpec",
          "@ImportOptics\npublic interface CustomerOpticsSpec extends OpticsSpec<Customer> {\n"
              + optic
              + "}\n");
    }

    private static final JavaFileObject NAMED =
        declared(
            "Named",
            """
            public record Named(String name) {
              public Named withName(String name) {
                return new Named(name);
              }
            }
            """);

    private static final String NAMES =
        """
        public interface Names<S> {
          @Wither("withName")
          Lens<S, String> name();
        }
        """;

    static Stream<Arguments> refusedWithWhy() {
      return Stream.of(
          arguments(
              "@GenerateLenses on a record with a type parameter",
              List.of(first("LaterLine", GENERIC_LINE)),
              List.of(holder("@GenerateLenses", "LaterLine<String>")),
              refusal(
                  "@GenerateLenses: the Lenses class of 'com.example.LaterLine' cannot be generated"
                      + " in this compilation. javac shows annotation processors none of the type"
                      + " parameters its record components name.",
                  "it",
                  "LaterLine"),
              "com/example/LaterLineLenses.java"),
          arguments(
              "@GenerateFocus on a record with a type parameter a navigator would step into",
              List.of(
                  first("LaterLine", GENERIC_LINE.replace("@GenerateLenses", "@GenerateFocus"))),
              List.of(holder("@GenerateFocus", "LaterLine<String>")),
              refusal(
                  "@GenerateFocus: the Focus class of 'com.example.LaterLine' cannot be generated in"
                      + " this compilation. javac shows annotation processors none of the type"
                      + " parameters its record components name.",
                  "it",
                  "LaterLine"),
              "com/example/LaterLineFocus.java"),
          arguments(
              "@GenerateFocus on a record whose type parameter only a record naming it shows",
              List.of(
                  first(
                      "LaterLine",
                      """
                      @GenerateFocus
                      public record LaterLine<T>(String id) {}
                      """)),
              List.of(holder("@GenerateFocus", "LaterLine<String>")),
              refusal(
                  "@GenerateFocus: the Focus class of 'com.example.LaterLine' cannot be generated in"
                      + " this compilation. javac shows annotation processors none of the type"
                      + " parameters a type naming it gives arguments to.",
                  "it",
                  "LaterLine"),
              "com/example/LaterLineFocus.java"),
          arguments(
              "@GenerateFocus on a record with a type parameter, which a Focus record names raw",
              // Refused, the record has no Focus class, so the navigator into it falls back to a
              // path.
              List.of(
                  first("LaterLine", GENERIC_LINE.replace("@GenerateLenses", "@GenerateFocus"))),
              List.of(holder("@GenerateFocus", "LaterLine")),
              refusal(
                  "@GenerateFocus: the Focus class of 'com.example.LaterLine' cannot be generated in"
                      + " this compilation. javac shows annotation processors none of the type"
                      + " parameters its record components name.",
                  "it",
                  "LaterLine"),
              "com/example/LaterLineFocus.java"),
          arguments(
              "@GenerateLenses on a record with a type parameter nested in it, which a record"
                  + " names",
              List.of(
                  first(
                      "Outer",
                      """
                      public final class Outer {
                        @GenerateLenses
                        public record Inner<T>(T id) {}
                      }
                      """)),
              List.of(holder("@GenerateLenses", "Outer.Inner<String>")),
              refusal(
                  "@GenerateLenses: the Lenses class of 'com.example.Outer.Inner' cannot be"
                      + " generated in this compilation. javac shows annotation processors none of"
                      + " the type parameters its record components name.",
                  "it",
                  "Outer"),
              "com/example/InnerLenses.java"),
          arguments(
              "@GenerateFocus on a record nested in it, which a record its walk passes through"
                  + " names with type arguments",
              List.of(
                  first(
                      "Outer",
                      """
                      public final class Outer {
                        @GenerateLenses
                        public record Mid(Inner<String> inner) {}

                        @GenerateFocus
                        public record Inner<T>(String id) {}
                      }
                      """)),
              // Holder's class file names Inner too, so javac hides it, type parameter and all.
              List.of(
                  declared(
                      "Holder",
                      """
                      @GenerateFocus
                      @GenerateLenses
                      public record Holder(Outer.Mid held, Outer.Inner raw) {}
                      """)),
              refusal(
                  "@GenerateFocus: the Focus class of 'com.example.Outer.Inner' cannot be generated"
                      + " in this compilation. javac shows annotation processors none of the type"
                      + " parameters a type naming it gives arguments to.",
                  "it",
                  "Outer"),
              "com/example/InnerFocus.java"),
          arguments(
              "@GenerateFocus on a record nested in it, which a record that is it names with type"
                  + " arguments",
              // The walk starts from LaterLine, which names Inner<String>, and reads it too.
              List.of(
                  first(
                      "Outer",
                      """
                      public final class Outer {
                        @GenerateFocus
                        public record Inner<T>(String id) {}
                      }
                      """),
                  first(
                      "LaterLine",
                      """
                      @GenerateLenses
                      public record LaterLine(Outer.Inner<String> inner) {}
                      """)),
              List.of(
                  declared(
                      "Holder",
                      """
                      @GenerateLenses
                      public record Holder(LaterLine held, Outer.Inner raw) {}
                      """)),
              refusal(
                  "@GenerateFocus: the Focus class of 'com.example.Outer.Inner' cannot be generated"
                      + " in this compilation. javac shows annotation processors none of the type"
                      + " parameters a type naming it gives arguments to.",
                  "it",
                  "Outer"),
              "com/example/InnerFocus.java"),
          arguments(
              "@GeneratePrisms on a sealed interface",
              List.of(first("Shape", "@GeneratePrisms\n" + SHAPE)),
              List.of(holder("@GenerateLenses", "Shape")),
              refusal(
                  "@GeneratePrisms: the Prisms class of 'com.example.Shape' cannot be generated in"
                      + " this compilation. javac shows annotation processors none of its type"
                      + " parameters, supertypes or members.",
                  "it",
                  "Shape"),
              "com/example/ShapePrisms.java"),
          arguments(
              "@GeneratePrisms on an enum",
              List.of(first("Colour", "@GeneratePrisms\npublic enum Colour { RED, GREEN }\n")),
              List.of(holder("@GenerateLenses", "Colour")),
              refusal(
                  "@GeneratePrisms: the Prisms class of 'com.example.Colour' cannot be generated in"
                      + " this compilation. javac shows annotation processors none of its type"
                      + " parameters, supertypes or members.",
                  "it",
                  "Colour"),
              "com/example/ColourPrisms.java"),
          arguments(
              "@ImportOptics listing a record with a type parameter",
              List.of(first("LaterLine", "public record LaterLine<T>(T id) {}\n")),
              List.of(
                  declared(
                      "Imports",
                      """
                      @ImportOptics({LaterLine.class})
                      public final class Imports {}
                      """)),
              refusal(
                  "@ImportOptics: the optics of 'com.example.LaterLine' cannot be imported in this"
                      + " compilation. javac shows annotation processors none of the type"
                      + " parameters its record components name.",
                  "the import",
                  "LaterLine"),
              "com/example/LaterLineLenses.java"),
          arguments(
              "@ImportOptics listing a sealed interface",
              List.of(first("Shape", SHAPE)),
              List.of(
                  declared(
                      "Imports",
                      """
                      @ImportOptics({Shape.class})
                      public final class Imports {}
                      """)),
              refusal(
                  "@ImportOptics: the optics of 'com.example.Shape' cannot be imported in this"
                      + " compilation. javac shows annotation processors none of its type"
                      + " parameters, supertypes or members.",
                  "the import",
                  "Shape"),
              "com/example/ShapePrisms.java"),
          arguments(
              "@ImportOptics on an interface",
              List.of(
                  first(
                      "CustomerOpticsSpec",
                      """
                      @ImportOptics
                      public interface CustomerOpticsSpec extends OpticsSpec<Records.Customer> {
                        @ViaConstructor
                        Lens<Records.Customer, String> name();
                      }
                      """)),
              List.of(RECORDS, holder("@GenerateLenses", "CustomerOpticsSpec")),
              refusal(
                  "@ImportOptics: the importer 'com.example.CustomerOpticsSpec' cannot be read in"
                      + " this compilation. javac shows annotation processors none of its"
                      + " supertypes or methods, which tell a spec from an interface listing"
                      + " classes.",
                  "it",
                  "CustomerOpticsSpec"),
              "com/example/CustomerOptics.java"),
          arguments(
              "an @ImportOptics spec over it",
              List.of(first("LaterLine", "public record LaterLine(String id) {}\n")),
              List.of(
                  declared(
                      "LaterLineOpticsSpec",
                      """
                      @ImportOptics
                      public interface LaterLineOpticsSpec extends OpticsSpec<LaterLine> {
                        @ViaConstructor
                        Lens<LaterLine, String> id();
                      }
                      """)),
              refusal(
                  "@ImportOptics: the spec 'com.example.LaterLineOpticsSpec' cannot be read in this"
                      + " compilation. javac shows annotation processors none of the methods or"
                      + " constructors of its source type 'com.example.LaterLine'.",
                  "the spec",
                  "LaterLine"),
              "com/example/LaterLineOptics.java"),
          arguments(
              "an @ImportOptics spec extending it",
              List.of(first("Names", NAMES)),
              List.of(
                  NAMED,
                  declared(
                      "NamedOpticsSpec",
                      """
                      @ImportOptics
                      public interface NamedOpticsSpec extends OpticsSpec<Named>, Names<Named> {}
                      """)),
              refusal(
                  "@ImportOptics: the spec 'com.example.NamedOpticsSpec' cannot be read in this"
                      + " compilation. javac shows annotation processors none of the supertypes or"
                      + " methods of 'com.example.Names', which it extends.",
                  "the spec",
                  "Names"),
              "com/example/NamedOptics.java"),
          arguments(
              "an @ImportOptics spec that reaches OpticsSpec only through it",
              // Its supertypes are hidden, so nothing says that this one is a spec.
              List.of(first("Base", "public interface Base extends OpticsSpec<Named> {}\n")),
              List.of(
                  NAMED,
                  declared(
                      "NamedOpticsSpec",
                      """
                      @ImportOptics
                      public interface NamedOpticsSpec extends Base {
                        @Wither("withName")
                        Lens<Named, String> name();
                      }
                      """)),
              refusal(
                  "@ImportOptics: the spec 'com.example.NamedOpticsSpec' cannot be read in this"
                      + " compilation. javac shows annotation processors none of the supertypes or"
                      + " methods of 'com.example.Base', which it extends.",
                  "the spec",
                  "Base"),
              "com/example/NamedOptics.java"),
          arguments(
              "an @ImportOptics spec that reaches OpticsSpec through a mix-in extending it",
              // The spec resolves in the first round, and only its mix-in's class file names Base.
              List.of(first("Base", "public interface Base extends OpticsSpec<Named> {}\n")),
              List.of(
                  NAMED,
                  declared("Middle", "public interface Middle extends Base {}\n"),
                  declared(
                      "NamedOpticsSpec",
                      """
                      @ImportOptics
                      public interface NamedOpticsSpec extends Middle {
                        @Wither("withName")
                        Lens<Named, String> name();
                      }
                      """)),
              refusal(
                  "@ImportOptics: the spec 'com.example.NamedOpticsSpec' cannot be read in this"
                      + " compilation. javac shows annotation processors none of the supertypes or"
                      + " methods of 'com.example.Base', which it extends.",
                  "the spec",
                  "Base"),
              "com/example/NamedOptics.java"),
          arguments(
              "an @ImportOptics spec inheriting its optics through a mix-in extending it",
              // Middle's class file alone names it, and without it the spec has no optic to miss.
              List.of(first("Names", NAMES)),
              List.of(
                  NAMED,
                  declared("Middle", "public interface Middle extends Names<Named> {}\n"),
                  declared(
                      "NamedOpticsSpec",
                      """
                      @ImportOptics
                      public interface NamedOpticsSpec extends OpticsSpec<Named>, Middle {}
                      """)),
              refusal(
                  "@ImportOptics: the spec 'com.example.NamedOpticsSpec' cannot be read in this"
                      + " compilation. javac shows annotation processors none of the supertypes or"
                      + " methods of 'com.example.Names', which it extends.",
                  "the spec",
                  "Names"),
              "com/example/NamedOptics.java"),
          arguments(
              "an @ImportOptics spec naming it only as an @InstanceOf target",
              // No signature names LaterCircle, so the spec waits for it through the annotation.
              List.of(
                  first(
                      "LaterCircle", "public record LaterCircle(double r) implements Round {}\n")),
              List.of(
                  declared("Shape", "public interface Shape {}\n"),
                  declared("Round", "public interface Round extends Shape {}\n"),
                  declared(
                      "ShapeOpticsSpec",
                      """
                      @ImportOptics
                      public interface ShapeOpticsSpec extends OpticsSpec<Shape> {
                        @InstanceOf(LaterCircle.class)
                        org.higherkindedj.optics.Prism<Shape, Round> round();
                      }
                      """)),
              refusal(
                  "@ImportOptics: the spec 'com.example.ShapeOpticsSpec' cannot be read in this"
                      + " compilation. javac shows annotation processors none of the supertypes of"
                      + " its @InstanceOf target 'com.example.LaterCircle'.",
                  "the spec",
                  "LaterCircle"),
              "com/example/ShapeOptics.java"),
          arguments(
              "an @ImportOptics spec inheriting an optic that names it as an @InstanceOf target",
              List.of(
                  first(
                      "LaterCircle", "public record LaterCircle(double r) implements Round {}\n")),
              List.of(
                  declared("Shape", "public interface Shape {}\n"),
                  declared("Round", "public interface Round extends Shape {}\n"),
                  declared(
                      "Rounds",
                      """
                      public interface Rounds<S> {
                        @InstanceOf(LaterCircle.class)
                        org.higherkindedj.optics.Prism<S, Round> round();
                      }
                      """),
                  declared(
                      "ShapeOpticsSpec",
                      """
                      @ImportOptics
                      public interface ShapeOpticsSpec extends OpticsSpec<Shape>, Rounds<Shape> {}
                      """)),
              refusal(
                  "@ImportOptics: the spec 'com.example.ShapeOpticsSpec' cannot be read in this"
                      + " compilation. javac shows annotation processors none of the supertypes of"
                      + " its @InstanceOf target 'com.example.LaterCircle'.",
                  "the spec",
                  "LaterCircle"),
              "com/example/ShapeOptics.java"),
          arguments(
              "an @ImportOptics spec reading an accessor its source type inherits from it",
              List.of(first("Base", BASE)),
              List.of(
                  CUSTOMER,
                  customerSpec(
                      """
                      @ViaConstructor(parameterOrder = {"name", "age"})
                      Lens<Customer, String> name();
                      """)),
              refusal(
                  "@ImportOptics: the spec 'com.example.CustomerOpticsSpec' cannot be read in this"
                      + " compilation. javac shows annotation processors none of the members its"
                      + " source type 'com.example.Customer' inherits from 'com.example.Base'.",
                  "the spec",
                  "Base"),
              "com/example/CustomerOptics.java"),
          arguments(
              "an @ImportOptics spec whose @InstanceOf target is the source type through it",
              List.of(first("Round", "public interface Round extends Shape {}\n")),
              List.of(
                  declared("Shape", "public interface Shape {}\n"),
                  declared("Circle", "public record Circle(double r) implements Round {}\n"),
                  declared(
                      "ShapeOpticsSpec",
                      """
                      @ImportOptics
                      public interface ShapeOpticsSpec extends OpticsSpec<Shape> {
                        @InstanceOf(Circle.class)
                        org.higherkindedj.optics.Prism<Shape, Circle> circle();
                      }
                      """)),
              refusal(
                  "@ImportOptics: the spec 'com.example.ShapeOpticsSpec' cannot be read in this"
                      + " compilation. javac shows annotation processors none of the supertypes its"
                      + " @InstanceOf target 'com.example.Circle' has through 'com.example.Round'.",
                  "the spec",
                  "Round"),
              "com/example/ShapeOptics.java"),
          arguments(
              "an @ImportOptics spec whose @MatchWhen focus is the source type through it",
              List.of(first("Round", "public interface Round extends Shape {}\n")),
              List.of(
                  declared(
                      "Shape", "public interface Shape { boolean round(); Circle asCircle(); }\n"),
                  declared(
                      "Circle",
                      """
                      public record Circle(double r) implements Round {
                        public boolean round() { return true; }
                        public Circle asCircle() { return this; }
                      }
                      """),
                  declared(
                      "ShapeOpticsSpec",
                      """
                      @ImportOptics
                      public interface ShapeOpticsSpec extends OpticsSpec<Shape> {
                        @MatchWhen(predicate = "round", getter = "asCircle")
                        org.higherkindedj.optics.Prism<Shape, Circle> circle();
                      }
                      """)),
              refusal(
                  "@ImportOptics: the spec 'com.example.ShapeOpticsSpec' cannot be read in this"
                      + " compilation. javac shows annotation processors none of the supertypes"
                      + " 'com.example.Circle' has through 'com.example.Round'.",
                  "the spec",
                  "Round"),
              "com/example/ShapeOptics.java"),
          arguments(
              "@GeneratePathBridge on an interface",
              List.of(
                  first(
                      "UserService",
                      """
                      @GeneratePathBridge
                      public interface UserService {
                        @PathVia
                        java.util.Optional<String> findById(Long id);
                      }
                      """)),
              List.of(holder("@GenerateLenses", "UserService")),
              refusal(
                  "@GeneratePathBridge: the bridge for 'com.example.UserService' cannot be"
                      + " generated in this compilation. javac shows annotation processors none"
                      + " of its methods.",
                  "the bridge",
                  "UserService"),
              "com/example/UserServicePaths.java"),
          arguments(
              "@GenerateMapping on an interface",
              List.of(
                  first(
                      "CustomerMapping",
                      """
                      @GenerateMapping
                      public interface CustomerMapping
                          extends MappingSpec<Records.Customer, Records.CustomerDto> {
                        @MapField(to = "fullName")
                        String name();
                      }
                      """)),
              List.of(RECORDS, holder("@GenerateLenses", "CustomerMapping")),
              refusal(
                  "@GenerateMapping: the Impl of 'com.example.CustomerMapping' cannot be"
                      + " generated in this compilation. javac shows annotation processors none"
                      + " of its supertypes or methods.",
                  "the spec",
                  "CustomerMapping"),
              "com/example/CustomerMappingImpl.java"),
          arguments(
              "@GenerateMerge on an interface",
              List.of(
                  first(
                      "DashboardAssembly",
                      """
                      @GenerateMerge
                      public interface DashboardAssembly {
                        Records.Dashboard assemble(
                            Records.User owner, Records.Account account, Records.Settings settings);
                      }
                      """)),
              List.of(RECORDS, holder("@GenerateLenses", "DashboardAssembly")),
              refusal(
                  "@GenerateMerge: the Impl of 'com.example.DashboardAssembly' cannot be"
                      + " generated in this compilation. javac shows annotation processors none"
                      + " of its supertypes or methods.",
                  "the spec",
                  "DashboardAssembly"),
              "com/example/DashboardAssemblyImpl.java"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("refusedWithWhy")
    @DisplayName("is refused with why, where a clean build generates or checks it")
    void isRefusedWithWhy(
        String shape,
        List<Written> writes,
        List<JavaFileObject> sources,
        String refusal,
        String cleanGenerates)
        throws IOException {
      Run fromClassFiles = refused(writes, sources, refusal, cleanGenerates);

      // A refusal after the file was written would still stop the build, with that file beside it.
      assertThat(fromClassFiles.generated()).doesNotContainKey(cleanGenerates);
    }

    @Test
    @DisplayName("a @Handles class that is it is refused with why, where a clean build checks it")
    void aHandlesClassIsRefusedWithWhy() throws IOException {
      // @Handles generates nothing: the algebra it handles, which is in source, has its support
      // class written in both builds.
      refused(
          List.of(
              first(
                  "LaterInterpreter",
                  """
                  @Handles(ConsoleOp.class)
                  public final class LaterInterpreter {
                    public void handlePrint(ConsoleOp.Print<?> op) {}
                  }
                  """)),
          List.of(CONSOLE_OP, holder("@GenerateLenses", "LaterInterpreter")),
          refusal(
              "@Handles: the handlers of 'com.example.LaterInterpreter' cannot be checked in this"
                  + " compilation. javac shows annotation processors none of its methods.",
              "it",
              "LaterInterpreter"),
          "com/example/ConsoleOpOps.java");
    }

    /**
     * Compiles the sources both ways, asserting that the clean build succeeds and generates {@code
     * cleanGenerates}, and that the build after a change reports {@code refusal} alone.
     *
     * @return the build after a change
     */
    private Run refused(
        List<Written> writes, List<JavaFileObject> sources, String refusal, String cleanGenerates)
        throws IOException {
      Run fromSource =
          Reprocessing.fromSource(tmp.resolve("source"), sources, PARAMETERS, writingEach(writes));
      Run fromClassFiles =
          Reprocessing.fromClassNames(
              tmp.resolve("class-files"), sources, PARAMETERS, writingEach(writes));

      assertThat(fromSource.succeeded()).isTrue();
      assertThat(fromSource.diagnostics()).noneMatch(line -> line.startsWith("ERROR"));
      assertThat(fromSource.generated()).containsKey(cleanGenerates);
      assertThat(fromClassFiles.succeeded()).isFalse();
      assertThat(fromClassFiles.diagnostics())
          .filteredOn(line -> line.startsWith("ERROR"))
          .containsExactly(refusal);
      return fromClassFiles;
    }

    static Stream<Arguments> notSeen() {
      return Stream.of(
          arguments(
              "a @GenerateIsos method of it",
              List.of(
                  first(
                      "PointConverters",
                      """
                      public class PointConverters {
                        public record Point(int x, int y) {}

                        @GenerateIsos
                        public static org.higherkindedj.optics.Iso<Point, Point> mirror() {
                          return org.higherkindedj.optics.Iso.of(
                              point -> new Point(point.y(), point.x()),
                              point -> new Point(point.y(), point.x()));
                        }
                      }
                      """)),
              List.of(holder("@GenerateLenses", "PointConverters")),
              "com/example/PointConvertersIsos.java"),
          arguments(
              "a record nested in it that no record names",
              List.of(
                  first(
                      "Outer",
                      """
                      public final class Outer {
                        @GenerateLenses
                        public record Inner(String id) {}
                      }
                      """)),
              List.of(holder("@GenerateLenses", "Outer")),
              "com/example/InnerLenses.java"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("notSeen")
    @DisplayName(
        "an annotated member of it that nothing names is not seen, as javac's annotation scan"
            + " passes over the members of a type it hides")
    void anAnnotatedMemberOfItIsNotSeen(
        String shape, List<Written> writes, List<JavaFileObject> sources, String cleanGenerates)
        throws IOException {
      // Nothing reaches it as a record component reaches a nested record, so the build after a
      // change generates nothing for it and says nothing.
      Run fromSource =
          Reprocessing.fromSource(tmp.resolve("source"), sources, PARAMETERS, writingEach(writes));
      Run fromClassFiles =
          Reprocessing.fromClassNames(
              tmp.resolve("class-files"), sources, PARAMETERS, writingEach(writes));

      assertThat(fromSource.generated()).containsKey(cleanGenerates);
      assertThat(fromClassFiles.succeeded()).isTrue();
      assertThat(fromClassFiles.diagnostics()).isEmpty();
      assertThat(fromClassFiles.generated()).doesNotContainKey(cleanGenerates);
    }

    @Test
    @DisplayName("an @ImportOptics class that is it and lists nothing warns as a clean build does")
    void anImporterClassListingNothingWarnsAsFromSource() throws IOException {
      // A class is never a spec, and its kind is shown, so it is read as from source.
      List<Written> writes =
          List.of(
              first(
                  "Imports",
                  """
                  @ImportOptics
                  public final class Imports {}
                  """));
      List<JavaFileObject> sources = List.of(holder("@GenerateLenses", "Imports"));
      Run fromSource =
          Reprocessing.fromSource(tmp.resolve("source"), sources, PARAMETERS, writingEach(writes));
      Run fromClassFiles =
          Reprocessing.fromClassNames(
              tmp.resolve("class-files"), sources, PARAMETERS, writingEach(writes));

      assertThat(fromSource.diagnostics())
          .singleElement()
          .asString()
          .startsWith("WARNING: @ImportOptics: 'Imports' lists no classes to import");
      assertThat(fromClassFiles).isEqualTo(fromSource);
    }

    @Test
    @DisplayName(
        "a record whose type parameter neither its components nor a record its generator reads"
            + " shows is generated naming it raw")
    void aTypeParameterNothingShowsIsNamedRaw() throws IOException {
      // Only Holder names LaterLine<String>, and the Lens generator does not read Holder, a Focus
      // record: nothing it reads shows that LaterLine declares a type parameter.
      List<Written> writes =
          List.of(
              first(
                  "LaterLine",
                  """
                  @GenerateLenses
                  public record LaterLine<T>(String id) {}
                  """));
      List<JavaFileObject> sources = List.of(holder("@GenerateFocus", "LaterLine<String>"));
      Run fromSource =
          Reprocessing.fromSource(tmp.resolve("source"), sources, PARAMETERS, writingEach(writes));
      Run fromClassFiles =
          Reprocessing.fromClassNames(
              tmp.resolve("class-files"), sources, PARAMETERS, writingEach(writes));

      assertThat(fromSource.generated())
          .hasEntrySatisfying(
              "com/example/LaterLineLenses.java",
              file -> assertThat(file).contains("Lens<LaterLine<T>, String> id()"));
      assertThat(fromClassFiles.succeeded()).isTrue();
      assertThat(fromClassFiles.generated())
          .hasEntrySatisfying(
              "com/example/LaterLineLenses.java",
              file -> assertThat(file).contains("Lens<LaterLine, String> id()"));
    }

    @Test
    @DisplayName("a record that is it, waiting for a type no round writes, is reported in full")
    void aWaitingRecordThatIsItIsReportedInFull() throws IOException {
      // The second build's writer writes LaterLine but not the Later it names, so LaterLine waits
      // to the last round, where javac gives it no position.
      Written laterLine =
          first(
              "LaterLine",
              """
              @GenerateLenses
              public record LaterLine(Later later) {}
              """);
      Deque<List<Processor>> writers =
          new ArrayDeque<>(
              List.of(
                  List.of(
                      new TypeWriter(
                          List.of(
                              laterLine,
                              new Written(
                                  2,
                                  "com.example.Later",
                                  written("public record Later(int n) {}\n"))))),
                  List.of(new TypeWriter(List.of(laterLine)))));

      Run fromClassFiles =
          Reprocessing.fromClassNames(
              tmp,
              List.of(holder("@GenerateLenses", "LaterLine")),
              List.of(),
              PARAMETERS,
              writers::removeFirst);

      assertThat(fromClassFiles.succeeded()).isFalse();
      // Holder waits with the LaterLine it reaches, as from source, and javac reports the name the
      // generated LaterLine writes.
      assertThat(fromClassFiles.diagnostics())
          .filteredOn(line -> line.startsWith("ERROR"))
          .hasSize(3)
          .anyMatch(line -> line.startsWith("ERROR: cannot find symbol"))
          .anyMatch(
              line ->
                  line.startsWith(
                      "ERROR: @GenerateLenses: generated nothing for 'com.example.LaterLine', as"
                          + " no round of this compilation resolved what it names: Later."))
          .anyMatch(
              line ->
                  line.startsWith(
                      "ERROR: @GenerateLenses: generated nothing for 'com.example.Holder', as no"
                          + " round of this compilation resolved what it names: Later in"
                          + " LaterLine."));
    }
  }
}
