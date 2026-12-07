// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.ToIntFunction;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

@DisplayName("ErrorStatusResolver")
class ErrorStatusResolverTest {

  sealed interface DomainError permits Throttled, Missing {}

  record Throttled(int retryAfterSeconds) implements DomainError {}

  record Missing(String id) implements DomainError {}

  /** A strategy that always answers 418, to show when the fallback is reached. */
  private static final ErrorStatusCodeStrategy TEAPOT = (error, defaultStatus) -> 418;

  @Nested
  @DisplayName("forType with a fixed status")
  class ForTypeFixed {

    @Test
    @DisplayName("Answers for an instance of the type, subtypes included")
    void answersForInstances() {
      ErrorStatusResolver resolver = ErrorStatusResolver.forType(DomainError.class, 409);

      assertThat(resolver.resolve(new Throttled(1))).hasValue(409);
      assertThat(resolver.resolve(new Missing("x"))).hasValue(409);
    }

    @Test
    @DisplayName("Passes on any other value")
    void passesOnOthers() {
      ErrorStatusResolver resolver = ErrorStatusResolver.forType(Throttled.class, 429);

      assertThat(resolver.resolve(new Missing("x"))).isEmpty();
      assertThat(resolver.resolve("a string")).isEmpty();
    }

    @Test
    @DisplayName("Places a generic container with no name the heuristic can read")
    void placesAGenericContainer() {
      ErrorStatusResolver resolver = ErrorStatusResolver.forType(NonEmptyList.class, 403);

      assertThat(resolver.resolve(NonEmptyList.of("not yours"))).hasValue(403);
    }

