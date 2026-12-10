<!-- description: Read a Maybe in a Thymeleaf template with #maybe, return an Either from a page controller, and let htmx swap the panel, a Left included. -->

# Thymeleaf and htmx: Higher-Kinded-J Types in Server-Rendered Pages
_Read a `Maybe` in a template, and let htmx swap a page controller's `Either`, its `Left` included._

~~~admonish info title="What You'll Learn"
- Add `hkj-spring-boot-thymeleaf` and read a `Maybe` in a template with `#maybe`
- Bind a `Maybe`'s value once, so a link renders only where there is a value
- Return an `Either` from a page controller, and let htmx swap its `Left` in at 404
- Serve the whole page to a visit and the panel alone to htmx
~~~

~~~admonish note title="Before You Start"
This page builds on [view-returning controllers](bean_validation_and_views.md#view-returning-controllers):
how the starter renders the `Either` a page controller returns.
~~~

~~~admonish example title="See Example Code"
The [Thymeleaf and htmx showcase](https://github.com/higher-kinded-j/higher-kinded-j/tree/main/hkj-spring/thymeleaf-example)
is a tour in four steps to run and open in a browser.
[TourPagesTest](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-spring/thymeleaf-example/src/test/java/org/higherkindedj/spring/thymeleaf/example/TourPagesTest.java)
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

Add it beside Spring Boot's Thymeleaf starter. `hkj-bom` manages its version:

```kotlin
implementation("io.github.higher-kinded-j:hkj-spring-boot-thymeleaf")
implementation("org.springframework.boot:spring-boot-starter-thymeleaf")
```

Its auto-configuration registers `HkjDialect`, and Spring Boot adds that dialect to the template
engine it configures. There is nothing else to set up.

## Read a `Maybe` with `#maybe` {#read-a-maybe}

The showcase's page holds a step and the steps either side of it. The first step has no previous
step and the last has no next, so each neighbour is a `Maybe`:

```java
{{#include ../../../hkj-spring/thymeleaf-example/src/main/java/org/higherkindedj/spring/thymeleaf/example/tour/StepPage.java:step_page}}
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
| `#maybe.orNull(m)` | The value, or `null`, for SpEL's `?.` and a `th:if` to read |
| `#maybe.orElse(m, fallback)` | The value, or `fallback` when there is none |

`orNull` is the one way to `null`, and SpEL's `?.` reads into the value through it, as in
`${#maybe.orNull(page.previous)?.title}`.

~~~admonish warning title="Bind on an enclosing element"
Thymeleaf runs `th:if` before `th:with` on the same element. So
`<a th:with="prev=${#maybe.orNull(page.previous)}" th:if="${prev}">` never sees `prev`, and renders
nothing even when there is a previous step. Bind on an enclosing `th:block`, as the showcase does.
~~~

## Return an `Either`, and let htmx swap it {#either-and-htmx}

The controller asks the tour for the page and returns an `Either`. A step the tour does not have is
a `Left`:

```java
{{#include ../../../hkj-spring/thymeleaf-example/src/main/java/org/higherkindedj/spring/thymeleaf/example/tour/TourController.java:tour_controller}}
```

Two handlers serve one URL. A visit, a reload, or a link followed without JavaScript gets the whole
page. htmx 4 sends `HX-Request-Type: partial` when it wants part of a page, and that request gets
the panel alone. Each link carries the same URL in `href` and `hx-get`, so it works either way.
htmx swaps the panel into the page and pushes the URL, so the back button and a reload still work.

The starter renders the `Either` as it renders any page controller's. A `Right` renders its view.
A `Left` takes the status its error gives it, and `StepNotFound` gets 404 from its class name. It
renders in the view it names through
[`ViewCarrier`](bean_validation_and_views.md#view-carrier), with the error in the model as `left`:

```java
{{#include ../../../hkj-spring/thymeleaf-example/src/main/java/org/higherkindedj/spring/thymeleaf/example/tour/StepNotFound.java:step_not_found}}
```

```html
{{#include ../../../hkj-spring/thymeleaf-example/src/main/resources/templates/tour.html:missing}}
```

htmx 4 swaps every response but a 204 and a 304, so the panel for step 9 arrives at 404 and is
swapped in like any other.

## Run the showcase {#run-the-showcase}

```bash
./gradlew :hkj-spring:thymeleaf-example:bootRun
```

Open `http://localhost:8082`, click through the tour, then ask for step 9. In a GitHub Codespace,
the dev container forwards port 8082.

~~~admonish tip title="You can ship now"
A template reads a `Maybe` with `#maybe`, and a page controller returns its `Either` for htmx to
swap in, a `Left` included. The rest of the page is for when you need it.
~~~

---

## The fine print {#the-fine-print}

- **A `null` in place of the `Maybe` fails the template.** Each method names itself, as in
  `#maybe.isJust needs a Maybe, not null`, and Thymeleaf adds the template and the line.
- **`orElse` refuses a `null` fallback, as `Maybe.orElse` does.** The message is
  `#maybe.orElse needs a fallback, not null: use #maybe.orNull for null`.
- **There is no `map` or `fold`.** Thymeleaf evaluates expressions with SpEL under Spring, and SpEL
  has no lambda syntax, so a template cannot pass a function. `orNull` with `?.` reads into a value
  instead.
- **Spring's SpEL reads some of a `Maybe` without the module.** `${page.previous.just}` reads
  `isJust()` as a property. `${page.previous.toOptional()?.title ?: 'none'}` works too, since
  Spring 7's `?.` and `?:` unwrap an `Optional`.
- **htmx 2 holds a 4xx response back.** Allow it in htmx's
  [`responseHandling`](https://htmx.org/docs/#response-handling), or the `Left`'s panel never
  reaches the page.
- **htmx 2 sends no `HX-Request-Type`.** Map the panel's handler on `HX-Request=true` and
  `!HX-History-Restore-Request` instead, so a history restore still gets the whole page.
- **An application that builds its own template engine adds the dialect itself.** Call
  `engine.addDialect(new HkjDialect())`.
- **`hkj.thymeleaf.enabled=false` registers no dialect.** A template that writes `#maybe` then fails
  to render.
- **Built and tested on Thymeleaf 3.1.5 with Spring Boot 4.1, and htmx 4.0.2, today.**

~~~admonish tip title="See Also"
- [Bean Validation and Views](bean_validation_and_views.md): how the starter renders a page controller's `Either`, and how a `Left` names its view
- [Spring Boot Integration](spring_boot_integration.md#error-status-mapping): every rule that gives a `Left` its status
- [Maybe](../monads/maybe_monad.md): the type `#maybe` reads
~~~

---

**Previous:** [Bean Validation and Views](bean_validation_and_views.md)
**Next:** [OpenAPI Documents](openapi.md)
