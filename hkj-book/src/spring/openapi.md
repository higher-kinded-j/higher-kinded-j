# OpenAPI: Documenting What the Handlers Write
_Add one module beside springdoc, and the document shows the responses your controllers really send._

~~~admonish info title="What You'll Learn"
- Add `hkj-spring-boot-openapi` and read the responses an `Either` controller really sends
- Predict which statuses a sealed error type documents, and which response each variant joins
- Keep a hand-written `@ApiResponse` description without losing the statuses derived for you
- Make a hand-written `ErrorStatusResolver` visible to the document
~~~

~~~admonish example title="See Example Code"
The [hkj-spring example application](https://github.com/higher-kinded-j/higher-kinded-j/tree/main/hkj-spring/example)
adds the module, and
[OpenApiDocumentTest](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-spring/example/src/test/java/org/higherkindedj/spring/example/OpenApiDocumentTest.java)
holds its whole document to a checked-in copy.
~~~

---

## The document says what the handler sends {#what-the-handler-sends}

springdoc-openapi builds its document from a controller method's declared return type. A method
that returns `Either<DomainError, User>` never sends that shape. The handler writes the `User` for a
`Right`, and for a `Left` an error body at a status resolved from the error. Without help, springdoc
describes an `Either` that no client receives, and none of the error statuses.

Teams then copy the statuses into annotations by hand:

<!-- verify -->
```java
@PostMapping
@ResponseStatus(HttpStatus.CREATED)
@ApiResponses({
  @ApiResponse(responseCode = "201", description = "User created"),
  @ApiResponse(responseCode = "400", description = "Validation failed"),
  @ApiResponse(responseCode = "404", description = "No such user")
})
public Either<DomainError, UserDto> create(@RequestBody NewUserDto dto) {
  return userService.create(dto);
}
```

That block is a second status table, kept apart from the one the handlers read. Nothing notices
when the two disagree: rename an error type, or map it to 422, and the annotation still says 400.

### Add the module

`hkj-spring-boot-openapi` teaches springdoc what the return-value handlers write. Add it beside
the springdoc starter your application already uses; it brings no springdoc of its own.

```gradle
// build.gradle.kts, with the hkj-bom platform imported
dependencies {
    implementation("io.github.higher-kinded-j:hkj-spring-boot-openapi")
    implementation("org.springdoc:springdoc-openapi-starter-webmvc-ui:3.2.0")
}
```

Or with Maven, with the `hkj-bom` imported to supply the first dependency's version:

```xml
<dependency>
    <groupId>io.github.higher-kinded-j</groupId>
    <artifactId>hkj-spring-boot-openapi</artifactId>
</dependency>
<dependency>
    <groupId>org.springdoc</groupId>
    <artifactId>springdoc-openapi-starter-webmvc-ui</artifactId>
    <version>3.2.0</version>
</dependency>
```

There is nothing to configure. In a servlet application, the module's auto-configuration registers
itself beside springdoc and the starter's web integration.

### Read the result

This is the example application's lookup, with no OpenAPI annotation on it:

```java
{{#include ../../../hkj-spring/example/src/main/java/org/higherkindedj/spring/example/controller/UserController.java:openapi_get_user}}
```

Its responses in `/v3/api-docs` now say what the handler writes:

```json
{{#include ../../../hkj-spring/example/src/test/resources/openapi/get-user-responses.json.golden}}
```

The success response carries the `User` itself. Each error status gets a response of its own,
named for the error types written with it, and its body is the `success` and `error` envelope the
handler writes. The example's `DomainError` has three variants, placed by the application's
`hkj.web.error-status-mappings` table and the class-name heuristic. Two land on 400, and
`UserNotFoundError` on 404.

~~~admonish tip title="You can ship now"
Delete the hand-written `@ApiResponses` blocks: the document now reads its statuses from the same
rules the handlers apply. Check first that each error type is [sealed](#left-statuses), and that
the startup log names no resolver or strategy bean. The rest of this page is for when you need it.
~~~

---

## What each return type documents {#return-types}

The success response takes the handler's status: `@ResponseStatus` on the method or its class, or
else 200. A `Unit` value, or a success status that carries no body (204, 205 or 304), is documented
with no body, as the handler writes it.

| Return type | Success | Failure responses |
|---|---|---|
| `Either`, `EitherPath` | the `Right` value | one per status a `Left` can be written with |
| `EitherOrBoth`, `EitherOrBothPath` | the value, and the `X-Hkj-Warnings` header | as for `Either` |
| `Validated`, `ValidationPath` | the `Valid` value | a status the errors declare, else the [422 leg](spring_boot_integration.md#the-422-leg) for `FieldError`s, else `hkj.web.validation-invalid-status` |
| `MaybePath` | the value | `Nothing`, at `hkj.web.maybe-nothing-status` |
| `TryPath`, `IOPath`, `FreePath` | the value | the handler's configured failure status |
| `CompletableFuturePath`, `VTaskPath` | the value | the configured failure status, and 504 for a timeout |
| `VStreamPath` | a `text/event-stream` of the elements, or of the data of a `ServerSentEvent` | a failure before the first element, and 504 |

A failure body includes the exception's type and message when the handler's
`include-exception-details` property is on, and a plain message when it is off. An exception that
declares its own status is written with it, which the document cannot see, since nothing declares
what a method throws. Its description says so. A return type whose handler is switched off by its
`hkj.web.*-enabled` property is left to springdoc and the module's model converter.

Whatever the return type, a method whose parameters Spring validates before it runs, such as a
`@Valid @RequestBody`, also lists the 422 that the
[bean validation bridge](bean_validation_and_views.md#valid-requests) writes for a failed one. Its
body is the one a returned `Invalid` of `FieldError`s gets. A method that returns a plain type
gets it too, and a method that renders a view is left to springdoc.

## How a Left's statuses are found {#left-statuses}

The module applies to each error type the rules the handler applies to a value. A sealed error
type is read as its permitted subclasses, and each one is placed by the first rule that answers.

| The variant | Where it is documented |
|---|---|
| implements `HttpStatusCarrier` | the `default` response, since each value chooses |
| can be extended: a class neither final nor sealed, or an interface that is not sealed | the `default` response, since a subclass may declare its own |
| carries `@ErrorStatus` | that status |
| is placed by `ErrorStatusResolver.forType(type, status)` | that status |
| is placed by `ErrorStatusResolver.forType(type, function)` | the `default` response |
| is a record or final class in `hkj.web.error-status-mappings`, or matched by the heuristic | that status |
| matches no rule | `hkj.web.either.default-error-status` |

To document each status, seal the error type and make its variants records or final classes. A
variant that can be extended reaches only the `default` response, and nothing warns about it.

OpenAPI's `default` response stands for any status not listed. Its description names each error
type there. Its `x-hkj-status-chosen-by` extension says what chooses each one's status, so a
reader of the document knows where to look.

A `Left` that is a collection, such as a `NonEmptyList` of warnings, takes the status that all its
elements declare, with `@ErrorStatus` or `HttpStatusCarrier`, as the handler does. The mapping
table, the heuristic and the resolvers are asked about the collection, not about each element. Its responses name
the element types whose agreement gives each status, and the status a mixed collection takes.

An error that implements `HttpHeaderCarrier` sets its headers from its values, so the document
cannot list them. The description of its response names the type instead.

### Make a resolver visible

A resolver written as a lambda can only be asked about a value. The document then shows the
status the later rules give the types it places, which can be wrong. When the application
starts, it logs a warning naming each such bean. Build the rule with `forType`, which answers for
a type as well:

<!-- verify -->
```java
@Bean
ErrorStatusResolver notFound() {
  return ErrorStatusResolver.forType(UserNotFoundError.class, 410);
}
```

When a rule needs a hand-written test, implement `resolveType` beside `resolve`, and give the
answer `resolve` gives every value of that type:

<!-- verify -->
```java
@Bean
ErrorStatusResolver plainMessages() {
  return new ErrorStatusResolver() {
    @Override
    public OptionalInt resolve(Object error) {
      return error instanceof NonEmptyList<?> list && list.head() instanceof String
          ? OptionalInt.of(422)
          : OptionalInt.empty();
    }

    @Override
    public Optional<ErrorTypeStatus> resolveType(Class<?> type) {
      return type.isAssignableFrom(NonEmptyList.class)
          ? Optional.of(ErrorTypeStatus.byValue("the type of the first element"))
          : Optional.empty();
    }
  };
}
```

A value of `NonEmptyList`, or of a supertype such as `Object`, may hold anything, so this rule's
answer for those types is `byValue`, and the document lists them under `default`. A custom
`ErrorStatusCodeStrategy` bean likewise documents every variant it places under `default`, unless
it implements `statusCodeForType`; the startup log names it too. A lambda wrapped in
`ErrorStatusResolver.firstOf` is not named, so build each rule with `forType`.

## Responses written by hand {#by-hand}

A hand-written `@ApiResponse` for a status the module also derives keeps its description. Its body
is kept too when it gives one, and filled in with the handler's shape when it does not:

<!-- verify -->
```java
@GetMapping("/{id}")
@ApiResponse(responseCode = "404", description = "No user has this id")
public Either<DomainError, User> getUser(@PathVariable String id) {
  return userService.findById(id);
}
```

The 404 response then reads "No user has this id", over the envelope of `UserNotFoundError`, and
the other derived statuses stay. A status the handler never writes keeps the description you gave
it. A 2xx one gets the success body, an error status or `default` any of the failure bodies, and
any other status none.

## Nested types in a body {#nested-types}

An `Either` inside a DTO is written by the [Jackson module](spring_boot_integration.md#nested-values-the-jackson-module),
not by a handler, and the module describes it in that wire shape. This holds wherever these types
appear in a request or response body, a `ResponseEntity<Either<...>>` included:

| Type | Documented as |
|---|---|
| `Either<L, R>` | `{"isRight": false, "left": L}` or `{"isRight": true, "right": R}` |
| `Validated<E, A>` | `{"valid": false, "errors": E}` or `{"valid": true, "value": A}` |
| `EitherOrBoth<L, R>` | tagged by `kind`: `left`, `right` or `both` |
| `NonEmptyList<A>` | an array of `A` with at least one item |
| `Unit` | JSON `null` |

Without the module, springdoc reads these types as beans, and documents a `NonEmptyList` as an
object with `head` and `tail`.

---

## The fine print {#fine-print}

- **Switch the module off with `hkj.openapi.enabled: false`.** The handlers are unaffected.
- **Every group of a grouped API gets the same description.** The customiser is global.
- **Both OpenAPI 3.0 and 3.1 documents are supported.** The module follows `springdoc.api-docs.version`.
- **Every handled body is JSON, and a stream's events are too.** The handlers write
  `application/json` whatever the mapping's `produces` says; a `VStreamPath` writes
  `text/event-stream`.
- **The handlers ignore `@JsonView`, so the document does too.**
- **Error types are listed with `anyOf`, not `oneOf`.** Nothing in a variant's JSON names its type,
  so a body can match several variant schemas. This covers a response's `error`, a collection's
  items, and a sealed type inside the Higher-Kinded-J types; springdoc's own schema for a sealed
  field elsewhere in a DTO keeps its `oneOf`.
- **One path and method served by two methods is described once.** springdoc merges methods told
  apart by `params`, `headers`, `consumes` or `produces` into one operation, which then lists both
  methods' failure responses and the last one's success body.
- **A collection is documented as holding at least one element, of the class it is declared as.**
  An empty `Left` is placed by the rule for the collection, and an empty `Invalid` of
  `FieldError`s is written at `hkj.web.validation-invalid-status`. A `List` subclass that declares
  its own status is written with that status. None of these is listed.
- **The 422 for a failed request follows the bridge.** A parameter gets it when it carries
  `@Valid`, `@Validated` or a constraint, or a constraint on its elements, unless a `BindingResult`
  follows it. A constraint on the method itself is not read.
- **The 422 is left out where the bridge never answers.** That is when the bridge is off, or when
  an `@ExceptionHandler` for the controller takes every failure the method can raise. Spring Boot's
  problem details takes a failed body or request value, but not a `@Validated` controller's
  failure.
- **The wire shapes follow `hkj.json.custom-serializers-enabled`.** With it off, Jackson writes
  these types as beans, and the module leaves them to springdoc.
- **Built and tested on springdoc-openapi 3.2.0 with Spring Boot 4.1 today.**

~~~admonish tip title="See Also"
- [Spring Boot Integration](spring_boot_integration.md#error-status-mapping): every rule that places a `Left`, and how to declare each one
- [Declarative HTTP Clients](declarative_http_clients.md): the client side, which decodes these responses back into a typed error
~~~

---

**Previous:** [Thymeleaf and htmx](thymeleaf_and_htmx.md)
**Next:** [Declarative HTTP Clients](declarative_http_clients.md)
