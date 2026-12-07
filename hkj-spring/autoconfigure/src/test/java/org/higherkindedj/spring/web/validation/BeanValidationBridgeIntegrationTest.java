// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.validation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.eitherorboth.EitherOrBoth;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.validated.FieldError;
import org.higherkindedj.spring.autoconfigure.HkjAutoConfiguration;
import org.higherkindedj.spring.autoconfigure.HkjWebMvcAutoConfiguration;
import org.higherkindedj.spring.http.ErrorStatus;
import org.higherkindedj.spring.http.ViewCarrier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.validation.autoconfigure.ValidationAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.DispatcherServletAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.BindingResult;
import org.springframework.validation.Errors;
import org.springframework.validation.Validator;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.InitBinder;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter;

/**
 * Drives the bean validation bridge and the view-returning {@code Either} through a real Spring MVC
 * context, so the resolver's place among Spring's own and the rendered view are what a running
 * application gets.
 */
@DisplayName("Bean validation bridge and view-returning Either, through Spring MVC")
class BeanValidationBridgeIntegrationTest {

  private final WebApplicationContextRunner contextRunner =
      new WebApplicationContextRunner()
          .withConfiguration(
              AutoConfigurations.of(
                  DispatcherServletAutoConfiguration.class,
                  WebMvcAutoConfiguration.class,
                  JacksonAutoConfiguration.class,
                  ValidationAutoConfiguration.class,
                  HkjAutoConfiguration.class,
                  HkjWebMvcAutoConfiguration.class))
          .withUserConfiguration(Controllers.class);

  /** Runs {@code check} against MockMvc over a context built with {@code properties}. */
  private void withMvc(MvcCheck check, String... properties) {
    contextRunner
        .withPropertyValues(properties)
        .run(
            context -> {
              assertThat(context).hasNotFailed();
              check.accept(
                  MockMvcBuilders.webAppContextSetup((WebApplicationContext) context).build());
            });
  }

  private static MockHttpServletRequestBuilder json(String uri, String body) {
    return post(uri).contentType(MediaType.APPLICATION_JSON).content(body);
  }

  private static final String BAD_SIGNUP =
      """
      {"name": " ", "address": {"zip": "abc"}, "lines": [{"price": 1}, {"price": -1}]}
      """;

  @Nested
  @DisplayName("A @Valid @RequestBody that fails")
  class RequestBodies {

    @Test
    @DisplayName("is written as the FieldError 422, every error located by its field")
    void locatedByField() {
      withMvc(
          mvc ->
              assertSignupErrors(mvc.perform(json("/api/signup", BAD_SIGNUP)))
                  .andExpect(status().isUnprocessableContent()));
    }

    @Test
    @DisplayName("is written the same way for a handler returning an Either")
    void eitherHandler() {
      withMvc(
          mvc ->
              assertSignupErrors(mvc.perform(json("/api/signup/either", BAD_SIGNUP)))
                  .andExpect(status().isUnprocessableContent()));
    }

    @Test
    @DisplayName("takes the status hkj.web.validation-field-error-status configures")
    void configuredStatus() {
      withMvc(
          mvc ->
              assertSignupErrors(mvc.perform(json("/api/signup", BAD_SIGNUP)))
                  .andExpect(status().isBadRequest()),
          "hkj.web.validation-field-error-status=400");
    }

    @Test
    @DisplayName("is left to Spring's 400 when the bridge is turned off")
    void turnedOff() {
      withMvc(
          mvc ->
              mvc.perform(json("/api/signup", BAD_SIGNUP))
                  .andExpect(status().isBadRequest())
                  .andExpect(jsonPath("$.valid").doesNotExist()),
          "hkj.web.bean-validation-bridge-enabled=false");
    }

    @Test
    @DisplayName("on the whole body is about the body, beside its elements' errors")
    void wholeBody() {
      withMvc(
          mvc ->
              mvc.perform(json("/api/lines/limited", "[{\"price\": 1}, {\"price\": 0}]"))
                  .andExpect(status().isUnprocessableContent())
                  .andExpect(jsonPath("$.errors[*].path").value(contains("", "1.price"))));
    }

    @Test
    @DisplayName("is written for a @Controller that returns EitherOrBoth, which it writes as JSON")
    void eitherOrBothController() {
      withMvc(
          mvc ->
              mvc.perform(json("/pages/signup/warnings", BAD_SIGNUP))
                  .andExpect(status().isUnprocessableContent())
                  .andExpect(jsonPath("$.errorCount").value(3)));
    }

