<!-- description: Read Maybe, Try and Validated in a Thymeleaf template with #maybe, #try and #validated, return an Either from a page controller, and let htmx swap the panel, a Left included. -->

# Thymeleaf and htmx: Higher-Kinded-J Types in Server-Rendered Pages

_Read `Maybe`, `Try` and `Validated` in a template, and let htmx swap a page controller's `Either`, its `Left` included._

~~~admonish info title="What You'll Learn"
- Add `hkj-spring-boot-thymeleaf` and read a `Maybe`, `Try` and `Validated` with `#maybe`, `#try` and `#validated`
- Bind a `Maybe`'s value once, so a link renders only where there is a value
- Read a `Try`'s success value or failure message
- Read a `Validated` value or its errors, and iterate over validation errors
- Return an `Either` from a page controller, and let htmx swap its `Left` in at 404
- Serve the whole page to a visit and the panel alone to htmx
~~~

~~~admonish note title="Before You Start"
This page builds on [view-returning controllers](bean_validation_and_views.md#view-returning-controllers):
how the starter renders the `Either` a page controller returns.
~~~

~~~admonish example title="See Example Code"
The [Thymeleaf and htmx showcase](https://github.com/higher-kinded-j/higher-kinded-j/tree/main/hkj-spring/thymeleaf-example)
is a short tour to run and open in a browser.
[TourPagesTest](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-spring/thymeleaf-example/src/test/java/org/higherkindedj/spring/thymeleafexample/TourPagesTest.java)
renders every page and panel of it.
~~~

---

## A `Maybe` in a template {#a-maybe-in-a-template}

A page often shows something only when it exists, such as a link to the previous step. In the
domain that is a `Maybe`. A Thymeleaf template that receives one has `isJust()` and `get()` to work
with, and `get()` on an empty `Maybe` throws in the middle of rendering. So the template guards,
and reads the same value three times:

```html
<a th:if="${page.previous().isJust()}"
   th:href="@{/steps/{n}(n=${page.previous().get().number()})}"
   th:text="${page.previous().get().title()}">Previous</a>
```

The other way out is worse. The controller unwraps every `Maybe` to `null` before it adds it to
the model, and the template is back to the null checks the `Maybe` was there to remove.

`hkj-spring-boot-thymeleaf` gives every template a `#maybe` expression object instead.

## Add the module {#add-the-module}

Add it beside the starter and Spring Boot's Thymeleaf starter:

```gradle
// build.gradle.kts, with the hkj-bom platform imported
dependencies {
    implementation("io.github.higher-kinded-j:hkj-spring-boot-starter")
    implementation("io.github.higher-kinded-j:hkj-spring-boot-thymeleaf")
    implementation("org.springframework.boot:spring-boot-starter-thymeleaf")
}
```

Or with Maven, with the `hkj-bom` imported to supply the version:

```xml
<dependency>
    <groupId>io.github.higher-kinded-j</groupId>
    <artifactId>hkj-spring-boot-thymeleaf</artifactId>
</dependency>
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-thymeleaf</artifactId>
</dependency>
```

There is nothing else to set up. The module's auto-configuration registers `HkjDialect`, and Spring
Boot adds that dialect to the template engine it configures, in a `@WebMvcTest` slice too.

## Read a `Maybe` with `#maybe` {#read-a-maybe}

The showcase's page holds a step and the steps either side of it. The first step has no previous
step and the last has no next, so each neighbour is a `Maybe`:

```java
{{#include ../../../hkj-spring/thymeleaf-example/src/main/java/org/higherkindedj/spring/thymeleafexample/tour/StepPage.java:imports}}

{{#include ../../../hkj-spring/thymeleaf-example/src/main/java/org/higherkindedj/spring/thymeleafexample/tour/StepPage.java:step_page}}
```

The template binds each neighbour once, on a `th:block`, and renders its link only where there is a
step to go to:

```html
{{#include ../../../hkj-spring/thymeleaf-example/src/main/resources/templates/tour.html:neighbours}}
```

`#maybe` has four methods:

| Method | Answers |
|---|---|
| `#maybe.isJust(m)` | `true` when `m` holds a value |
| `#maybe.isNothing(m)` | `true` when `m` holds none |
| `#maybe.orNull(m)` | The value, or `null` when there is none |
| `#maybe.orElse(m, fallback)` | The value, or `fallback` when there is none |

`orNull` is the only method that answers `null`, as Guava's `Optional.orNull()` does. SpEL's `?.`
reads into the value through it, as in `${#maybe.orNull(page.previous)?.title}`. The tour's second
step shows `orElse` and `isNothing` working:

```html
{{#include ../../../hkj-spring/thymeleaf-example/src/main/resources/templates/demos.html:maybe_demo}}
```

~~~admonish warning title="Test the bound value with != null"
Thymeleaf runs `th:if` before `th:with` on the same element. So
`<a th:with="prev=${#maybe.orNull(page.previous)}" th:if="${prev != null}">` never sees `prev`, and
renders nothing even when there is a previous step. Bind on an enclosing `th:block`, as the showcase
does. Test the value with `!= null`, not a bare `th:if="${prev}"`, which takes `0`, `false` or
`"off"` for no value.
~~~

## Read a `Try` with `#try` {#read-a-try}

A template that receives a `Try` and calls `get()` on it throws in the middle of rendering when the
`Try` is a `Failure`. The `#try` expression object reads it without that risk:

| Expression | Answers |
|---|---|
| `#try.isSuccess(t)` | `true` when `t` is a `Success` |
| `#try.isFailure(t)` | `true` when `t` is a `Failure` |
| `#try.value(t)` | The `Success`'s value as a `Maybe`, empty for a `Failure` |
| `#try.message(t)` | The `Failure`'s message as a `Maybe`, empty for a `Success`, or for a failure whose exception has no message |

`value` and `message` answer a `Maybe`, so a template reads them with `#maybe`, as in
`${#maybe.orElse(#try.message(result), 'Something went wrong')}`. `#try` answers the failure's
message and not the exception, since Thymeleaf 3.1 does not let a template read a member of a JDK
class. A page that needs more should have the controller turn the failure into a domain error first.
The tour's fourth step shows `#try` working:

```html
{{#include ../../../hkj-spring/thymeleaf-example/src/main/resources/templates/demos.html:try_demo}}
```

As with `#maybe`, a `null` in place of the `Try` fails the template, naming the method.

## Read a `Validated` with `#validated` {#read-a-validated}

A `Validated<E, A>` holds either a valid value or an error. The `#validated` expression object
lets a template inspect either side without the controller unwrapping the value first.

It provides four methods:

| Method | Answers |
|---|---|
| `#validated.isValid(v)` | `true` when `v` holds a valid value |
| `#validated.isInvalid(v)` | `true` when `v` holds an error |
| `#validated.value(v)` | A `Maybe<A>`: the value for `Valid`, empty for `Invalid` |
| `#validated.error(v)` | A `Maybe<E>`: the error for `Invalid`, empty for `Valid` |

The `value` and `error` methods return `Maybe`, so use `#maybe` to read their results. For example,
a template can display the valid email or a fallback:

```html
<span th:text="${#maybe.orElse(#validated.value(form.email), 'invalid')}">ada@example.com</span>
```

When the error is a list, `th:each` can iterate over the result of `#maybe.orNull`:

```html
<ul>
  <li th:each="problem : ${#maybe.orNull(#validated.error(form.email))}"
      th:text="${problem}">needs a domain</li>
</ul>
```

For a `Valid`, `#validated.error` returns an empty `Maybe`; `#maybe.orNull` produces `null`, so
the iteration renders no items.

The showcase demonstrates these methods together:

```html
{{#include ../../../hkj-spring/thymeleaf-example/src/main/resources/templates/demos.html:validated_demo}}
```

As with `#maybe` and `#try`, a `null` in place of the `Validated` fails the template, naming the method.

## Return an `Either`, and let htmx swap it {#either-and-htmx}

htmx is a small JavaScript library that swaps HTML from the server into the page, as its `hx-`
attributes ask. The showcase serves it from its webjar, which needs two runtime dependencies,
`org.webjars.npm:htmx.org` and `org.webjars:webjars-locator-lite`, and one line in the page:

```html
{{#include ../../../hkj-spring/thymeleaf-example/src/main/resources/templates/tour.html:htmx}}
```

The panel is one element, `<section id="panel" th:fragment="panel">`. Each link asks for it with
`hx-get`, and `hx-target="#panel" hx-swap="outerHTML"` replaces it. `th:hx-get` lets Thymeleaf
write the `@{...}` URL into `hx-get`.

The controller asks the tour for the page and returns an `Either`. A step the tour does not have is
a `Left`:

```java
{{#include ../../../hkj-spring/thymeleaf-example/src/main/java/org/higherkindedj/spring/thymeleafexample/tour/TourController.java:imports}}

{{#include ../../../hkj-spring/thymeleaf-example/src/main/java/org/higherkindedj/spring/thymeleafexample/tour/TourController.java:tour_controller}}
```

Two handlers serve one URL. A visit, a reload, or a link followed without JavaScript gets the whole
page. htmx 4 sends `HX-Request-Type: partial` when it wants part of a page, and that request gets
the panel alone. Both set `Vary: HX-Request-Type`, so a cache keeps the page and the panel apart.
Each link carries the same URL in `href` and `hx-get`, so it works either way. htmx swaps the panel
in and pushes the URL, so the back button and a reload still work. This page uses htmx 4; on htmx 2,
map the panel and let a 404 through as [the fine print](#the-fine-print) shows.

The starter renders the `Either` as it renders any page controller's. A `Right` renders its view.
A `Left` takes the status its error gives it, and `StepNotFound` gets 404 from the `NotFound` in
its class name. It renders in the view it names through
[`ViewCarrier`](bean_validation_and_views.md#view-carrier). The controller gives it the view the
`Right` would have had, so a visit gets the whole page and htmx gets the panel:

```java
{{#include ../../../hkj-spring/thymeleaf-example/src/main/java/org/higherkindedj/spring/thymeleafexample/tour/StepNotFound.java:imports}}

{{#include ../../../hkj-spring/thymeleaf-example/src/main/java/org/higherkindedj/spring/thymeleafexample/tour/StepNotFound.java:step_not_found}}
```

The model holds the error as `left`, beside the response's `status` and its reason, `error`:

```html
{{#include ../../../hkj-spring/thymeleaf-example/src/main/resources/templates/tour.html:missing}}
```

htmx 4 swaps every response but a 204 and a 304, so the panel for a missing step arrives at 404 and
is swapped in like any other.

## Run the showcase {#run-the-showcase}

```bash
./gradlew :hkj-spring:thymeleaf-example:bootRun
```

Open `http://localhost:8082`, click through the tour, then ask for the step after the last. In a
GitHub Codespace, the dev container forwards port 8082.

~~~admonish tip title="You can ship now"
A template reads a `Maybe`, `Try` and `Validated` with `#maybe`, `#try` and `#validated`. A page
controller returns its `Either` for htmx to swap in, a `Left` included. The rest of the page is for
when you need it.
~~~

---

## The fine print {#the-fine-print}

- **A `null` in place of a `Maybe`, `Try` or `Validated` fails the template.** Each expression method
  names itself, and Thymeleaf adds the template and the line.
- **`orElse` refuses a `null` fallback, as `Maybe.orElse`'s contract asks.** The message is
  `#maybe.orElse needs a fallback, not null: use #maybe.orNull for null`.
- **A fallback may be of another type than the value.** SpEL calls `orElse` without its type
  arguments, so `#maybe.orElse(page.previous, 'none')` answers a `Step` or the `String`.
- **There is no `map` or `fold` on these expression objects.** Thymeleaf evaluates expressions with
  SpEL under Spring, and SpEL has no lambda syntax, so a template cannot pass a function. `orNull`
  with `?.` reads into a value instead.
- **Without the dialect, `#maybe` is `null`.** A template then fails with SpEL's
  `EL1011E: Method call: Attempted to call method isJust(...) on null context object`, which does
  not name the module. Check that the module is on the classpath and that `hkj.thymeleaf.enabled`
  is not `false`.
- **An application that builds its own template engine adds the dialect itself.** Call
  `engine.addDialect(new HkjDialect())`.
- **Spring's SpEL reads some of a `Maybe` without the module.** `${page.previous.just}` reads
  `isJust()` as a property. `${page.previous.toOptional()?.title ?: 'none'}` works too, since
  Spring 7's `?.` and `?:` unwrap an `Optional`.
- **htmx 2 holds a 4xx response back.** Allow it in htmx's
  [`responseHandling`](https://htmx.org/docs/#response-handling), or the `Left`'s panel never
  reaches the page.
- **htmx 2 sends no `HX-Request-Type`.** Map the panel's handler with
  `headers = {"HX-Request=true", "!HX-History-Restore-Request"}` instead, which leaves a history
  restore to the whole page. Have both handlers set
  `Vary: HX-Request, HX-History-Restore-Request` in place of `HX-Request-Type`, or a cache can serve
  the panel to a visit.

- **Built and tested on Thymeleaf 3.1.5 and htmx 4.0.2 today**, with Spring Boot 4.1.

~~~admonish tip title="See Also"
- [Bean Validation and Views](bean_validation_and_views.md): how the starter renders a page controller's `Either`, and how a `Left` names its view
- [Error Status Mapping](spring_boot_integration.md#error-status-mapping): every rule that gives a `Left` its status
- [Maybe](../monads/maybe_monad.md): the type `#maybe` reads
- [Try](../monads/try_monad.md): the type `#try` reads
- [Validated](../monads/validated_monad.md): the type `#validated` reads
~~~

---

**Previous:** [Bean Validation and Views](bean_validation_and_views.md)
**Next:** [OpenAPI Documents](openapi.md)
