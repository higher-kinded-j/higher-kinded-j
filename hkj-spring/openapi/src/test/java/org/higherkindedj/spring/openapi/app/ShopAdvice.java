// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.openapi.app;

import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** An exception handler, whose 500 springdoc adds to every operation. */
@RestControllerAdvice
public class ShopAdvice {

  /** Creates the advice. */
  public ShopAdvice() {}

  /**
   * Answers an unexpected state.
   *
   * @param e the exception
   * @return the problem
   */
  @ExceptionHandler(IllegalStateException.class)
  @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
  public Map<String, String> unexpected(IllegalStateException e) {
    return Map.of("problem", String.valueOf(e.getMessage()));
  }
}
