<!-- description: Return Either, Validated and Effect Paths from Spring Boot controllers, map typed errors to HTTP statuses, and call other services through typed HTTP clients. -->

# Spring Integration

> *"If thought corrupts language, language can also corrupt thought."*
>
> – George Orwell, *Politics and the English Language*

---

Exception-based error handling corrupts thought. When a method signature says `User getUser(String id)`, it lies by omission. The user might not exist. The database might be down. The ID might be malformed. None of this appears in the signature. The exceptions, when they come, arrive as surprises, handled in catch blocks scattered across the codebase, their semantics unclear, their taxonomy baroque.

Functional error handling clarifies thought. When a method returns `Either<DomainError, User>`, the signature tells the truth. Failure is possible. The error type is explicit. Callers must acknowledge this reality; the compiler ensures it. The code becomes honest.

This chapter bridges functional programming and enterprise Java. The `hkj-spring-boot-starter` allows Spring controllers to return `Either`, `Validated`, `CompletableFuturePath`, `VTaskPath`, and `VStreamPath` directly. The framework handles the translation to HTTP responses: `Right` becomes 200 OK; `Left` becomes the appropriate error status. Validation errors accumulate properly. Async operations compose cleanly. Virtual thread operations run without thread pool configuration, and SSE streaming works without WebFlux or Reactor.

The starter also closes the other half of the loop. Once a service speaks typed errors over HTTP, the services that call it should understand them. `@HkjHttpClient`, with `hkj-spring-boot-client-processor`, generates a declarative client whose methods return the same Effect Paths, decoding the response back into a typed error so the error channel survives the network hop. The server encodes; the client decodes; the typed error never collapses into a bare status code.

For applications that compose multiple effects, `EffectBoundary` bridges Free monad programs into the existing handler ecosystem. `@EnableEffectBoundary` auto-discovers `@Interpreter` beans, combines them, and registers an `EffectBoundary` that interprets programs and returns `IOPath` or `FreePath`, which the existing handlers convert to HTTP responses.

The integration is non-invasive. Existing exception-based endpoints continue to work. Migration can proceed incrementally. But as more of your codebase adopts functional error handling, a subtle shift occurs. Errors become data. Control flow becomes explicit. The language of your code begins to clarify your thought rather than corrupt it.

