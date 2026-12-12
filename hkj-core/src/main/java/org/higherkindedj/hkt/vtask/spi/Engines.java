// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vtask.spi;

import java.util.Optional;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/** Chooses the engine once, when the first group opens. */
final class Engines {

  /** Set to {@code virtual} to keep the default engine even when another is provided. */
  static final String PROPERTY = "hkj.scope.engine";

  private static final Choice CHOSEN = choose(System.getProperty(PROPERTY), Engines::provided);

  private Engines() {}

  /** The engine chosen, or the failure to load the one provided, thrown anew on each call. */
  static ScopeEngine current() {
    return CHOSEN.engine();
  }

  /**
   * The outcome of choosing: an engine, or why the provided one could not load.
   *
   * @param chosen the engine, when one loaded
   * @param failure why the provided engine did not load, when it did not
   */
  record Choice(@Nullable ScopeEngine chosen, @Nullable Throwable failure) {

    ScopeEngine engine() {
      if (chosen == null) {
        throw new IllegalStateException(
            "A ScopeEngine is provided on the class path or module path, but it cannot load on"
                + " Java "
                + Runtime.version().feature()
                + ". hkj-structured-jdk25 runs on JDK 25 alone, and only with --enable-preview."
                + " Remove it, or set -D"
                + PROPERTY
                + "=virtual, to run on the default engine.",
            failure);
      }
      return chosen;
    }
  }

  static Choice choose(@Nullable String property, Supplier<Optional<ScopeEngine>> provided) {
    if ("virtual".equals(property)) {
      return new Choice(new VirtualThreadScopeEngine(), null);
    }
    try {
      return new Choice(provided.get().orElseGet(VirtualThreadScopeEngine::new), null);
    } catch (ServiceConfigurationError | LinkageError e) {
      // A provider that names a class this JVM cannot load: one built with another release's
      // preview features, or run without the flag
      return new Choice(null, e);
    }
  }

  private static Optional<ScopeEngine> provided() {
    return ServiceLoader.load(ScopeEngine.class, ScopeEngine.class.getClassLoader()).stream()
        .findFirst()
        .map(ServiceLoader.Provider::get);
  }
}
