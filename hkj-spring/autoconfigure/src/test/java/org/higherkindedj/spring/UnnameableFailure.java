// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring;

import java.io.InputStream;
import java.util.Objects;

/** An exception whose enclosing class is missing, as a minimised jar can leave it. */
public final class UnnameableFailure {

  private UnnameableFailure() {}

  /** Loaded without its enclosing class by {@link #create()}. */
  public static class Thrown extends RuntimeException {}

  /** Creates one. Its class has a full name, and asking for its simple name throws an Error. */
  public static RuntimeException create() throws Exception {
    byte[] bytes;
    try (InputStream in =
        UnnameableFailure.class.getResourceAsStream("UnnameableFailure$Thrown.class")) {
      bytes = Objects.requireNonNull(in).readAllBytes();
    }
    // It has no parent, so it finds the JDK's classes and not the one that encloses this
    class JdkOnly extends ClassLoader {
      JdkOnly() {
        super(null);
      }

      Class<?> define() {
        return defineClass(null, bytes, 0, bytes.length);
      }
    }
    return (RuntimeException) new JdkOnly().define().getConstructor().newInstance();
  }
}
