// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.openrewrite;

import static org.openrewrite.java.Assertions.java;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.openrewrite.java.JavaParser;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

/**
 * Tests for the declarative {@code MoveHttpHeaderCarrierToHttpPackage} recipe, part of {@code
 * MigrateDeprecationsTo0_7_0}, against the two types as 0.6.x declares them.
 */
@DisplayName("MoveHttpHeaderCarrierToHttpPackage")
class MoveHttpHeaderCarrierToHttpPackageTest implements RewriteTest {

  // The new type, in hkj-spring-boot-http
  private static final String NEW_CARRIER =
      """
      package org.higherkindedj.spring.http;
      import java.util.Map;
      public interface HttpHeaderCarrier {
        Map<String, String> headers();
      }
      """;

  // The deprecated type, in hkj-spring-boot-autoconfigure, which extends the new one
  private static final String OLD_CARRIER =
      """
      package org.higherkindedj.spring.web.returnvalue;
      @Deprecated(since = "0.6.0", forRemoval = true)
      public interface HttpHeaderCarrier extends org.higherkindedj.spring.http.HttpHeaderCarrier {}
      """;

  @Override
  public void defaults(RecipeSpec spec) {
    spec.recipeFromResources("org.higherkindedj.openrewrite.MoveHttpHeaderCarrierToHttpPackage")
        .parser(JavaParser.fromJavaVersion().dependsOn(NEW_CARRIER, OLD_CARRIER));
  }

  @Test
  @DisplayName("an error that implements the deprecated type implements the new one")
  void implementingType() {
    rewriteRun(
        java(
            """
            package com.example;

            import java.util.Map;
            import org.higherkindedj.spring.web.returnvalue.HttpHeaderCarrier;

            record Throttled(int seconds) implements HttpHeaderCarrier {
                @Override
                public Map<String, String> headers() {
                    return Map.of("Retry-After", Integer.toString(seconds));
                }
            }
            """,
            """
            package com.example;

            import org.higherkindedj.spring.http.HttpHeaderCarrier;

            import java.util.Map;

            record Throttled(int seconds) implements HttpHeaderCarrier {
                @Override
                public Map<String, String> headers() {
                    return Map.of("Retry-After", Integer.toString(seconds));
                }
            }
            """));
  }

  @Test
  @DisplayName("a pattern and a variable of the deprecated type take the new one")
  void patternAndVariable() {
    rewriteRun(
        java(
            """
            package com.example;

            import java.util.Map;
            import org.higherkindedj.spring.web.returnvalue.HttpHeaderCarrier;

            class Headers {
                Map<String, String> of(Object error) {
                    if (error instanceof HttpHeaderCarrier carrier) {
                        HttpHeaderCarrier same = carrier;
                        return same.headers();
                    }
                    return Map.of();
                }
            }
            """,
            """
            package com.example;

            import org.higherkindedj.spring.http.HttpHeaderCarrier;

            import java.util.Map;

            class Headers {
                Map<String, String> of(Object error) {
                    if (error instanceof HttpHeaderCarrier carrier) {
                        HttpHeaderCarrier same = carrier;
                        return same.headers();
                    }
                    return Map.of();
                }
            }
            """));
  }

  @Test
  @DisplayName("a file that already uses the new type is left alone")
  void newTypeUnchanged() {
    rewriteRun(
        java(
            """
            package com.example;

            import java.util.Map;
            import org.higherkindedj.spring.http.HttpHeaderCarrier;

            record Throttled(int seconds) implements HttpHeaderCarrier {
                @Override
                public Map<String, String> headers() {
                    return Map.of("Retry-After", Integer.toString(seconds));
                }
            }
            """));
  }

  @Test
  @DisplayName("MigrateDeprecationsTo0_7_0 runs it")
  void partOfTheMigration() {
    rewriteRun(
        spec ->
            spec.recipeFromResources("org.higherkindedj.openrewrite.MigrateDeprecationsTo0_7_0"),
        java(
            """
            package com.example;

            import java.util.Map;
            import org.higherkindedj.spring.web.returnvalue.HttpHeaderCarrier;

            record Throttled(int seconds) implements HttpHeaderCarrier {
                @Override
                public Map<String, String> headers() {
                    return Map.of("Retry-After", Integer.toString(seconds));
                }
            }
            """,
            """
            package com.example;

            import org.higherkindedj.spring.http.HttpHeaderCarrier;

            import java.util.Map;

            record Throttled(int seconds) implements HttpHeaderCarrier {
                @Override
                public Map<String, String> headers() {
                    return Map.of("Retry-After", Integer.toString(seconds));
                }
            }
            """));
  }
}
