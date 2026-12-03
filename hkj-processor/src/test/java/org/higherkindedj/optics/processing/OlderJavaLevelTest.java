// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;
import static org.higherkindedj.optics.processing.GeneratorTestHelper.classDirectory;
import static org.higherkindedj.optics.processing.GeneratorTestHelper.classpathWith;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import javax.annotation.processing.Processor;
import javax.tools.JavaFileObject;
import org.higherkindedj.optics.processing.effect.ComposeEffectsProcessor;
import org.higherkindedj.optics.processing.effect.EffectAlgebraProcessor;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A compilation at a Java level older than the types it reads. Below Java 16 javac reads a record
 * from a class file as a plain class, and below Java 17 a sealed interface as an open one. The
 * mapping and merge processors, whose inputs must be records, refuse such a compilation outright;
 * the shape refusals of {@code @ImportOptics} and of a mapping say how javac reads the type. The
 * types they read come from class files compiled at Java 25, as from a jar.
 */
@DisplayName("A compilation at a Java level older than the types it reads")
class OlderJavaLevelTest {

  private static final String AT_RELEASE_25 =
      "at release 25, the release Higher-Kinded-J is built on, with javac's --release 25, Gradle's"
          + " options.release or Maven's maven.compiler.release set to 25.";

  private static final String SEALED_AT_JAVA_16 =
      "This compilation is at Java 16, where javac reads a sealed interface as an open one: if the"
          + " type is a sealed interface, compile "
          + AT_RELEASE_25;

  private static final List<JavaFileObject> UPSTREAM =
      List.of(
          source("com.external.Customer", "public record Customer(String name) {}"),
          source("com.external.CustomerDto", "public record CustomerDto(String name) {}"),
          source("com.external.Account", "public record Account(String id) {}"),
          source("com.external.Basket", "public record Basket(java.util.List<String> items) {}"),
          source(
              "com.external.BasketDto", "public record BasketDto(java.util.List<String> items) {}"),
          source(
              "com.external.Tags",
              "public record Tags(java.util.Set<java.util.List<String>> names) {}"),
          source(
              "com.external.TagsDto",
              "public record TagsDto(java.util.Set<java.util.List<String>> names) {}"),
          source(
              "com.external.Ledger",
              "public record Ledger(java.util.Map<String, String> entries) {}"),
          source(
              "com.external.LedgerDto",
              "public record LedgerDto(java.util.Map<String, String> entries) {}"),
          source("com.external.Shape", "public sealed interface Shape permits Circle, Square {}"),
          source("com.external.Circle", "public record Circle(double r) implements Shape {}"),
          source("com.external.Square", "public record Square(double side) implements Shape {}"),
          source(
              "com.external.ShapeDto",
              "public sealed interface ShapeDto permits CircleDto, SquareDto {}"),
          source(
              "com.external.CircleDto", "public record CircleDto(double r) implements ShapeDto {}"),
          source(
              "com.external.SquareDto",
              "public record SquareDto(double side) implements ShapeDto {}"),
          source("com.external.Drawing", "public record Drawing(Shape shape, String title) {}"),
          source(
              "com.external.DrawingDto",
              "public record DrawingDto(ShapeDto shape, String title) {}"),
          // A sealed type for protobuf's Value oneof 'kind', with a record named after each member.
          source(
              "com.external.Kind",
              "public sealed interface Kind permits NullValue, NumberValue, StringValue, BoolValue,"
                  + " StructValue, ListValue {}"),
          source("com.external.NullValue", "public record NullValue() implements Kind {}"),
          source("com.external.NumberValue", "public record NumberValue() implements Kind {}"),
          source("com.external.StringValue", "public record StringValue() implements Kind {}"),
          source("com.external.BoolValue", "public record BoolValue() implements Kind {}"),
          source("com.external.StructValue", "public record StructValue() implements Kind {}"),
          source("com.external.ListValue", "public record ListValue() implements Kind {}"));

