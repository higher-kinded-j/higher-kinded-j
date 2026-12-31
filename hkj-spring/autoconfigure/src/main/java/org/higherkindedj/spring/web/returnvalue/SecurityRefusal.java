// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import java.util.List;
import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;
import org.springframework.util.ClassUtils;

/**
 * Whether a failure is Spring Security refusing the caller, as a {@code @PreAuthorize} method does.
 *
 * <p>The two exception types are found by name, so these handlers do not depend on Spring Security
 * classes. Without Spring Security the list is empty, and nothing is a refusal.
 */
@NullMarked
final class SecurityRefusal {

  private static final List<Class<?>> TYPES =
      Stream.of(
              "org.springframework.security.access.AccessDeniedException",
              "org.springframework.security.core.AuthenticationException")
          .filter(name -> ClassUtils.isPresent(name, SecurityRefusal.class.getClassLoader()))
          .<Class<?>>map(
              name -> ClassUtils.resolveClassName(name, SecurityRefusal.class.getClassLoader()))
          .toList();

  private SecurityRefusal() {
    throw new UnsupportedOperationException("Utility class");
  }

  /**
   * Whether {@code failure} is Spring Security refusing the caller.
   *
   * @param failure the failure
   * @return whether it is a refusal
   */
  static boolean is(Throwable failure) {
    return TYPES.stream().anyMatch(type -> type.isInstance(failure));
  }
}
