// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;
import static org.higherkindedj.optics.processing.GeneratorTestHelper.assertGeneratedCodeContains;
import static org.higherkindedj.optics.processing.GeneratorTestHelper.assertGeneratedCodeContainsRaw;
import static org.higherkindedj.optics.processing.GeneratorTestHelper.assertGeneratedCodeDoesNotContain;
import static org.higherkindedj.optics.processing.GeneratorTestHelper.classDirectory;
import static org.higherkindedj.optics.processing.GeneratorTestHelper.classpathWith;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import javax.tools.JavaFileObject;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@DisplayName("FocusProcessor Navigator Generation Tests")
public class FocusProcessorNavigatorTest {

  @Nested
  @DisplayName("Basic Navigator Generation")
  class BasicNavigatorGeneration {

    @Test
    @DisplayName("should generate navigator class for navigable field")
    void shouldGenerateNavigatorClassForNavigableField() {
      final JavaFileObject companySource =
          JavaFileObjects.forSourceString(
              "com.example.Company",
              """
              package com.example;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Company(String name, Address headquarters) {}
              """);

      final JavaFileObject addressSource =
          JavaFileObjects.forSourceString(
              "com.example.Address",
              """
              package com.example;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Address(String street, String city) {}
              """);

      // Expected: Navigator method returns navigator instead of FocusPath
      final String expectedNavigatorMethod =
          """
          public static HeadquartersNavigator<Company> headquarters() {
          """;

      // Expected: Navigator inner class
      final String expectedNavigatorClass =
          """
          public static final class HeadquartersNavigator<S> extends NavigatorFocusPath<S, Address> {
          """;

      // Expected: built from the path it is
      final String expectedConstructor =
          """
          public HeadquartersNavigator(FocusPath<S, Address> path) {
              super(path);
          }
          """;

      // Expected: Navigation methods for Address fields
      final String expectedStreetNavigation =
          """
          public FocusPath<S, String> street() {
          """;

      final String expectedCityNavigation =
          """
          public FocusPath<S, String> city() {
          """;

      Compilation compilation =
          javac().withProcessors(new FocusProcessor()).compile(companySource, addressSource);

      assertThat(compilation).succeeded();

      final String generatedClassName = "com.example.CompanyFocus";
      assertGeneratedCodeContains(compilation, generatedClassName, expectedNavigatorMethod);
      assertGeneratedCodeContains(compilation, generatedClassName, expectedNavigatorClass);
      assertGeneratedCodeContains(compilation, generatedClassName, expectedConstructor);
      assertGeneratedCodeContains(compilation, generatedClassName, expectedStreetNavigation);
      assertGeneratedCodeContains(compilation, generatedClassName, expectedCityNavigation);
    }

    @Test
    @DisplayName("should generate standard FocusPath for non-navigable fields")
    void shouldGenerateStandardFocusPathForNonNavigableFields() {
      final JavaFileObject companySource =
          JavaFileObjects.forSourceString(
              "com.example.Company",
              """
              package com.example;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Company(String name, int employeeCount) {}
              """);

      // Non-navigable fields should still get standard FocusPath methods
      final String expectedNameMethod =
          """
          public static FocusPath<Company, String> name() {
          """;

      final String expectedCountMethod =
          """
          public static FocusPath<Company, Integer> employeeCount() {
          """;

      Compilation compilation = javac().withProcessors(new FocusProcessor()).compile(companySource);

      assertThat(compilation).succeeded();

      final String generatedClassName = "com.example.CompanyFocus";
      assertGeneratedCodeContains(compilation, generatedClassName, expectedNameMethod);
      assertGeneratedCodeContains(compilation, generatedClassName, expectedCountMethod);
    }

    @Test
    @DisplayName("should not generate navigators when generateNavigators is false")
    void shouldNotGenerateNavigatorsWhenDisabled() {
      final JavaFileObject companySource =
          JavaFileObjects.forSourceString(
              "com.example.Company",
              """
              package com.example;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = false)
              public record Company(String name, Address headquarters) {}
              """);

      final JavaFileObject addressSource =
          JavaFileObjects.forSourceString(
              "com.example.Address",
              """
              package com.example;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus
              public record Address(String street, String city) {}
              """);

      // Should generate standard FocusPath, not navigator
      final String expectedStandardMethod =
          """
          public static FocusPath<Company, Address> headquarters() {
          """;

      Compilation compilation =
          javac().withProcessors(new FocusProcessor()).compile(companySource, addressSource);

      assertThat(compilation).succeeded();

      final String generatedClassName = "com.example.CompanyFocus";
      assertGeneratedCodeContains(compilation, generatedClassName, expectedStandardMethod);
    }
  }

  @Nested
  @DisplayName("Inherited Path Methods")
  class InheritedPathMethods {

    @Test
    @DisplayName("should inherit the path's methods rather than declare them")
    void shouldInheritThePathsMethods() {
      final JavaFileObject companySource =
          JavaFileObjects.forSourceString(
              "com.example.Company",
              """
              package com.example;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Company(String name, Address headquarters) {}
              """);

      final JavaFileObject addressSource =
          JavaFileObjects.forSourceString(
              "com.example.Address",
              """
              package com.example;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Address(String street, String city) {}
              """);

      Compilation compilation =
          javac().withProcessors(new FocusProcessor()).compile(companySource, addressSource);

      assertThat(compilation).succeeded();

      // NavigatorFocusPath forwards get, set, modify, toPath and the rest, each final.
      final String generatedClassName = "com.example.CompanyFocus";
      assertGeneratedCodeContains(
          compilation,
          generatedClassName,
          "public static final class HeadquartersNavigator<S> extends NavigatorFocusPath<S, Address>");
      assertGeneratedCodeDoesNotContain(
          compilation, generatedClassName, "public Address get(S source)");
      assertGeneratedCodeDoesNotContain(compilation, generatedClassName, "delegate");
    }
  }

  @Nested
  @DisplayName("Depth Limiting")
  class DepthLimiting {

    @Test
    @DisplayName("should respect maxNavigatorDepth setting")
    void shouldRespectMaxNavigatorDepth() {
      final JavaFileObject level1Source =
          JavaFileObjects.forSourceString(
              "com.example.Level1",
              """
              package com.example;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true, maxNavigatorDepth = 1)
              public record Level1(String name, Level2 nested) {}
              """);

      final JavaFileObject level2Source =
          JavaFileObjects.forSourceString(
              "com.example.Level2",
              """
              package com.example;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Level2(String value, Level3 deeper) {}
              """);

      final JavaFileObject level3Source =
          JavaFileObjects.forSourceString(
              "com.example.Level3",
              """
              package com.example;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Level3(String data) {}
              """);

      Compilation compilation =
          javac()
              .withProcessors(new FocusProcessor())
              .compile(level1Source, level2Source, level3Source);

      assertThat(compilation).succeeded();

      // Level1Focus should have a navigator for Level2
      final String expectedNestedNavigator =
          """
          public static NestedNavigator<Level1> nested() {
          """;

      assertGeneratedCodeContains(compilation, "com.example.Level1Focus", expectedNestedNavigator);
    }
  }

  @Nested
  @DisplayName("Field Filtering")
  class FieldFiltering {

    @Test
    @DisplayName("should only include fields specified in includeFields")
    void shouldOnlyIncludeSpecifiedFields() {
      final JavaFileObject companySource =
          JavaFileObjects.forSourceString(
              "com.example.Company",
              """
              package com.example;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true, includeFields = {"headquarters"})
              public record Company(String name, Address headquarters, Address backup) {}
              """);

      final JavaFileObject addressSource =
          JavaFileObjects.forSourceString(
              "com.example.Address",
              """
              package com.example;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Address(String street, String city) {}
              """);

      Compilation compilation =
          javac().withProcessors(new FocusProcessor()).compile(companySource, addressSource);

      assertThat(compilation).succeeded();

      // Should have navigator for headquarters
      final String expectedHeadquartersNavigator =
          """
          public static HeadquartersNavigator<Company> headquarters() {
          """;

      // backup should be standard FocusPath (not in includeFields)
      final String expectedBackupStandard =
          """
          public static FocusPath<Company, Address> backup() {
          """;

      assertGeneratedCodeContains(
          compilation, "com.example.CompanyFocus", expectedHeadquartersNavigator);
      assertGeneratedCodeContains(compilation, "com.example.CompanyFocus", expectedBackupStandard);
    }

    @Test
    @DisplayName("should exclude fields specified in excludeFields")
    void shouldExcludeSpecifiedFields() {
      final JavaFileObject companySource =
          JavaFileObjects.forSourceString(
              "com.example.Company",
              """
              package com.example;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true, excludeFields = {"backup"})
              public record Company(String name, Address headquarters, Address backup) {}
              """);

      final JavaFileObject addressSource =
          JavaFileObjects.forSourceString(
              "com.example.Address",
              """
              package com.example;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Address(String street, String city) {}
              """);

      Compilation compilation =
          javac().withProcessors(new FocusProcessor()).compile(companySource, addressSource);

      assertThat(compilation).succeeded();

      // Should have navigator for headquarters (not excluded)
      final String expectedHeadquartersNavigator =
          """
          public static HeadquartersNavigator<Company> headquarters() {
          """;

      // backup should be standard FocusPath (excluded)
      final String expectedBackupStandard =
          """
          public static FocusPath<Company, Address> backup() {
          """;

      assertGeneratedCodeContains(
          compilation, "com.example.CompanyFocus", expectedHeadquartersNavigator);
      assertGeneratedCodeContains(compilation, "com.example.CompanyFocus", expectedBackupStandard);
    }
  }

  @Nested
  @DisplayName("Path Type Widening")
  class PathTypeWidening {

    @Test
    @DisplayName("should detect PathKind correctly for regular types")
    void shouldDetectPathKindForRegularTypes() {
      // This tests that regular types result in FOCUS path kind
      final JavaFileObject companySource =
          JavaFileObjects.forSourceString(
              "com.example.Company",
              """
              package com.example;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Company(String name, Address headquarters) {}
              """);

      final JavaFileObject addressSource =
          JavaFileObjects.forSourceString(
              "com.example.Address",
              """
              package com.example;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Address(String street, String city) {}
              """);

      Compilation compilation =
          javac().withProcessors(new FocusProcessor()).compile(companySource, addressSource);

      assertThat(compilation).succeeded();

      // Navigation through FocusPath should return FocusPath
      final String expectedFocusPathReturn =
          """
          public FocusPath<S, String> street() {
          """;

      assertGeneratedCodeContains(compilation, "com.example.CompanyFocus", expectedFocusPathReturn);
    }
  }

  @Nested
  @DisplayName("Nested Navigation")
  class NestedNavigation {

    @Test
    @DisplayName("should generate navigation for deeply nested types")
    void shouldGenerateNavigationForDeeplyNestedTypes() {
      final JavaFileObject companySource =
          JavaFileObjects.forSourceString(
              "com.example.Company",
              """
              package com.example;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true, maxNavigatorDepth = 3)
              public record Company(String name, Department mainDept) {}
              """);

      final JavaFileObject departmentSource =
          JavaFileObjects.forSourceString(
              "com.example.Department",
              """
              package com.example;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Department(String name, Team leadTeam) {}
              """);

      final JavaFileObject teamSource =
          JavaFileObjects.forSourceString(
              "com.example.Team",
              """
              package com.example;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Team(String name, int size) {}
              """);

      Compilation compilation =
          javac()
              .withProcessors(new FocusProcessor())
              .compile(companySource, departmentSource, teamSource);

      assertThat(compilation).succeeded();

      // Company should have MainDeptNavigator
      final String expectedMainDeptNavigator =
          """
          public static MainDeptNavigator<Company> mainDept() {
          """;

      assertGeneratedCodeContains(
          compilation, "com.example.CompanyFocus", expectedMainDeptNavigator);
    }
  }

