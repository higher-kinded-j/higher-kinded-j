// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.autoconfigure;

import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.propagation.ContextPropagation;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * Auto-configuration for higher-kinded-j core functionality.
 *
 * <p>This configuration is activated when {@link Kind} is on the classpath. Type class instances
 * (Monad, Functor, etc.) are accessed via their static factory methods (e.g.,
 * EitherMonad.instance()) rather than being provided as beans.
 *
 * <p>Enables configuration properties via {@link HkjProperties} which can be customised in
 * application.yml/properties with the "hkj" prefix.
 *
 * <p>Registers the logging MDC and Spring Security's {@link SecurityContextHolder} with {@link
 * ContextPropagation#registerThreadLocal}, each when its library is on the class path, so a path a
 * controller returns, and each task {@code Par} or {@code Scope} forks, holds the values of the
 * thread that started it. {@code hkj.propagation.mdc} and {@code hkj.propagation.security-context}
 * turn each off. Spring closes each registration with the application context.
 */
@AutoConfiguration
@ConditionalOnClass(Kind.class)
@EnableConfigurationProperties(HkjProperties.class)
public class HkjAutoConfiguration {

  /** Creates a new HkjAutoConfiguration. */
  public HkjAutoConfiguration() {}

  @Configuration(proxyBeanMethods = false)
  static class HkjCoreConfiguration {
    // Placeholder for future core beans if needed
    // Type class instances are accessed via static methods:
    // - EitherMonad.instance()
    // - ListMonad.instance()
    // - etc.
  }

  /** Carries the logging MDC into each fork, while the application context is open. */
  @Configuration(proxyBeanMethods = false)
  @ConditionalOnClass(MDC.class)
  @ConditionalOnProperty(name = "hkj.propagation.mdc", matchIfMissing = true)
  static class MdcInForks {

    @Bean
    ContextPropagation.Registration hkjMdcInForks() {
      return ContextPropagation.registerThreadLocal(
          MDC::getCopyOfContextMap, MDC::setContextMap, MDC::clear);
    }
  }

  /**
   * Carries Spring Security's context into each fork, while the application context is open, as
   * Spring Security's own {@code SecurityContextHolderThreadLocalAccessor} does for Micrometer.
   */
  @Configuration(proxyBeanMethods = false)
  @ConditionalOnClass(SecurityContextHolder.class)
  @ConditionalOnProperty(name = "hkj.propagation.security-context", matchIfMissing = true)
  static class SecurityContextInForks {

    @Bean
    ContextPropagation.Registration hkjSecurityContextInForks() {
      return ContextPropagation.registerThreadLocal(
          SecurityContextInForks::authenticated,
          SecurityContextInForks::holdCopy,
          SecurityContextHolder::clearContext);
    }

    // getContext makes an empty context on a thread that holds none: nothing to carry
    private static @Nullable SecurityContext authenticated() {
      SecurityContext context = SecurityContextHolder.getContext();
      return context.getAuthentication() == null ? null : context;
    }

    // A context of the thread's own, so a fork that changes it leaves the request's alone
    private static void holdCopy(SecurityContext context) {
      SecurityContext copy = SecurityContextHolder.createEmptyContext();
      copy.setAuthentication(context.getAuthentication());
      SecurityContextHolder.setContext(copy);
    }
  }
}
