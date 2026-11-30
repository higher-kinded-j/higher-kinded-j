// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing;

import com.google.testing.compile.JavaFileObjects;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import javax.annotation.processing.Processor;
import javax.tools.Diagnostic;
import javax.tools.JavaFileObject;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Modules compiled together that declare the same package. javac writes a generated class into the
 * module declaring its package and cannot choose between two, so it refuses every file a processor
 * writes into that package, as it refuses a name already taken; each processor reports the shared
 * package rather than a collision.
 */
@DisplayName("Generated files in a package more than one module declares")
class SharedPackageModulesTest {

  private static final String PKG = "com.example.shared";

  private static final String SHARED =
      ": its package '"
          + PKG
          + "' is declared by more than one module being compiled ('billing', 'shipping').";

  /** One annotated type for each processor that writes into the annotated type's package. */
  private static final List<JavaFileObject> SOURCES =
      List.of(
          source("Contact", "public record Contact(String name) {}"),
          source("ContactDto", "public record ContactDto(String name) {}"),
          source(
              "ContactMapping",
              """
              import org.higherkindedj.optics.annotations.GenerateMapping;
              import org.higherkindedj.optics.annotations.MappingSpec;

              @GenerateMapping
              public interface ContactMapping extends MappingSpec<Contact, ContactDto> {}
              """),
          source("Named", "public record Named(String id) {}"),
          source("Titled", "public record Titled(String title) {}"),
          source("Card", "public record Card(String id, String title) {}"),
          source(
              "CardMerge",
              """
              import org.higherkindedj.optics.annotations.GenerateMerge;

              @GenerateMerge
              public interface CardMerge {
                Card merge(Named named, Titled titled);
              }
              """),
          source("FooErrorContext", "public record FooErrorContext(String orderId) {}"),
          source(
              "FooError",
              """
              import org.higherkindedj.hkt.error.ErrorEnvelope;
              import org.higherkindedj.optics.annotations.GenerateErrorEnvelope;

              @GenerateErrorEnvelope
              public sealed interface FooError {
                ErrorEnvelope<FooErrorContext> envelope();

                record SystemHalted(ErrorEnvelope<FooErrorContext> envelope) implements FooError {}
              }
              """),
          source(
              "Solo",
              """
              import org.higherkindedj.optics.annotations.GenerateAssembly;

              @GenerateAssembly
              public record Solo(String a) {}
              """),
          source(
              "Spot",
              """
              import org.higherkindedj.optics.annotations.GenerateLenses;

              @GenerateLenses
              public record Spot(int x) {}
              """));

  /** How each processor's error opens, naming the class it could not write. */
  private static final List<String> WRITTEN =
      List.of(
          "@GenerateMapping: could not write the generated class '" + PKG + ".ContactMappingImpl'",
          "@GenerateMerge: could not write the generated class '" + PKG + ".CardMergeImpl'",
          "@GenerateErrorEnvelope: could not write the generated class '" + PKG + ".FooErrors'",
          "@GenerateAssembly: could not write the generated class '" + PKG + ".SoloAssembly'",
          "@GenerateLenses: could not write the generated class '" + PKG + ".SpotLenses'");

  @TempDir Path tmp;

  private static JavaFileObject source(String simpleName, String body) {
    return JavaFileObjects.forSourceString(
        PKG + "." + simpleName, "package " + PKG + ";\n\n" + body);
  }

  @Test
  @DisplayName("each processor names the shared package, never a name already taken")
  void eachProcessorNamesTheSharedPackage() throws IOException {
    assertEachProcessorNamesTheSharedPackage(Map.of("billing", SOURCES, "shipping", SOURCES));
  }

  @Test
  @DisplayName("a module declaring the package by its package-info alone still shares it")
  void aPackageInfoAloneDeclaresThePackage() throws IOException {
    assertEachProcessorNamesTheSharedPackage(
        Map.of(
            "billing",
            List.of(JavaFileObjects.forSourceString(PKG + ".package-info", "package " + PKG + ";")),
            "shipping",
            SOURCES));
  }

  @Test
  @DisplayName(
      "where the compiler cannot say which file a type came from, each processor quotes the Filer,"
          + " naming no shared package")
  void eachProcessorQuotesTheFilerWithoutAFileObjectLookup() throws IOException {
    // Which modules declare the package in source is the compiler's to say; one that cannot say
    // leaves each processor quoting what the Filer refused.
    List<String> errors =
        errors(
            GeneratorTestHelper.withoutFileObjectLookup(
                new MappingProcessor(),
                new MergeProcessor(),
                new ErrorEnvelopeProcessor(),
                new AssemblyProcessor(),
                new LensProcessor()),
            Map.of("billing", SOURCES, "shipping", SOURCES));
    WRITTEN.forEach(
        written ->
            Assertions.assertThat(errors)
                .anySatisfy(
                    error ->
                        Assertions.assertThat(error)
                            .startsWith(
                                written
                                    + ". The Filer refused it: Cannot determine target module."
                                    + " Where another class has that name, ")
                            .endsWith(
                                "; otherwise check the package the class is written into against"
                                    + " the packages and modules being compiled, then rebuild.")));
    Assertions.assertThat(errors)
        .allSatisfy(error -> Assertions.assertThat(error).doesNotContain("more than one module"));
  }

  /** The error messages of compiling {@code modules} together with {@code processors}. */
  private List<String> errors(
      List<? extends Processor> processors, Map<String, List<JavaFileObject>> modules)
      throws IOException {
    return GeneratorTestHelper.compileModules(tmp, processors, modules).stream()
        .filter(diagnostic -> diagnostic.getKind() == Diagnostic.Kind.ERROR)
        .map(diagnostic -> diagnostic.getMessage(null))
        .toList();
  }

  private void assertEachProcessorNamesTheSharedPackage(Map<String, List<JavaFileObject>> modules)
      throws IOException {
    List<String> errors =
        errors(
            List.of(
                new MappingProcessor(),
                new MergeProcessor(),
                new ErrorEnvelopeProcessor(),
                new AssemblyProcessor(),
                new LensProcessor()),
            modules);
    Assertions.assertThat(errors)
        .allSatisfy(
            error ->
                Assertions.assertThat(error)
                    .contains("Declare the package in only one of those modules")
                    .doesNotContain("already exists"));
    WRITTEN.forEach(
        written ->
            Assertions.assertThat(errors).anyMatch(error -> error.startsWith(written + SHARED)));
  }
}
