// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.spring;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicReference;
import org.higherkindedj.hkt.propagation.ContextPropagation;
import org.higherkindedj.hkt.vtask.Par;
import org.higherkindedj.hkt.vtask.VTask;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * Holds what the Spring page's "The Request's Context" says about a thread-local: registered in a
 * bean, one of the application's own is carried while the application context is open, and Spring
 * Security's {@code getContext} makes a context on a thread that holds none.
 */
@DisplayName("Spring Boot Integration: the request's context")
class RequestContextBookTest {

  /** The application's own thread-local, which holds an immutable value. */
  static final ThreadLocal<String> TENANT = new ThreadLocal<>();

  @Configuration
  static class TenantInForks {
    // ANCHOR: thread_local_bean
    // In any @Configuration class: Spring closes the registration with the context
    @Bean
    ContextPropagation.Registration tenantInForks() {
      return ContextPropagation.registerThreadLocal(TENANT);
    }

    // ANCHOR_END: thread_local_bean
  }

  // The tenant a forked task holds
  private static final VTask<String> TENANT_IN_A_FORK =
      Par.map2(
          VTask.of(() -> "" + TENANT.get()),
          VTask.succeed("held in a fork"),
          (tenant, where) -> tenant);

  @Test
  @DisplayName("a thread-local, registered in a bean, reaches a fork until the context closes")
  void theBeanCarriesTheThreadLocalWhileTheContextIsOpen() {
    TENANT.set("acme");
    try {
      try (AnnotationConfigApplicationContext _ =
          new AnnotationConfigApplicationContext(TenantInForks.class)) {
        assertThat(TENANT_IN_A_FORK.run()).isEqualTo("acme");
      }

      assertThat(TENANT_IN_A_FORK.run()).isEqualTo("null");
    } finally {
      TENANT.remove();
    }
  }

  @Test
  @DisplayName(
      "SecurityContextHolder.getContext makes an empty context on a thread that holds none")
  void getContextMakesAContext() throws InterruptedException {
    AtomicReference<@Nullable SecurityContext> made = new AtomicReference<>();
    Thread.ofVirtual().start(() -> made.set(SecurityContextHolder.getContext())).join();

    SecurityContext context = made.get();
    assertThat(context).isNotNull();
    assertThat(context.getAuthentication()).isNull();
  }
}