  @Nested
  @DisplayName("SPI-Aware Navigator Path Widening")
  class SpiAwareNavigatorPathWidening {

    @Test
    @DisplayName("should widen navigator field to TraversalPath for Map fields via SPI")
    void shouldWidenNavigatorFieldToTraversalPathForMapViaSpi() {
      // When a navigator's target record has a Map field, the navigation method for that
      // field should return TraversalPath (Map is recognised via MapValueGenerator SPI)
      final JavaFileObject companySource =
          JavaFileObjects.forSourceString(
              "com.example.Company",
              """
              package com.example;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Company(String name, Address headquarters) {}
              """);

      final JavaFileObject addressSource =
          JavaFileObjects.forSourceString(
              "com.example.Address",
              """
              package com.example;

              import org.higherkindedj.optics.annotations.GenerateFocus;
              import java.util.Map;

              @GenerateFocus(generateNavigators = true, widenCollections = true)
              public record Address(String street, Map<String, String> metadata) {}
              """);

      Compilation compilation =
          javac().withProcessors(new FocusProcessor()).compile(companySource, addressSource);

      assertThat(compilation).succeeded();

      // Inside HeadquartersNavigator, the metadata() method should return TraversalPath
      // with the inner value type (Map values are String), because Map is recognised as
      // ZERO_OR_MORE by the SPI and Address widens its collections.
      final String expectedMetadataTraversal =
          """
          public TraversalPath<S, String> metadata() {
          """;

      assertGeneratedCodeContains(
          compilation, "com.example.CompanyFocus", expectedMetadataTraversal);
      // The static method on the declaring record reports the same path type.
      assertGeneratedCodeContains(
          compilation, "com.example.AddressFocus", "TraversalPath<Address, String> metadata()");
    }

    @Test
    @DisplayName("should leave a Map field a FocusPath in a navigator without widenCollections")
    void shouldLeaveMapFieldAFocusPathWithoutWidenCollections() {
      final JavaFileObject companySource =
          JavaFileObjects.forSourceString(
              "com.example.Company",
              """
              package com.example;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Company(String name, Address headquarters) {}
              """);

      final JavaFileObject addressSource =
          JavaFileObjects.forSourceString(
              "com.example.Address",
              """
              package com.example;

              import org.higherkindedj.optics.annotations.GenerateFocus;
              import java.util.Map;

              @GenerateFocus(generateNavigators = true)
              public record Address(String street, Map<String, String> metadata) {}
              """);

      Compilation compilation =
          javac().withProcessors(new FocusProcessor()).compile(companySource, addressSource);

      assertThat(compilation).succeeded();

      // A ZERO_OR_MORE SPI container is left un-widened until the record that declares it says
      // otherwise, and the navigator reads that record's setting rather than its own (#719).
      assertGeneratedCodeContains(
          compilation, "com.example.CompanyFocus", "FocusPath<S, Map<String, String>> metadata()");
      assertGeneratedCodeContains(
          compilation,
          "com.example.AddressFocus",
          "FocusPath<Address, Map<String, String>> metadata()");
    }

    @Test
    @DisplayName("should widen navigator field to AffinePath for Either fields via SPI")
    void shouldWidenNavigatorFieldToAffinePathForEitherViaSpi() {
      // When a navigator's target record has an Either field, the navigation method should
      // return AffinePath (Either is recognised via EitherGenerator SPI with ZERO_OR_ONE)
      final JavaFileObject companySource =
          JavaFileObjects.forSourceString(
              "com.example.Company",
              """
              package com.example;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Company(String name, Address headquarters) {}
              """);

      final JavaFileObject addressSource =
          JavaFileObjects.forSourceString(
              "com.example.Address",
              """
              package com.example;

              import org.higherkindedj.optics.annotations.GenerateFocus;
              import org.higherkindedj.hkt.either.Either;

              @GenerateFocus(generateNavigators = true)
              public record Address(String street, Either<String, String> validated) {}
              """);

      Compilation compilation =
          javac().withProcessors(new FocusProcessor()).compile(companySource, addressSource);

      assertThat(compilation).succeeded();

      // Inside HeadquartersNavigator, the validated() method should return AffinePath
      // with the inner type (Either<String,String> focuses on String at index 1),
      // because Either is recognised as ZERO_OR_ONE by the SPI and the navigator
      // applies .some(opticExpr) to unwrap.
      final String expectedEitherAffine =
          """
          public AffinePath<S, String> validated() {
          """;

      assertGeneratedCodeContains(compilation, "com.example.CompanyFocus", expectedEitherAffine);
    }

    @Test
    @DisplayName("should widen navigator field to AffinePath for Try fields via SPI")
    void shouldWidenNavigatorFieldToAffinePathForTryViaSpi() {
      final JavaFileObject companySource =
          JavaFileObjects.forSourceString(
              "com.example.Company",
              """
              package com.example;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Company(String name, Address headquarters) {}
              """);

      final JavaFileObject addressSource =
          JavaFileObjects.forSourceString(
              "com.example.Address",
              """
              package com.example;

              import org.higherkindedj.optics.annotations.GenerateFocus;
              import org.higherkindedj.hkt.trymonad.Try;

              @GenerateFocus(generateNavigators = true)
              public record Address(String street, Try<String> verifiedCity) {}
              """);

      Compilation compilation =
          javac().withProcessors(new FocusProcessor()).compile(companySource, addressSource);

      assertThat(compilation).succeeded();

      // Try<String> focuses on String (the success type), so the navigator method
      // returns AffinePath with the inner type after applying .some(opticExpr).
      final String expectedTryAffine =
          """
          public AffinePath<S, String> verifiedCity() {
          """;

      assertGeneratedCodeContains(compilation, "com.example.CompanyFocus", expectedTryAffine);
    }

    @Test
    @DisplayName("should widen navigator field to AffinePath for Validated fields via SPI")
    void shouldWidenNavigatorFieldToAffinePathForValidatedViaSpi() {
      final JavaFileObject companySource =
          JavaFileObjects.forSourceString(
              "com.example.Company",
              """
              package com.example;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Company(String name, Address headquarters) {}
              """);

      final JavaFileObject addressSource =
          JavaFileObjects.forSourceString(
              "com.example.Address",
              """
              package com.example;

              import org.higherkindedj.optics.annotations.GenerateFocus;
              import org.higherkindedj.hkt.validated.Validated;

              @GenerateFocus(generateNavigators = true)
              public record Address(String street, Validated<String, String> checkedCity) {}
              """);

      Compilation compilation =
          javac().withProcessors(new FocusProcessor()).compile(companySource, addressSource);

      assertThat(compilation).succeeded();

      // Validated<String, String> focuses on String (the valid type at index 1),
      // so the navigator method returns AffinePath with the inner type.
      final String expectedValidatedAffine =
          """
          public AffinePath<S, String> checkedCity() {
          """;

      assertGeneratedCodeContains(compilation, "com.example.CompanyFocus", expectedValidatedAffine);
    }

    @Test
    @DisplayName("should widen SPI AFFINE and TRAVERSAL fields within the same navigator")
    void shouldWidenMultipleSpiFieldsWithinNavigator() {
      // A navigable record with both AFFINE (Either) and TRAVERSAL (Map) SPI fields.
      // Inside the navigator, each field should have the correct widened return type.
      final JavaFileObject companySource =
          JavaFileObjects.forSourceString(
              "com.example.Company",
              """
              package com.example;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Company(String name, Address headquarters) {}
              """);

      final JavaFileObject addressSource =
          JavaFileObjects.forSourceString(
              "com.example.Address",
              """
              package com.example;

              import org.higherkindedj.optics.annotations.GenerateFocus;
              import org.higherkindedj.hkt.either.Either;
              import java.util.Map;

              @GenerateFocus(generateNavigators = true, widenCollections = true)
              public record Address(
                  String street,
                  Either<String, String> validated,
                  Map<String, String> metadata) {}
              """);

      Compilation compilation =
          javac().withProcessors(new FocusProcessor()).compile(companySource, addressSource);

      assertThat(compilation).succeeded();

      // Inside HeadquartersNavigator (FOCUS tier):
      // validated() should be AffinePath with inner type (Either focuses on String at index 1)
      final String expectedEitherAffine =
          """
          public AffinePath<S, String> validated() {
          """;

      // metadata() should be TraversalPath with inner value type (Map focuses on String at index 1)
      final String expectedMapTraversal =
          """
          public TraversalPath<S, String> metadata() {
          """;

      assertGeneratedCodeContains(compilation, "com.example.CompanyFocus", expectedEitherAffine);
      assertGeneratedCodeContains(compilation, "com.example.CompanyFocus", expectedMapTraversal);
    }

    @Test
    @DisplayName("should widen to AffinePath for Either field via SPI")
    void shouldWidenToAffinePathForEitherField() {
      final JavaFileObject companySource =
          JavaFileObjects.forSourceString(
              "com.example.Company",
              """
              package com.example;

              import org.higherkindedj.optics.annotations.GenerateFocus;
              import org.higherkindedj.hkt.either.Either;

              @GenerateFocus(generateNavigators = true)
              public record Company(String name, Either<String, Address> result) {}
              """);

      final JavaFileObject addressSource =
          JavaFileObjects.forSourceString(
              "com.example.Address",
              """
              package com.example;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Address(String street, String city) {}
              """);

      Compilation compilation =
          javac().withProcessors(new FocusProcessor()).compile(companySource, addressSource);

      assertThat(compilation).succeeded();

      // The navigator for an Either field is an AffinePath
      final String expectedNavigatorClass =
          """
          public static final class ResultNavigator<S> extends NavigatorAffinePath<S, Address> {
          """;

      assertGeneratedCodeContains(compilation, "com.example.CompanyFocus", expectedNavigatorClass);
    }
  }

  @Nested
  @DisplayName("Javadoc Generation")
  class JavadocGeneration {

    @Test
    @DisplayName("should include navigator note in class javadoc when enabled")
    void shouldIncludeNavigatorNoteInJavadoc() {
      final JavaFileObject companySource =
          JavaFileObjects.forSourceString(
              "com.example.Company",
              """
              package com.example;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Company(String name, Address headquarters) {}
              """);

      final JavaFileObject addressSource =
          JavaFileObjects.forSourceString(
              "com.example.Address",
              """
              package com.example;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Address(String street, String city) {}
              """);

      Compilation compilation =
          javac().withProcessors(new FocusProcessor()).compile(companySource, addressSource);

      assertThat(compilation).succeeded();

      // The Javadoc should mention navigator classes (use raw assertion to preserve comments)
      final String expectedJavadocNote = "navigator classes for fluent cross-type navigation";

      assertGeneratedCodeContainsRaw(compilation, "com.example.CompanyFocus", expectedJavadocNote);
    }
  }

  @Nested
  @DisplayName("Cross-Package Navigator Generation")
  class CrossPackageNavigatorGeneration {

