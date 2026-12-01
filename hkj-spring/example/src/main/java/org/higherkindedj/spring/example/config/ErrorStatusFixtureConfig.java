// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.example.config;

import org.higherkindedj.spring.example.controller.ErrorStatusFixtureController.DomainError.MfaThrottledError;
import org.higherkindedj.spring.web.returnvalue.ErrorStatusResolver;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Places the error-status fixture's throttling error with an {@link ErrorStatusResolver}: the
 * status depends on how long the client must wait, measured against a threshold the deployment
 * configures and the error itself does not know.
 *
 * <p>The resolver says only what it knows. Every other error goes on to the {@code
 * hkj.web.error-status-mappings} table and the class-name heuristic, so nothing here rebuilds the
 * default resolution.
 */
@Configuration
public class ErrorStatusFixtureConfig {

  /** Creates the configuration. */
  public ErrorStatusFixtureConfig() {}

  /**
   * Answers 503 for a throttle that asks the client to wait longer than the escalation threshold,
   * and 429 otherwise.
   *
   * @param escalateAfterSeconds the longest wait still answered 429, from {@code
   *     example.mfa.escalate-after-seconds} (default 60)
   * @return the resolver
   */
  @Bean
  public ErrorStatusResolver mfaThrottling(
      @Value("${example.mfa.escalate-after-seconds:60}") int escalateAfterSeconds) {
    return ErrorStatusResolver.forType(
        MfaThrottledError.class, t -> t.retryAfterSeconds() > escalateAfterSeconds ? 503 : 429);
  }
}
