// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vtask.spi;

import java.util.Optional;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.function.Supplier;
import org.higherkindedj.hkt.maybe.Maybe;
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

  /** The outcome of choosing: an engine, or why the one provided could not load. */
  sealed interface Choice {

    ScopeEngine engine();

    /**
     * An engine that loaded.
     *
     * @param engine the engine
     */
    record Chosen(ScopeEngine engine) implements Choice {}

    /**
     * A provided engine that could not load.
     *
     * @param failure why it could not
     */
    record Unloadable(Throwable failure) implements Choice {

      @Override
      public ScopeEngine engine() {
        throw new IllegalStateException(
            "The ScopeEngine provided on the class path or module path could not be loaded on Java "
                + Runtime.version().feature()
                + " ("
                + failure
                + "). If it is hkj-structured-jdk25, that module runs only on JDK 25 with"
                + " --enable-preview: run on JDK 25 with the flag, or remove the module. Or set -D"
                + PROPERTY
                + "=virtual to run the default engine with the module still present.",
            failure);
      }
    }
  }

  static Choice choose(@Nullable String property, Supplier<Optional<ScopeEngine>> provided) {
    if ("virtual".equals(property)) {
      return new Choice.Chosen(new VirtualThreadScopeEngine());
    }
    try {
      return new Choice.Chosen(
          Maybe.fromOptional(provided.get()).orElseGet(VirtualThreadScopeEngine::new));
    } catch (ServiceConfigurationError | LinkageError e) {
      // A provider that names a class this JVM cannot load: one built with another release's
      // preview features, or run without the flag
      return new Choice.Unloadable(e);
    }
  }

  // The engine is chosen once for the JVM, so it is looked up from the loader that holds
  // hkj-core, not from whichever thread happens to open the first group
  private static Optional<ScopeEngine> provided() {
    return ServiceLoader.load(ScopeEngine.class, ScopeEngine.class.getClassLoader()).stream()
        .findFirst()
        .map(ServiceLoader.Provider::get);
  }
}