    @Test
    @DisplayName("is written for a @Controller that returns a ResponseEntity")
    void responseEntityController() {
      withMvc(
          mvc ->
              mvc.perform(json("/pages/signup/entity", BAD_SIGNUP))
                  .andExpect(status().isUnprocessableContent())
                  .andExpect(jsonPath("$.errorCount").value(3)));
    }

    @Test
    @DisplayName("follows the handlers Spring MVC uses: a disabled Either handler writes no JSON")
    void followsTheRegisteredHandlers() {
      withMvc(
          mvc ->
              mvc.perform(json("/pages/signup/either", BAD_SIGNUP))
                  .andExpect(status().isUnprocessableContent()));
      withMvc(
          mvc ->
              mvc.perform(json("/pages/signup/either", BAD_SIGNUP))
                  .andExpect(status().isBadRequest())
                  .andExpect(jsonPath("$.valid").doesNotExist()),
          "hkj.web.either-path-enabled=false");
    }

    @Test
    @DisplayName("is written beside a second adapter, such as Spring Data REST adds")
    void secondAdapter() {
      contextRunner
          .withUserConfiguration(SecondAdapter.class)
          .run(
              context ->
                  MockMvcBuilders.webAppContextSetup((WebApplicationContext) context)
                      .build()
                      .perform(json("/api/signup", BAD_SIGNUP))
                      .andExpect(status().isUnprocessableContent()));
    }

    @Test
    @DisplayName("of list elements is located by the element's index")
    void listElements() {
      withMvc(
          mvc ->
              mvc.perform(json("/api/lines", "[{\"price\": 1}, {\"price\": 0}]"))
                  .andExpect(status().isUnprocessableContent())
                  .andExpect(jsonPath("$.errors[0].path").value("1.price"))
                  .andExpect(jsonPath("$.errorCount").value(1)));
    }

    private ResultActions assertSignupErrors(ResultActions result) throws Exception {
      return result
          .andExpect(jsonPath("$.valid").value(false))
          .andExpect(jsonPath("$.errorCount").value(3))
          .andExpect(
              jsonPath("$.errors[*].path")
                  .value(containsInAnyOrder("name", "address.zip", "lines.1.price")))
          .andExpect(
              jsonPath("$.errors[?(@.path == 'lines.1.price')].segments[*]")
                  .value(contains("lines", "1", "price")))
          .andExpect(
              jsonPath("$.errors[?(@.path == 'address.zip')].message")
                  .value(contains("must be 5 digits")));
    }
  }

  @Nested
  @DisplayName("A constrained request value that fails Spring's method validation")
  class RequestValues {

    @Test
    @DisplayName("is located by the name the request gives it")
    void requestName() {
      withMvc(
          mvc ->
              mvc.perform(get("/api/page").param("page", "0").param("page-size", "500"))
                  .andExpect(status().isUnprocessableContent())
                  .andExpect(
                      jsonPath("$.errors[*].path").value(containsInAnyOrder("page", "page-size"))));
    }

    @Test
    @DisplayName("in a container is located by the element's index too")
    void containerElement() {
      withMvc(
          mvc ->
              mvc.perform(get("/api/tags").param("tags", "a", " "))
                  .andExpect(status().isUnprocessableContent())
                  .andExpect(jsonPath("$.errors[0].path").value("tags.1")));
    }

    @Test
    @DisplayName("that could not be converted is reported without Spring's conversion message")
    void conversionFailure() {
      withMvc(
          mvc ->
              mvc.perform(get("/api/filter").param("age", "abc"))
                  .andExpect(status().isUnprocessableContent())
                  .andExpect(jsonPath("$.errors[0].path").value("age"))
                  .andExpect(
                      jsonPath("$.errors[0].message").value(BindingResults.CONVERSION_MESSAGE)));
    }

    @Test
    @DisplayName("in a map of every request parameter is located by the parameter's name")
    void parameterMap() {
      withMvc(
          mvc ->
              mvc.perform(get("/api/search").param("q", " "))
                  .andExpect(status().isUnprocessableContent())
                  .andExpect(jsonPath("$.errors[0].path").value("q")));
    }

    @Test
    @DisplayName("of a @Validated controller adapting its violations is located the same way")
    void adaptedViolations() {
      withMvc(
          mvc ->
              mvc.perform(get("/legacy/page").param("page", "0"))
                  .andExpect(status().isUnprocessableContent())
                  .andExpect(jsonPath("$.errors[0].path").value("page")),
          "spring.validation.method.adapt-constraint-violations=true");
    }