    @Test
    @DisplayName("should compile when navigator references record in different package")
    void shouldCompileWithCrossPackageNavigator() {
      // Record in package org.example.a
      final JavaFileObject recordASource =
          JavaFileObjects.forSourceString(
              "org.example.a.MyRecordInA",
              """
              package org.example.a;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record MyRecordInA(String someField) {}
              """);

      // Record in package org.example.b that references the record in org.example.a
      final JavaFileObject recordBSource =
          JavaFileObjects.forSourceString(
              "org.example.b.MyRecordInB",
              """
              package org.example.b;

              import org.higherkindedj.optics.annotations.GenerateFocus;
              import org.example.a.MyRecordInA;

              @GenerateFocus(generateNavigators = true)
              public record MyRecordInB(MyRecordInA crossReference) {}
              """);

      Compilation compilation =
          javac().withProcessors(new FocusProcessor()).compile(recordASource, recordBSource);

      // The critical assertion: the generated code must compile successfully.
      // Before the fix, the generated MyRecordInBFocus referenced MyRecordInAFocus
      // without importing it, causing a compilation error.
      assertThat(compilation).succeeded();
    }

    @Test
    @DisplayName("should generate import for cross-package Focus class in navigator via statement")
    void shouldGenerateImportForCrossPackageFocusClass() {
      final JavaFileObject addressSource =
          JavaFileObjects.forSourceString(
              "org.example.a.Address",
              """
              package org.example.a;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Address(String street, String city) {}
              """);

      final JavaFileObject companySource =
          JavaFileObjects.forSourceString(
              "org.example.b.Company",
              """
              package org.example.b;

              import org.higherkindedj.optics.annotations.GenerateFocus;
              import org.example.a.Address;

              @GenerateFocus(generateNavigators = true)
              public record Company(String name, Address headquarters) {}
              """);

      Compilation compilation =
          javac().withProcessors(new FocusProcessor()).compile(addressSource, companySource);

      assertThat(compilation).succeeded();

      // Verify the generated code imports AddressFocus from the other package
      assertGeneratedCodeContainsRaw(
          compilation, "org.example.b.CompanyFocus", "import org.example.a.AddressFocus;");

      // Verify the navigator's via statement references AddressFocus (not unqualified)
      assertGeneratedCodeContainsRaw(
          compilation, "org.example.b.CompanyFocus", "AddressFocus.street()");

      assertGeneratedCodeContainsRaw(
          compilation, "org.example.b.CompanyFocus", "AddressFocus.city()");
    }

    @Test
    @DisplayName("should compile with deeply nested cross-package navigation")
    void shouldCompileWithDeeplyNestedCrossPackageNavigation() {
      final JavaFileObject citySource =
          JavaFileObjects.forSourceString(
              "org.example.geo.City",
              """
              package org.example.geo;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record City(String name, int population) {}
              """);

      final JavaFileObject addressSource =
          JavaFileObjects.forSourceString(
              "org.example.contact.Address",
              """
              package org.example.contact;

              import org.higherkindedj.optics.annotations.GenerateFocus;
              import org.example.geo.City;

              @GenerateFocus(generateNavigators = true)
              public record Address(String street, City city) {}
              """);

      final JavaFileObject personSource =
          JavaFileObjects.forSourceString(
              "org.example.people.Person",
              """
              package org.example.people;

              import org.higherkindedj.optics.annotations.GenerateFocus;
              import org.example.contact.Address;

              @GenerateFocus(generateNavigators = true, maxNavigatorDepth = 3)
              public record Person(String name, Address home) {}
              """);

      Compilation compilation =
          javac()
              .withProcessors(new FocusProcessor())
              .compile(citySource, addressSource, personSource);

      // Must compile: Person -> Address (different package) -> City (yet another package)
      assertThat(compilation).succeeded();

      // PersonFocus should import AddressFocus
      assertGeneratedCodeContainsRaw(
          compilation,
          "org.example.people.PersonFocus",
          "import org.example.contact.AddressFocus;");
    }
  }

  /**
   * A record annotated in one module stays navigable from another module's {@code Focus}, because
   * {@code @GenerateFocus} is retained in the class file. A navigator into such a record composes
   * what that record's own module published, read from its generated {@code Focus} class, so it
   * agrees with the dependency however the dependency was built. Where it cannot be completed the
   * processor says why in a note against the field.
   */
  @Nested
  @DisplayName("Across a class-file boundary")
  class AcrossAClassFileBoundary {

    @TempDir Path tmp;

    private static final JavaFileObject ADDRESS =
        JavaFileObjects.forSourceString(
            "com.upstream.Address",
            """
            package com.upstream;

            import org.higherkindedj.optics.annotations.GenerateFocus;

            @GenerateFocus(generateNavigators = true)
            public record Address(String street, String city) {}
            """);

    private static final JavaFileObject COMPANY =
        JavaFileObjects.forSourceString(
            "com.downstream.Company",
            """
            package com.downstream;

            import com.upstream.Address;
            import org.higherkindedj.optics.annotations.GenerateFocus;

            @GenerateFocus(generateNavigators = true)
            public record Company(String name, Address headquarters) {}
            """);

    private static final JavaFileObject LEAF =
        JavaFileObjects.forSourceString(
            "com.up.Leaf",
            """
            package com.up;

            import org.higherkindedj.optics.annotations.GenerateFocus;

            @GenerateFocus(generateNavigators = true)
            public record Leaf(String value) {}
            """);

    private static final JavaFileObject NODE =
        JavaFileObjects.forSourceString(
            "com.up.Node",
            """
            package com.up;

            import org.higherkindedj.optics.annotations.GenerateFocus;

            @GenerateFocus(generateNavigators = true)
            public record Node(String name, Leaf leaf) {}
            """);

    private static final JavaFileObject ROOT =
        JavaFileObjects.forSourceString(
            "com.down.Root",
            """
            package com.down;

            import com.up.Node;
            import org.higherkindedj.optics.annotations.GenerateFocus;

            @GenerateFocus(generateNavigators = true)
            public record Root(String id, Node node) {}
            """);

    private static final JavaFileObject MONEY =
        JavaFileObjects.forSourceString(
            "com.a.Money",
            """
            package com.a;

            public record Money(long cents) {}
            """);

    private static final JavaFileObject BOXED =
        JavaFileObjects.forSourceString(
            "com.upstream.Boxed",
            """
            package com.upstream;

            import org.higherkindedj.optics.annotations.GenerateFocus;

            @GenerateFocus(generateNavigators = true)
            public record Boxed<T>(T value) {}
            """);

    private static JavaFileObject shelf(String component) {
      return JavaFileObjects.forSourceString(
          "com.downstream.Shelf",
          """
          package com.downstream;

          import com.upstream.Boxed;
          import org.higherkindedj.optics.annotations.GenerateFocus;

          @GenerateFocus(generateNavigators = true)
          public record Shelf(%s boxed) {}
          """
              .formatted(component));
    }

    /** Compiles one module, with or without the processor, against other modules' class files. */
    private static Compilation compile(
        boolean processor, List<Path> dependencies, JavaFileObject... sources) {
      return (processor ? javac().withProcessors(new FocusProcessor()) : javac().withProcessors())
          .withClasspath(classpathWith(dependencies.toArray(Path[]::new)))
          .compile(sources);
    }

    /** Compiles a module that must succeed and lays its class files out as a jar would be. */
    private Path module(
        String name, boolean processor, List<Path> dependencies, JavaFileObject... sources)
        throws IOException {
      Compilation compilation = compile(processor, dependencies, sources);
      assertThat(compilation).succeeded();
      return classDirectory(compilation, tmp.resolve(name));
    }

    private static String source(Compilation compilation, String name) throws IOException {
      return compilation.generatedSourceFile(name).orElseThrow().getCharContent(true).toString();
    }

    @Test
    @DisplayName("a dependency's annotated record is navigable, as a sibling source file is")
    void aDependencysRecordIsNavigable() throws IOException {
      Compilation downstream =
          compile(true, List.of(module("upstream", true, List.of(), ADDRESS)), COMPANY);
      assertThat(downstream).succeeded();

      final String focus = "com.downstream.CompanyFocus";
      assertGeneratedCodeContains(
          downstream, focus, "public static HeadquartersNavigator<Company> headquarters() {");
      assertGeneratedCodeContains(
          downstream,
          focus,
          "public static final class HeadquartersNavigator<S> extends NavigatorFocusPath<S, Address> {");
      assertGeneratedCodeContains(downstream, focus, "public FocusPath<S, String> street() {");
      assertGeneratedCodeContains(downstream, focus, "public FocusPath<S, String> city() {");
    }

    @Test
    @DisplayName("a navigator across the boundary is the one a single compilation generates")
    void aNavigatorAgreesWithOneCompilation() throws IOException {
      JavaFileObject node =
          JavaFileObjects.forSourceString(
              "com.up.Node",
              """
              package com.up;

              import java.util.List;
              import java.util.Optional;
              import org.higherkindedj.optics.annotations.GenerateFocus;
              import org.jspecify.annotations.Nullable;

              @GenerateFocus(generateNavigators = true)
              public record Node(
                  String name,
                  Leaf leaf,
                  List<String> tags,
                  Optional<Leaf> spare,
                  List<@Nullable String> maybes) {}
              """);
      Compilation across =
          compile(true, List.of(module("upstream", true, List.of(), LEAF, node)), ROOT);
      Compilation together = compile(true, List.of(), LEAF, node, ROOT);
      assertThat(across).succeeded();
      assertThat(together).succeeded();

      // The dependency's own nested navigator is composed by the name it published, every tier
      // reads the same from its companion as from the analysis a single compilation runs, and a
      // type-use annotation on an element survives the read.
      assertGeneratedCodeContains(
          across, "com.down.RootFocus", "public NodeFocus.LeafNavigator<S> leaf() {");
      Assertions.assertThat(source(across, "com.down.RootFocus"))
          .contains("TraversalPath<S, @Nullable String> maybes()")
          .isEqualTo(source(together, "com.down.RootFocus"));
    }

    @Test
    @DisplayName("a widened component of a dependency's record keeps its own path type")
    void aWidenedComponentKeepsItsPathType() throws IOException {
      JavaFileObject depot =
          JavaFileObjects.forSourceString(
              "com.upstream.Depot",
              """
              package com.upstream;

              import java.util.List;
              import java.util.Optional;
              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Depot(String code, List<String> tags, Optional<String> note) {}
              """);
      JavaFileObject region =
          JavaFileObjects.forSourceString(
              "com.downstream.Region",
              """
              package com.downstream;

              import com.upstream.Depot;
              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Region(Depot depot) {}
              """);
      Compilation downstream =
          compile(true, List.of(module("upstream", true, List.of(), depot)), region);
      assertThat(downstream).succeeded();

      final String focus = "com.downstream.RegionFocus";
      assertGeneratedCodeContains(downstream, focus, "public TraversalPath<S, String> tags() {");
      assertGeneratedCodeContains(downstream, focus, "public AffinePath<S, String> note() {");
    }

