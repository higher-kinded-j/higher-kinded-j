# Higher-Kinded-J Spring Boot Integration

This module provides Spring Boot integration for higher-kinded-j, enabling type-safe functional programming patterns in Spring applications using the Effect Path API.

## Version Compatibility

| hkj-spring Version | Spring Boot Version | Jackson Version | Notes |
|--------------------|---------------------|-----------------|-------|
| 0.2.7 | 3.5.7 | 2.x | Legacy support |
| 0.2.8 to 0.3.6 | 4.0.1+ | 3.x | Effect Path API |
| 0.3.7 to 0.4.6 | 4.0.3+ | 3.x | + VTaskPath/VStreamPath virtual thread handlers |
| 0.4.7 and later | 4.1.0+ | 3.x | + `@HkjHttpClient` declarative HTTP clients; built and tested against Spring Boot 4.1 |

> **Important**: Version 0.2.8+ introduces breaking changes. Use 0.2.7 for Spring Boot 3.5.7 compatibility.

## Quick Start

### 1. Add Dependency

```kotlin
// build.gradle.kts
dependencies {
    implementation("io.github.higher-kinded-j:hkj-spring-boot-starter:VERSION")
}
```

### 2. Use Effect Path API in Controllers

```java
@RestController
@RequestMapping("/api/users")
public class UserController {

    @GetMapping("/{id}")
    public EitherPath<UserError, User> getUser(@PathVariable String id) {
        return userService.findById(id);
        // Right(user) → HTTP 200 with JSON
        // Left(UserNotFoundError) → HTTP 404 with error JSON
    }

    @GetMapping("/{id}/optional")
    public MaybePath<User> getUserOptional(@PathVariable String id) {
        return Path.maybe(userRepository.findById(id));
        // Just(user) → HTTP 200 with JSON
        // Nothing → HTTP 404
    }

    @PostMapping
    public ValidationPath<List<ValidationError>, User> createUser(@RequestBody CreateUserRequest req) {
        return validateAndCreateUser(req);
        // Valid(user) → HTTP 200 with JSON
        // Invalid(errors) → HTTP 400 with all accumulated errors
    }
}
```

That's it! The starter auto-configures everything.

## Features

### Effect Path API Support (10 Handler Types)

| Path Type | Success | Failure | Use Case |
|-----------|---------|---------|----------|
| `EitherPath<E, A>` | HTTP 200 | HTTP 4xx/5xx (based on error type) | Railway-oriented programming |
| `MaybePath<A>` | HTTP 200 | HTTP 404 | Optional values |
| `TryPath<A>` | HTTP 200 | HTTP 500 | Exception handling |
| `ValidationPath<E, A>` | HTTP 200 | HTTP 400 (with all errors) | Input validation |
| `EitherOrBothPath<W, A>` | HTTP 200 (+ `X-Hkj-Warnings` on `Both`) | HTTP 4xx/5xx (based on error type) | Success with warnings |
| `IOPath<A>` | HTTP 200 | HTTP 500 | Deferred side effects |
| `CompletableFuturePath<A>` | HTTP 200 | HTTP 500 | Async operations |
| `VTaskPath<A>` | HTTP 200 (via DeferredResult) | HTTP 500 | Virtual thread async |
| `VStreamPath<A>` | SSE stream | Failure status before first element, else SSE error event | Virtual thread streaming |
| `FreePath<F, A>` | HTTP 200 | HTTP 500 | Effect boundary interpretation |

### Automatic Path → HTTP Response Conversion

Return Effect Path types from controllers and the framework automatically:
- Converts success cases → HTTP 200 with JSON body
- Converts failure cases → Appropriate HTTP error status with JSON body
- Answers a failed `@Valid` request on a handler that writes a body with the same located 422 a returned `Validated` of `FieldError`s gets, when Bean Validation is on the classpath. A view-returning handler keeps Spring's answer, an application's own `@ExceptionHandler` still wins, and `hkj.web.bean-validation-bridge-enabled: false` turns it off
- Renders views for a `@Controller` method without `@ResponseBody` returning `Either<E, String>`: a `Right` renders its view, a `Left` gets its status and an error view, or the view its `ViewCarrier` names. With `@ResponseBody` on the method or its class, the `Either` is written as JSON

