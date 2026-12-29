// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.thymeleaf;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Modifier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.thymeleaf.context.ExpressionContext;
import org.thymeleaf.context.IExpressionContext;
import org.thymeleaf.expression.IExpressionObjectFactory;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.standard.StandardDialect;

@DisplayName("HkjDialect")
class HkjDialectTest {

  private static final IExpressionContext CONTEXT =
      new ExpressionContext(new SpringTemplateEngine().getConfiguration());

  private final IExpressionObjectFactory expressionObjects =
      new HkjDialect().getExpressionObjectFactory();

  @Test
  @DisplayName("Is named for Thymeleaf's list of an engine's dialects")
  void name() {
    assertThat(new HkjDialect().getName()).isEqualTo(HkjDialect.NAME).isEqualTo("Higher-Kinded-J");
  }

  @Test
  @DisplayName("Takes the hkj prefix, and runs its attributes among Thymeleaf's own")
  void prefixAndPrecedence() {
    HkjDialect dialect = new HkjDialect();

    assertThat(dialect.getPrefix()).isEqualTo(HkjDialect.PREFIX).isEqualTo("hkj");
    assertThat(dialect.getDialectProcessorPrecedence())
        .isEqualTo(StandardDialect.PROCESSOR_PRECEDENCE);
  }

  @Test
  @DisplayName("Offers #maybe, #try and #validated")
  void offersExpressionObjects() {
    assertThat(expressionObjects.getAllExpressionObjectNames())
        .containsExactlyInAnyOrder("maybe", "try", "validated");

    assertThat(expressionObjects.buildObject(CONTEXT, "maybe"))
        .isInstanceOf(MaybeExpressions.class);

    assertThat(expressionObjects.buildObject(CONTEXT, "try")).isInstanceOf(TryExpressions.class);

    assertThat(expressionObjects.buildObject(CONTEXT, "validated"))
        .isInstanceOf(ValidatedExpressions.class);
  }

  @Test
  @DisplayName("Shares one instance of each object, which Thymeleaf may cache")
  void sharesOneInstance() {
    IExpressionObjectFactory anotherFactory = new HkjDialect().getExpressionObjectFactory();

    for (String name : expressionObjects.getAllExpressionObjectNames()) {
      assertThat(expressionObjects.buildObject(CONTEXT, name))
          .isSameAs(anotherFactory.buildObject(CONTEXT, name));
      assertThat(expressionObjects.isCacheable(name)).isTrue();
    }
  }

  @Test
  @DisplayName("Offers only final classes named *Expressions, which the architecture rules check")
  void offersOnlyExpressionObjects() {
    assertThat(expressionObjects.getAllExpressionObjectNames())
        .allSatisfy(
            name -> {
              Class<?> type = expressionObjects.buildObject(CONTEXT, name).getClass();
              assertThat(type.getSimpleName()).endsWith("Expressions");
              assertThat(Modifier.isFinal(type.getModifiers())).isTrue();
            });
  }

  @Test
  @DisplayName("Builds nothing for a name it does not offer")
  void unknownName() {
    assertThat(expressionObjects.buildObject(CONTEXT, "notAnExpressionObject")).isNull();
  }
}