    @Test
    @DisplayName("a Kind component composes the path type its own module's @TraverseField decided")
    void aKindComponentComposesThePublishedPathType() throws IOException {
      JavaFileObject crate =
          JavaFileObjects.forSourceString(
              "com.upstream.Crate",
              """
              package com.upstream;

              import org.higherkindedj.hkt.Kind;
              import org.higherkindedj.hkt.list.ListKind;
              import org.higherkindedj.optics.annotations.GenerateFocus;
              import org.higherkindedj.optics.annotations.KindSemantics;
              import org.higherkindedj.optics.annotations.TraverseField;

              @GenerateFocus(generateNavigators = true)
              public record Crate(
                  String label,
                  @TraverseField(
                      traverse = "org.higherkindedj.hkt.list.ListTraverse.INSTANCE",
                      semantics = KindSemantics.ZERO_OR_ONE)
                  Kind<ListKind.Witness, String> items) {}
              """);
      JavaFileObject yard =
          JavaFileObjects.forSourceString(
              "com.downstream.Yard",
              """
              package com.downstream;

              import com.upstream.Crate;
              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Yard(Crate crate) {}
              """);
      Compilation upstream = compile(true, List.of(), crate);
      assertThat(upstream).succeeded();
      // The semantics override makes the dependency's own method an AffinePath, where the
      // registry alone would say TraversalPath.
      assertGeneratedCodeContains(
          upstream, "com.upstream.CrateFocus", "public static AffinePath<Crate, String> items() {");

      Compilation downstream =
          compile(true, List.of(classDirectory(upstream, tmp.resolve("upstream"))), yard);
      // The consumer reads the path type from the method the dependency published rather than
      // analysing the component again.
      assertThat(downstream).succeeded();
      assertGeneratedCodeContains(
          downstream, "com.downstream.YardFocus", "public AffinePath<S, String> items() {");
    }

    @Test
    @DisplayName("a dependency's own settings decide what a consumer composes")
    void aDependencysSettingsReachItsConsumers() throws IOException {
      JavaFileObject node =
          JavaFileObjects.forSourceString(
              "com.up.Node",
              """
              package com.up;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true, excludeFields = "leaf")
              public record Node(String name, Leaf leaf) {}
              """);
      Compilation downstream =
          compile(true, List.of(module("upstream", true, List.of(), LEAF, node)), ROOT);
      assertThat(downstream).succeeded();

      // The dependency chose no navigator for 'leaf', so it published a plain path, and that is
      // what the consumer composes.
      assertGeneratedCodeContains(
          downstream, "com.down.RootFocus", "public FocusPath<S, Leaf> leaf() {");
      assertGeneratedCodeDoesNotContain(downstream, "com.down.RootFocus", "LeafNavigator");
    }

    @Test
    @DisplayName("a dependency that published a plain path is composed as one")
    void aPublishedPlainPathIsComposedAsOne() throws IOException {
      Compilation node =
          compile(true, List.of(module("leaf-without", false, List.of(), LEAF)), NODE);
      assertThat(node).succeeded();
      // Leaf had no companion when Node was built, so Node published a plain path for it.
      assertGeneratedCodeContains(
          node, "com.up.NodeFocus", "public static FocusPath<Node, Leaf> leaf() {");

      Compilation downstream =
          compile(
              true,
              List.of(
                  classDirectory(node, tmp.resolve("node")),
                  module("leaf-with", true, List.of(), LEAF)),
              ROOT);
      // Leaf is navigable from here, so working the shape out again would compose a
      // LeafNavigator that Node's companion does not have.
      assertThat(downstream).succeeded();
      assertGeneratedCodeContains(
          downstream, "com.down.RootFocus", "public FocusPath<S, Leaf> leaf() {");
      assertGeneratedCodeDoesNotContain(downstream, "com.down.RootFocus", "LeafNavigator");
    }

    @Test
    @DisplayName("a dependency that published a navigator is composed as one")
    void aPublishedNavigatorIsComposedAsOne() throws IOException {
      Compilation node = compile(true, List.of(module("leaf-with", true, List.of(), LEAF)), NODE);
      assertThat(node).succeeded();
      assertGeneratedCodeContains(
          node, "com.up.NodeFocus", "public static LeafNavigator<Node> leaf() {");

      Compilation downstream =
          compile(
              true,
              List.of(
                  classDirectory(node, tmp.resolve("node")),
                  module("leaf-without", false, List.of(), LEAF)),
              ROOT);
      // LeafFocus is not visible from here, so working the shape out again would compose a plain
      // path over a method that returns a navigator.
      assertThat(downstream).succeeded();
      assertGeneratedCodeContains(
          downstream, "com.down.RootFocus", "public NodeFocus.LeafNavigator<S> leaf() {");
    }

    @Test
    @DisplayName("a field naming a type this module cannot see is left out, with a note")
    void aFieldThisModuleCannotSeeIsLeftOut() throws IOException {
      JavaFileObject invoice =
          JavaFileObjects.forSourceString(
              "com.b.Invoice",
              """
              package com.b;

              import com.a.Money;
              import java.lang.annotation.ElementType;
              import java.lang.annotation.Target;
              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Invoice(String reference, Money total, @Invoice.Rounded Money due) {
                @Target(ElementType.TYPE_USE)
                public @interface Rounded {}
              }
              """);
      JavaFileObject ledger =
          JavaFileObjects.forSourceString(
              "com.c.Ledger",
              """
              package com.c;

              import com.b.Invoice;
              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Ledger(String id, Invoice invoice) {}
              """);
      Path money = module("a", false, List.of(), MONEY);
      // Only Invoice's module is on the consumer's classpath: Money is its implementation detail.
      Compilation downstream =
          compile(true, List.of(module("b", true, List.of(money), invoice)), ledger);
      assertThat(downstream).succeeded();

      final String focus = "com.c.LedgerFocus";
      assertGeneratedCodeContains(downstream, focus, "public FocusPath<S, String> reference() {");
      assertGeneratedCodeDoesNotContain(downstream, focus, "total()");
      assertThat(downstream)
          .hadNoteContaining(
              "Navigator for field 'invoice' has no 'total' method: com.b.InvoiceFocus.total()"
                  + " names com.a.Money, which is not on this module's compile classpath");
      // An annotated use is named as the type it annotates, package and all.
      assertThat(downstream)
          .hadNoteContaining(
              "Navigator for field 'invoice' has no 'due' method: com.b.InvoiceFocus.due()"
                  + " names com.a.Money, which is not on this module's compile classpath");
    }

    @Test
    @DisplayName("a companion older than its record leaves the new field out, with a note")
    void aStaleCompanionLeavesTheNewFieldOut() throws IOException {
      JavaFileObject before =
          JavaFileObjects.forSourceString(
              "com.up.Parcel",
              """
              package com.up;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Parcel(String label) {}
              """);
      JavaFileObject after =
          JavaFileObjects.forSourceString(
              "com.up.Parcel",
              """
              package com.up;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Parcel(String label, String weight) {}
              """);
      JavaFileObject depot =
          JavaFileObjects.forSourceString(
              "com.down.Depot",
              """
              package com.down;

              import com.up.Parcel;
              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Depot(Parcel parcel) {}
              """);
      Path published = module("published", true, List.of(), before);
      // Parcel changed and was recompiled without regenerating its companion; the newer record
      // comes first on the classpath.
      Path recompiled = module("recompiled", false, List.of(), after);
      Compilation downstream = compile(true, List.of(recompiled, published), depot);
      assertThat(downstream).succeeded();

      final String focus = "com.down.DepotFocus";
      assertGeneratedCodeContains(downstream, focus, "public FocusPath<S, String> label() {");
      assertGeneratedCodeDoesNotContain(downstream, focus, "weight()");
      assertThat(downstream)
          .hadNoteContaining(
              "Navigator for field 'parcel' has no 'weight' method: com.up.ParcelFocus has no"
                  + " public static weight() returning a path or navigator over Parcel");
    }