  private static final JavaFileObject CUSTOMER_MAPPING =
      JavaFileObjects.forSourceString(
          "com.example.CustomerMapping",
          """
          package com.example;

          import com.external.Customer;
          import com.external.CustomerDto;
          import org.higherkindedj.optics.annotations.GenerateMapping;
          import org.higherkindedj.optics.annotations.MappingSpec;

          @GenerateMapping
          public interface CustomerMapping extends MappingSpec<Customer, CustomerDto> {}
          """);

  private static final JavaFileObject DASHBOARD_ASSEMBLY =
      JavaFileObjects.forSourceString(
          "com.example.DashboardAssembly",
          """
          package com.example;

          import com.external.Account;
          import com.external.Customer;
          import com.external.CustomerDto;
          import org.higherkindedj.optics.annotations.GenerateMerge;

          @GenerateMerge
          public interface DashboardAssembly {
            CustomerDto assemble(Customer customer, Account account);
          }
          """);

  private static final JavaFileObject SHAPE_MAPPINGS =
      JavaFileObjects.forSourceString(
          "com.example.ShapeMappings",
          """
          package com.example;

          import com.external.*;
          import org.higherkindedj.optics.annotations.GenerateMapping;
          import org.higherkindedj.optics.annotations.MappingSpec;

          @GenerateMapping
          interface ShapeMapping extends MappingSpec<Shape, ShapeDto> {}

          @GenerateMapping
          interface CircleMapping extends MappingSpec<Circle, CircleDto> {}

          @GenerateMapping
          interface SquareMapping extends MappingSpec<Square, SquareDto> {}
          """);

  private static final JavaFileObject PAYMENT_ERROR =
      JavaFileObjects.forSourceString(
          "com.example.PaymentError",
          """
          package com.example;

          import org.higherkindedj.hkt.error.ErrorEnvelope;
          import org.higherkindedj.optics.annotations.GenerateErrorEnvelope;

          record PaymentContext(String orderId) {}

          @GenerateErrorEnvelope
          sealed interface PaymentError {
            ErrorEnvelope<PaymentContext> envelope();

            record Declined(String reason, ErrorEnvelope<PaymentContext> envelope)
                implements PaymentError {}

            record Halted(ErrorEnvelope<PaymentContext> envelope) implements PaymentError {}
          }
          """);

  private static final JavaFileObject APP_EFFECTS =
      JavaFileObjects.forSourceString(
          "com.example.AppEffects",
          """
          package com.example;

          import org.higherkindedj.hkt.effect.annotation.ComposeEffects;

          @ComposeEffects
          public record AppEffects(Class<ConsoleOp<?>> console, Class<DbOp<?>> db) {}
          """);

  @TempDir static Path classes;

  private static List<File> classpath;

  @BeforeAll
  static void compileUpstream() throws IOException {
    Compilation upstream = javac().compile(UPSTREAM);
    assertThat(upstream).succeeded();
    classpath = classpathWith(classDirectory(upstream, classes));
  }

  private static JavaFileObject source(String name, String declaration) {
    String pkg = name.substring(0, name.lastIndexOf('.'));
    return JavaFileObjects.forSourceString(name, "package " + pkg + "; " + declaration);
  }

  /** An effect algebra named {@code name}, with one operation. */
  private static JavaFileObject algebra(String name) {
    return JavaFileObjects.forSourceString(
        "com.example." + name,
        """
        package com.example;

        import java.util.function.Function;
        import org.higherkindedj.hkt.Unit;
        import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;

        @EffectAlgebra
        public sealed interface %1$s<A> permits %1$s.Say {
          <B> %1$s<B> mapK(Function<? super A, ? extends B> f);

          record Say<A>(String text, Function<Unit, A> k) implements %1$s<A> {
            @Override
            public <B> %1$s<B> mapK(Function<? super A, ? extends B> f) {
              return new Say<>(text, k.andThen(f));
            }
          }
        }
        """
            .formatted(name));
  }

  private static JavaFileObject importer(String type) {
    return JavaFileObjects.forSourceString(
        "com.example.package-info",
        """
        @ImportOptics({%s.class})
        package com.example;

        import org.higherkindedj.optics.annotations.ImportOptics;
        """
            .formatted(type));
  }

