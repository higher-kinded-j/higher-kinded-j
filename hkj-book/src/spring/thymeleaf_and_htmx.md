<!-- description: Render a Maybe or an Either in a Thymeleaf template with hkj:just and hkj:right, and return an Either from a page controller for htmx to swap in. -->

# Thymeleaf and htmx: Higher-Kinded-J Types in Server-Rendered Pages

_Render one branch of a `Maybe` or an `Either` in a template, and let htmx swap a page controller's `Either`, its `Left` included._

~~~admonish info title="What You'll Learn"
- Add `hkj-spring-boot-thymeleaf`, and render a link only where a `Maybe` holds a value, with `hkj:just`
- Render an `Either`'s value or its error, with `hkj:right` and `hkj:left`
- Read a `Maybe`, `Try` or `Validated` inside an expression, with `#maybe`, `#try` and `#validated`
- Return an `Either` from a page controller, and let htmx swap its `Left` in at 404
- Serve the whole page to a visit and the panel alone to htmx, from one handler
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

`hkj-spring-boot-thymeleaf` gives every template an attribute that guards and binds in one step
instead, and expression objects that read a value inside an expression.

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

## Render one branch with `hkj:just` {#render-one-branch}

The showcase's page holds a step and the steps either side of it. The first step has no previous
step and the last has no next, so each neighbour is a `Maybe`:

```java
{{#include ../../../hkj-spring/thymeleaf-example/src/main/java/org/higherkindedj/spring/thymeleafexample/tour/StepPage.java:imports}}

{{#include ../../../hkj-spring/thymeleaf-example/src/main/java/org/higherkindedj/spring/thymeleafexample/tour/StepPage.java:step_page}}
```

The template renders each link only where there is a step to go to:

```html
{{#include ../../../hkj-spring/thymeleaf-example/src/main/resources/templates/tour.html:neighbours}}
```

`hkj:just="prev : ${page.previous}"` is written as a `th:each` is: a name, a colon and an expression.
It reads the `Maybe` once. When that holds a step, the link renders, with the step bound to `prev` for
its `th:href`, its `th:text` and everything inside it. When it holds none, the link is left out of the
page.

Each branch of a `Maybe` and of an `Either` has its attribute:

| Attribute | Renders the element for | Binds |
|---|---|---|
| `hkj:just="name : ${maybe}"` | A `Maybe` that holds a value | The value |
| `hkj:nothing="${maybe}"` | A `Maybe` that holds none | |
| `hkj:right="name : ${either}"` | A `Right` | Its value |
| `hkj:left="name : ${either}"` | A `Left` | Its error |

Leave out the name and its colon, as in `hkj:just="${page.previous}"`, to render the element and
bind nothing. The tour's sixth step offers each value to two elements, and one of them renders:

```html
{{#include ../../../hkj-spring/thymeleaf-example/src/main/resources/templates/demos.html:branches_demo}}
```