    @Test
    @DisplayName("a companion of another shape is read for what it publishes, not assumed")
    void aCompanionOfAnotherShapeIsReadNotAssumed() throws IOException {
      JavaFileObject box =
          JavaFileObjects.forSourceString(
              "com.h.Box",
              """
              package com.h;

              public record Box(String value) {}
              """);
      JavaFileObject crate =
          JavaFileObjects.forSourceString(
              "com.h.Crate",
              """
              package com.h;

              public record Crate(String value) {}
              """);
      JavaFileObject thing =
          JavaFileObjects.forSourceString(
              "com.h.Thing",
              """
              package com.h;

              import com.a.Money;
              import java.util.List;
              import java.util.Map;
              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Thing(
                  String label,
                  List<?> anything,
                  int count,
                  List<String> names,
                  Map<String, String> pairs,
                  String elsewhere,
                  String remark,
                  String generic,
                  Money[] amounts,
                  List<? extends Money> upper,
                  List<? super Money> lower,
                  Box box,
                  Crate crate,
                  String shelf,
                  String inner,
                  String pair,
                  String raw,
                  String spare,
                  String hidden,
                  String tag,
                  String sketch,
                  String mark,
                  String deepish,
                  String bounded,
                  String tied,
                  String loose) {}
              """);
      // Stands in for a companion something other than hkj-processor wrote: each method meets one
      // way a published method can fail to be named, or composed, from generated code elsewhere.
      JavaFileObject thingFocus =
          JavaFileObjects.forSourceString(
              "com.h.ThingFocus",
              """
              package com.h;

              import com.a.Money;
              import java.util.List;
              import java.util.Map;
              import org.higherkindedj.optics.focus.AffinePath;
              import org.higherkindedj.optics.focus.FocusPath;

              public final class ThingFocus {
                private ThingFocus() {}

                public static FocusPath<Thing, Integer> label(String ignored) { return null; }
                public static FocusPath<Thing, String> label() { return null; }
                public static FocusPath<Thing, List<?>> anything() { return null; }

                public static int count() { return 0; }
                public static List<String> names() { return null; }
                public static Map<Thing, String> pairs() { return null; }
                public static FocusPath<Box, String> elsewhere() { return null; }
                public FocusPath<Thing, String> remark() { return null; }
                public static <T> FocusPath<Thing, T> generic() { return null; }

                public static FocusPath<Thing, Money[]> amounts() { return null; }
                public static FocusPath<Thing, List<? extends Money>> upper() { return null; }
                public static FocusPath<Thing, List<? super Money>> lower() { return null; }

                public static BoxNavigator<Thing> box() { return null; }
                public static CrateNavigator<Thing> crate() { return null; }
                public static ShelfNavigator<Thing> shelf() { return null; }
                public static InnerNavigator<Thing> inner() { return null; }
                public static PairNavigator<Thing, Thing> pair() { return null; }
                @SuppressWarnings("rawtypes")
                public static RawNavigator raw() { return null; }
                public static SpareNavigator<Box> spare() { return null; }
                public static HiddenNavigator<Thing> hidden() { return null; }
                public static TagNavigator<Thing> tag() { return null; }
                public static SketchNavigator<Thing> sketch() { return null; }
                public static MarkNavigator<Thing> mark() { return null; }
                public static DeepishNavigator<Thing, FocusPath<Thing, String>> deepish() {
                  return null;
                }
                public static BoundedNavigator<Thing> bounded() { return null; }
                public static TiedNavigator<Thing, Thing> tied() { return null; }
                public static LooseNavigator<Thing, Long> loose() { return null; }

                public static final class BoxNavigator<S> {}

                public static final class CrateNavigator<S> {
                  public String get() { return null; }
                  public FocusPath<S, Integer> toPath(int ignored) { return null; }
                  public FocusPath<S, Money> toPath() { return null; }
                }

                public interface ShelfNavigator<S> {
                  FocusPath<S, String> toPath();
                }

                public final class InnerNavigator<S> {
                  public FocusPath<S, String> toPath() { return null; }
                }

                public static final class PairNavigator<S, T> {
                  public FocusPath<S, String> toPath() { return null; }
                }

                public static final class RawNavigator<S> {
                  public FocusPath<S, String> toPath() { return null; }
                }

                public static final class SpareNavigator<S> {
                  public SpareNavigator(FocusPath<S, String> path) {}
                  public FocusPath<S, String> toPath() { return null; }
                }

                public static final class HiddenNavigator<S> {
                  FocusPath<S, String> toPath() { return null; }
                }

                public static final class TagNavigator<S> {
                  private TagNavigator(FocusPath<S, String> path) {}
                  public TagNavigator(FocusPath<S, String> first, FocusPath<S, String> second) {}
                  public TagNavigator(AffinePath<S, String> path) {}
                  public FocusPath<S, String> toPath() { return null; }
                }

                public abstract static class SketchNavigator<S> {
                  public SketchNavigator(FocusPath<S, String> path) {}
                  public FocusPath<S, String> toPath() { return null; }
                }

                public static final class MarkNavigator<S> {
                  public MarkNavigator(FocusPath<S, Integer> path) {}
                  public FocusPath<S, String> toPath() { return null; }
                }

                public static final class DeepishNavigator<S, P extends FocusPath<S, String>> {
                  public DeepishNavigator(P path) {}
                  public P toPath() { return null; }
                }

                // The source of a hop's path is a type variable with no bound, which meets neither.
                public static final class BoundedNavigator<S extends Thing> {
                  public BoundedNavigator(FocusPath<S, String> path) {}
                  public FocusPath<S, String> toPath() { return null; }
                }

                public static final class TiedNavigator<S, T extends S> {
                  public TiedNavigator(FocusPath<S, String> path) {}
                  public FocusPath<S, String> toPath() { return null; }
                }

                // T is named by nothing the constructor takes, so the return type alone fixes it.
                public static final class LooseNavigator<S, T> {
                  public LooseNavigator(FocusPath<S, String> path) {}
                  public FocusPath<S, String> toPath() { return null; }
                }
              }
              """);
      JavaFileObject holder =
          JavaFileObjects.forSourceString(
              "com.c.Holder",
              """
              package com.c;

              import com.h.Thing;
              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Holder(Thing thing) {}
              """);
      Path money = module("a", false, List.of(), MONEY);
      Path things = module("h", false, List.of(money), box, crate, thing, thingFocus);
      Compilation downstream = compile(true, List.of(things), holder);
      assertThat(downstream).succeeded();

      final String focus = "com.c.HolderFocus";
      assertGeneratedCodeContains(downstream, focus, "public FocusPath<S, String> label() {");
      assertGeneratedCodeContains(downstream, focus, "public FocusPath<S, List<?>> anything() {");
      assertGeneratedCodeContains(
          downstream, focus, "public ThingFocus.LooseNavigator<S, Long> loose() {");
      for (String unrecognised :
          List.of(
              "count",
              "names",
              "pairs",
              "elsewhere",
              "remark",
              "generic",
              "box",
              "shelf",
              "inner",
              "pair",
              "raw",
              "spare",
              "hidden",
              "tag",
              "sketch",
              "mark",
              "deepish",
              "bounded",
              "tied")) {
        assertGeneratedCodeDoesNotContain(downstream, focus, " " + unrecognised + "()");
        assertThat(downstream)
            .hadNoteContaining(
                "has no '"
                    + unrecognised
                    + "' method: com.h.ThingFocus has no public static "
                    + unrecognised
                    + "() returning a path or navigator over Thing");
      }
      for (String unresolvable : List.of("amounts", "upper", "lower", "crate")) {
        assertGeneratedCodeDoesNotContain(downstream, focus, " " + unresolvable + "()");
        assertThat(downstream)
            .hadNoteContaining(
                "has no '"
                    + unresolvable
                    + "' method: com.h.ThingFocus."
                    + unresolvable
                    + "() names com.a.Money");
      }
      // The navigator's forms leave the same fields out, and do not note them again.
      assertGeneratedCodeContains(downstream, focus, "final class TraversalForm<");
      for (String missing : List.of("count", "deepish", "amounts", "crate")) {
        Assertions.assertThat(downstream.notes())
            .extracting(note -> note.getMessage(null))
            .filteredOn(message -> message.contains("has no '" + missing + "' method"))
            .hasSize(1);
      }
    }

    @Test
    @DisplayName("a hop that widens the path hands on the form a dependency's navigator published")
    void aWideningHopHandsOnAPublishedForm() throws IOException {
      JavaFileObject depot =
          JavaFileObjects.forSourceString(
              "com.down.Depot",
              """
              package com.down;

              import com.up.Node;
              import java.util.List;
              import java.util.Optional;
              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Depot(List<Node> nodes, Optional<Node> spare) {}
              """);
      Compilation across =
          compile(true, List.of(module("upstream", true, List.of(), LEAF, NODE)), depot);
      Compilation together = compile(true, List.of(), LEAF, NODE, depot);
      assertThat(across).succeeded();
      assertThat(together).succeeded();

      // NodeFocus.LeafNavigator holds a FocusPath, and each hop below lands on a wider path, so it
      // hands on the form of that navigator the dependency published, as one compilation does.
      assertGeneratedCodeContains(
          across,
          "com.down.DepotFocus",
          "public NodeFocus.LeafNavigator.TraversalForm<S> leaf() {");
      assertGeneratedCodeContains(
          across, "com.down.DepotFocus", "public NodeFocus.LeafNavigator.AffineForm<S> leaf() {");
      Assertions.assertThat(source(across, "com.down.DepotFocus"))
          .isEqualTo(source(together, "com.down.DepotFocus"));
    }

    @Test
    @DisplayName("a form missing from a dependency's class files leaves only that hop composed")
    void aMissingFormClassFileLeavesOnlyThatHopComposed() throws IOException {
      JavaFileObject depot =
          JavaFileObjects.forSourceString(
              "com.down.Depot",
              """
              package com.down;

              import com.up.Node;
              import java.util.List;
              import java.util.Optional;
              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Depot(List<Node> nodes, Optional<Node> spare) {}
              """);
      Compilation upstream = compile(true, List.of(), LEAF, NODE);
      assertThat(upstream).succeeded();
      // A stripped jar can leave out a class nothing in its own module refers to.
      Path stripped =
          GeneratorTestHelper.classDirectoryWithout(
              upstream, tmp.resolve("stripped"), "com.up.NodeFocus$LeafNavigator$TraversalForm");

      Compilation downstream = compile(true, List.of(stripped), depot);

      assertThat(downstream).succeeded();
      assertGeneratedCodeContains(
          downstream, "com.down.DepotFocus", "public TraversalPath<S, Leaf> leaf() {");
      assertGeneratedCodeContains(
          downstream,
          "com.down.DepotFocus",
          "public NodeFocus.LeafNavigator.AffineForm<S> leaf() {");
    }

    @Test
    @DisplayName("a form bounded by a type this module cannot see is handed on as its navigator's")
    void aFormBoundedByAnUnseenTypeIsHandedOnAsItsNavigators() throws IOException {
      JavaFileObject unit =
          JavaFileObjects.forSourceString(
              "com.a.Unit",
              """
              package com.a;

              public interface Unit<X> {}
              """);
      JavaFileObject usd =
          JavaFileObjects.forSourceString(
              "com.up.Usd",
              """
              package com.up;

              import com.a.Money;
              import java.util.function.Supplier;

              public class Usd implements Supplier<Money> {
                @Override public Money get() { return new Money(1); }
              }
              """);
      JavaFileObject batch =
          JavaFileObjects.forSourceString(
              "com.up.Batch",
              """
              package com.up;

              import com.a.Money;
              import java.util.function.Supplier;
              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Batch<T extends Supplier<? extends Money>>(String label) {}
              """);
      JavaFileObject depot =
          JavaFileObjects.forSourceString(
              "com.up.Depot",
              """
              package com.up;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Depot(Batch<Usd> batch) {}
              """);
      JavaFileObject yard =
          JavaFileObjects.forSourceString(
              "com.h.Yard",
              """
              package com.h;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Yard(String lot, String gate) {}
              """);
      JavaFileObject yardFocus =
          JavaFileObjects.forSourceString(
              "com.h.YardFocus",
              """
              package com.h;

              import com.a.Unit;
              import java.util.List;
              import org.higherkindedj.optics.focus.FocusPath;
              import org.higherkindedj.optics.focus.TraversalPath;

              public final class YardFocus {
                private YardFocus() {}

                public static LotNavigator<Yard, ?> lot() { return null; }
                public static GateNavigator<Yard, Long> gate() { return null; }

                public static final class LotNavigator<S, T extends List<? extends Unit<T>>> {
                  public LotNavigator(FocusPath<S, String> path) {}
                  public FocusPath<S, String> toPath() { return null; }

                  public static final class TraversalForm<S, T extends List<? extends Unit<T>>> {
                    public TraversalForm(TraversalPath<S, String> path) {}
                    public TraversalPath<S, String> toPath() { return null; }
                  }
                }

                // Its form accepts less than it does, by a type the consumer cannot see.
                public static final class GateNavigator<S, T> {
                  public GateNavigator(FocusPath<S, String> path) {}
                  public FocusPath<S, String> toPath() { return null; }

                  public static final class TraversalForm<S, T extends Unit<T>> {
                    public TraversalForm(TraversalPath<S, String> path) {}
                    public TraversalPath<S, String> toPath() { return null; }
                  }
                }
              }
              """);
      JavaFileObject fleet =
          JavaFileObjects.forSourceString(
              "com.down.Fleet",
              """
              package com.down;

              import com.h.Yard;
              import com.up.Depot;
              import java.util.List;
              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Fleet(List<Depot> depots, List<Yard> yards) {}
              """);
      Path hidden = module("a", false, List.of(), MONEY, unit);
      Path upstream = module("up", true, List.of(hidden), usd, batch, depot);
      Path companions = module("h", false, List.of(hidden), yard, yardFocus);

      Compilation downstream = compile(true, List.of(upstream, companions), fleet);

      assertThat(downstream).succeeded();
      // A hop names the form with an argument in place of its parameter, and never the bound.
      assertGeneratedCodeContains(
          downstream,
          "com.down.FleetFocus",
          "public DepotFocus.BatchNavigator.TraversalForm<S, Usd> batch() {");
      assertGeneratedCodeContains(
          downstream,
          "com.down.FleetFocus",
          "public YardFocus.LotNavigator.TraversalForm<S, ?> lot() {");
      assertGeneratedCodeContains(
          downstream, "com.down.FleetFocus", "public TraversalPath<S, String> gate() {");
    }

