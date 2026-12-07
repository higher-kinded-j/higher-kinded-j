// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.openapi.app;

import jakarta.validation.Valid;
import java.util.Map;
import org.higherkindedj.hkt.either.Either;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * A controller that answers its own failed requests, so the bean validation bridge never sees them.
 */
@RestController
@RequestMapping("/guarded")
public class GuardedController {

  /** Creates the controller. */
  public GuardedController() {}

  /**
   * Signs a customer up.
   *
   * @param signup the request
   * @return the customer's item, or a shop error
   */
  @PostMapping
  public Either<ShopError, Item> signup(@Valid @RequestBody Signup signup) {
    return Either.right(new Item(signup.id(), signup.name()));
  }

  /**
   * Answers a failed request with a 400 of its own.
   *
   * @param e the failure
   * @return the problem
   */
  @ExceptionHandler(MethodArgumentNotValidException.class)
  @ResponseStatus(HttpStatus.BAD_REQUEST)
  public Map<String, String> invalid(MethodArgumentNotValidException e) {
    return Map.of("problem", "invalid");
  }
}