Error → Status Code mapping for EitherPath, first answer wins:
- `@ErrorStatus(409)` on the error type, or `HttpStatusCarrier` on the value
- `ErrorStatusResolver` beans, for a configured threshold or a type you cannot annotate
- `hkj.web.error-status-mappings`, keyed by class name
- The class-name heuristic: `*NotFoundError` → 404; `*ValidationError` / `*InvalidError` → 400;
  `*AuthorizationError` / `*ForbiddenError` → 403; `*AuthenticationError` / `*UnauthorizedError` → 401
- Default → 400 (configurable)

The full order is in [CONFIGURATION.md](CONFIGURATION.md#error-status-resolution-order).

### Zero Configuration

Auto-configuration activates when:
- higher-kinded-j is on the classpath
- Spring Web MVC is present
- Application is a servlet web app

### Configurable via Properties

```yaml
hkj:
  web:
    # Enable/disable individual handlers
    either-path-enabled: true
    either-or-both-path-enabled: true
    maybe-path-enabled: true
    try-path-enabled: true
    validation-path-enabled: true
    io-path-enabled: true
    completable-future-path-enabled: true
    vtask-path-enabled: true
    vstream-path-enabled: true
    free-path-enabled: true

    # Customize status codes
    default-error-status: 400
    maybe-nothing-status: 404
    try-failure-status: 500
    validation-invalid-status: 400
    vtask-failure-status: 500
    vstream-failure-status: 500

    # Per-class overrides (take precedence over the heuristic table;
    # @ErrorStatus on a type you own takes precedence over both)
    error-status-mappings:
      CardDeclined: 422     # a library's error type you cannot annotate
      QuotaExceeded: 429

    # Exception details (disable in production!)
    try-include-exception-details: false
    io-include-exception-details: false
    async-include-exception-details: false
    vtask-include-exception-details: false
    vstream-include-exception-details: false

  # Virtual thread configuration (VTaskPath and VStreamPath)
  virtual-threads:
    default-timeout-ms: 30000     # VTaskPath response timeout (30s)
    stream-timeout-ms: 60000      # VStream timeout (60s, 0 = no timeout)
```

## Client-Side HTTP (`@HkjHttpClient`)

The handlers above are the **server** side — a controller returns an `EitherPath` and a typed error
becomes a 4xx/5xx response. `@HkjHttpClient` is the **client** side: when this service calls another
over HTTP, the response is folded back into an Effect Path with the typed error decoded, so the typed
error channel is preserved end-to-end across services.

Annotate a Path-typed `@HttpExchange` interface:

```java
@HttpExchange("/users")
@HkjHttpClient
public interface UserClientApi {

  @GetExchange("/{id}")
  EitherPath<ApiError, UserDto> getUser(@PathVariable String id);

  @PostExchange                                   // deferred on a virtual thread →
  VTaskPath<Either<ApiError, UserDto>> create(@RequestBody UserDto body);   // breaker/timeout/…
}
```

Add the processor that generates the clients, since a dependency never adds to the processor path
and the starter carries only their runtime. The HKJ build plugin's `spring = true` adds both, and
[Declarative HTTP Clients](https://higher-kinded-j.github.io/latest/spring/declarative_http_clients.html#step-1-add-the-starter)
shows the Maven form:

```gradle
dependencies {
    implementation("io.github.higher-kinded-j:hkj-spring-boot-starter:LATEST_VERSION")
    annotationProcessor("io.github.higher-kinded-j:hkj-spring-boot-client-processor:LATEST_VERSION")
}
```

The processor generates three siblings: a native `@HttpExchange` interface (return types unwrapped to
`ResponseEntity<T>`, mapping/parameter annotations copied through) that Spring proxies; a
`UserClientApiClient` that dispatches each method to `HkjClientExchange` and decodes a `Left` from the
`{"success":false,"error":…}` envelope; and a `@Configuration` that wires the client via Spring 7
`@ImportHttpServices`. Base URL, timeouts and API versioning are configuration:

```yaml
spring:
  http:
    serviceclient:
      userClientApi:                 # group = decapitalised interface name (or @HkjHttpClient(group="…"))
        base-url: http://users.internal
        read-timeout: 2s
```

**Autowire the annotated interface itself** — the generated `…Client` is registered as a bean of
your interface type, so you never reference the generated class names:

```java
@Autowired UserClientApi userClientApi;          // the generated UserClientApiClient is injected

EitherPath<ApiError, UserDto> path = userClientApi.getUser("42");
path.run().fold(this::handleError, this::renderUser);   // typed error, no status-code archaeology
```

Supported return types: `EitherPath<E, T>`, `VTaskPath<Either<E, T>>`, `MaybePath<T>`. In the first
two, `T` can be a `Maybe`, for a lookup that can find nothing or fail with a typed error. A concrete
error type decodes with no extra annotations; a sealed `DomainError` hierarchy needs
`@JsonTypeInfo`/`@JsonSubTypes`, or variants that declare their statuses with `@ErrorStatus`. The decoder is a replaceable `ResponseErrorDecoderFactory` bean.

**Talking to non-HKJ servers.** The default decoder expects the `{"success":false,"error":…}`
envelope. For an empty body, or one that does not bind to your error type, it raises
`ResponseErrorDecodeException`, unless the error type says what such a response becomes, in a static
method marked `@OnUndecodable` (see the
[HTTP Client Reference](HTTP_CLIENT.md#undecodable-bodies-onundecodable)). For a server whose errors
never bind, supply a custom `ResponseErrorDecoder` (or `ResponseErrorDecoderFactory` bean) that maps
the status/body to your error type instead. A client-only app without the server-side
auto-configuration should register `HkjJacksonModule` on its `JsonMapper` so nested `Either`/`Validated`
errors deserialise. A `Unit` error type reads no body, so it never raises this and needs no module.
Declare `Unit`, not `Void`, for errors that carry nothing: a `Void` error type is a compile error.

**Shared error statuses.** Where the client shares the server's sealed error type, a status that exactly
one variant declares with `@ErrorStatus` decodes into that variant. It applies only where Jackson cannot
read the declared type itself. See
[Shared Error Statuses](HTTP_CLIENT.md#shared-error-statuses-errorstatus).

**Per-status error types.** Map individual statuses to distinct error subtypes with `@OnStatus`
(each subtype must be assignable to the method's declared error type):

```java
@GetExchange("/{id}")
@OnStatus(value = 404, error = UserNotFoundError.class)
@OnStatus(value = 409, error = ConflictError.class)
EitherPath<DomainError, UserDto> getUser(@PathVariable String id);
```

**Global status mapping (config).** The client-side analogue of the server's
`hkj.web.error-status-mappings` — map a status to an error type once, for every client, with no
annotations:

```yaml
hkj:
  client:
    status-error-mappings:
      404: com.example.UserNotFoundError
      429: com.example.RateLimitError
```

For each method, a configured status whose type is **assignable** to that method's declared error
type decodes into the subtype; a non-assignable mapping or an unmapped status decodes as it would with no
mapping. Precedence is **`@OnStatus` (per-method) → global config → a variant's `@ErrorStatus` → declared type**, so a method's
explicit `@OnStatus` always wins. A configured class that can't be resolved, `java.lang.Void` or a
primitive such as `int` fails fast at startup.

A status outside 100 to 999 is refused, by the processor in an `@OnStatus` and at startup in the
configuration. One outside 400 to 599 draws a warning, since `RestClient` does not treat it as an error.

**Generics.** A generic `@HkjHttpClient` interface is supported codegen-only — the native interface
and facade carry the type parameters, but the `@ImportHttpServices`/`@Bean` wiring is skipped (a
generic client can't be a singleton bean), so you instantiate the facade for a concrete type. A
non-generic client that extends a generic base with concrete type arguments is generated with its
bean; see [Generic Clients](HTTP_CLIENT.md#generic-clients).

**Retrying what is safe to repeat.** `HkjHttpClients.withRetry(client, retryOn, policy)` gives a copy of a
generated client that repeats its GET, HEAD, OPTIONS, TRACE, PUT and DELETE methods and sends the rest once;
`@Idempotent` corrects a method whose HTTP method gives the wrong answer. `retryOn` reads the status, or, as a
`RetryOn`, the decoded error. A fourth argument, `unsentPolicy`, also repeats a POST whose request never left. See
[Retrying What Is Safe to Repeat](HTTP_CLIENT.md#retrying-what-is-safe-to-repeat).

**Retry-After.** A retry can wait as long as a server's `Retry-After` asks, up to its `maxDelay`. The copy from
`withRetry` given `delayFrom(RetryAfterHint::read)` reads it from any response it repeats. A retry written around one call reads a decoded error's wait with the
typed `withRetry(retryOn, delayHint, policy)`. See
[Resilience and Retry-After](HTTP_CLIENT.md#resilience-and-retry-after).

**Streaming (SSE).** A streaming endpoint that the server renders with a `VStreamPath`
(`VStreamPathReturnValueHandler`) is consumed with the runtime translator, which decodes each SSE
`data:` frame and is deferred + resource-safe:

```java
VStreamPath<Tick> ticks =
    HkjClientExchange.vstream(() -> restClient.get().uri("/ticks").retrieve().body(InputStream.class),
                              Tick.class, jsonMapper);
```

Full reference: [HTTP Client Reference](HTTP_CLIENT.md). Narrative guide:
[Declarative HTTP Clients](https://higher-kinded-j.github.io/spring/declarative_http_clients.html).

## Module Structure

```
hkj-spring/
├── http/              # Spring-free vocabulary an error type declares its response with
│   ├── ErrorStatus                     # Annotation: an error type's own HTTP status
│   ├── HttpStatusCarrier               # Mix-in: an error value's own HTTP status
│   ├── HttpHeaderCarrier               # Mix-in for Retry-After / WWW-Authenticate / etc.
│   └── ViewCarrier                     # Mix-in: the view a page controller's Left renders
├── autoconfigure/     # Auto-configuration classes
│   ├── HkjAutoConfiguration
│   ├── HkjWebMvcAutoConfiguration
│   ├── HkjProperties
│   ├── web/returnvalue/
│   │   ├── BodyWritingHandler              # A handler says whether it writes a body or a view
│   │   ├── EitherPathReturnValueHandler
│   │   ├── MaybePathReturnValueHandler
│   │   ├── TryPathReturnValueHandler
│   │   ├── ValidationPathReturnValueHandler
│   │   ├── IOPathReturnValueHandler
│   │   ├── CompletableFuturePathReturnValueHandler
│   │   ├── VTaskPathReturnValueHandler     # Virtual thread async
│   │   ├── VStreamPathReturnValueHandler   # Virtual thread SSE streaming
│   │   ├── FreePathReturnValueHandler      # Effect boundary interpretation
│   │   ├── RequestThreadFilter             # Outermost filter: a deferred path's answer waits for it
│   │   ├── ErrorStatusResolver             # Partial rule bean: places the errors it knows
│   │   ├── ErrorStatusCodeStrategy         # Pluggable error -> HTTP status fallback
│   │   ├── DefaultErrorStatusCodeStrategy  # Mappings + heuristics, registered as default bean
│   │   ├── ErrorStatusCodeMapper           # Token-aware heuristic helper
│   │   ├── ErrorTypeStatus                 # A status read off an error type, for documentation
│   │   ├── HttpHeaderCarrier               # Deprecated: extends http/HttpHeaderCarrier
│   │   ├── ErrorResponseStatus             # Internal helper that reads a declared status
│   │   └── ErrorResponseHeaders            # Internal helper that copies carrier headers
│   ├── web/validation/
│   │   ├── BeanValidationExceptionResolver # A failed @Valid request -> the FieldError 422
│   │   └── BindingResults                  # BindingResult <-> located FieldErrors, both ways
│   ├── effect/
│   │   ├── EnableEffectBoundary            # Auto-wire interpreters
│   │   ├── Interpreter                     # Interpreter stereotype
│   │   └── EffectBoundaryRegistrar         # Bean discovery and registration
│   └── actuator/
│       ├── HkjMetricsService
│       └── ObservableEffectBoundary        # Metrics-wrapped boundary
├── client/            # Client-side @HkjHttpClient runtime
│   ├── HkjHttpClient                   # The annotation
│   ├── HkjClientExchange               # either / eitherVTask / maybe translators
│   ├── ResponseErrorDecoder            # Pluggable status/body -> typed error
│   ├── OnUndecodable                   # The error type's method for a body the decoder cannot read
│   └── JsonResponseErrorDecoder…       # Default envelope decoder + factory
├── client-processor/  # @HkjHttpClient annotation processor (codegen)
├── openapi/           # Optional: teaches springdoc-openapi what the handlers write
│   ├── HkjOperationCustomizer          # Success body + one response per error status
│   ├── HkjModelConverter               # Jackson module wire shapes for nested HKJ types
│   └── HkjOpenApiAutoConfiguration     # Registers both beside springdoc (hkj.openapi.enabled)
├── thymeleaf/         # Optional: HKJ types in Thymeleaf templates, and htmx fragments
│   ├── HkjDialect                      # Gives every template the attributes and expression objects
│   ├── BranchAttributeProcessor        # hkj:just, hkj:nothing, hkj:right, hkj:left
│   ├── UnknownAttributeProcessor       # Refuses a misspelt one
│   ├── MaybeExpressions                # #maybe: isJust, isNothing, orNull, orElse
│   ├── TryExpressions                  # #try: isSuccess, isFailure, value, message
│   ├── ValidatedExpressions            # #validated: isValid, isInvalid, value, error
│   ├── PageOrFragment                  # Whether a request wants the page or an htmx fragment
│   └── HkjThymeleafAutoConfiguration   # Registers the dialect (hkj.thymeleaf.enabled) and PageOrFragment
├── starter/           # Dependency aggregator
├── example/           # Path handlers server example (Level 0)
├── client-example/    # @HkjHttpClient client that calls the example server
├── effect-example/    # EffectBoundary example (Level 1+)
└── thymeleaf-example/ # Thymeleaf and htmx showcase: a tour to click through
```

## Example Applications

Four example applications demonstrate different integration levels:

### [Path Handlers Example](example/) — Level 0 (server)

Returns `EitherPath`, `MaybePath`, `IOPath`, `VTaskPath`, and `VStreamPath` directly from controllers. Zero configuration needed.

```bash
./gradlew :hkj-spring:example:bootRun     # Port 8080
```

### [Declarative HTTP Client Example](client-example/) — Level 0 (client)

A standalone console application that calls the Path Handlers server over HTTP through a generated `@HkjHttpClient`, decoding a remote failure back into a typed `Left(ApiError)`. Start the server first, then run the client.

```bash
./gradlew :hkj-spring:client-example:bootRun   # calls the server on :8080
```

### [Effect Boundary Example](effect-example/) — Level 1+

Composes multiple effect algebras into Free monad programs, interpreted at a clean boundary using `EffectBoundary`. Shows `@Interpreter`, `@EffectTest`, and `ObservableEffectBoundary` metrics.

```bash
./gradlew :hkj-spring:effect-example:bootRun     # Port 8081
```

### [Thymeleaf and htmx Showcase](thymeleaf-example/) — Level 0 (pages)

A short tour to open in a browser. Its links render with `hkj:just`, htmx swaps the panel
between steps, and a step the tour does not have is a `Left` the starter renders at 404.

```bash
./gradlew :hkj-spring:thymeleaf-example:bootRun  # Port 8082
```

## How It Works

### Path Return Value Handlers

Each Effect Path type has a dedicated handler:

```java
@GetMapping("/{id}")
public EitherPath<DomainError, User> getUser(@PathVariable String id) {
    return Path.right(userId)
        .via(userService::findById)  // Returns EitherPath<Error, User>
        .peek(user -> log.info("Found user: {}", user.id()));
}
```

The handler:
1. Checks if return type is `EitherPath`
2. Calls `path.run()` to get the underlying `Either`
3. Uses `either.fold()` to handle both cases
4. For `Left`: Writes error JSON with appropriate HTTP status
5. For `Right`: Writes success JSON with HTTP 200

### Validation with Error Accumulation

```java
@PostMapping
public ValidationPath<List<ValidationError>, User> createUser(@RequestBody CreateUserRequest req) {
    return Path.<List<ValidationError>, String>valid(req.email(), Semigroups.list())
        .zipWith3Accum(
            validateName(req.firstName()),
            validateAge(req.age()),
            User::new
        );
    // All validation errors are accumulated, not fail-fast!
}
```

Response for invalid input:
```json
{
  "valid": false,
  "errors": [
    {"field": "email", "message": "Invalid email format"},
    {"field": "firstName", "message": "Name is required"},
    {"field": "age", "message": "Age must be positive"}
  ],
  "errorCount": 3
}
```

### Deferred IO Execution

```java
@GetMapping("/report")
public IOPath<Report> generateReport() {
    return Path.io(() -> reportService.generate())
        .peek(r -> log.info("Generated report: {}", r.id()))
        .ensuring(() -> cleanupTempFiles());
}
// IO is executed at the edge (when response is written)
```

### Async with CompletableFuturePath

```java
@GetMapping("/users/{id}/async")
public CompletableFuturePath<User> getUserAsync(@PathVariable String id) {
    return Path.futureAsync(() -> remoteService.fetchUser(id))
        .map(user -> enrichWithProfile(user));
}
// Non-blocking - request thread is released while waiting
```

### Virtual Thread Async with VTaskPath

```java
@GetMapping("/users/{id}")
public VTaskPath<User> getUser(@PathVariable String id) {
    return vtUserService.findById(id);
}
// Runs on a virtual thread via DeferredResult — no thread pool needed
```

The handler:
1. Checks if return type is `VTaskPath`
2. Runs the task on a virtual thread, with the request's registered `ScopedValue` keys and thread-locals there
3. Wraps result in a Spring `DeferredResult` with configurable timeout
4. On success: writes JSON with HTTP 200
5. On failure: writes error JSON with configured status code
6. On timeout: writes HTTP 504 and interrupts the task, without waiting for it to stop

`RequestContext` and `SecurityContext`, in `org.higherkindedj.hkt.context`, register their keys, so a
servlet filter that binds them reaches the path. Register a key of your own with
`ContextPropagation.register`. A `ThreadLocal` crosses once it is registered with
`ContextPropagation.registerThreadLocal`. The starter registers the logging MDC and Spring
Security's `SecurityContextHolder` itself, so a `@PreAuthorize` method called in the path admits the
request's user; `hkj.propagation.mdc=false` and `hkj.propagation.security-context=false` turn each
off. Register a `ThreadLocal` of your own in a `@Bean` method that returns the
`ContextPropagation.Registration`, and Spring closes it with the application context.

### Virtual Thread SSE Streaming with VStreamPath

```java
@GetMapping(value = "/users/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
public VStreamPath<User> streamUsers() {
    return vtUserService.streamAllUsers();
}
// Pull-based streaming on virtual threads — no WebFlux/Reactor needed
```

The handler:
1. Checks if return type is `VStreamPath`
2. Runs the stream on a virtual thread, with the request's registered `ScopedValue` keys and thread-locals there
3. Emits each element as an SSE `data:` event with JSON payload, or a Spring `ServerSentEvent` with its own id, name, retry time and comment
4. Sends a completion or error event when the stream ends
5. If the request times out or ends first: interrupts a pull still waiting and closes the stream, so its finalisers run

### Structured Concurrency with Scope

```java
@GetMapping("/users/{id}/enriched")
public VTaskPath<EnrichedUser> getEnrichedUser(@PathVariable String id) {
    VTask<User> userTask = VTask.of(() -> findUser(id));
    VTask<Profile> profileTask = VTask.of(() -> fetchProfile(id));
    VTask<OrderSummary> ordersTask = VTask.of(() -> fetchOrders(id));

    return Path.vtask(
        Scope.<Object>allSucceed()
            .fork(userTask)
            .fork(profileTask)
            .fork(ordersTask)
            .join())
        .map(results -> new EnrichedUser(
            (User) results.get(0),
            (Profile) results.get(1),
            (OrderSummary) results.get(2)
        ));
}
```

## Benefits

### Type-Safe Error Handling

```java
// Before: Exceptions hidden in implementation
public User getUser(String id) throws UserNotFoundException {
    // ...
}

// After: Errors explicit in type signature
public EitherPath<DomainError, User> getUser(String id) {
    // Compiler enforces error handling
}
```

### Railway-Oriented Programming

```java
@GetMapping("/{id}/orders")
public EitherPath<DomainError, List<Order>> getUserOrders(@PathVariable String id) {
    return Path.right(id)
        .via(userService::findById)           // EitherPath<Error, User>
        .via(orderService::getOrdersForUser); // EitherPath<Error, List<Order>>
    // Errors short-circuit automatically
}
```

### Composable Operations

```java
@GetMapping("/{id}/profile")
public EitherPath<DomainError, UserProfile> getUserProfile(@PathVariable String id) {
    return userService.findById(id)
        .map(User::toProfile)           // Functor composition
        .peek(p -> metrics.record(p))   // Side effects
        .mapError(e -> e.withContext("profile")); // Error transformation
}
```

## Architecture

### Spring Boot 4.x Compatibility

- Uses `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports` for auto-configuration discovery
- Joins the `@WebMvcTest` and `@JsonTest` test slices through `META-INF/spring/org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureWebMvc.imports` and `META-INF/spring/org.springframework.boot.test.autoconfigure.json.AutoConfigureJson.imports`
- Jackson 3.x for JSON serialisation (`tools.jackson` package)
- Jakarta EE 11 / Servlet 6.1

### Conditional Configuration

Only activates when required dependencies are present:
- `@ConditionalOnClass(Kind.class)` - higher-kinded-j present
- `@ConditionalOnClass(DispatcherServlet.class)` - Spring MVC present
- `@ConditionalOnWebApplication(type = SERVLET)` - Servlet app

### Non-Invasive

Doesn't modify existing Spring Boot behaviour. Only adds support for Effect Path return types.

## Testing

```java
@SpringBootTest
@AutoConfigureMockMvc
class UserControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void shouldReturn200ForExistingUser() throws Exception {
        mockMvc.perform(get("/api/users/1"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.id").value("1"));
    }

    @Test
    void shouldReturn404ForMissingUser() throws Exception {
        mockMvc.perform(get("/api/users/999"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.success").value(false))
            .andExpect(jsonPath("$.error").exists());
    }

    @Test
    void shouldReturn400WithAccumulatedValidationErrors() throws Exception {
        mockMvc.perform(post("/api/users")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"\",\"firstName\":\"\"}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.valid").value(false))
            .andExpect(jsonPath("$.errorCount").value(greaterThan(1)));
    }
}
```

## Requirements

- Java 25 or later, with no preview flag
- Spring Boot 4.1.0+
- For `hkj-spring-boot-openapi` only: springdoc-openapi, built and tested on 3.2.0 with Spring Boot 4.1 today
- For `hkj-spring-boot-thymeleaf` only: Thymeleaf's Spring integration, through `spring-boot-starter-thymeleaf`
- higher-kinded-j core library

## Related Documentation

- [Configuration Reference](CONFIGURATION.md)
- [HTTP Client Reference](HTTP_CLIENT.md)
- [EffectBoundary Reference](EFFECT_BOUNDARY.md)
- [Jackson Serialisation](JACKSON_SERIALIZATION.md)
- [Security Integration](SECURITY.md)
- [Actuator Support](ACTUATOR.md)

## License

MIT (same as higher-kinded-j)

## Migration from 0.2.7

If upgrading from 0.2.7 (Spring Boot 3.5.7):

1. **Update Spring Boot**: Upgrade to Spring Boot 4.1.0+ (see [Requirements](#requirements))
2. **Replace raw types with Path types**:
   - `Either<E, A>` → `EitherPath<E, A>` (use `Path.right()`, `Path.left()`, `Path.either()`)
   - `Validated<E, A>` → `ValidationPath<E, A>` (use `Path.valid()`, `Path.invalid()`)
   - `EitherT<CompletableFuture.Witness, E, A>` → `CompletableFuturePath<A>` (use `Path.completableFuture()`)
3. **Update Jackson imports**: `com.fasterxml.jackson` → `tools.jackson`
4. **Update configuration properties**: See [Configuration Reference](CONFIGURATION.md)

## Contributing

See main [higher-kinded-j CONTRIBUTING.md](../CONTRIBUTING.md)