    @Test
    @DisplayName("a published navigator's forms are read for what they publish, not assumed")
    void aPublishedFormIsReadNotAssumed() throws IOException {
      JavaFileObject part =
          JavaFileObjects.forSourceString(
              "com.f.Part",
              """
              package com.f;

              public record Part(String code) {}
              """);
      JavaFileObject kit =
          JavaFileObjects.forSourceString(
              "com.f.Kit",
              """
              package com.f;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Kit(
                  Part good,
                  Part none,
                  Part stray,
                  Part arity,
                  Part hidden,
                  Part inner,
                  Part shape,
                  Part bare,
                  Part bound,
                  Part ranked,
                  Part open,
                  Part tier,
                  Part focus) {}
              """);
      // Stands in for a companion something other than hkj-processor wrote: each navigator is
      // composed as one, and each meets one way a nested class can fail to be its traversal form.
      JavaFileObject kitFocus =
          JavaFileObjects.forSourceString(
              "com.f.KitFocus",
              """
              package com.f;

              import java.time.LocalDate;
              import org.higherkindedj.optics.focus.AffinePath;
              import org.higherkindedj.optics.focus.FocusPath;
              import org.higherkindedj.optics.focus.TraversalPath;

              public final class KitFocus {
                private KitFocus() {}

                public static GoodNavigator<Kit> good() { return null; }
                public static NoneNavigator<Kit> none() { return null; }
                public static StrayNavigator<Kit> stray() { return null; }
                public static ArityNavigator<Kit> arity() { return null; }
                public static HiddenNavigator<Kit> hidden() { return null; }
                public static InnerNavigator<Kit> inner() { return null; }
                public static ShapeNavigator<Kit> shape() { return null; }
                public static BareNavigator<Kit> bare() { return null; }
                public static BoundNavigator<Kit> bound() { return null; }
                public static RankedNavigator<Kit, LocalDate> ranked() { return null; }
                public static OpenNavigator<Kit, ?> open() { return null; }
                public static TierNavigator<Kit> tier() { return null; }
                public static FocusNavigator<Kit> focus() { return null; }

                public static final class GoodNavigator<S> {
                  public GoodNavigator(FocusPath<S, Part> path) {}
                  public FocusPath<S, Part> toPath() { return null; }

                  public static final class TraversalForm<S> {
                    public TraversalForm(TraversalPath<S, Part> path) {}
                    public TraversalPath<S, Part> toPath() { return null; }
                  }
                }

                // Nests no forms at all.
                public static final class NoneNavigator<S> {
                  public NoneNavigator(FocusPath<S, Part> path) {}
                  public FocusPath<S, Part> toPath() { return null; }
                }

                public static final class StrayNavigator<S> {
                  public StrayNavigator(FocusPath<S, Part> path) {}
                  public FocusPath<S, Part> toPath() { return null; }

                  // The form name of a tier no narrower than the navigator's is never read.
                  public static final class FocusForm<S> {
                    public FocusForm(FocusPath<S, Part> path) {}
                    public FocusPath<S, Part> toPath() { return null; }
                  }
                }

                public static final class ArityNavigator<S> {
                  public ArityNavigator(FocusPath<S, Part> path) {}
                  public FocusPath<S, Part> toPath() { return null; }

                  public static final class TraversalForm<S, X> {
                    public TraversalForm(TraversalPath<S, Part> path) {}
                    public TraversalPath<S, Part> toPath() { return null; }
                  }
                }

                public static final class HiddenNavigator<S> {
                  public HiddenNavigator(FocusPath<S, Part> path) {}
                  public FocusPath<S, Part> toPath() { return null; }

                  static final class TraversalForm<S> {
                    public TraversalForm(TraversalPath<S, Part> path) {}
                    public TraversalPath<S, Part> toPath() { return null; }
                  }
                }

                // An inner class of a generic class, which javac cannot instantiate on its own.
                public static final class InnerNavigator<S> {
                  public InnerNavigator(FocusPath<S, Part> path) {}
                  public FocusPath<S, Part> toPath() { return null; }

                  public final class TraversalForm<T> {
                    public TraversalForm(TraversalPath<T, Part> path) {}
                    public TraversalPath<T, Part> toPath() { return null; }
                  }
                }

                public static final class ShapeNavigator<S> {
                  public ShapeNavigator(FocusPath<S, Part> path) {}
                  public FocusPath<S, Part> toPath() { return null; }

                  public interface TraversalForm<S> {
                    TraversalPath<S, Part> toPath();
                  }
                }

                public static final class BareNavigator<S> {
                  public BareNavigator(FocusPath<S, Part> path) {}
                  public FocusPath<S, Part> toPath() { return null; }

                  public static final class TraversalForm<S> {
                    public TraversalPath<S, Part> toPath() { return null; }
                  }
                }

                // Accepts fewer sources than its navigator does.
                public static final class BoundNavigator<S> {
                  public BoundNavigator(FocusPath<S, Part> path) {}
                  public FocusPath<S, Part> toPath() { return null; }

                  public static final class TraversalForm<S extends Number> {
                    public TraversalForm(TraversalPath<S, Part> path) {}
                    public TraversalPath<S, Part> toPath() { return null; }
                  }
                }

                // Its form's bound erases as its own does, and refuses a LocalDate, which is comparable
                // only as a ChronoLocalDate.
                public static final class RankedNavigator<S, T extends Comparable<? super T>> {
                  public RankedNavigator(FocusPath<S, Part> path) {}
                  public FocusPath<S, Part> toPath() { return null; }

                  public static final class TraversalForm<S, T extends Comparable<T>> {
                    public TraversalForm(TraversalPath<S, Part> path) {}
                    public TraversalPath<S, Part> toPath() { return null; }
                  }
                }

                // Its form accepts more than it does.
                public static final class OpenNavigator<S, T extends Comparable<? super T>> {
                  public OpenNavigator(FocusPath<S, Part> path) {}
                  public FocusPath<S, Part> toPath() { return null; }

                  public static final class TraversalForm<S, T> {
                    public TraversalForm(TraversalPath<S, Part> path) {}
                    public TraversalPath<S, Part> toPath() { return null; }
                  }
                }

                public static final class TierNavigator<S> {
                  public TierNavigator(FocusPath<S, Part> path) {}
                  public FocusPath<S, Part> toPath() { return null; }

                  public static final class TraversalForm<S> {
                    public TraversalForm(AffinePath<S, Part> path) {}
                    public AffinePath<S, Part> toPath() { return null; }
                  }
                }

                public static final class FocusNavigator<S> {
                  public FocusNavigator(FocusPath<S, Part> path) {}
                  public FocusPath<S, Part> toPath() { return null; }

                  public static final class TraversalForm<S> {
                    public TraversalForm(TraversalPath<S, String> path) {}
                    public TraversalPath<S, String> toPath() { return null; }
                  }
                }
              }
              """);
      JavaFileObject crate =
          JavaFileObjects.forSourceString(
              "com.c.Crate",
              """
              package com.c;

              import com.f.Kit;
              import java.util.List;
              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Crate(List<Kit> kits) {}
              """);
      Compilation downstream =
          compile(true, List.of(module("f", false, List.of(), part, kit, kitFocus)), crate);
      assertThat(downstream).succeeded();

      final String focus = "com.c.CrateFocus";
      assertGeneratedCodeContains(
          downstream, focus, "public KitFocus.GoodNavigator.TraversalForm<S> good() {");
      assertGeneratedCodeContains(
          downstream, focus, "public KitFocus.OpenNavigator.TraversalForm<S, ?> open() {");
      for (String formless :
          List.of(
              "none", "stray", "arity", "hidden", "inner", "shape", "bare", "bound", "ranked",
              "tier", "focus")) {
        assertGeneratedCodeContains(
            downstream, focus, "public TraversalPath<S, Part> " + formless + "() {");
      }
    }

    @Test
    @DisplayName("a dependency that never ran the processor gives no navigator, with a note")
    void aDependencyWithoutTheProcessorKeepsThePlainPath() throws IOException {
      // The annotation survives compilation, so it is present on a record whose module never
      // generated a Focus class. Navigating into it would compose a class nobody wrote.
      Compilation downstream =
          compile(true, List.of(module("upstream", false, List.of(), ADDRESS)), COMPANY);
      assertThat(downstream).succeeded();

      final String focus = "com.downstream.CompanyFocus";
      assertGeneratedCodeContains(
          downstream, focus, "public static FocusPath<Company, Address> headquarters() {");
      assertGeneratedCodeDoesNotContain(downstream, focus, "HeadquartersNavigator");
      assertThat(downstream)
          .hadNoteContaining(
              "Navigator for field 'headquarters' is not generated: com.upstream.Address carries"
                  + " @GenerateFocus, but no public com.upstream.AddressFocus is on this module's"
                  + " compile classpath");
      assertThat(downstream)
          .hadNoteContaining(
              "until then CompanyFocus.headquarters() returns FocusPath<Company, Address>.");
    }

    @Test
    @DisplayName("a companion this module cannot access is not composed, with a note")
    void aCompanionThisModuleCannotAccessIsNotComposed() throws IOException {
      JavaFileObject spot =
          JavaFileObjects.forSourceString(
              "com.hid.Spot",
              """
              package com.hid;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Spot(String name) {}
              """);
      // Present, but package-private, so generated code in another package cannot name it.
      JavaFileObject spotFocus =
          JavaFileObjects.forSourceString(
              "com.hid.SpotFocus",
              """
              package com.hid;

              import org.higherkindedj.optics.focus.FocusPath;

              final class SpotFocus {
                private SpotFocus() {}

                static FocusPath<Spot, String> name() { return null; }
              }
              """);
      JavaFileObject atlas =
          JavaFileObjects.forSourceString(
              "com.down.Atlas",
              """
              package com.down;

              import com.hid.Spot;
              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Atlas(Spot spot) {}
              """);
      Compilation downstream =
          compile(true, List.of(module("hid", false, List.of(), spot, spotFocus)), atlas);
      assertThat(downstream).succeeded();

      final String focus = "com.down.AtlasFocus";
      assertGeneratedCodeContains(
          downstream, focus, "public static FocusPath<Atlas, Spot> spot() {");
      assertGeneratedCodeDoesNotContain(downstream, focus, "SpotNavigator");
      assertThat(downstream)
          .hadNoteContaining(
              "but no public com.hid.SpotFocus is on this module's compile classpath");
    }

    @Test
    @DisplayName("an unpublished record inside a container the record widens draws the same note")
    void anUnpublishedElementDrawsTheSameNote() throws IOException {
      JavaFileObject directory =
          JavaFileObjects.forSourceString(
              "com.downstream.Directory",
              """
              package com.downstream;

              import com.upstream.Address;
              import java.util.Map;
              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Directory(Map<String, Address> offices) {}
              """);
      JavaFileObject wideDirectory =
          JavaFileObjects.forSourceString(
              "com.downstream.WideDirectory",
              """
              package com.downstream;

              import com.upstream.Address;
              import java.util.Map;
              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true, widenCollections = true)
              public record WideDirectory(Map<String, Address> offices) {}
              """);
      Compilation downstream =
          compile(
              true,
              List.of(module("upstream", false, List.of(), ADDRESS)),
              directory,
              wideDirectory);
      assertThat(downstream).succeeded();

      assertGeneratedCodeDoesNotContain(
          downstream, "com.downstream.DirectoryFocus", "OfficesNavigator");
      assertThat(downstream)
          .hadNoteContaining(
              "Navigator for field 'offices' is not generated: com.upstream.Address carries"
                  + " @GenerateFocus, but no public com.upstream.AddressFocus");
      // A navigator steps into the map only where the record widens it, so only WideDirectory has
      // a navigator to miss, and the note names the path its method returns.
      assertThat(downstream)
          .hadNoteContaining(
              "until then WideDirectoryFocus.offices() returns TraversalPath<WideDirectory,"
                  + " Address>.");
      Assertions.assertThat(downstream.notes())
          .extracting(note -> note.getMessage(null))
          .filteredOn(message -> message.contains("'offices'"))
          .hasSize(1);
    }