  /**
   * {@code sources} at {@code --release}, which also hides the JDK API newer than {@code release},
   * as Maven's {@code maven.compiler.release} does. {@code -source} alone keeps the JDK 25 API.
   */
  private static Compilation compiledAtRelease(
      int release, Processor processor, JavaFileObject... sources) {
    return javac()
        .withProcessors(processor)
        .withClasspath(classpath)
        .withOptions("--release", Integer.toString(release), "-Xlint:-options")
        .compile(sources);
  }

  /** {@code sources} at {@code release}, reading the upstream types from their class files. */
  private static Compilation compiledAt(
      int release, Processor processor, JavaFileObject... sources) {
    return compiledAt(release, List.of(processor), classpath, sources);
  }

  /** {@code sources} at {@code release} under {@code processors}, against {@code against}. */
  private static Compilation compiledAt(
      int release, List<Processor> processors, List<File> against, JavaFileObject... sources) {
    // -Xlint:-options keeps javac's warnings about an old -source out of the output.
    return javac()
        .withProcessors(processors)
        .withClasspath(against)
        .withOptions(
            "-source",
            Integer.toString(release),
            "-target",
            Integer.toString(release),
            "-Xlint:-options")
        .compile(sources);
  }

  @Nested
  @DisplayName("The mapping and merge processors refuse a compilation below Java 16")
  class Refused {

    @Test
    @DisplayName("@GenerateMapping refuses the spec at Java 8, saying which release to compile at")
    void generateMappingRefusesTheSpecAtJava8() {
      Compilation compilation = compiledAt(8, new MappingProcessor(), CUSTOMER_MAPPING);

      assertThat(compilation).failed();
      assertThat(compilation).hadErrorCount(1);
      assertThat(compilation)
          .hadErrorContaining(
              "@GenerateMapping: this compilation is at Java 8, where javac reads a record as a"
                  + " plain class. The processor reads records, and javac reads a compiled record"
                  + " as one only from Java 16. Compile "
                  + AT_RELEASE_25)
          .inFile(CUSTOMER_MAPPING)
          .onLine(9);
    }

    @Test
    @DisplayName("@GenerateMapping refuses the spec at Java 15")
    void generateMappingRefusesTheSpecAtJava15() {
      Compilation compilation = compiledAt(15, new MappingProcessor(), CUSTOMER_MAPPING);

      assertThat(compilation).failed();
      assertThat(compilation).hadErrorCount(1);
      assertThat(compilation)
          .hadErrorContaining("@GenerateMapping: this compilation is at Java 15")
          .inFile(CUSTOMER_MAPPING)
          .onLine(9);
    }

    @Test
    @DisplayName("@GenerateMerge refuses the spec at Java 8")
    void generateMergeRefusesTheSpecAtJava8() {
      Compilation compilation = compiledAt(8, new MergeProcessor(), DASHBOARD_ASSEMBLY);

      assertThat(compilation).failed();
      assertThat(compilation).hadErrorCount(1);
      assertThat(compilation)
          .hadErrorContaining("@GenerateMerge: this compilation is at Java 8")
          .inFile(DASHBOARD_ASSEMBLY)
          .onLine(9);
    }

    @Test
    @DisplayName("@GenerateMerge refuses the spec at Java 11")
    void generateMergeRefusesTheSpecAtJava11() {
      Compilation compilation = compiledAt(11, new MergeProcessor(), DASHBOARD_ASSEMBLY);

      assertThat(compilation).failed();
      assertThat(compilation).hadErrorCount(1);
      assertThat(compilation)
          .hadErrorContaining("@GenerateMerge: this compilation is at Java 11")
          .inFile(DASHBOARD_ASSEMBLY)
          .onLine(9);
    }

