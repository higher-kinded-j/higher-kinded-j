// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.openapi.app;

import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.Path;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

/**
 * A lookup written once for any entity type, as a generic base controller is.
 *
 * @param <T> the entity type
 */
public abstract class Lookup<T> {

  /** Creates the lookup. */
  protected Lookup() {}

  /**
   * Looks an entity up.
   *
   * @param id the entity's identifier
   * @return the entity or the error
   */
  @GetMapping("/{id}")
  public EitherPath<ShopError, T> find(@PathVariable("id") String id) {
    return Path.left(new ShopError.ItemNotFound(id));
  }
}