    @Test
    @DisplayName("a field the record itself excludes draws no note over an unpublished record")
    void anExcludedFieldDrawsNoNote() throws IOException {
      JavaFileObject company =
          JavaFileObjects.forSourceString(
              "com.downstream.Company",
              """
              package com.downstream;

              import com.upstream.Address;
              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true, excludeFields = "headquarters")
              public record Company(String name, Address headquarters) {}
              """);
      Compilation downstream =
          compile(true, List.of(module("upstream", false, List.of(), ADDRESS)), company);
      assertThat(downstream).succeeded();

      // The record turned this navigator off itself, so there is nothing to explain.
      Assertions.assertThat(downstream.notes())
          .noneMatch(note -> note.getMessage(null).contains("is not generated"));
    }

    @Test
    @DisplayName("an unpublished generic record draws the note when the field instantiates it")
    void anUnpublishedGenericRecordDrawsTheNote() throws IOException {
      Compilation downstream =
          compile(
              true, List.of(module("upstream", false, List.of(), BOXED)), shelf("Boxed<String>"));
      assertThat(downstream).succeeded();

      assertThat(downstream)
          .hadNoteContaining(
              "Navigator for field 'boxed' is not generated: com.upstream.Boxed carries"
                  + " @GenerateFocus, but no public com.upstream.BoxedFocus");
    }

    @Test
    @DisplayName("an unpublished generic record given a wildcard draws the wildcard's note")
    void anUnpublishedGenericRecordGivenAWildcardDrawsTheWildcardsNote() throws IOException {
      Compilation downstream =
          compile(true, List.of(module("upstream", false, List.of(), BOXED)), shelf("Boxed<?>"));
      assertThat(downstream).succeeded();

      // Boxed<?> gets no navigator even once Boxed's companion is published, so the note names the
      // wildcard as the reason. Writing the type it offers is not enough on its own, so the offer
      // names the companion that type would also need, rather than promising a navigator.
      assertThat(downstream)
          .hadNoteContaining(
              "Navigator for field 'boxed' is not generated: a navigator into Boxed has to name one"
                  + " type for each of its type parameters, which Boxed<?> does not.");
      assertThat(downstream)
          .hadNoteContaining(
              "Write Boxed<Object>, or another concrete instantiation, in place of Boxed<?>. A"
                  + " navigator into Boxed also needs a public com.upstream.BoxedFocus on this"
                  + " module's compile classpath: add hkj-processor to the annotation processor path"
                  + " of the module declaring Boxed, and rebuild it.");
      Assertions.assertThat(downstream.notes())
          .noneMatch(note -> note.getMessage(null).contains("no public com.upstream.BoxedFocus"));
    }

    @Test
    @DisplayName("a generic dependency's navigators compose as one compilation's do")
    void aGenericDependencysNavigatorsCompose() throws IOException {
      JavaFileObject inner =
          JavaFileObjects.forSourceString(
              "com.up.Inner",
              """
              package com.up;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Inner<T>(T value, Deep<T> deep, Leaf leaf) {}
              """);
      JavaFileObject deep =
          JavaFileObjects.forSourceString(
              "com.up.Deep",
              """
              package com.up;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Deep<X>(X found, String note) {}
              """);
      JavaFileObject outer =
          JavaFileObjects.forSourceString(
              "com.down.Outer",
              """
              package com.down;

              import com.up.Inner;
              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Outer(Inner<String> inner) {}
              """);
      Compilation across =
          compile(true, List.of(module("upstream", true, List.of(), LEAF, inner, deep)), outer);
      Compilation together = compile(true, List.of(), LEAF, inner, deep, outer);
      assertThat(across).succeeded();
      assertThat(together).succeeded();

      // The dependency's generic navigator is read from what its companion published, instantiated
      // with the navigator's own type variable, and its non-generic one beside it. So are their
      // forms, which the forms of Outer's own navigator hand on.
      Assertions.assertThat(source(across, "com.down.OuterFocus"))
          .contains("public InnerFocus.DeepNavigator<S, T> deep() {")
          .contains("public InnerFocus.LeafNavigator<S> leaf() {")
          .contains("public InnerFocus.DeepNavigator.TraversalForm<S, T> deep() {")
          .contains("public InnerFocus.LeafNavigator.AffineForm<S> leaf() {")
          .isEqualTo(source(together, "com.down.OuterFocus"));
    }

    @Test
    @DisplayName("a generic companion method under a type variable of another name is not composed")
    void aGenericMethodUnderOtherVariablesIsNotComposed() throws IOException {
      JavaFileObject tagged =
          JavaFileObjects.forSourceString(
              "com.h.Tagged",
              """
              package com.h;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Tagged<T>(T value, String label) {}
              """);
      // A navigator passes its own type variables, named as Tagged's, to the methods it composes,
      // and writes their results in those names: a method naming others is not one it can compose.
      JavaFileObject taggedFocus =
          JavaFileObjects.forSourceString(
              "com.h.TaggedFocus",
              """
              package com.h;

              import org.higherkindedj.optics.focus.FocusPath;

              public final class TaggedFocus {
                private TaggedFocus() {}

                public static <U> FocusPath<Tagged<U>, U> value() { return null; }
                public static <T> FocusPath<Tagged<T>, String> label() { return null; }
              }
              """);
      JavaFileObject shelf =
          JavaFileObjects.forSourceString(
              "com.c.Rack",
              """
              package com.c;

              import com.h.Tagged;
              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Rack(Tagged<String> tagged) {}
              """);
      Compilation downstream =
          compile(true, List.of(module("h", false, List.of(), tagged, taggedFocus)), shelf);
      assertThat(downstream).succeeded();

      final String focus = "com.c.RackFocus";
      assertGeneratedCodeContains(
          downstream, focus, "public static TaggedNavigator<Rack, String> tagged() {");
      assertGeneratedCodeContains(downstream, focus, "public FocusPath<S, String> label() {");
      assertGeneratedCodeDoesNotContain(downstream, focus, " value()");
      assertThat(downstream)
          .hadNoteContaining(
              "has no 'value' method: com.h.TaggedFocus has no public static value() returning a path"
                  + " or navigator over Tagged");
    }

    @Test
    @DisplayName("a generic companion method is composed where its bounds accept the target's")
    void aGenericMethodIsComposedWhereItsBoundsAcceptTheTargets() throws IOException {
      JavaFileObject ranked =
          JavaFileObjects.forSourceString(
              "com.h.Ranked",
              """
              package com.h;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Ranked<T extends Comparable<? super T>, U, V>(
                  String same, String spelled, String erased, String argument, String peer) {}
              """);
      JavaFileObject rough =
          JavaFileObjects.forSourceString(
              "com.h.Rough",
              """
              package com.h;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @SuppressWarnings("rawtypes")
              @GenerateFocus(generateNavigators = true)
              public record Rough<T extends Comparable>(String same, String argument) {}
              """);
      // Each method names the target's type parameters, and bounds them in its own way.
      JavaFileObject rankedFocus =
          JavaFileObjects.forSourceString(
              "com.h.RankedFocus",
              """
              package com.h;

              import org.higherkindedj.optics.focus.FocusPath;

              public final class RankedFocus {
                private RankedFocus() {}

                public static <T extends Comparable<? super T>, U, V>
                    FocusPath<Ranked<T, U, V>, String> same() { return null; }
                public static <T extends Object & Comparable<? super T>, U extends Object, V>
                    FocusPath<Ranked<T, U, V>, String> spelled() { return null; }
                public static <T extends Number & Comparable<? super T>, U, V>
                    FocusPath<Ranked<T, U, V>, String> erased() { return null; }
                public static <T extends Comparable<T>, U, V>
                    FocusPath<Ranked<T, U, V>, String> argument() { return null; }
                public static <T extends Comparable<? super T>, U, V extends U>
                    FocusPath<Ranked<T, U, V>, String> peer() { return null; }
              }
              """);
      JavaFileObject roughFocus =
          JavaFileObjects.forSourceString(
              "com.h.RoughFocus",
              """
              package com.h;

              import org.higherkindedj.optics.focus.FocusPath;

              public final class RoughFocus {
                private RoughFocus() {}

                @SuppressWarnings("rawtypes")
                public static <T extends Comparable> FocusPath<Rough<T>, String> same() {
                  return null;
                }
                public static <T extends Comparable<T>> FocusPath<Rough<T>, String> argument() {
                  return null;
                }
              }
              """);
      JavaFileObject league =
          JavaFileObjects.forSourceString(
              "com.c.League",
              """
              package com.c;

              import com.h.Ranked;
              import com.h.Rough;
              import java.util.List;
              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record League(List<Ranked<String, Long, Long>> ranked, Rough<String> rough) {}
              """);
      Path companions = module("h", false, List.of(), ranked, rough, rankedFocus, roughFocus);

      // A bound javac reaches only through an unchecked conversion is refused too, since composing
      // it would warn inside the generated class.
      Compilation downstream =
          javac()
              .withProcessors(new FocusProcessor())
              .withClasspath(classpathWith(companions))
              .withOptions("-Xlint:unchecked,rawtypes", "-Werror")
              .compile(league);

      assertThat(downstream).succeededWithoutWarnings();
      Assertions.assertThat(source(downstream, "com.c.LeagueFocus"))
          .contains("RankedFocus.<T, U, V>same()")
          .contains("RankedFocus.<T, U, V>spelled()")
          .contains("RoughFocus.<T>same()")
          .doesNotContain(" erased()", " argument()", " peer()");
      Assertions.assertThat(downstream.notes())
          .extracting(note -> note.getMessage(null))
          .containsExactlyInAnyOrder(
              tighterNote("ranked", "Ranked", "erased", "T by Number"),
              tighterNote("ranked", "Ranked", "argument", "T by Comparable<T>"),
              tighterNote("ranked", "Ranked", "peer", "V by U"),
              tighterNote("rough", "Rough", "argument", "T by Comparable<T>"));
    }

    /**
     * The note for a published method that bounds a type parameter more tightly than its target.
     */
    private static String tighterNote(String owner, String target, String field, String bounds) {
      return "Navigator for field '%s' has no '%s' method: com.h.%sFocus.%s() bounds %s, more tightly than %s does, so hkj-processor did not generate it from %s as it now is. Rebuild the module declaring %s with hkj-processor; if %sFocus is a class of your own, declare the type parameters of %s() as %s declares its own."
          .formatted(
              owner, field, target, field, bounds, target, target, target, target, field, target);
    }

