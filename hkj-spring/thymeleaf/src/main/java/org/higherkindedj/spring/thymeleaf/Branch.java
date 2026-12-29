// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.thymeleaf;

import java.util.Locale;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.maybe.Maybe;
import org.jspecify.annotations.Nullable;
import org.thymeleaf.exceptions.TemplateProcessingException;
import org.thymeleaf.standard.processor.StandardEachTagProcessor;

/**
 * One branch of a Higher-Kinded-J type, which a template renders an element for with the attribute
 * of the same name.
 *
 * <p>The order here is the order the attributes run in on one element, so an {@code Either}'s value
 * is bound before an attribute reads a {@code Maybe} inside it. Each needs a precedence of its own:
 * Thymeleaf orders two processors of one class and one precedence by their identity hash codes,
 * which differ from one run to the next.
 */
enum Branch {
  /** {@code hkj:right}: the value of an {@code Either}'s {@code Right}. */
  RIGHT {
    @Override
    Maybe<?> read(String attribute, @Nullable Object value) {
      return switch (either(attribute, value)) {
        case Either.Right<?, ?>(var right) -> Maybe.just(right);
        case Either.Left<?, ?> _ -> Maybe.nothing();
      };
    }
  },

  /** {@code hkj:left}: the error of an {@code Either}'s {@code Left}. */
  LEFT {
    @Override
    Maybe<?> read(String attribute, @Nullable Object value) {
      return switch (either(attribute, value)) {
        case Either.Left<?, ?>(var left) -> Maybe.just(left);
        case Either.Right<?, ?> _ -> Maybe.nothing();
      };
    }
  },

  /** {@code hkj:just}: the value of a {@code Maybe} that holds one. */
  JUST {
    @Override
    Maybe<?> read(String attribute, @Nullable Object value) {
      return maybe(attribute, value);
    }
  },

  /** {@code hkj:nothing}: a {@code Maybe} that holds no value, so there is none to bind. */
  NOTHING {
    @Override
    Maybe<?> read(String attribute, @Nullable Object value) {
      return maybe(attribute, value).isNothing() ? Maybe.just(Unit.INSTANCE) : Maybe.nothing();
    }

    @Override
    boolean holdsAValue() {
      return false;
    }
  };

  /**
   * Reads the branch from a value.
   *
   * @param attribute the attribute as the template writes it, for the message of a refusal
   * @param value what the attribute's expression answered
   * @return what the branch holds, or nothing when the value is on its type's other branch
   * @throws TemplateProcessingException if the value is not of the branch's type
   */
  abstract Maybe<?> read(String attribute, @Nullable Object value);

  /** Whether the branch holds a value that a template can bind to a name. */
  boolean holdsAValue() {
    return true;
  }

  /** The attribute's name, without the dialect's prefix. */
  String attribute() {
    return name().toLowerCase(Locale.ROOT);
  }

  /**
   * Where the attribute runs among an element's others: after {@code th:each}, so it can read a
   * row, and before {@code th:switch}, {@code th:if} and {@code th:with}, so they can read what it
   * binds.
   */
  int precedence() {
    return StandardEachTagProcessor.PRECEDENCE + 10 * (ordinal() + 1);
  }

  private static Maybe<?> maybe(String attribute, @Nullable Object value) {
    if (value instanceof Maybe<?> maybe) {
      return maybe;
    }
    throw refused(attribute, "a Maybe", value);
  }

  private static Either<?, ?> either(String attribute, @Nullable Object value) {
    if (value instanceof Either<?, ?> either) {
      return either;
    }
    throw refused(attribute, "an Either", value);
  }

  private static TemplateProcessingException refused(
      String attribute, String needed, @Nullable Object value) {
    return new TemplateProcessingException(
        attribute
            + " needs "
            + needed
            + ", not "
            + (value == null ? "null" : value.getClass().getName()));
  }
}
