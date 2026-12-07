// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.openapi.app;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import org.higherkindedj.hkt.either.Either;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * A page controller, whose {@code Either} names a view: it writes no body, so the document leaves
 * it to springdoc, which lists it for its {@code @Operation}.
 */
@Controller
@RequestMapping("/pages")
public class SignupPages {

  /** Creates the controller. */
  public SignupPages() {}

  /**
   * Renders the signed-up customer's page.
   *
   * @param signup the form
   * @return the view's name, or a shop error
   */
  @Operation(summary = "The signed-up customer's page")
  @PostMapping("/signup")
  public Either<ShopError, String> signup(@Valid @ModelAttribute Signup signup) {
    return Either.right("customer");
  }
}