    @Test
    @DisplayName("@GenerateMapping maps a record holding a list at --release 17")
    void generateMappingMapsAListAtRelease17() {
      JavaFileObject spec =
          JavaFileObjects.forSourceString(
              "com.example.BasketMapping",
              """
              package com.example;

              import com.external.Basket;
              import com.external.BasketDto;
              import org.higherkindedj.optics.annotations.GenerateMapping;
              import org.higherkindedj.optics.annotations.MappingSpec;

              @GenerateMapping
              public interface BasketMapping extends MappingSpec<Basket, BasketDto> {}
              """);

      Compilation compilation = compiledAtRelease(17, new MappingProcessor(), spec);

      assertThat(compilation).succeeded();
      assertThat(compilation).generatedSourceFile("com.example.BasketMappingImpl");
    }

    @Test
    @DisplayName("@GenerateMapping maps a record holding a map at --release 17")
    void generateMappingMapsAMapAtRelease17() {
      JavaFileObject spec =
          JavaFileObjects.forSourceString(
              "com.example.LedgerMapping",
              """
              package com.example;

              import com.external.Ledger;
              import com.external.LedgerDto;
              import org.higherkindedj.optics.annotations.GenerateMapping;
              import org.higherkindedj.optics.annotations.MappingSpec;

              @GenerateMapping
              public interface LedgerMapping extends MappingSpec<Ledger, LedgerDto> {}
              """);

      Compilation compilation = compiledAtRelease(17, new MappingProcessor(), spec);

      assertThat(compilation).succeeded();
      assertThat(compilation).generatedSourceFile("com.example.LedgerMappingImpl");
    }

    @Test
    @DisplayName("@GenerateMapping maps a record holding a set of lists at --release 17")
    void generateMappingMapsASetAtRelease17() {
      JavaFileObject spec =
          JavaFileObjects.forSourceString(
              "com.example.TagsMapping",
              """
              package com.example;

              import com.external.Tags;
              import com.external.TagsDto;
              import org.higherkindedj.optics.annotations.GenerateMapping;
              import org.higherkindedj.optics.annotations.MappingSpec;

              @GenerateMapping
              public interface TagsMapping extends MappingSpec<Tags, TagsDto> {}
              """);

      Compilation compilation = compiledAtRelease(17, new MappingProcessor(), spec);

      assertThat(compilation).succeeded();
      assertThat(compilation).generatedSourceFile("com.example.TagsMappingImpl");
    }

    @Test
    @DisplayName("@GenerateMapping writes a FieldMask update at --release 16")
    void generateMappingWritesAFieldMaskUpdateAtRelease16() {
      JavaFileObject spec =
          JavaFileObjects.forSourceString(
              "com.example.NotePatch",
              """
              package com.example;

              import com.google.protobuf.StringValue;
              import org.higherkindedj.optics.annotations.GenerateMapping;
              import org.higherkindedj.optics.annotations.UpdateSpec;

              record Note(String value) {}

              @GenerateMapping
              interface NotePatch extends UpdateSpec<Note, StringValue> {}
              """);

      Compilation compilation = compiledAtRelease(16, new MappingProcessor(), spec);

      assertThat(compilation).succeeded();
      assertThat(compilation).generatedSourceFile("com.example.NotePatchImpl");
    }

    @Test
    @DisplayName("@GenerateMapping maps records at Java 16")
    void generateMappingMapsRecordsAtJava16() {
      Compilation compilation = compiledAt(16, new MappingProcessor(), CUSTOMER_MAPPING);

      assertThat(compilation).succeeded();
      assertThat(compilation).generatedSourceFile("com.example.CustomerMappingImpl");
    }
  }

  @Nested
  @DisplayName("A shape refusal below Java 17 says how javac reads the type")
  class Noted {

