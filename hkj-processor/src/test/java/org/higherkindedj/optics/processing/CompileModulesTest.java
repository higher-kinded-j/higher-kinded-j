// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.testing.compile.JavaFileObjects;
import java.io.IOException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.AbstractList;
import java.util.List;
import java.util.Map;
import javax.annotation.processing.Processor;
import javax.tools.JavaFileObject;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@link GeneratorTestHelper#compileModules} against javac's own crashes. javac reports no
 * diagnostic for a crash, so a test reading the diagnostics alone takes one for a clean
 * compilation.
 */
@DisplayName("The helper that compiles modules together")
class CompileModulesTest {

  private static final Map<String, List<JavaFileObject>> MODULES =
      Map.of(
          "shapes",
          List.of(
              JavaFileObjects.forSourceString(
                  "com.example.Spot",
                  """
                  package com.example;

                  import org.higherkindedj.optics.annotations.GenerateLenses;

                  @GenerateLenses
                  public record Spot(int x) {}
                  """)));

  @TempDir Path tmp;

  @Test
  @DisplayName("compiles into a directory reached through a symbolic link")
  void compilesThroughASymbolicLink() throws IOException {
    // macOS reaches its temporary directory through one: /var is a link to /private/var.
    Path real = Files.createDirectory(tmp.resolve("real"));
    Path link = link(tmp.resolve("link"), real);

    assertThat(
            GeneratorTestHelper.compileModules(link, List.of(new LensProcessor()), MODULES).stream()
                .map(diagnostic -> diagnostic.getMessage(null)))
        .isEmpty();
    assertThat(real.resolve("out/shapes/com/example/SpotLenses.class")).exists();
  }

  @Test
  @DisplayName("fails with javac's own output when javac crashes")
  void failsWithWhatACrashPrinted() {
    // javac reads this list outside the code that handles a processor's own exceptions.
    List<Processor> unreadable =
        new AbstractList<>() {
          @Override
          public Processor get(int index) {
            throw new IllegalArgumentException("thrown inside javac");
          }

          @Override
          public int size() {
            return 1;
          }
        };

    assertThatThrownBy(() -> GeneratorTestHelper.compileModules(tmp, unreadable, MODULES))
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining("java.lang.IllegalArgumentException: thrown inside javac")
        .hasMessageContaining("at jdk.compiler/com.sun.tools.javac.");
  }

  @Test
  @DisplayName("writes each source at the path its package gives it")
  void writesEachSourceUnderItsPackage() throws IOException {
    GeneratorTestHelper.compileModules(tmp, List.of(new LensProcessor()), MODULES);

    assertThat(tmp.resolve("src/shapes/com/example/Spot.java")).exists();
  }

  /** Links {@code link} to {@code target}, skipping the test where the system refuses. */
  private static Path link(Path link, Path target) throws IOException {
    try {
      return Files.createSymbolicLink(link, target);
    } catch (UnsupportedOperationException | FileSystemException refused) {
      return Assumptions.abort(
          "no symbolic link can be made here (Windows needs Developer Mode or an administrator): "
              + refused);
    }
  }
}
