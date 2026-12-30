<!-- description: Answer a failed @Valid request with the same located 422 a returned Validated gets, and return an Either from a view-returning Spring MVC controller. -->

# Bean Validation and Views: One Error Vocabulary for Every Handler
## _`@Valid` Requests and View-Returning Controllers on the Same Railway_

~~~admonish info title="What You'll Learn"
- How a failed `@Valid` request gets the same located 422 that a returned `Validated` gets, with no code of yours
- How to keep `@Valid` failures in hand with a `BindingResult`, and carry on along the railway
- How a `@Controller` method returns `Either<DomainError, String>` and lets the starter set the status and pick the view
- How a `Left` names the view it renders with `ViewCarrier`, such as the form it came from
~~~

~~~admonish note title="Before You Start"
This page builds on [The 422 leg](spring_boot_integration.md#the-422-leg): the response a controller
gets when it returns an `Invalid` made of located `FieldError`s. The first half needs Jakarta Bean
Validation on the classpath, which `spring-boot-starter-validation` brings.
~~~

~~~admonish example title="See Example Code"
The example app's [`ValidationController`](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-spring/example/src/main/java/org/higherkindedj/spring/example/controller/ValidationController.java) answers a failed `@Valid` request both ways: through the bridge, and through a `BindingResult`.
~~~

## Overview

Two kinds of handler sit beside every endpoint that returns a `Validated`. Left to Spring, neither
shares its vocabulary.

A handler that takes a `@Valid @RequestBody` never sees a bad request. Spring rejects it before the
method runs, with its own 400 in its own body shape. One endpoint then answers in two vocabularies,
and the client meets Spring's first.

A handler that renders a view, such as a Thymeleaf page or an htmx fragment of one, returns a view
name. It cannot return the `Either` its service gave it, so it folds the `Either` by hand and sets
the status by hand. Each such handler restates the error-to-status mapping the starter already owns.

The starter closes both gaps. A failed `@Valid` request is written as the 422 leg, and a
view-returning handler returns the `Either`.

---

## A failed `@Valid` request gets the 422 leg {#valid-requests}

Add Bean Validation beside the starter:

```kotlin
implementation("org.springframework.boot:spring-boot-starter-validation")
```

Put the constraints on the request, as Bean Validation always has you do:

<!-- verify -->
```java
public record UserRequest(
        @NotBlank @Email String email,
        @NotBlank String firstName,
        @NotBlank String lastName) {}
```

The controller asks for validation with `@Valid` and returns what the service returns:

<!-- verify -->
```java
@RestController
@RequestMapping("/api/users")
public class UserController {

    private final UserService userService;

    public UserController(UserService userService) {
        this.userService = userService;
    }

    @PostMapping
    public Either<DomainError, User> createUser(@Valid @RequestBody UserRequest request) {
        return userService.create(request);
    }
}
```

A request with a bad email and an empty first name never reaches `createUser`. The client gets the
body a returned `Invalid` of located `FieldError`s gets, at the same status:

```json
{
  "valid": false,
  "errors": [
    {
      "path": "email",
      "segments": ["email"],
      "message": "must be a well-formed email address"
    },
    {
      "path": "firstName",
      "segments": ["firstName"],
      "message": "must not be blank"
    }
  ],
  "errorCount": 2
}
```

The status is 422, from `hkj.web.validation-field-error-status`. The messages are Hibernate
Validator's defaults. The errors are sorted by path, so the same request always gets the same
response. The example app's `POST /api/validation/signup` answers this way, and its
`ValidationControllerIntegrationTest` asserts the response.

The bridge does the job of a `@ControllerAdvice` that catches `MethodArgumentNotValidException` and
builds a body. What it adds is the body: the one the [422 leg](../glossary/effect-paths.md#leg)
writes, so a client reads every validation failure from one endpoint the same way. An advice your
application already has keeps answering, as [The fine print](#the-fine-print) says.

The bridge locates each failure where the client sent it:

| The failure | Its path |
|---|---|
| A field of a `@Valid` body or form | The field's path, split into segments: `address.zip`, `lines.1.price` |
| An element of a `@Valid` list body | The element's index, then the field: `1.price` |
| A constrained request value, such as `@RequestParam("page-size") @Max(100) int size` | The name the request gives it: `page-size` |
| An element of a constrained list value | The name, then the index: `tags.1` |
| A constraint on the whole object, or on the whole body | Empty: `"path": ""` |

A controller annotated `@Validated`, which validates its parameters through a proxy, gets the same
treatment. So do Spring's own checks of a constrained parameter on any other controller.

---

## Keeping the failures on the railway {#binding-result}

Declare a `BindingResult` straight after the `@Valid` parameter, and Spring hands the failures to
your method instead of rejecting the request. `BindingResults.toValidated` turns them into a
`Validated`, located exactly as the bridge locates them. Its `FieldError` is HKJ's
`org.higherkindedj.hkt.validated.FieldError`, not Spring's `org.springframework.validation.FieldError`:

<!-- verify -->
```java
@PostMapping("/check")
public Validated<NonEmptyList<FieldError>, UserRequest> check(
        @Valid @RequestBody UserRequest request, BindingResult result) {
    return BindingResults.toValidated(request, result);
}
```

The response is the one the bridge writes for the same request. The difference is that the failures
are a value in your method, which you can combine with your own checks, or turn into a domain error, as
[A `Left` that names its view](#view-carrier) does. `BindingResults.fieldErrors(result)` gives the same errors as a `List<FieldError>`.

---

## View-returning controllers return the `Either` {#view-returning-controllers}

A `@Controller` method that renders a page has had to fold its result by hand:

<!-- verify -->
```java
@GetMapping("/users/{id}")
public String show(@PathVariable String id, Model model, HttpServletResponse response) {
    return userService.findById(id).fold(
        error -> {
            int status = switch (error) {
                case UserNotFoundError _ -> HttpStatus.NOT_FOUND.value();
                case ValidationError _ -> HttpStatus.UNPROCESSABLE_CONTENT.value();
                default -> HttpStatus.BAD_REQUEST.value();
            };
            response.setStatus(status);
            model.addAttribute("error", error);
            return "error";
        },
        user -> {
            model.addAttribute("user", user);
            return "users/show";
        });
}
```

The switch restates, for one controller, what `@ErrorStatus`, the resolvers and the mapping table
already say for the whole application. Return the `Either` instead:

<!-- verify -->
```java
@Controller
public class UserPages {

    private final UserService userService;

    public UserPages(UserService userService) {
        this.userService = userService;
    }

    @GetMapping("/users/{id}")
    public Either<DomainError, String> show(@PathVariable String id, Model model) {
        return userService.findById(id)
            .map(user -> {
                model.addAttribute("user", user);
                return "users/show";
            });
    }
}
```

One status changes on the way. The switch gave `ValidationError` a 422, but the class-name rule
gives a name containing `Validation` a 400. Put `@ErrorStatus(422)` on `ValidationError` to keep
the 422, and every handler that returns one gets it.

A `Right` renders its view, exactly as returning the `String` would, a `redirect:` included. A `Left`
takes the status it would have as JSON, through the same
[order of resolution](spring_boot_integration.md#error-status-mapping), and its headers. It then
renders a view with the error in the model:

```mermaid
flowchart TD
    accTitle: How a view-returning handler's Either is rendered
    accDescr: The handler returns an Either of a domain error or a view name. A Right renders its view. A Left takes its status from the error status mapping and its headers from the error. If the Left is a ViewCarrier, the view it names is rendered; otherwise the configured error view is rendered.
    H["handler returns<br/>Either&lt;DomainError, String&gt;"] --> R{"Right?"}
    R -->|yes| V["render the Right's view"]
    R -->|no| S["status from the error status mapping<br/>headers from the error"]
    S --> W{"Left is a ViewCarrier?"}
    W -->|yes| V2["render the view it names"]
    W -->|no| V3["render hkj.web.either.error-view"]

    classDef wire fill:#8caaee,stroke:#1e66f5,color:#232634
    classDef domain fill:#a6d189,stroke:#40a02b,color:#232634
    classDef error fill:#e78284,stroke:#d20f39,color:#232634
    classDef decision fill:#e5c890,stroke:#df8e1d,color:#232634
    class H wire
    class R,W decision
    class V domain
    class S,V2,V3 error
```

In words: a `Right` is a page, and a `Left` is a page with the error's status, either the one it
names or the error view.

The handler renders views because it has no `@ResponseBody`, and the `Either`'s `Right` is a view
name. A `ModelAndView`, a `View` or Spring's `FragmentsRendering` works too, and so does the
`EitherPath` of any of them. On a `@RestController`, the same `Either<DomainError, String>` is still
written as JSON.

The model a `Left` renders with holds everything the handler put in it, and three attributes more:

| Attribute | Holds |
|---|---|
| `left` | The `Left` value itself |
| `status` | The status the response is written with, as an `int` |
| `error` | The status's reason phrase, such as `Not Found` |

The error view is `error` unless `hkj.web.either.error-view` names another. Spring Boot gives its own
error page the same view name, and its `status` and `error` attributes mean what Boot's do. A plain
`error` template therefore renders a `Left` too. Boot's per-status templates, such as
`error/404.html`, are found only by Boot's own error controller, so give the application an `error`
template, or name one with `hkj.web.either.error-view`. With neither, Spring Boot's fallback page
renders, at the `Left`'s status. A template written for a `Left` reads it
from `left`; one that read the error from `error`, as the handler before did, reads `left` now. The
three attributes replace any the handler put in the model under the same names.

### A `Left` that names its view {#view-carrier}

A failed form should come back as the same form, with its errors beside the fields. Give the
rejection the view to render by implementing `ViewCarrier`:

<!-- verify -->
```java
public record FormRejected(NonEmptyList<FieldError> errors, String viewName)
        implements DomainError, ViewCarrier, HttpStatusCarrier {

    @Override
    public int httpStatus() {
        return 422;
    }
}
```

The form handler then reads as its REST sibling does. The failures stay on the railway through
`BindingResults`, become a `FormRejected` that names the form, and a saved user redirects:

<!-- verify -->
```java
@PostMapping("/users/{id}")
public Either<DomainError, String> update(
        @PathVariable String id,
        @Valid @ModelAttribute UserRequest form,
        BindingResult result) {
    return BindingResults.toValidated(form, result)
        .toEither()
        .<DomainError>mapLeft(errors -> new FormRejected(errors, "users/edit"))
        .flatMap(valid -> userService.update(id, valid))
        .map(user -> "redirect:/users/" + user.id());
}
```

Spring keeps the `BindingResult` in the model, so the form's template shows each field's error as it
always has. `ViewCarrier`, like `HttpStatusCarrier`, is in `hkj-spring-boot-http`, which depends on
nothing from Spring, so an error type in a shared module can implement it.

Errors from a mapper, rather than from Bean Validation, go the other way: `BindingResults.reject`
puts them in the form's `BindingResult`, as [Thymeleaf and htmx](thymeleaf_and_htmx.md#form-errors)
shows. A handler can use both, `toValidated` and then the mapper, and reject the errors of whichever
failed: `reject` does not add an error the `BindingResult` already holds.

~~~admonish tip title="You can ship now"
A REST endpoint answers a failed `@Valid` request with the located 422, and a page controller
returns its service's `Either` with no status code of its own. The rest of the page is for when you
need it.
~~~

---

## The fine print {#the-fine-print}

The bridge answers for a handler that writes a body, and leaves every other failure as Spring
handles it:

| The handler, or the failure | Who answers |
|---|---|
| `@ResponseBody`, so every `@RestController` | The bridge |
| A `ResponseEntity` | The bridge |
| An Effect Path, `Either` or `Validated` the starter writes as JSON | The bridge |
| A handler that renders a view | Spring: 400, or 500 for a `@Validated` controller; declare a [`BindingResult`](#binding-result) to keep the failures |
| Your own return-value handler, for a method without `@ResponseBody` | Spring, unless the handler implements `BodyWritingHandler` and says it writes a body |
| A failed return value, such as `@NotBlank` on the method | Spring, with its 500: the server is at fault |
| A violation raised by another bean, such as a service | Spring, with its 500: the client did not cause it |
| A body that is not valid JSON, or does not fit the request type | Spring, with its 400 |
| A request value of the wrong type, such as `?page=abc` for an `int` | Spring, with its 400 |
| A required request value that is missing | Spring, with its 400 |

The last three are failures to read the request, which come before validation, so the bridge does
not see them.

- **Your own `@ExceptionHandler` still wins.** The bridge runs after every `@ExceptionHandler` method,
  and before Spring's own handling of these exceptions. A catch-all such as
  `@ExceptionHandler(Exception.class)` counts. Narrow or delete yours to let the bridge answer.
- **An advice that extends `ResponseEntityExceptionHandler` answers too.** That class handles
  `@Valid` failures itself, so the bridge never sees them. Spring Boot's problem-details handler, on
  when `spring.mvc.problemdetails.enabled` is set, is one of these. Neither handles a `@Validated`
  controller's `ConstraintViolationException`, which still reaches the bridge.
- **The OpenAPI document lists the 422.** With [hkj-spring-boot-openapi](openapi.md), a method
  whose failed parameter the bridge writes documents the 422 and its body, whatever it returns.
- **Turn the bridge off with `hkj.web.bean-validation-bridge-enabled: false`.** Spring answers
  again: 400, or 500 for a `@Validated` controller. Set `hkj.web.validation-field-error-status` to
  change the status the bridge shares with the 422 leg.
- **A message is the constraint's own text.** The bridge does not look its code up in
  `messages.properties`. Bean Validation has already interpolated it, so change it where Bean
  Validation reads it, in the constraint's `message`.
- **An unconvertible form field gets a fixed message.** It reads "could not be converted to the
  expected type", since Spring's own message for it names Java types, which a client should not see.
- **htmx 2 does not swap a 4xx response by default.** A form a `Left` re-renders at 422 then never
  reaches the page. Allow 422 in htmx's
  [`responseHandling`](https://htmx.org/docs/#response-handling), or give the rejection the status
  200 through `HttpStatusCarrier`. htmx 4 swaps every response but a 204 and a 304.

A view-returning handler's `Left` renders as the error view does, with three exceptions:

| The `Left` | What the response is |
|---|---|
| Names a `redirect:` view | The redirect, with the `Left`'s headers but no error status and none of the three attributes; carry a message across it with flash attributes |
| Has the status 204, 205 or 304 | The status and headers, with no view, as a JSON `Left` with that status gets no body |
| Is a one-shot `Iterable`, such as a stream's iterator | Its view, with the `Left` already read for its status; give a view a `Left` it can read again, such as a `List` |

---

~~~admonish info title="Key Takeaways"
* **One vocabulary per endpoint.** A failed `@Valid` request gets the body and status a returned `Invalid` of `FieldError`s gets.
* **`BindingResults.toValidated` keeps the failures as a value.** Declare a `BindingResult` and stay on the railway.
* **A page controller returns its `Either`.** A `Right` renders its view; a `Left` gets its status, its headers and an error view.
* **`ViewCarrier` lets a `Left` choose its view**, such as the form it came from.
~~~

~~~admonish tip title="See Also"
- [The 422 leg](spring_boot_integration.md#the-422-leg): the response the bridge shares
- [Error Status Mapping](spring_boot_integration.md#error-status-mapping): how a `Left` gets its status, for JSON and for a view
- [Configuration](spring_boot_integration.md#configuration): every `hkj.web.*` key
~~~

---

**Previous:** [Spring Boot Integration](spring_boot_integration.md)
**Next:** [Thymeleaf and htmx](thymeleaf_and_htmx.md)