    @Test
    @DisplayName("@ImportOptics at Java 11 says javac reads a record as a plain class")
    void importOpticsNotesARecordAtJava11() {
      JavaFileObject importer = importer("com.external.Customer");

      Compilation compilation = compiledAt(11, new ImportOpticsProcessor(), importer);

      assertThat(compilation).failed();
      assertThat(compilation).hadErrorCount(1);
      assertThat(compilation)
          .hadErrorContaining(
              "type 'com.external.Customer' is not a record, sealed interface, enum, or class with"
                  + " wither methods.")
          .inFile(importer)
          .onLine(2);
      assertThat(compilation)
          .hadErrorContaining(
              "Make the type one of those shapes, or define an OpticsSpec interface for it. This"
                  + " compilation is at Java 11, where javac reads a record as a plain class and a"
                  + " sealed interface as an open one: if the type is a record or a sealed"
                  + " interface, compile "
                  + AT_RELEASE_25);
    }

    @Test
    @DisplayName("@ImportOptics at Java 16 says javac reads a sealed interface as an open one")
    void importOpticsNotesASealedInterfaceAtJava16() {
      Compilation compilation =
          compiledAt(16, new ImportOpticsProcessor(), importer("com.external.Shape"));

      assertThat(compilation).failed();
      assertThat(compilation).hadErrorCount(1);
      assertThat(compilation).hadErrorContaining(SEALED_AT_JAVA_16);
    }

    @Test
    @DisplayName("@ImportOptics imports a sealed interface at Java 17")
    void importOpticsImportsASealedInterfaceAtJava17() {
      Compilation compilation =
          compiledAt(17, new ImportOpticsProcessor(), importer("com.external.Shape"));

      assertThat(compilation).succeeded();
      assertThat(compilation).generatedSourceFile("com.example.ShapePrisms");
    }

    @Test
    @DisplayName("@GenerateMapping at Java 16 says javac reads a sealed pair as open interfaces")
    void generateMappingNotesASealedPairAtJava16() {
      JavaFileObject spec =
          JavaFileObjects.forSourceString(
              "com.example.ShapeMapping",
              """
              package com.example;

              import com.external.Shape;
              import com.external.ShapeDto;
              import org.higherkindedj.optics.annotations.GenerateMapping;
              import org.higherkindedj.optics.annotations.MappingSpec;

              @GenerateMapping
              public interface ShapeMapping extends MappingSpec<Shape, ShapeDto> {}
              """);

      Compilation compilation = compiledAt(16, new MappingProcessor(), spec);

      assertThat(compilation).failed();
      assertThat(compilation).hadErrorCount(1);
      assertThat(compilation)
          .hadErrorContaining(
              "the MappingSpec type arguments of 'ShapeMapping' must both be records, or both"
                  + " sealed interfaces.")
          .inFile(spec)
          .onLine(9);
      assertThat(compilation).hadErrorContaining(SEALED_AT_JAVA_16);
    }

