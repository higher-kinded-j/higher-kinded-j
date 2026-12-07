// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.openapi.app;

import org.higherkindedj.spring.web.returnvalue.ErrorStatusResolver;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The resolver beans the shop places two of its errors with. */
@Configuration
public class ShopConfig {

  /** Creates the configuration. */
  public ShopConfig() {}

  /**
   * Places a locked item.
   *
   * @return the rule
   */
  @Bean
  public ErrorStatusResolver locked() {
    return ErrorStatusResolver.forType(ShopError.Locked.class, 423);
  }

  /**
   * Places a throttled request by how long it must wait.
   *
   * @return the rule
   */
  @Bean
  public ErrorStatusResolver throttled() {
    return ErrorStatusResolver.forType(
        ShopError.Throttled.class, t -> t.seconds() > 60 ? 503 : 429);
  }
}