    @Test
    @DisplayName("of a @Validated controller proxied through its interface is located the same way")
    void interfaceProxiedController() {
      for (String adapt : List.of("false", "true")) {
        contextRunner
            .withUserConfiguration(InterfaceProxied.class)
            .withPropertyValues(
                "spring.aop.proxy-target-class=false",
                "spring.validation.method.adapt-constraint-violations=" + adapt)
            .run(
                context ->
                    MockMvcBuilders.webAppContextSetup((WebApplicationContext) context)
                        .build()
                        .perform(get("/proxied/page").param("page", "0"))
                        .andExpect(status().isUnprocessableContent())
                        .andExpect(jsonPath("$.errors[0].path").value("page")));
      }
    }

    @Test
    @DisplayName("of a @Validated controller is located the same way")
    void validatedController() {
      withMvc(
          mvc ->
              mvc.perform(get("/legacy/page").param("page", "0"))
                  .andExpect(status().isUnprocessableContent())
                  .andExpect(jsonPath("$.errors[0].path").value("page")));
    }
  }

  @Nested
  @DisplayName("Failures the bridge leaves alone")
  class LeftAlone {

    @Test
    @DisplayName("a violation raised by another bean, here a service, is not the client's to fix")
    void otherBean() {
      withMvc(
          mvc ->
              assertThatThrownBy(() -> mvc.perform(get("/legacy/service")))
                  .hasCauseInstanceOf(ConstraintViolationException.class));
    }

    @Test
    @DisplayName("an adapted violation raised by another bean is not the client's to fix either")
    void otherBeanAdapted() {
      withMvc(
          mvc ->
              mvc.perform(get("/legacy/service"))
                  .andExpect(status().isInternalServerError())
                  .andExpect(jsonPath("$.valid").doesNotExist()),
          "spring.validation.method.adapt-constraint-violations=true");
    }

    @Test
    @DisplayName("a @RestController method that returns a view keeps Spring's 400")
    void restControllerView() {
      withMvc(
          mvc ->
              mvc.perform(json("/api/signup/page", BAD_SIGNUP))
                  .andExpect(status().isBadRequest())
                  .andExpect(jsonPath("$.valid").doesNotExist()));
    }

    @Test
    @DisplayName("a return value that fails its constraint is the server's error")
    void returnValue() {
      withMvc(mvc -> mvc.perform(get("/api/blank")).andExpect(status().isInternalServerError()));
    }

    @Test
    @DisplayName("a handler that renders a view keeps Spring's 400")
    void viewHandler() {
      withMvc(
          mvc ->
              mvc.perform(post("/pages/profile").param("name", " "))
                  .andExpect(status().isBadRequest())
                  .andExpect(jsonPath("$.valid").doesNotExist()));
    }

    @Test
    @DisplayName("Spring Boot's problem-details handler, when enabled, still wins")
    void problemDetails() {
      withMvc(
          mvc ->
              mvc.perform(json("/api/signup", BAD_SIGNUP))
                  .andExpect(status().isBadRequest())
                  .andExpect(jsonPath("$.detail").value("Invalid request content."))
                  .andExpect(jsonPath("$.valid").doesNotExist()),
          "spring.mvc.problemdetails.enabled=true");
    }

    @Test
    @DisplayName("an application's own @ExceptionHandler still wins")
    void ownHandler() {
      contextRunner
          .withUserConfiguration(OwnAdvice.class)
          .run(
              context ->
                  MockMvcBuilders.webAppContextSetup((WebApplicationContext) context)
                      .build()
                      .perform(json("/api/signup", BAD_SIGNUP))
                      .andExpect(status().isIAmATeapot()));
    }
  }

  @Nested
  @DisplayName("A view-returning handler's Either")
  class Views {

    @Test
    @DisplayName("renders the Right's view")
    void right() {
      withMvc(
          mvc ->
              mvc.perform(get("/pages/users/7"))
                  .andExpect(status().isOk())
                  .andExpect(view().name("users/show")));
    }

    @Test
    @DisplayName("renders the error view for a Left, with its status and the error in the model")
    void left() {
      withMvc(
          mvc ->
              mvc.perform(get("/pages/users/404"))
                  .andExpect(status().isNotFound())
                  .andExpect(view().name("error"))
                  .andExpect(model().attribute("left", new UserNotFoundError("404")))
                  .andExpect(model().attribute("status", 404))
                  .andExpect(model().attribute("error", "Not Found")));
    }