    @Test
    @DisplayName("@GenerateMapping at Java 16 says javac reads a oneof's sealed type as open")
    void generateMappingNotesAOneofTypeAtJava16() {
      JavaFileObject spec =
          JavaFileObjects.forSourceString(
              "com.example.Doc",
              """
              package com.example;

              import com.external.Kind;
              import com.google.protobuf.Value;
              import org.higherkindedj.optics.annotations.GenerateMapping;
              import org.higherkindedj.optics.annotations.MappingSpec;

              record Doc(Kind kind) {}

              @GenerateMapping
              interface DocMapping extends MappingSpec<Doc, Value> {}
              """);

      Compilation compilation = compiledAt(16, new MappingProcessor(), spec);

      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "domain field 'Doc.kind' is Kind, and names the oneof 'kind' of the protobuf-java"
                  + " message 'Value', which maps to a sealed interface or an Optional of one.");
      assertThat(compilation).hadErrorContaining(SEALED_AT_JAVA_16);
    }
  }

  @Nested
  @DisplayName("A sealed pair's Impl, which dispatches with a pattern switch, needs Java 21")
  class SealedDispatch {

    @Test
    @DisplayName(
        "@GenerateMapping refuses a sealed pair at Java 17, saying which release to compile at")
    void generateMappingRefusesASealedPairAtJava17() {
      Compilation compilation = compiledAt(17, new MappingProcessor(), SHAPE_MAPPINGS);

      assertThat(compilation).failed();
      assertThat(compilation).hadErrorCount(1);
      assertThat(compilation)
          .hadErrorContaining(
              "@GenerateMapping: this compilation is at Java 17, and the Impl of a sealed pair"
                  + " dispatches over its subtypes with a pattern switch. javac accepts that code"
                  + " from Java 21. Compile "
                  + AT_RELEASE_25)
          .inFile(SHAPE_MAPPINGS)
          .onLine(8);
    }

    @Test
    @DisplayName("@GenerateMapping refuses a sealed pair at Java 20")
    void generateMappingRefusesASealedPairAtJava20() {
      Compilation compilation = compiledAt(20, new MappingProcessor(), SHAPE_MAPPINGS);

      assertThat(compilation).failed();
      assertThat(compilation).hadErrorCount(1);
      assertThat(compilation)
          .hadErrorContaining("@GenerateMapping: this compilation is at Java 20")
          .inFile(SHAPE_MAPPINGS)
          .onLine(8);
    }

    @Test
    @DisplayName("a record nesting the refused pair adds no error of its own")
    void aRecordNestingTheRefusedPairAddsNoError() {
      JavaFileObject drawing =
          JavaFileObjects.forSourceString(
              "com.example.DrawingMapping",
              """
              package com.example;

              import com.external.Drawing;
              import com.external.DrawingDto;
              import org.higherkindedj.optics.annotations.GenerateMapping;
              import org.higherkindedj.optics.annotations.MappingSpec;

              @GenerateMapping
              interface DrawingMapping extends MappingSpec<Drawing, DrawingDto> {}
              """);

      Compilation compilation = compiledAt(17, new MappingProcessor(), SHAPE_MAPPINGS, drawing);

      assertThat(compilation).failed();
      assertThat(compilation).hadErrorCount(1);
      assertThat(compilation)
          .hadErrorContaining("@GenerateMapping: this compilation is at Java 17")
          .inFile(SHAPE_MAPPINGS)
          .onLine(8);
    }

    @Test
    @DisplayName("@GenerateMapping maps a sealed pair at Java 21")
    void generateMappingMapsASealedPairAtJava21() {
      Compilation compilation = compiledAt(21, new MappingProcessor(), SHAPE_MAPPINGS);

      assertThat(compilation).succeeded();
      assertThat(compilation).generatedSourceFile("com.example.ShapeMappingImpl");
    }
  }

  @Nested
  @DisplayName(
      "An error envelope's companion, which dispatches with a pattern switch, needs Java 21")
  class EnvelopeDispatch {

    @Test
    @DisplayName(
        "@GenerateErrorEnvelope refuses a hierarchy at Java 17, saying which release to compile at")
    void generateErrorEnvelopeRefusesAHierarchyAtJava17() {
      Compilation compilation = compiledAt(17, new ErrorEnvelopeProcessor(), PAYMENT_ERROR);

      assertThat(compilation).failed();
      assertThat(compilation).hadErrorCount(1);
      assertThat(compilation)
          .hadErrorContaining(
              "@GenerateErrorEnvelope: this compilation is at Java 17, and the companion of an"
                  + " error hierarchy dispatches over its variants with a pattern switch. javac"
                  + " accepts that code from Java 21. Compile "
                  + AT_RELEASE_25)
          .inFile(PAYMENT_ERROR)
          .onLine(9);
    }

    @Test
    @DisplayName("@GenerateErrorEnvelope refuses a hierarchy at Java 20")
    void generateErrorEnvelopeRefusesAHierarchyAtJava20() {
      Compilation compilation = compiledAt(20, new ErrorEnvelopeProcessor(), PAYMENT_ERROR);

      assertThat(compilation).failed();
      assertThat(compilation).hadErrorCount(1);
      assertThat(compilation)
          .hadErrorContaining("@GenerateErrorEnvelope: this compilation is at Java 20")
          .inFile(PAYMENT_ERROR)
          .onLine(9);
    }

    @Test
    @DisplayName("@GenerateErrorEnvelope writes the companion at Java 21")
    void generateErrorEnvelopeWritesTheCompanionAtJava21() {
      Compilation compilation = compiledAt(21, new ErrorEnvelopeProcessor(), PAYMENT_ERROR);

      assertThat(compilation).succeeded();
      assertThat(compilation).generatedSourceFile("com.example.PaymentErrors");
    }
  }

  @Nested
  @DisplayName(
      "An effect algebra's interpreter, which dispatches with a pattern switch, needs Java 21")
  class EffectDispatch {

    /** Fresh processors for each compilation, as each keeps the round's state. */
    private static List<Processor> both() {
      return List.of(new EffectAlgebraProcessor(), new ComposeEffectsProcessor());
    }

    @Test
    @DisplayName("@EffectAlgebra refuses an algebra at Java 17, saying which release to compile at")
    void effectAlgebraRefusesAnAlgebraAtJava17() {
      JavaFileObject console = algebra("ConsoleOp");

      Compilation compilation = compiledAt(17, new EffectAlgebraProcessor(), console);

      assertThat(compilation).failed();
      assertThat(compilation).hadErrorCount(1);
      assertThat(compilation)
          .hadErrorContaining(
              "@EffectAlgebra: this compilation is at Java 17, and the interpreter of an effect"
                  + " algebra dispatches over its operations with a pattern switch. javac accepts"
                  + " that code from Java 21. Compile "
                  + AT_RELEASE_25)
          .inFile(console)
          .onLine(8);
    }

    @Test
    @DisplayName("@EffectAlgebra refuses an algebra at Java 20")
    void effectAlgebraRefusesAnAlgebraAtJava20() {
      JavaFileObject console = algebra("ConsoleOp");

      Compilation compilation = compiledAt(20, new EffectAlgebraProcessor(), console);

      assertThat(compilation).failed();
      assertThat(compilation).hadErrorCount(1);
      assertThat(compilation)
          .hadErrorContaining("@EffectAlgebra: this compilation is at Java 20")
          .inFile(console)
          .onLine(8);
    }

    @Test
    @DisplayName(
        "@ComposeEffects names each refused algebra once, in place of compiling against its"
            + " missing Kind and Ops")
    void composeEffectsNamesEachRefusedAlgebra() {
      Compilation compilation =
          compiledAt(17, both(), classpath, algebra("ConsoleOp"), algebra("DbOp"), APP_EFFECTS);

      assertThat(compilation).failed();
      assertThat(compilation).hadErrorCount(4);
      assertThat(compilation)
          .hadErrorContaining(
              "@ComposeEffects field 'console' names com.example.ConsoleOp, which @EffectAlgebra"
                  + " rejects because this compilation is below Java 21, where its interpreter's"
                  + " pattern switch compiles, so its Kind and Ops are not generated.")
          .inFile(APP_EFFECTS)
          .onLine(6);
      assertThat(compilation)
          .hadErrorContaining("@ComposeEffects field 'db' names com.example.DbOp")
          .inFile(APP_EFFECTS)
          .onLine(6);
    }

    @Test
    @DisplayName("@ComposeEffects composes algebras from a jar at Java 17")
    void composeEffectsComposesAlgebrasFromAJarAtJava17(@TempDir Path jar) throws IOException {
      Compilation algebras =
          javac()
              .withProcessors(new EffectAlgebraProcessor())
              .compile(algebra("ConsoleOp"), algebra("DbOp"));
      assertThat(algebras).succeeded();

      Compilation compilation =
          compiledAt(
              17, both(), classpathWith(classes, classDirectory(algebras, jar)), APP_EFFECTS);

      assertThat(compilation).succeeded();
      assertThat(compilation).generatedSourceFile("com.example.AppEffectsSupport");
    }

    @Test
    @DisplayName("@EffectAlgebra writes the interpreter at Java 21")
    void effectAlgebraWritesTheInterpreterAtJava21() {
      Compilation compilation = compiledAt(21, new EffectAlgebraProcessor(), algebra("ConsoleOp"));

      assertThat(compilation).succeeded();
      assertThat(compilation).generatedSourceFile("com.example.ConsoleOpInterpreter");
    }
  }
}
