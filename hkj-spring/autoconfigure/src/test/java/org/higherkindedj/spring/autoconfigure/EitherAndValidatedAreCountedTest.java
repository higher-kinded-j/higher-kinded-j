// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import io.micrometer.core.instrument.Measurement;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.config.MeterFilter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.validation.constraints.Positive;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.ValidationPath;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.validated.Validated;
import org.higherkindedj.spring.http.ErrorStatus;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.validation.autoconfigure.ValidationAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.DispatcherServletAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.stereotype.Controller;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;

/**
 * Sends requests to controllers returning an {@code Either} or a {@code Validated} in an
 * auto-configured application, and reads what the meters then hold.
 */
@DisplayName("An Either or a Validated a controller returns is counted")
class EitherAndValidatedAreCountedTest {

  private static final List<String> RIGHTS =
      List.of("/either/right", "/either-path/right", "/pages/right", "/future/right");
  private static final List<String> LEFTS =
      List.of("/either/left", "/either-path/left", "/pages/left", "/future/left");
  private static final List<String> VALIDS =
      List.of("/validated/valid", "/validation-path/valid", "/future/valid");
  private static final List<String> INVALIDS =
      List.of("/validated/invalid", "/validation-path/invalid", "/future/invalid");

  @ErrorStatus(404)
  record UserNotFound(String id) {}

  record User(String name) {}

  @RestController
  static class DataController {

    @GetMapping("/either/right")
    Either<UserNotFound, User> right() {
      return Either.right(new User("Ada"));
    }

    @GetMapping("/either/left")
    Either<UserNotFound, User> left() {
      return Either.left(new UserNotFound("7"));
    }

    @GetMapping("/either-path/right")
    EitherPath<UserNotFound, User> rightPath() {
      return Path.right(new User("Ada"));
    }

    @GetMapping("/either-path/left")
    EitherPath<UserNotFound, User> leftPath() {
      return Path.left(new UserNotFound("7"));
    }

    @GetMapping("/validated/valid")
    Validated<List<String>, User> valid() {
      return Validated.valid(new User("Ada"));
    }

    @GetMapping("/validated/invalid")
    Validated<List<String>, User> invalid() {
      return Validated.invalid(List.of("no name", "no email", "no age"));
    }

    @GetMapping("/validation-path/valid")
    ValidationPath<NonEmptyList<String>, User> validPath() {
      return Path.valid(new User("Ada"), NonEmptyList.semigroup());
    }

    @GetMapping("/validation-path/invalid")
    ValidationPath<NonEmptyList<String>, User> invalidPath() {
      return Path.invalid(
          NonEmptyList.of("no name", "no email", "no age"), NonEmptyList.semigroup());
    }

    @GetMapping("/future/right")
    CompletableFuture<Either<UserNotFound, User>> rightLater() {
      return CompletableFuture.supplyAsync(() -> Either.right(new User("Ada")));
    }

    @GetMapping("/future/left")
    CompletableFuture<Either<UserNotFound, User>> leftLater() {
      return CompletableFuture.supplyAsync(() -> Either.left(new UserNotFound("7")));
    }

    @GetMapping("/future/valid")
    CompletableFuture<Validated<List<String>, User>> validLater() {
      return CompletableFuture.supplyAsync(() -> Validated.valid(new User("Ada")));
    }

    @GetMapping("/future/invalid")
    CompletableFuture<Validated<List<String>, User>> invalidLater() {
      return CompletableFuture.supplyAsync(
          () -> Validated.invalid(List.of("no name", "no email", "no age")));
    }

    @GetMapping("/validated/constrained")
    Validated<List<String>, User> constrained(@RequestParam("page") @Positive int page) {
      return Validated.valid(new User("Ada"));
    }
  }

  @Controller
  static class PageController {

    @GetMapping("/pages/right")
    Either<UserNotFound, String> right() {
      return Either.right("users/list");
    }

    @GetMapping("/pages/left")
    Either<UserNotFound, String> left() {
      return Either.left(new UserNotFound("7"));
    }
  }

  private final WebApplicationContextRunner contextRunner =
      new WebApplicationContextRunner()
          .withConfiguration(
              AutoConfigurations.of(
                  DispatcherServletAutoConfiguration.class,
                  WebMvcAutoConfiguration.class,
                  JacksonAutoConfiguration.class,
                  ValidationAutoConfiguration.class,
                  HkjAutoConfiguration.class,
                  HkjActuatorAutoConfiguration.class,
                  HkjWebMvcAutoConfiguration.class))
          .withBean(DataController.class)
          .withBean(PageController.class);

  /** What a client gets. */
  record Answer(String path, int status, String body, @Nullable String forwardedUrl) {}

  /** What a client gets, and how far the request moved each meter. */
  record Handled(Answer answer, Map<String, Double> moved) {}