    @Test
    @DisplayName(
        "renders a Left beside an @InitBinder that adds a form's validator to every binder")
    void initBinder() {
      withMvc(
          mvc ->
              mvc.perform(get("/bound/users/404"))
                  .andExpect(status().isNotFound())
                  .andExpect(view().name("error")));
    }

    @Test
    @DisplayName("renders the configured error view")
    void configuredErrorView() {
      withMvc(
          mvc -> mvc.perform(get("/pages/users/404")).andExpect(view().name("fragments/oops")),
          "hkj.web.either.error-view=fragments/oops");
    }

    @Test
    @DisplayName("with a BindingResult, re-renders the form a ViewCarrier names, at its status")
    void formRoundTrip() {
      withMvc(
          mvc ->
              mvc.perform(post("/pages/users").param("name", " "))
                  .andExpect(status().isUnprocessableContent())
                  .andExpect(view().name("users/edit"))
                  .andExpect(model().attributeHasFieldErrors("profile", "name")));
    }

    @Test
    @DisplayName("with a BindingResult, re-renders a form Spring could not construct")
    void unconstructedForm() {
      withMvc(
          mvc ->
              mvc.perform(post("/pages/bookings").param("seats", "abc"))
                  .andExpect(status().isUnprocessableContent())
                  .andExpect(view().name("bookings/edit"))
                  .andExpect(model().attributeHasFieldErrors("booking", "seats")));
    }

    @Test
    @DisplayName("with a BindingResult and a valid form, follows the Right's redirect")
    void formRedirect() {
      withMvc(
          mvc ->
              mvc.perform(post("/pages/users").param("name", "Ada"))
                  .andExpect(status().is3xxRedirection())
                  .andExpect(view().name("redirect:/pages/users/1")));
    }
  }

  @FunctionalInterface
  interface MvcCheck {
    void accept(MockMvc mvc) throws Exception;
  }

  record Address(@Pattern(regexp = "\\d{5}", message = "must be 5 digits") String zip) {}

  record Line(@Positive int price) {}

  record Signup(@NotBlank String name, @Valid Address address, List<@Valid Line> lines) {}

  record Filter(@Min(0) Integer age) {}

  record Profile(@NotBlank String name) {}

  /** Refuses a missing name, so Spring cannot construct it from a request without one. */
  record Booking(String name, int seats) {
    Booking {
      Objects.requireNonNull(name, "name");
    }
  }

  record UserNotFoundError(String id) {}

  @ErrorStatus(422)
  record FormRejected(NonEmptyList<FieldError> errors, String viewName) implements ViewCarrier {}

  @Configuration(proxyBeanMethods = false)
  static class Controllers {
    @Bean
    Api api() {
      return new Api();
    }

    @Bean
    Pages pages() {
      return new Pages();
    }

    @Bean
    BoundPages boundPages() {
      return new BoundPages();
    }

    @Bean
    Legacy legacy(Registrations registrations) {
      return new Legacy(registrations);
    }

    @Bean
    Registrations registrations() {
      return new Registrations();
    }
  }

  @Configuration(proxyBeanMethods = false)
  static class InterfaceProxied {
    @Bean
    PagedApi pagedApi() {
      return new PagedApiController();
    }
  }

  /** A controller mapped and validated through its interface, so a JDK proxy can stand in it. */
  @RestController
  @Validated
  interface PagedApi {
    @GetMapping("/proxied/page")
    String page(@RequestParam("page") @Min(1) int page);
  }

  static class PagedApiController implements PagedApi {
    @Override
    public String page(int page) {
      return "ok";
    }
  }

  @Configuration(proxyBeanMethods = false)
  static class SecondAdapter {
    /** Serves no handler of these tests, as Spring Data REST's adapter serves only its own. */
    @Bean
    RequestMappingHandlerAdapter repositoryAdapter() {
      return new RequestMappingHandlerAdapter() {
        @Override
        protected boolean supportsInternal(HandlerMethod handlerMethod) {
          return false;
        }
      };
    }
  }

  @Configuration(proxyBeanMethods = false)
  static class OwnAdvice {
    @Bean
    TeapotAdvice teapotAdvice() {
      return new TeapotAdvice();
    }
  }

