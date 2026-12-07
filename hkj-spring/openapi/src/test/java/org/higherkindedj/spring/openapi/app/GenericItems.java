// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.openapi.app;

import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** A controller whose handler method is declared on a generic base class. */
@RestController
@RequestMapping("/shop/generic")
public class GenericItems extends Lookup<Item> {

  /** Creates the controller. */
  public GenericItems() {}
}
