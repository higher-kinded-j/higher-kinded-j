// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.thymeleaf.example;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * A Thymeleaf and htmx application built on Higher-Kinded-J: a short tour whose pages read a {@code
 * Maybe} with {@code #maybe}, and whose controller returns an {@code Either} that the starter
 * renders, a {@code Left} included.
 */
@SpringBootApplication
public class ThymeleafExampleApplication {

  /** Creates the application. */
  public ThymeleafExampleApplication() {}

  /**
   * Starts the application at http://localhost:8082.
   *
   * @param args command-line arguments
   */
  public static void main(String[] args) {
    SpringApplication.run(ThymeleafExampleApplication.class, args);
  }
}