~~~admonish note title="New to the vocabulary?"
This chapter uses `Either`, the Effect Paths (`EitherPath`, `VTaskPath`, …), and the "railway"
model of success and failure tracks. If those are unfamiliar, [The Effect Path
API](../effect/effect_path_overview.md) introduces them, and its capstone ends [at the Spring
boundary](../effect/capstone.md#spring-boundary) with one service behind one endpoint. The pages here
then show how they meet Spring.
~~~

---

## The Transformation

```
    ┌─────────────────────────────────────────────────────────────┐
    │  EXCEPTION-BASED (Traditional)                              │
    │                                                             │
    │    User getUser(String id)    ← What can go wrong?          │
    │                                                             │
    │    @ExceptionHandler(UserNotFoundException.class)           │
    │    @ExceptionHandler(ValidationException.class)             │
    │    @ExceptionHandler(DatabaseException.class)               │
    │    ...scattered across the codebase                         │
    └─────────────────────────────────────────────────────────────┘

    ┌─────────────────────────────────────────────────────────────┐
    │  FUNCTIONAL (With hkj-spring)                               │
    │                                                             │
    │    Either<DomainError, User> getUser(String id)             │
    │           ↑                                                 │
    │    Errors visible in the type signature                     │
    │                                                             │
    │    → Right(user) automatically becomes HTTP 200             │
    │    → Left(NotFoundError) automatically becomes HTTP 404     │
    │    → Left(ValidationError) automatically becomes HTTP 400   │
    └─────────────────────────────────────────────────────────────┘

    ┌─────────────────────────────────────────────────────────────┐
    │  AND BACK AGAIN (With @HkjHttpClient)                       │
    │                                                             │
    │    EitherPath<DomainError, User> getUser(String id)         │
    │           ↑                                                 │
    │    A client call that keeps the typed error                 │
    │                                                             │
    │    → HTTP 200 decodes to Right(user)                        │
    │    → HTTP 404 decodes to Left(NotFoundError)                │
    │    → HTTP 400 decodes to Left(ValidationError)              │
    └─────────────────────────────────────────────────────────────┘
```

---

## What the Starter Provides

| Feature | Benefit |
|---------|---------|
| `Either` return types | Typed errors in controller signatures |
| `Validated` return types | Accumulate all validation errors |
| `CompletableFuturePath` return types | Async operations with typed errors |
| `VTaskPath` return types | Virtual thread async via DeferredResult, no thread pool needed |
| `VStreamPath` return types | SSE streaming on virtual threads, no WebFlux/Reactor needed |
| `FreePath` return types | Composable effect programs interpreted at the boundary |
| `EffectBoundary` | Auto-wired interpret-and-execute for Free monad programs |
| `@Interpreter` beans | Spring-managed interpreters with DI and profile switching |
| `hkj-spring-boot-openapi` | An OpenAPI document that shows the responses the handlers write, statuses included |
| `hkj-spring-boot-thymeleaf` | `hkj:just` renders an element only where a `Maybe` holds a value, and `PageOrFragment` lets one handler serve a page and its htmx fragment |
| `@HkjHttpClient` interfaces | Declarative clients that keep the typed error when calling other services (generated by `hkj-spring-boot-client-processor`) |
| Automatic status mapping | Error types to HTTP status codes (inbound) and back to typed errors (outbound) |
| JSON serialisation | Configurable output formats |
| Actuator integration | Metrics for functional operations |
| Security integration | Functional authentication patterns |

~~~admonish note title="ReaderPath vs @Autowired"
If you use Spring's dependency injection and wonder how `ReaderPath` compares, see [ReaderPath vs Spring Dependency Injection](../effect/advanced_effects.md#readerpath-vs-spring-dependency-injection) on the Reader, State and Writer Paths page. The short version: Spring DI is best for application-scoped singletons; `ReaderPath` shines for per-request context that varies at runtime.
~~~

---

## What You'll Learn

~~~admonish info title="In This Chapter"
- **Spring Boot Integration** – Configure Spring to accept Either, Validated, CompletableFuturePath, VTaskPath, and VStreamPath as controller return types. The framework automatically maps Right to 200 OK and Left to appropriate error statuses. VTaskPath provides virtual thread async, VStreamPath provides SSE streaming.
- **Bean Validation and Views**: A failed `@Valid` request gets the same located 422 a returned `Validated` gets. A `@Controller` that renders pages returns its `Either`, and the starter sets the status and picks the view.
- **Thymeleaf and htmx**: A template renders one branch of a `Maybe` or an `Either`, with `hkj:just` and its siblings. A page controller returns its `Either`, and htmx swaps the panel in, a `Left` included.
- **OpenAPI Documents**: Add one module beside springdoc, and the document shows what each handler writes. Its error statuses come from the rules the handlers apply.
- **Declarative HTTP Clients** – The outbound inverse of the controller handlers. `@HkjHttpClient` generates a client whose methods return Effect Paths and decodes the response back into a typed error, so the error channel survives a service-to-service call. Wiring is configuration; you autowire your own interface.
- **Migration Guide** – A practical path from exception-based error handling to functional types. Start with one endpoint, prove the pattern, then expand incrementally.
- **EffectBoundary Integration** – Compose multiple effect algebras into a single program and interpret them at a clean boundary. `@EnableEffectBoundary` auto-discovers `@Interpreter` beans, combines them, and bridges Free monads into the existing *Path handler ecosystem. Progressive adoption from a single `@Bean` to full auto-wiring.
~~~

---

## Chapter Contents

1. [Spring Boot Integration](spring_boot_integration.md) - Using Either, Validated, and *Path types in controllers
2. [Bean Validation and Views](bean_validation_and_views.md) - `@Valid` requests and view-returning controllers on the same railway
3. [Thymeleaf and htmx](thymeleaf_and_htmx.md) - Higher-Kinded-J types in server-rendered pages
4. [OpenAPI Documents](openapi.md) - Documenting the responses the handlers write
5. [Declarative HTTP Clients](declarative_http_clients.md) - Calling other services and keeping the typed error
6. [Migrating to Functional Errors](migrating_to_functional_errors.md) - Moving from exceptions to functional error handling
7. [EffectBoundary Integration](effect_boundary_integration.md) - Composable effects with auto-wired interpreters

---

**Next:** [Spring Boot Integration](spring_boot_integration.md)
