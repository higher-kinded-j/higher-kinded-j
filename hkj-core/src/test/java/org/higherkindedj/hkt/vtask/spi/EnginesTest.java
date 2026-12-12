// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vtask.spi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Optional;
import java.util.ServiceConfigurationError;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("Engines: choosing the scope engine")
class EnginesTest {

  private static final ScopeEngine PROVIDED =
      new ScopeEngine() {
        @Override
        public <T extends @Nullable Object, R extends @Nullable Object> Group<T, R> open(
            Joiner<? super T, ? extends R> joiner,
            @Nullable Duration timeout,
            @Nullable String name) {
          throw new UnsupportedOperationException();
        }
      };

  @Test
  @DisplayName("with no engine provided, the virtual-thread engine is chosen")
  void defaultsToVirtualThreads() {
    assertThat(Engines.choose(null, Optional::empty).engine())
        .isInstanceOf(VirtualThreadScopeEngine.class);
  }

  @Test
  @DisplayName("a provided engine is chosen")
  void providedEngineWins() {
    assertThat(Engines.choose(null, () -> Optional.of(PROVIDED)).engine()).isSameAs(PROVIDED);
  }

  @Test
  @DisplayName("the property set to virtual keeps the default engine, and never loads the other")
  void propertyKeepsTheDefault() {
    assertThat(
            Engines.choose(
                    "virtual",
                    () -> {
                      throw new AssertionError("the provided engine was loaded");
                    })
                .engine())
        .isInstanceOf(VirtualThreadScopeEngine.class);
    assertThat(Engines.choose("other", () -> Optional.of(PROVIDED)).engine()).isSameAs(PROVIDED);
  }

  @Test
  @DisplayName("a provided engine that cannot load fails each use, saying why and what to do")
  void unloadableEngineFailsLoudly() {
    UnsupportedClassVersionError preview =
        new UnsupportedClassVersionError("Preview features are not enabled for SomeEngine");
    Engines.Choice linkage =
        Engines.choose(
            null,
            () -> {
              throw preview;
            });
    Engines.Choice service =
        Engines.choose(
            null,
            () -> {
              throw new ServiceConfigurationError("not found");
            });

    assertThatThrownBy(linkage::engine)
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("could not be loaded on Java " + Runtime.version().feature())
        .hasMessageContaining("Preview features are not enabled for SomeEngine")
        .hasMessageContaining("hkj-structured-jdk25")
        .hasMessageContaining("--enable-preview")
        .hasMessageContaining("-Dhkj.scope.engine=virtual")
        .hasCause(preview);
    assertThatThrownBy(linkage::engine).isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(service::engine).hasCauseInstanceOf(ServiceConfigurationError.class);
  }

  @Test
  @DisplayName("the engine in use is the one the build put on the test path")
  void currentIsTheEngineTheBuildSelected() {
    // The build names the engine it means these tests to run on, so a run that was meant for
    // another engine and fell back to the default one fails here
    assertThat(ScopeEngine.current().getClass().getName())
        .isEqualTo(
            System.getProperty(
                "hkj.test.expectedEngine", VirtualThreadScopeEngine.class.getName()));
  }
}