    @Test
    @DisplayName("a companion method bounded by a type this module cannot see is left out")
    void aMethodBoundedByAnUnseenTypeIsLeftOut() throws IOException {
      JavaFileObject batch =
          JavaFileObjects.forSourceString(
              "com.h.Batch",
              """
              package com.h;

              import java.util.List;
              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Batch<T extends List<?>>(String label, String total) {}
              """);
      JavaFileObject batchFocus =
          JavaFileObjects.forSourceString(
              "com.h.BatchFocus",
              """
              package com.h;

              import com.a.Money;
              import java.util.List;
              import org.higherkindedj.optics.focus.FocusPath;

              public final class BatchFocus {
                private BatchFocus() {}

                public static <T extends List<?>> FocusPath<Batch<T>, String> label() {
                  return null;
                }
                public static <T extends List<? extends Money>> FocusPath<Batch<T>, String> total() {
                  return null;
                }
              }
              """);
      JavaFileObject run =
          JavaFileObjects.forSourceString(
              "com.c.Run",
              """
              package com.c;

              import com.h.Batch;
              import java.util.List;
              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Run(Batch<List<String>> batch) {}
              """);
      Path money = module("a", false, List.of(), MONEY);
      Compilation downstream =
          compile(true, List.of(module("h", false, List.of(money), batch, batchFocus)), run);

      assertThat(downstream).succeeded();
      assertGeneratedCodeContains(
          downstream, "com.c.RunFocus", "public FocusPath<S, String> label() {");
      assertGeneratedCodeDoesNotContain(downstream, "com.c.RunFocus", " total()");
      assertThat(downstream)
          .hadNoteContaining(
              "has no 'total' method: com.h.BatchFocus.total() names com.a.Money, which is not on this"
                  + " module's compile classpath");
    }

    @Test
    @DisplayName("a navigator whose target's bounds need a type this module cannot see is left out")
    void aNavigatorWhoseTargetBoundsNeedAnUnseenTypeIsLeftOut() throws IOException {
      JavaFileObject unit =
          JavaFileObjects.forSourceString(
              "com.a.Unit",
              """
              package com.a;

              public interface Unit {}
              """);
      JavaFileObject prices =
          JavaFileObjects.forSourceString(
              "com.h.Prices",
              """
              package com.h;

              import com.a.Money;
              import java.util.ArrayList;

              public class Prices extends ArrayList<Money> {}
              """);
      JavaFileObject priced =
          JavaFileObjects.forSourceString(
              "com.h.Priced",
              """
              package com.h;

              import com.a.Unit;

              public interface Priced extends Unit {}
              """);
      JavaFileObject tagged =
          JavaFileObjects.forSourceString(
              "com.h.Tagged",
              """
              package com.h;

              public interface Tagged extends Priced {}
              """);
      JavaFileObject ranked =
          JavaFileObjects.forSourceString(
              "com.h.Ranked",
              """
              package com.h;

              import com.a.Money;

              public interface Ranked extends Comparable<Money> {}
              """);
      JavaFileObject shown =
          JavaFileObjects.forSourceString(
              "com.h.Shown",
              """
              package com.h;

              import com.a.Money;

              public interface Shown {
                Money price();
              }
              """);
      JavaFileObject named =
          JavaFileObjects.forSourceString(
              "com.h.Named",
              """
              package com.h;

              import com.a.Money;
              import java.util.List;
              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Named<T extends List<? extends Money>>(String label) {}
              """);
      JavaFileObject inherited =
          JavaFileObjects.forSourceString(
              "com.h.Inherited",
              """
              package com.h;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Inherited<T extends Tagged>(String label) {}
              """);
      JavaFileObject argument =
          JavaFileObjects.forSourceString(
              "com.h.Argument",
              """
              package com.h;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Argument<A, T extends Ranked>(String label) {}
              """);
      JavaFileObject member =
          JavaFileObjects.forSourceString(
              "com.h.Member",
              """
              package com.h;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Member<T extends Shown>(String label) {}
              """);
      JavaFileObject inside =
          JavaFileObjects.forSourceString(
              "com.h.Inside",
              """
              package com.h;

              import java.util.List;
              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Inside<T extends List<Tagged>>(String label) {}
              """);
      JavaFileObject order =
          JavaFileObjects.forSourceString(
              "com.c.Order",
              """
              package com.c;

              import com.h.Argument;
              import com.h.Inherited;
              import com.h.Inside;
              import com.h.Member;
              import com.h.Named;
              import com.h.Prices;
              import com.h.Ranked;
              import com.h.Shown;
              import com.h.Tagged;
              import java.util.List;
              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Order(
                  Named<Prices> named,
                  List<Named<Prices>> namedList,
                  Named<?> wildcard,
                  Inherited<Tagged> inherited,
                  Argument<String, Ranked> argument,
                  Member<Shown> member,
                  Inside<List<Tagged>> inside) {}
              """);

      Path moduleA = module("a", false, List.of(), MONEY, unit);
      Path moduleH =
          module(
              "h",
              true,
              List.of(moduleA),
              prices,
              priced,
              tagged,
              ranked,
              shown,
              named,
              inherited,
              argument,
              member,
              inside);
      Compilation downstream = compile(true, List.of(moduleH), order);

      assertThat(downstream).succeededWithoutWarnings();
      Assertions.assertThat(source(downstream, "com.c.OrderFocus"))
          .contains("public static FocusPath<Order, Named<Prices>> named()")
          .contains("public static TraversalPath<Order, Named<Prices>> namedList()")
          .contains("public static FocusPath<Order, Named<?>> wildcard()")
          .contains("public static FocusPath<Order, Inherited<Tagged>> inherited()")
          .contains("public static FocusPath<Order, Argument<String, Ranked>> argument()")
          .contains("public static MemberNavigator<Order, Shown> member()")
          .contains("public static InsideNavigator<Order, List<Tagged>> inside()")
          .doesNotContain(
              "class NamedNavigator",
              "class NamedListNavigator",
              "class WildcardNavigator",
              "class InheritedNavigator",
              "class ArgumentNavigator");
      Assertions.assertThat(downstream.notes())
          .extracting(note -> note.getMessage(null))
          .containsExactlyInAnyOrder(
              "Navigator for field 'named' is not generated: the bounds of Named's type parameters"
                  + " need com.a.Money, which is not on this module's compile classpath. Put the"
                  + " module declaring it on this module's compile classpath to navigate through"
                  + " 'named'. Until then OrderFocus.named() returns FocusPath<Order,"
                  + " Named<Prices>>.",
              "Navigator for field 'namedList' is not generated: the bounds of Named's type"
                  + " parameters need com.a.Money, which is not on this module's compile classpath."
                  + " Put the module declaring it on this module's compile classpath to navigate"
                  + " through 'namedList'. Until then OrderFocus.namedList() returns"
                  + " TraversalPath<Order, Named<Prices>>.",
              "Navigator for field 'wildcard' is not generated: a navigator into Named has to name"
                  + " one type for each of its type parameters, which Named<?> does not."
                  + " OrderFocus.wildcard() returns FocusPath<Order, Named<?>> instead. A path from"
                  + " one instantiation of Named does not compose with it, but a lens you write"
                  + " from Named<?> does, through .via(). Write Named<List<? extends Money>>, or"
                  + " another concrete instantiation, in place of Named<?>. A navigator into Named"
                  + " also needs com.a.Money on this module's compile classpath.",
              "Navigator for field 'inherited' is not generated: the bounds of Inherited's type"
                  + " parameters need com.a.Unit, which is not on this module's compile classpath."
                  + " Put the module declaring it on this module's compile classpath to navigate"
                  + " through 'inherited'. Until then OrderFocus.inherited() returns"
                  + " FocusPath<Order, Inherited<Tagged>>.",
              "Navigator for field 'argument' is not generated: the bounds of Argument's type"
                  + " parameters need com.a.Money, which is not on this module's compile classpath."
                  + " Put the module declaring it on this module's compile classpath to navigate"
                  + " through 'argument'. Until then OrderFocus.argument() returns"
                  + " FocusPath<Order, Argument<String, Ranked>>.");
    }

    @Test
    @DisplayName("an unannotated record from a dependency is not navigable")
    void anUnannotatedRecordIsNotNavigable() throws IOException {
      JavaFileObject plain =
          JavaFileObjects.forSourceString(
              "com.upstream.Plain",
              """
              package com.upstream;

              public record Plain(String value) {}
              """);
      JavaFileObject holder =
          JavaFileObjects.forSourceString(
              "com.downstream.Holder",
              """
              package com.downstream;

              import com.upstream.Plain;
              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Holder(Plain plain) {}
              """);
      Compilation downstream =
          compile(true, List.of(module("upstream", true, List.of(), plain)), holder);
      assertThat(downstream).succeeded();

      final String focus = "com.downstream.HolderFocus";
      assertGeneratedCodeContains(
          downstream, focus, "public static FocusPath<Holder, Plain> plain() {");
      assertGeneratedCodeDoesNotContain(downstream, focus, "PlainNavigator");
    }

    @Test
    @DisplayName("an annotated non-record read from a class file is not navigable")
    void anAnnotatedNonRecordIsNotNavigable() throws IOException {
      // The annotation is refused on anything but a record where it is declared, so a class file
      // carrying it elsewhere came from a module that never checked. A companion is present too,
      // so only the record check keeps the enum from being navigated into.
      JavaFileObject colour =
          JavaFileObjects.forSourceString(
              "com.upstream.Colour",
              """
              package com.upstream;

              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public enum Colour { RED, BLUE }
              """);
      JavaFileObject colourFocus =
          JavaFileObjects.forSourceString(
              "com.upstream.ColourFocus",
              """
              package com.upstream;

              public final class ColourFocus {
                private ColourFocus() {}
              }
              """);
      JavaFileObject paint =
          JavaFileObjects.forSourceString(
              "com.downstream.Paint",
              """
              package com.downstream;

              import com.upstream.Colour;
              import org.higherkindedj.optics.annotations.GenerateFocus;

              @GenerateFocus(generateNavigators = true)
              public record Paint(Colour colour) {}
              """);
      Compilation downstream =
          compile(true, List.of(module("upstream", false, List.of(), colour, colourFocus)), paint);
      assertThat(downstream).succeeded();

      final String focus = "com.downstream.PaintFocus";
      assertGeneratedCodeContains(
          downstream, focus, "public static FocusPath<Paint, Colour> colour() {");
      assertGeneratedCodeDoesNotContain(downstream, focus, "ColourNavigator");
    }
  }

  @Test
  @DisplayName("a navigator answers for a raw field of its target, and for a raw bound")
  void rawTypesCompileUnderWerror() {
    // A navigator method writes the target record's field type out, and the static method that
    // returns the navigator redeclares the navigating record's type parameters with their bounds.
    JavaFileObject inner =
        JavaFileObjects.forSourceString(
            "com.example.Inner",
            """
            package com.example;
            import java.util.Map;
            import org.higherkindedj.optics.annotations.GenerateFocus;
            @GenerateFocus(generateNavigators = true)
            @SuppressWarnings("rawtypes")
            public record Inner(Map lookup, String name) {}
            """);
    JavaFileObject outer =
        JavaFileObjects.forSourceString(
            "com.example.Outer",
            """
            package com.example;
            import java.util.List;
            import org.higherkindedj.optics.annotations.GenerateFocus;
            @GenerateFocus(generateNavigators = true)
            @SuppressWarnings("rawtypes")
            public record Outer<T extends List>(Inner inner, T value) {}
            """);
    Compilation compilation =
        javac()
            .withProcessors(new FocusProcessor())
            .withOptions("-Xlint:unchecked,rawtypes", "-Werror")
            .compile(inner, outer);

    assertThat(compilation).succeededWithoutWarnings();
    assertGeneratedCodeContains(
        compilation,
        "com.example.OuterFocus",
        "@SuppressWarnings(\"rawtypes\") public FocusPath<S, Map> lookup()");
  }
}