A `Validated` has no attributes of its own. [`#validated`](#read-a-validated) answers a `Maybe` for
each side, which `hkj:just` takes, as in `hkj:just="problems : ${#validated.error(email)}"`.
A `Try` has none either. [`#try`](#read-a-try) answers its value as a `Maybe`, as in
`hkj:just="count : ${#try.value(result)}"`. An expression object for an `Either` is not supported yet.

~~~admonish warning title="Thymeleaf runs th:replace and th:each before hkj:just"
On one element, `th:replace` puts its fragment in place of the whole element, `hkj:just` included.
The fragment then renders even for a `Nothing`, as it does beside a false `th:if`. For a `th:each`,
the bound name is still `null`: repeating over the name renders nothing, and reading a property of it
fails the template. Put `hkj:just` on a `th:block` around either:

```html
<th:block hkj:just="step : ${page.next}">
  <div th:replace="~{steps :: card(${step})}"></div>
</th:block>
```

The other way round works: `hkj:just` can read the row of a `th:each` on its own element.
~~~

## Read a `Maybe` with `#maybe` {#read-a-maybe}

Use `#maybe` when the element renders either way and only the value changes: a fallback, a test, or a
property of what the `Maybe` holds.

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
[`hkj:just`](#render-one-branch) avoids two traps that `th:with` and `th:if` set. Thymeleaf runs
`th:if` before `th:with` on the same element, so
`<a th:with="prev=${#maybe.orNull(page.previous)}" th:if="${prev != null}">` never sees `prev`, and
renders nothing even when there is a previous step. If you need `th:with`, bind on an enclosing
`th:block`. Test the value with `!= null`, not a bare `th:if="${prev}"`, which takes `0`, `false` or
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

`value` and `message` answer a `Maybe`. Show a failure with `th:if="${#try.isFailure(result)}"` and
`${#maybe.orElse(#try.message(result), 'Something went wrong')}`, not with `hkj:just` on its message.
An exception such as a `TimeoutException` often has no message, and the failure would then not show at
all. `#try` answers the failure's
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

The showcase demonstrates these methods together:

```html
{{#include ../../../hkj-spring/thymeleaf-example/src/main/resources/templates/demos.html:validated_demo}}
```

As with `#maybe` and `#try`, a `null` in place of the `Validated` fails the template, naming the method.

## Return an `Either`, and let htmx swap it {#either-and-htmx}

htmx is a small JavaScript library that swaps HTML from the server into the page, as its `hx-*`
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

One handler serves the page and the panel. Any Spring MVC handler, whatever it returns, can take a
`PageOrFragment`, which the module reads from the request's htmx headers. It is `PAGE` for a visit,
a reload or the back button, and `FRAGMENT` when htmx asks for part of the page. Where the two need
different work, such as a query only the page shows, `switch` on it. The response's `Vary` names
those headers, so a cache keeps the page and the panel apart.

~~~admonish warning title="Two mistakes that show no error"
- **The fragment's name is misspelt.** Thymeleaf renders nothing, so htmx gets an empty 200 and the
  panel vanishes. Test the panel as well as the page, by sending `HX-Request-Type: partial`.
- **The page and the panel share an `ETag`.** A browser that holds one asks for the other with that
  `ETag`, and a 304 then shows the wrong one. If you set one, put the choice in it:
  `webRequest.checkNotModified(version + "-" + asked)`.
~~~

Each link carries the same URL in `href` and `hx-get`, so it works without JavaScript too. htmx swaps
the panel in and pushes the URL, so the back button and a reload still work. This page uses htmx 4,
and [the fine print](#the-fine-print) says what htmx 2 needs.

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

## Show a mapper's errors beside a form's fields {#form-errors}

A mapper's `parse` reports every problem with a form at once, each `FieldError` at the path of the
field it is about. `BindingResults.reject` puts them in the `BindingResult` Spring made for the
form, so `th:errors` shows each beside its field, as it shows Spring's own. It returns the errors it
was given, to fit inside `mapLeft`, and the `Left` names the view that shows the form again, as
[a `Left` that names its view](bean_validation_and_views.md#view-carrier) does:

```java
{{#include ../../../hkj-spring/thymeleaf-example/src/main/java/org/higherkindedj/spring/thymeleafexample/booking/BookingController.java:imports}}

{{#include ../../../hkj-spring/thymeleaf-example/src/main/java/org/higherkindedj/spring/thymeleafexample/booking/BookingController.java:book}}
```

A post without htmx gets the whole page back, and htmx gets the form alone, both at the 422
`FormRejected` gives itself. The form reads each field as any Spring form does:

```html
{{#include ../../../hkj-spring/thymeleaf-example/src/main/resources/templates/bookings.html:booking_form}}
```

- **A path is written as Spring writes one.** The parser's `["guests", "0", "email"]` becomes
  `guests[0].email`, and `["notes", "diet"]` becomes `notes[diet]`, because `notes` is a `Map`.
- **An error about the whole booking is a global error**, which `#fields.globalErrors()` lists. So
  is an error at a path the form does not have. The parser reports that only 2 seats are left at
  `seats`, a path of the booking, and the form shows "seats: only 2 seats are left".
- **A message can be replaced for one path.** Every error has the code `invalid`, so
  `invalid.booking.notes[diet]` in `messages.properties` replaces the parser's message for the diet
  note. A `FieldError` has no code of its own, so a message cannot be replaced by which check failed.
- **Give a record form's lists and maps a default.** A post that leaves one out gives the record a
  `null`, and `th:field` cannot read through it: Spring cannot create a value inside a record.
  `BookingForm`'s compact constructor gives each an empty one.

htmx 4 swaps the 422 in like any other response. htmx 2 needs 422 allowed, as
[the fine print](#the-fine-print) shows, or a rejection that gives itself 200.

## Run the showcase {#run-the-showcase}

```bash
./gradlew :hkj-spring:thymeleaf-example:bootRun
```

Open `http://localhost:8082`, click through the tour, then ask for the step after the last. In a
GitHub Codespace, the dev container forwards port 8082.

~~~admonish tip title="You can ship now"
A template renders one branch of a `Maybe` or an `Either` with `hkj:just` and its siblings, and reads
a value with `#maybe`, `#try` and `#validated`. A page controller returns its `Either` for htmx to swap in, a `Left` included. The rest of the page is for
when you need it.
~~~

---

## The fine print {#the-fine-print}

On one element, the attributes run in this order, and each can read what an earlier one binds. So an
element with both `hkj:right` and `hkj:just` can read a `Maybe` inside an `Either`:

| Order | Attributes |
|---|---|
| 1 | `th:insert`, `th:replace` |
| 2 | `th:each` |
| 3 | `hkj:right`, `hkj:left` |
| 4 | `hkj:just`, `hkj:nothing` |
| 5 | `th:switch`, `th:case`, `th:if`, `th:unless`, `th:object`, `th:with`, then `th:text` and the rest |

- **A `null`, or a value of another type, fails the template.** An attribute quotes itself, as in
  `hkj:just="prev : ${page.previous}" needs a Maybe, not null`. A method names itself for a `null`, and
  SpEL reports another type. Thymeleaf adds the template and the line.
- **A misspelt name after `hkj:` fails the template.** The message lists the names there are:
  `hkj:rigth is not one of hkj:right, hkj:left, hkj:just, hkj:nothing`. Thymeleaf passes over a
  misspelt prefix, as in `hjk:just`, which then guards and binds nothing.
- **An editor may ask for a namespace.** Declare `xmlns:hkj="https://higher-kinded-j.github.io"` on
  the `html` element, and it does not reach the page. `data-hkj-just` is the same attribute, for a
  template that must be valid HTML.
- **`orElse` refuses a `null` fallback, as `Maybe.orElse`'s contract asks.** The message is
  `#maybe.orElse needs a fallback, not null: use #maybe.orNull for null`.
- **A fallback may be of another type than the value.** SpEL calls `orElse` without its type
  arguments, so `#maybe.orElse(page.previous, 'none')` answers a `Step` or the `String`.
- **There is no `map` or `fold` on these expression objects.** SpEL has no lambda syntax, so a template
  cannot pass a function. `orNull` with `?.` reads into a value instead.
- **Without the dialect, `hkj:just` guards and binds nothing, and `#maybe` is `null`.** An element that
  reads a property of the bound name fails with SpEL's
  `EL1007E: Property or field 'number' cannot be found on null`. Any other renders every time. `#maybe`
  fails with `EL1011E: Method call: Attempted to call method isJust(...) on null context object`. Check
  that the module is on the classpath and that `hkj.thymeleaf.enabled` is not `false`.
- **An application that builds its own template engine adds the dialect itself.** Call
  `engine.addDialect(new HkjDialect())`.
- **Spring's SpEL reads some of a `Maybe` without the module.** `${page.previous.just}` reads
  `isJust()` as a property. `${page.previous.toOptional()?.title ?: 'none'}` works too, since
  Spring 7's `?.` and `?:` unwrap an `Optional`.
- **`PageOrFragment` is `null` where nothing fills it in**, as in a WebFlux handler. A standalone
  `MockMvc`, or an application that extends `WebMvcConfigurationSupport`, adds
  `PageOrFragmentArgumentResolver` itself.
- **Built and tested on Thymeleaf 3.1.7 and htmx 4.0.2 today**, with Spring Boot 4.2.

htmx 2 needs some help:

| On htmx 2 | What to do |
|---|---|
| A 4xx response is held back, so a `Left`'s panel never reaches the page | Allow it in [`responseHandling`](https://htmx.org/docs/#response-handling) |
| An element with `hx-select` or `hx-target="body"` gets the fragment | Add `hx-headers='{"HX-Request-Type": "full"}'` |
| A boosted link into one panel, with no `hx-select`, gets the whole page | Add `hx-headers='{"HX-Request-Type": "partial"}'` |

~~~admonish tip title="See Also"
- [Bean Validation and Views](bean_validation_and_views.md): how the starter renders a page controller's `Either`, and how a `Left` names its view
- [Error Status Mapping](spring_boot_integration.md#error-status-mapping): every rule that gives a `Left` its status
- [Maybe](../monads/maybe_monad.md): the type `hkj:just` and `#maybe` read
- [Either](../monads/either_monad.md): the type `hkj:right` and `hkj:left` read
- [Try](../monads/try_monad.md): the type `#try` reads
- [Validated](../monads/validated_monad.md): the type `#validated` reads
~~~

---

**Previous:** [Bean Validation and Views](bean_validation_and_views.md)
**Next:** [OpenAPI Documents](openapi.md)
