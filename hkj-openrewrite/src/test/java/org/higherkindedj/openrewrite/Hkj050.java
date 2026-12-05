// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.openrewrite;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

/**
 * The published 0.5.0 library's jars, which the build passes to the tests. A recipe for an API that
 * 0.6.0 removes runs while a project is still on 0.5.x, so its tests read this release.
 */
final class Hkj050 {

  private Hkj050() {}

  /** The jars of hkj-core 0.5.0 and the libraries it depends on. */
  static List<Path> classpath() {
    String classpath = System.getProperty("hkj050.classpath");
    assertThat(classpath).as("the build passes the 0.5.0 library's jars").isNotBlank();
    return Arrays.stream(classpath.split(File.pathSeparator)).map(Path::of).toList();
  }
}