  /** Requests each of {@code paths} in one application, whose meters are in {@code registry}. */
  private List<Handled> request(MeterRegistry registry, List<String> paths, String... properties) {
    List<Handled> handled = new ArrayList<>();
    contextRunner
        .withPropertyValues(properties)
        .withBean(MeterRegistry.class, () -> registry)
        .run(
            context -> {
              assertThat(context).hasNotFailed();
              MockMvc mvc =
                  MockMvcBuilders.webAppContextSetup((WebApplicationContext) context).build();
              for (String path : paths) {
                Map<String, Double> before = readings(registry);
                MvcResult result = mvc.perform(get(path)).andReturn();
                if (result.getRequest().isAsyncStarted()) {
                  // Spring gives the future's value to the handlers on a second dispatch
                  result.getAsyncResult();
                  result = mvc.perform(asyncDispatch(result)).andReturn();
                }
                MockHttpServletResponse response = result.getResponse();
                handled.add(
                    new Handled(
                        new Answer(
                            path,
                            response.getStatus(),
                            response.getContentAsString(),
                            response.getForwardedUrl()),
                        moved(before, readings(registry))));
              }
            });
    assertThat(handled).hasSameSizeAs(paths);
    return handled;
  }

  /** Reads every HKJ meter, named with its tags and the statistic, such as a count or a total. */
  private static Map<String, Double> readings(MeterRegistry registry) {
    Map<String, Double> readings = new TreeMap<>();
    for (Meter meter : registry.getMeters()) {
      if (meter.getId().getName().startsWith("hkj.")) {
        String tags =
            meter.getId().getTags().stream().map(Tag::getValue).collect(Collectors.joining(","));
        for (Measurement measurement : meter.measure()) {
          readings.put(
              "%s[%s] %s".formatted(meter.getId().getName(), tags, measurement.getStatistic()),
              measurement.getValue());
        }
      }
    }
    return readings;
  }

  private static Map<String, Double> moved(Map<String, Double> before, Map<String, Double> after) {
    Map<String, Double> moved = new TreeMap<>();
    after.forEach(
        (reading, value) -> {
          double change = value - before.getOrDefault(reading, 0.0);
          // A summary's maximum is no count: it moves only when a larger value arrives
          if (change != 0 && !reading.endsWith(" MAX")) {
            moved.put(reading, change);
          }
        });
    return moved;
  }

  private static List<Answer> answers(List<Handled> handled) {
    return handled.stream().map(Handled::answer).toList();
  }

  static Stream<Arguments> outcomes() {
    return Stream.of(
        Arguments.of("a Right", RIGHTS, 200, Map.of("hkj.either.invocations[success] COUNT", 1.0)),
        Arguments.of(
            "a Left, by its error's class as well",
            LEFTS,
            404,
            Map.of(
                "hkj.either.invocations[error] COUNT", 1.0,
                "hkj.either.errors[UserNotFound] COUNT", 1.0)),
        Arguments.of("a Valid", VALIDS, 200, Map.of("hkj.validated.invocations[valid] COUNT", 1.0)),
        Arguments.of(
            "an Invalid, with its number of errors",
            INVALIDS,
            400,
            Map.of(
                "hkj.validated.invocations[invalid] COUNT", 1.0,
                "hkj.validated.error_count[] COUNT", 1.0,
                "hkj.validated.error_count[] TOTAL", 3.0)));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("outcomes")
  @DisplayName(
      "once, by its outcome: raw, as a path or from a CompletableFuture, and as JSON or as a view")
  void countedOnce(String outcome, List<String> paths, int status, Map<String, Double> counted) {
    assertThat(request(new SimpleMeterRegistry(), paths))
        .allSatisfy(
            handled -> {
              assertThat(handled.answer().status()).isEqualTo(status);
              assertThat(handled.moved()).isEqualTo(counted);
            });
  }

  @Test
  @DisplayName("but a constraint that fails before the controller runs is not")
  void aFailedConstraintIsNotCounted() {
    assertThat(request(new SimpleMeterRegistry(), List.of("/validated/constrained?page=0")))
        .singleElement()
        .satisfies(
            handled -> {
              assertThat(handled.answer().status()).isEqualTo(422);
              assertThat(handled.moved()).isEmpty();
            });
  }

  @Test
  @DisplayName("but not with the metrics off, and it is then answered the same")
  void answeredTheSameWithoutMetrics() {
    List<String> paths = Stream.of(RIGHTS, LEFTS, VALIDS, INVALIDS).flatMap(List::stream).toList();
    MeterRegistry unused = new SimpleMeterRegistry();

    List<Handled> without = request(unused, paths, "hkj.actuator.metrics-enabled=false");

    assertThat(unused.getMeters()).isEmpty();
    assertThat(answers(without)).isEqualTo(answers(request(new SimpleMeterRegistry(), paths)));
  }

  @Test
  @DisplayName("and is answered the same when the registry refuses a meter")
  void answeredTheSameWithAMeterRefused() {
    List<String> paths = Stream.of(LEFTS, INVALIDS).flatMap(List::stream).toList();
    Set<String> refused = new TreeSet<>();
    MeterRegistry refusing = new SimpleMeterRegistry();
    refusing
        .config()
        .meterFilter(
            new MeterFilter() {
              @Override
              public Meter.Id map(Meter.Id id) {
                // The two meters looked up as an outcome is recorded, not at start-up
                if (Set.of("hkj.either.errors", "hkj.validated.error_count")
                    .contains(id.getName())) {
                  refused.add(id.getName());
                  throw new IllegalStateException("the registry refused the meter");
                }
                return id;
              }
            });

    List<Handled> handled = request(refusing, paths);

    assertThat(refused).containsExactly("hkj.either.errors", "hkj.validated.error_count");
    assertThat(answers(handled)).isEqualTo(answers(request(new SimpleMeterRegistry(), paths)));
  }
}
