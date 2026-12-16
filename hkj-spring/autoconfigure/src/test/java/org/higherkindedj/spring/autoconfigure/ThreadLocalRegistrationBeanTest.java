// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import org.higherkindedj.hkt.propagation.ContextPropagation;
import org.higherkindedj.hkt.vtask.Par;
import org.higherkindedj.hkt.vtask.VTask;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The Spring page's recipe: a thread-local registered by a bean is carried for as long as the
 * application context is open, since Spring closes the registration with the context.
 */
@DisplayName("A thread-local registered by a bean")
class ThreadLocalRegistrationBeanTest {

  private static final ThreadLocal<String> REGION = new ThreadLocal<>();

  @Configuration(proxyBeanMethods = false)
  static class RegionInForks {

    @Bean
    ContextPropagation.Registration regionInForks() {
      return ContextPropagation.registerThreadLocal(REGION);
    }
  }

  @Test
  @DisplayName("reaches a fork while the context is open, and no longer once it has closed")
  void lastsAsLongAsTheContext() {
    VTask<String> inAFork =
        Par.map2(VTask.of(() -> "" + REGION.get()), VTask.succeed(1), (region, n) -> region);
    REGION.set("eu-west");
    try {
      new ApplicationContextRunner()
          .withUserConfiguration(RegionInForks.class)
          .run(context -> assertThat(inAFork.run()).isEqualTo("eu-west"));

      assertThat(inAFork.run()).isEqualTo("null");
    } finally {
      REGION.remove();
    }
  }
}
