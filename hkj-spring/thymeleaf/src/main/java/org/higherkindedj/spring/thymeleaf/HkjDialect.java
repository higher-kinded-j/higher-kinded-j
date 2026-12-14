// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.thymeleaf;

import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.thymeleaf.context.IExpressionContext;
import org.thymeleaf.dialect.AbstractDialect;
import org.thymeleaf.dialect.IExpressionObjectDialect;
import org.thymeleaf.expression.IExpressionObjectFactory;

/**
 * The Thymeleaf dialect for Higher-Kinded-J types: it gives every template the expression objects
 * that read them.
 *
 * <ul>
 *   <li>{@code #maybe}, a {@link MaybeExpressions}, reads a {@link
 *       org.higherkindedj.hkt.maybe.Maybe}.
 *   <li>{@code #try}, a {@link TryExpressions}, reads a {@link org.higherkindedj.hkt.trymonad.Try}.
 *   <li>{@code #validated}, a {@link ValidatedExpressions}, reads a {@link
 *       org.higherkindedj.hkt.validated.Validated}.
 * </ul>
 *
 * <p>In a Spring Boot application, {@link
 * org.higherkindedj.spring.thymeleaf.autoconfigure.HkjThymeleafAutoConfiguration} registers it, and
 * Spring Boot adds it to the template engine with every other dialect bean. An application that
 * builds its own template engine adds it by hand:
 *
 * <pre>{@code
 * SpringTemplateEngine engine = new SpringTemplateEngine();
 * engine.addDialect(new HkjDialect());
 * }</pre>
 */
public final class HkjDialect extends AbstractDialect implements IExpressionObjectDialect {

  /** The dialect's name, as Thymeleaf lists it among a template engine's dialects. */
  public static final String NAME = "Higher-Kinded-J";

  /** Each expression object, by the name a template writes after {@code #}. */
  private static final Map<String, Object> EXPRESSION_OBJECTS =
      Map.of(
          "maybe", new MaybeExpressions(),
          "try", new TryExpressions(),
          "validated", new ValidatedExpressions());

  /** Creates the dialect. */
  public HkjDialect() {
    super(NAME);
  }

  @Override
  public IExpressionObjectFactory getExpressionObjectFactory() {
    return ExpressionObjects.INSTANCE;
  }

  /** Hands Thymeleaf the expression objects, which hold no state, so every template shares them. */
  private enum ExpressionObjects implements IExpressionObjectFactory {
    INSTANCE;

    @Override
    public Set<String> getAllExpressionObjectNames() {
      return EXPRESSION_OBJECTS.keySet();
    }

    @Override
    public @Nullable Object buildObject(IExpressionContext context, String expressionObjectName) {
      return EXPRESSION_OBJECTS.get(expressionObjectName);
    }

    @Override
    public boolean isCacheable(String expressionObjectName) {
      return true;
    }
  }
}