  @RestControllerAdvice
  static class TeapotAdvice {
    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<String> teapot(MethodArgumentNotValidException e) {
      return ResponseEntity.status(HttpStatus.I_AM_A_TEAPOT).body("mine");
    }
  }

  @RestController
  static class Api {
    @PostMapping("/api/signup")
    Signup signup(@Valid @RequestBody Signup signup) {
      return signup;
    }

    @PostMapping("/api/signup/either")
    Either<String, Signup> signupEither(@Valid @RequestBody Signup signup) {
      return Either.right(signup);
    }

    @PostMapping("/api/lines")
    int lines(@RequestBody List<@Valid Line> lines) {
      return lines.size();
    }

    @PostMapping("/api/lines/limited")
    int limited(@RequestBody @Size(max = 1) List<@Valid Line> lines) {
      return lines.size();
    }

    @GetMapping("/api/search")
    String search(@RequestParam Map<String, @NotBlank String> parameters) {
      return "ok";
    }

    @PostMapping("/api/signup/page")
    ModelAndView signupPage(@Valid @RequestBody Signup signup) {
      return new ModelAndView("signups/show");
    }

    @GetMapping("/api/page")
    String page(
        @RequestParam("page") @Min(1) int page, @RequestParam("page-size") @Max(100) int size) {
      return "ok";
    }

    @GetMapping("/api/tags")
    String tags(@RequestParam("tags") List<@NotBlank String> tags) {
      return "ok";
    }

    @GetMapping("/api/filter")
    String filter(@Valid Filter filter) {
      return "ok";
    }

    @GetMapping("/api/blank")
    @NotBlank
    String blank() {
      return "";
    }
  }

  @Controller
  static class Pages {
    @PostMapping("/pages/profile")
    String profile(@Valid Profile profile) {
      return "profiles/show";
    }

    @GetMapping("/pages/users/{id}")
    Either<UserNotFoundError, String> user(@PathVariable("id") String id) {
      return "404".equals(id) ? Either.left(new UserNotFoundError(id)) : Either.right("users/show");
    }

    @PostMapping("/pages/signup/entity")
    ResponseEntity<Signup> signupEntity(@Valid @RequestBody Signup signup) {
      return ResponseEntity.ok(signup);
    }

    @PostMapping("/pages/signup/either")
    Either<String, Signup> signupEither(@Valid @RequestBody Signup signup) {
      return Either.right(signup);
    }

    @PostMapping("/pages/signup/warnings")
    EitherOrBoth<String, Signup> signupWithWarnings(@Valid @RequestBody Signup signup) {
      return EitherOrBoth.right(signup);
    }

    @PostMapping("/pages/bookings")
    Either<FormRejected, String> book(@Valid Booking booking, BindingResult result) {
      return BindingResults.toValidated(booking, result)
          .toEither()
          .mapLeft(errors -> new FormRejected(errors, "bookings/edit"))
          .map(saved -> "redirect:/pages/bookings");
    }

    @PostMapping("/pages/users")
    Either<FormRejected, String> save(@Valid Profile profile, BindingResult result) {
      return BindingResults.toValidated(profile, result)
          .toEither()
          .mapLeft(errors -> new FormRejected(errors, "users/edit"))
          .map(saved -> "redirect:/pages/users/1");
    }
  }

  /** A page controller whose unnamed @InitBinder adds a validator that suits only its form. */
  @Controller
  static class BoundPages {
    @InitBinder
    void init(WebDataBinder binder) {
      binder.addValidators(new ProfileValidator());
    }

    @GetMapping("/bound/users/{id}")
    Either<UserNotFoundError, String> user(@PathVariable("id") String id) {
      return Either.left(new UserNotFoundError(id));
    }
  }

  static class ProfileValidator implements Validator {
    @Override
    public boolean supports(Class<?> type) {
      return Profile.class.isAssignableFrom(type);
    }

    @Override
    public void validate(Object target, Errors errors) {}
  }

  @RestController
  @Validated
  static class Legacy {
    private final Registrations registrations;

    Legacy(Registrations registrations) {
      this.registrations = registrations;
    }

    @GetMapping("/legacy/page")
    public String page(@RequestParam("page") @Min(1) int page) {
      return "ok";
    }

    @GetMapping("/legacy/service")
    public String service() {
      return registrations.register(" ");
    }
  }

  @Validated
  static class Registrations {
    public String register(@NotBlank String name) {
      return name;
    }
  }
}