    @Test
    @DisplayName("Rejects a status outside 100 to 999 when built, naming the type")
    void rejectsOutOfRangeWhenBuilt() {
      assertThatThrownBy(() -> ErrorStatusResolver.forType(Throttled.class, 99))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessage(
              "An ErrorStatusResolver for "
                  + Throttled.class.getName()
                  + " cannot answer 99: "
                  + ErrorResponseStatus.STATUS_RANGE);
      assertThatThrownBy(() -> ErrorStatusResolver.forType(Throttled.class, 1000))
          .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("Rejects a primitive type, which no error can be")
    void rejectsPrimitiveType() {
      assertThatThrownBy(() -> ErrorStatusResolver.forType(int.class, 409))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessage("An ErrorStatusResolver cannot place int: no error is a primitive");
      assertThatThrownBy(() -> ErrorStatusResolver.forType(int.class, (Integer i) -> 409))
          .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("Rejects a null type")
    void rejectsNullType() {
      assertThatThrownBy(() -> ErrorStatusResolver.forType(null, 409))
          .isInstanceOf(NullPointerException.class)
          .hasMessage("type must not be null");
    }
  }

  @Nested
  @DisplayName("forType with a computed status")
  class ForTypeComputed {

    private final ErrorStatusResolver throttling =
        ErrorStatusResolver.forType(Throttled.class, t -> t.retryAfterSeconds() > 60 ? 503 : 429);

    @Test
    @DisplayName("Computes the status from the narrowed value")
    void computesFromTheValue() {
      assertThat(throttling.resolve(new Throttled(30))).hasValue(429);
      assertThat(throttling.resolve(new Throttled(90))).hasValue(503);
    }

    @Test
    @DisplayName("Passes on any other value without computing")
    void passesOnOthers() {
      assertThat(throttling.resolve(new Missing("x"))).isEmpty();
    }

    @Test
    @DisplayName("Rejects a null type or function")
    void rejectsNulls() {
      assertThatThrownBy(() -> ErrorStatusResolver.forType(null, (Object e) -> 409))
          .isInstanceOf(NullPointerException.class)
          .hasMessage("type must not be null");
      assertThatThrownBy(
              () -> ErrorStatusResolver.forType(Throttled.class, (ToIntFunction<Throttled>) null))
          .isInstanceOf(NullPointerException.class)
          .hasMessage("status must not be null");
    }
  }

  @Nested
  @DisplayName("firstOf")
  class FirstOf {

    @Test
    @DisplayName("Gives the first answer, in list order")
    void firstAnswerWins() {
      ErrorStatusResolver chain =
          ErrorStatusResolver.firstOf(
              List.of(
                  ErrorStatusResolver.forType(Missing.class, 404),
                  ErrorStatusResolver.forType(DomainError.class, 400),
                  ErrorStatusResolver.forType(Throttled.class, 429)));

      assertThat(chain.resolve(new Missing("x"))).hasValue(404);
      assertThat(chain.resolve(new Throttled(1))).hasValue(400);
    }

    @Test
    @DisplayName("Passes when every rule passes, or there are none")
    void passesWhenAllPass() {
      assertThat(
              ErrorStatusResolver.firstOf(List.of(ErrorStatusResolver.forType(Missing.class, 404)))
                  .resolve(new Throttled(1)))
          .isEmpty();
      assertThat(ErrorStatusResolver.firstOf(List.of()).resolve(new Throttled(1))).isEmpty();
    }

    @Test
    @DisplayName("Copies the list, so later changes have no effect")
    void copiesTheList() {
      List<ErrorStatusResolver> rules = new ArrayList<>();
      ErrorStatusResolver chain = ErrorStatusResolver.firstOf(rules);
      rules.add(ErrorStatusResolver.forType(Missing.class, 404));

      assertThat(chain.resolve(new Missing("x"))).isEmpty();
    }

    @Test
    @DisplayName("Rejects a null list, or a null rule in it, with a message")
    void rejectsNulls() {
      assertThatThrownBy(() -> ErrorStatusResolver.firstOf(null))
          .isInstanceOf(NullPointerException.class)
          .hasMessage("resolvers must not be null");
      assertThatThrownBy(
              () -> ErrorStatusResolver.firstOf(Arrays.asList((ErrorStatusResolver) null)))
          .isInstanceOf(NullPointerException.class)
          .hasMessage("resolvers must not contain null");
    }

    @Test
    @DisplayName("Names a rule that answers null")
    void namesANullAnswer() {
      ErrorStatusResolver chain =
          ErrorStatusResolver.firstOf(List.<ErrorStatusResolver>of(error -> null));

      assertThatThrownBy(() -> chain.resolve(new Missing("x")))
          .isInstanceOf(NullPointerException.class)
          .hasMessageContaining("return OptionalInt.empty() to pass");
    }
  }

  @Nested
  @DisplayName("orElse")
  class OrElse {

    @Test
    @DisplayName("Gives the rule's answer without asking the fallback")
    void answerWins() {
      ErrorStatusCodeStrategy strategy =
          ErrorStatusResolver.forType(Missing.class, 404).orElse(TEAPOT);

      assertThat(strategy.statusCodeFor(new Missing("x"), 500)).isEqualTo(404);
    }

    @Test
    @DisplayName("Asks the fallback, with the default status, when the rule passes")
    void fallbackDecidesThePassedError() {
      ErrorStatusCodeStrategy strategy =
          ErrorStatusResolver.forType(Missing.class, 404)
              .orElse((error, defaultStatus) -> defaultStatus);

      assertThat(strategy.statusCodeFor(new Throttled(1), 503)).isEqualTo(503);
    }

    @Test
    @DisplayName("Fails on an answer outside 100 to 999, naming the error type")
    void rejectsOutOfRangeAnswer() {
      ErrorStatusCodeStrategy strategy =
          ErrorStatusResolver.forType(Throttled.class, Throttled::retryAfterSeconds).orElse(TEAPOT);

      assertThatThrownBy(() -> strategy.statusCodeFor(new Throttled(30), 500))
          .isInstanceOf(IllegalStateException.class)
          .hasMessage(
              "An ErrorStatusResolver gives "
                  + Throttled.class.getName()
                  + " the HTTP status 30, but "
                  + ErrorResponseStatus.STATUS_RANGE);
    }

    @Test
    @DisplayName("Names a rule that answers null")
    void namesANullAnswer() {
      ErrorStatusResolver careless = error -> null;
      ErrorStatusCodeStrategy strategy = careless.orElse(TEAPOT);

      assertThatThrownBy(() -> strategy.statusCodeFor(new Missing("x"), 500))
          .isInstanceOf(NullPointerException.class)
          .hasMessageContaining(Missing.class.getName());
    }

    @Test
    @DisplayName("Rejects a null fallback")
    void rejectsNullFallback() {
      ErrorStatusResolver resolver = error -> OptionalInt.empty();

      assertThatThrownBy(() -> resolver.orElse(null))
          .isInstanceOf(NullPointerException.class)
          .hasMessage("fallback must not be null");
    }
  }

  @Nested
  @DisplayName("Answers for a type")
  class TypeAnswers {

    /** A rule built for an interface may answer for a subclass of a class that can be extended. */
    interface Retryable {}

    static class OpenFailure {}

    /** A second interface, which a class can implement beside {@link Retryable}. */
    interface Audited {}

    record RetriedAndAudited() implements Retryable, Audited {}

    private final ErrorTypeStatus byValueForThrottled =
        ErrorTypeStatus.byValue("an ErrorStatusResolver for Throttled");

    @Test
    @DisplayName("forType with a status fixes it for the type and its subtypes")
    void fixedForTheTypeAndSubtypes() {
      ErrorStatusResolver resolver = ErrorStatusResolver.forType(DomainError.class, 409);

      assertThat(resolver.resolveType(DomainError.class)).contains(ErrorTypeStatus.fixed(409));
      assertThat(resolver.resolveType(Throttled.class)).contains(ErrorTypeStatus.fixed(409));
    }

    @Test
    @DisplayName("forType says a supertype's status depends on the value, and passes on others")
    void supertypeByValueOthersPass() {
      ErrorStatusResolver resolver = ErrorStatusResolver.forType(Throttled.class, 429);

      assertThat(resolver.resolveType(DomainError.class)).contains(byValueForThrottled);
      assertThat(resolver.resolveType(Object.class)).contains(byValueForThrottled);
      assertThat(resolver.resolveType(Missing.class)).isEmpty();
      assertThat(resolver.resolveType(String.class)).isEmpty();
    }

    @Test
    @DisplayName("forType for an interface says an open class's status depends on the value")
    void interfaceAndOpenClassOverlap() {
      ErrorStatusResolver resolver = ErrorStatusResolver.forType(Retryable.class, 503);
      ErrorTypeStatus byValueForRetryable =
          ErrorTypeStatus.byValue("an ErrorStatusResolver for Retryable");

      assertThat(resolver.resolveType(OpenFailure.class)).contains(byValueForRetryable);
      assertThat(ErrorStatusResolver.forType(OpenFailure.class, 409).resolveType(Retryable.class))
          .contains(ErrorTypeStatus.byValue("an ErrorStatusResolver for OpenFailure"));
      assertThat(resolver.resolveType(Missing.class)).isEmpty();
      assertThat(resolver.resolveType(DomainError.class)).isEmpty();
    }

    @Test
    @DisplayName(
        "forType for an array says an array whose component may overlap depends on the value")
    void arraysOverlapByComponent() {
      ErrorStatusResolver resolver = ErrorStatusResolver.forType(Retryable[].class, 429);
      ErrorTypeStatus byValueForRetryables =
          ErrorTypeStatus.byValue("an ErrorStatusResolver for Retryable[]");

      // An array of a class that is both is an Audited[] the rule answers for
      assertThat(resolver.resolve(new RetriedAndAudited[0])).hasValue(429);
      assertThat(resolver.resolveType(Audited[].class)).contains(byValueForRetryables);
      assertThat(resolver.resolveType(OpenFailure[].class)).contains(byValueForRetryables);
      assertThat(resolver.resolveType(Missing[].class)).isEmpty();
      assertThat(resolver.resolveType(Audited.class)).isEmpty();
      assertThat(ErrorStatusResolver.forType(Audited.class, 409).resolveType(Retryable[].class))
          .isEmpty();
      assertThat(ErrorStatusResolver.forType(String[].class, 409).resolveType(Integer[].class))
          .isEmpty();
      assertThat(ErrorStatusResolver.forType(int[].class, 409).resolveType(long[].class)).isEmpty();
    }

    @Test
    @DisplayName("orElse names a strategy that answers null for a type")
    void orElseNamesANullStrategyAnswer() {
      ErrorStatusCodeStrategy careless =
          new ErrorStatusCodeStrategy() {
            @Override
            public int statusCodeFor(Object error, int defaultStatus) {
              return defaultStatus;
            }

            @Override
            public ErrorTypeStatus statusCodeForType(Class<?> type, int defaultStatus) {
              return null;
            }
          };
      ErrorStatusCodeStrategy strategy =
          ErrorStatusResolver.forType(Throttled.class, 429).orElse(careless);

      assertThatThrownBy(() -> strategy.statusCodeForType(Missing.class, 500))
          .isInstanceOf(NullPointerException.class)
          .hasMessageStartingWith(
              "An ErrorStatusCodeStrategy answered null for the type " + Missing.class.getName());
    }

    @Test
    @DisplayName("forType with a function says the status depends on the value")
    void functionByValue() {
      ErrorStatusResolver resolver =
          ErrorStatusResolver.forType(Throttled.class, t -> t.retryAfterSeconds() > 60 ? 503 : 429);

      assertThat(resolver.resolveType(Throttled.class)).contains(byValueForThrottled);
      assertThat(resolver.resolveType(DomainError.class)).contains(byValueForThrottled);
      assertThat(resolver.resolveType(Missing.class)).isEmpty();
    }

    @Test
    @DisplayName("A rule written as a lambda passes on every type")
    void lambdaPasses() {
      ErrorStatusResolver resolver = error -> OptionalInt.of(418);

      assertThat(resolver.resolveType(Throttled.class)).isEmpty();
    }

    @Test
    @DisplayName("firstOf gives the first rule's answer for a type")
    void firstOfInOrder() {
      ErrorStatusResolver resolver =
          ErrorStatusResolver.firstOf(
              List.of(
                  ErrorStatusResolver.forType(Missing.class, 404),
                  ErrorStatusResolver.forType(DomainError.class, 409),
                  ErrorStatusResolver.forType(Missing.class, 410)));

      assertThat(resolver.resolveType(Missing.class)).contains(ErrorTypeStatus.fixed(404));
      assertThat(resolver.resolveType(Throttled.class)).contains(ErrorTypeStatus.fixed(409));
      assertThat(resolver.resolveType(String.class)).isEmpty();
    }

    @Test
    @DisplayName("firstOf names a rule that answers null for a type")
    void firstOfNamesANullTypeAnswer() {
      ErrorStatusResolver careless =
          new ErrorStatusResolver() {
            @Override
            public OptionalInt resolve(Object error) {
              return OptionalInt.empty();
            }

            @Override
            public Optional<ErrorTypeStatus> resolveType(Class<?> type) {
              return null;
            }
          };
      ErrorStatusResolver resolver = ErrorStatusResolver.firstOf(List.of(careless));

      assertThatThrownBy(() -> resolver.resolveType(Missing.class))
          .isInstanceOf(NullPointerException.class)
          .hasMessage(
              "An ErrorStatusResolver answered null for the type "
                  + Missing.class.getName()
                  + "; return Optional.empty() to pass a type on");
    }

    @Test
    @DisplayName("orElse gives the rule's answer, and asks the fallback for a type it passes on")
    void orElseFallsBackForAType() {
      ErrorStatusCodeStrategy strategy =
          ErrorStatusResolver.forType(Throttled.class, 429)
              .orElse(new DefaultErrorStatusCodeStrategy(Map.of("Missing", 410)));

      assertThat(strategy.statusCodeForType(Throttled.class, 500))
          .isEqualTo(ErrorTypeStatus.fixed(429));
      assertThat(strategy.statusCodeForType(Missing.class, 500))
          .isEqualTo(ErrorTypeStatus.fixed(410));
    }

    @Test
    @DisplayName("orElse over a lambda fallback says the status depends on the value")
    void orElseOverALambdaFallback() {
      ErrorStatusCodeStrategy strategy =
          ErrorStatusResolver.forType(Throttled.class, 429).orElse(TEAPOT);

      assertThat(strategy.statusCodeForType(Missing.class, 500))
          .isEqualTo(ErrorTypeStatus.byValue("the ErrorStatusCodeStrategy"));
    }
  }
}
