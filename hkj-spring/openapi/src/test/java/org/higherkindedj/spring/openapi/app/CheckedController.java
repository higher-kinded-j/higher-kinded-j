// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.openapi.app;

import jakarta.validation.constraints.Min;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * A controller validated through a proxy, whose failed parameter is a {@code
 * ConstraintViolationException}: Spring Boot's problem details do not take it, so the bridge still
 * writes it.
 */
@RestController
@Validated
@RequestMapping("/checked")
public class CheckedController {

  /** Creates the controller. */
  public CheckedController() {}

  /**
   * Returns a page of items, whose size the proxy checks.
   *
   * @param size the page size, at least one
   * @return the first item
   */
  @GetMapping("/page")
  public Item page(@RequestParam("size") @Min(1) int size) {
    return new Item("p" + size, "Page");
  }
}
