<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="hkj-book/logos/HKJ%20Logo_05_Dark%20Theme.png">
    <source media="(prefers-color-scheme: light)" srcset="hkj-book/logos/HKJ%20Logo_05_Light%20Theme.png">
    <img alt="Higher-Kinded-J" src="hkj-book/logos/HKJ%20Logo_05_Light%20Theme.png" width="400">
  </picture>
</p>

<h2 align="center" style="text-transform: uppercase; font-style: normal; font-weight: lighter; font-size: x-large; margin: 2em 0;">Unifying Composable Effects and Advanced Optics for Java</h2>

<div align="center">
  <a href="https://github.com/higher-kinded-j/higher-kinded-j"><img src="https://img.shields.io/badge/code-blue?logo=github" alt="GitHub Repository"></a>
  <a href="https://codecov.io/gh/higher-kinded-j/higher-kinded-j"><img src="https://img.shields.io/codecov/c/github/higher-kinded-j/higher-kinded-j?token=VR0K0ZEDHD" alt="Codecov Coverage"></a>
  <a href="https://central.sonatype.com/artifact/io.github.higher-kinded-j/hkj-core"><img src="https://img.shields.io/maven-central/v/io.github.higher-kinded-j/hkj-core?label=maven-central" alt="Maven Central"></a>
  <a href="https://central.sonatype.com/repository/maven-snapshots/io/github/higher-kinded-j/hkj-core/"><img src="https://img.shields.io/maven-metadata/v?metadataUrl=https%3A%2F%2Fcentral.sonatype.com%2Frepository%2Fmaven-snapshots%2Fio%2Fgithub%2Fhigher-kinded-j%2Fhkj-core%2Fmaven-metadata.xml&label=snapshot&color=green" alt="Latest Snapshot"></a>
  <a href="https://codespaces.new/higher-kinded-j/higher-kinded-j"><img src="https://img.shields.io/badge/open_in-Codespaces-blue?logo=github" alt="Open in GitHub Codespaces"></a>
  <a href="https://github.com/higher-kinded-j/higher-kinded-j/discussions"><img src="https://img.shields.io/github/discussions/higher-kinded-j/higher-kinded-j" alt="GitHub Discussions"></a>
  <a href="https://techhub.social/@ultramagnetic"><img src="https://img.shields.io/mastodon/follow/109367467120571209?domain=techhub.social&style=plastic&logoSize=auto" alt="Follow on Mastodon"></a>
</div>


Higher-Kinded-J brings two capabilities that Java has long needed: composable error handling through the **[Effect Path API](https://higher-kinded-j.github.io/latest/effect/ch_intro.html)**, and type-safe immutable data navigation through the **[Focus DSL](https://higher-kinded-j.github.io/latest/optics/focus_dsl.html)**. Each is powerful alone. Together they form one approach to building robust applications, where effects and structure compose in the same vocabulary. At the edge of a service, **[Mapping at the Boundary](https://higher-kinded-j.github.io/latest/mapping/ch_intro.html)** turns the DTO-to-domain mapper into compile-time codegen that never loses an error.

No more pyramids of nested checks. No more scattered validation logic. Just clean, flat pipelines that read like the business logic they represent.

**[Read the Documentation →](https://higher-kinded-j.github.io/latest/home.html)**

---

## What You Get

Two artefacts, before any theory. The first is the shape of the code you write. Every Java application battles the same chaos (nulls here, exceptions there, `Optional` when someone remembered), and none of it composes:

```java
// Traditional Java: pyramid of nested checks
if (user != null) {
    if (validator.validate(request).isValid()) {
        try {
            return paymentService.charge(user, amount);
        } catch (PaymentException e) { ... }
    }
}
```

The **Effect Path API** models computation as a railway: success travels one track, failure travels the other, and `map`, `via` and `recover` work identically across every effect type:

```java
// Effect Path API: flat, composable railway
EitherPath<AppError, OrderResult> result =
    Path.maybe(findUser(userId))
        .<AppError>toEitherPath(new UserNotFound(userId))
        .via(user -> Path.either(validator.validate(request, user)))
        .via(valid -> Path.tryOf(() -> paymentService.charge(valid))
            .toEitherPath(PaymentFailed::new))
        .map(OrderResult::success);
```

The second is what a client sees when the data is bad. One spec interface and one annotation derive a DTO-to-domain mapper in both directions, and the fallible direction reports **every** bad field at once, each located by path. Here is a request with five defects, one inside a nested record and one on the second element of a list, answered by a single 422:

```json
{
  "valid": false,
  "errors": [
    { "path": "id",             "message": "not a UUID (expected e.g. 123e4567-e89b-12d3-a456-426614174000)" },
    { "path": "customer.email", "message": "not an email address" },
    { "path": "lines.1.price",  "message": "not a number in plain notation (expected e.g. 123.45)" },
    { "path": "placedAt",       "message": "not an ISO-8601 instant (expected e.g. 2026-07-28T12:34:56Z)" },
    { "path": "status",         "message": "unknown OrderStatus (expected one of NEW, PAID, SHIPPED)" }
  ],
  "errorCount": 5
}
```

Nobody wrote a line of error-handling code to produce it. The [mapping capstone](https://higher-kinded-j.github.io/latest/mapping/capstone.html) builds it end to end, proven by a test the build runs.

---

## Getting Started

### Requirements

* **JDK 25**, the release Higher-Kinded-J is built on today. Parts of it are compiled with preview features, which ties a build to that release rather than setting a floor, so a project whose default JDK is another release points a Gradle or Maven toolchain at 25. [Prerequisites](https://higher-kinded-j.github.io/latest/quickstart.html#prerequisites) says where `--enable-preview` is actually needed.
* Gradle or Maven. The build plugins below configure everything but the JDK; [Manual Gradle and Maven Setup](https://higher-kinded-j.github.io/latest/tooling/manual_setup.html) covers projects that cannot apply them.

| Higher-Kinded-J | Spring Boot | Jackson | Java |
|-----------------|-------------|---------|------|
| 0.4.7 and later | 4.1.0+ | 3.x (`tools.jackson`) | 25 |

### Gradle

```gradle
// build.gradle.kts
plugins {
    id("io.github.higher-kinded-j.hkj") version "LATEST_VERSION"
}
```

One line configures the dependencies, the annotation processors, `-parameters`, the preview flags and compile-time Path type checking.

### Maven

```xml
<build>
    <plugins>
        <plugin>
            <groupId>io.github.higher-kinded-j</groupId>
            <artifactId>hkj-maven-plugin</artifactId>
            <version>LATEST_VERSION</version>
            <extensions>true</extensions>
        </plugin>
    </plugins>
</build>
```

The Maven plugin hooks into the build lifecycle the same way; `mvn hkj:diagnostics` inspects the resulting configuration, and a `<configuration>` block sets `version`, `preview`, `spring`, `skills` and `pathTypeMismatch`.

For **SNAPSHOT** versions, add `https://central.sonatype.com/repository/maven-snapshots/` to both `pluginManagement` (in `settings.gradle.kts`) and `repositories`.

Then follow the **[Quickstart](https://higher-kinded-j.github.io/latest/quickstart.html)** for your first Effect Paths in five minutes, or **[Where to Start](https://higher-kinded-j.github.io/latest/where_to_start.html)** to pick the tool for the problem in front of you.

---

## The Bridge: Effects Meet Optics

What makes Higher-Kinded-J unique is that **Effect Paths** and the **Focus DSL** speak the same language. Effect Paths are the *effects*, what the computation does: fetch, fail, wait, accumulate. Focus Paths are the *optics*, where the data lives: a field, an optional field, every element of a list. Both compose with `via`, and when you need to cross between them, the bridge connects the two worlds:

```mermaid
%%{init: {'theme': 'base', 'themeVariables': {'primaryColor': '#8caaee', 'primaryTextColor': '#232634', 'primaryBorderColor': '#1e66f5', 'lineColor': '#7c7f93', 'textColor': '#232634', 'titleColor': '#232634', 'edgeLabelBackground': '#eff1f5', 'clusterBkg': '#eff1f5', 'clusterBorder': '#9ca0b0', 'fontFamily': 'inherit'}}}%%
flowchart TB
    subgraph effects["Effects: Effect Paths"]
        direction TB
        E1["MaybePath"] ~~~ E2["EitherPath"] ~~~ E3["TryPath"] ~~~ E4["ValidationPath"]
        E5["EitherOrBothPath"] ~~~ E6["IOPath"] ~~~ E7["VTaskPath"] ~~~ E8["VStreamPath"]
    end
    subgraph optics["Optics: Focus Paths"]
        direction TB
        O1["FocusPath"] ~~~ O2["AffinePath"]
        O3["TraversalPath"]
    end
    effects -->|".focus(path)<br/>navigate the data inside the effect"| B["The bridge"]
    optics -->|".toEitherPath()<br/>.toMaybePath()<br/>lift the optic into an effect"| B
    subgraph one["One composition"]
        direction TB
        S1["userService.findById(id)<br/>effect: fetch"] --> S2[".focus(UserFocus.address())<br/>optics: navigate"]
        S2 --> S3[".via(validateAddress)<br/>effect: validate"]
        S3 --> S4[".focus(AddressFocus.city())<br/>optics: extract"]
        S4 --> S5[".map(String::toUpperCase)<br/>effect: transform"]
    end
    B --> S1

    classDef effect fill:#8caaee,stroke:#1e66f5,color:#232634
    classDef optic fill:#a6d189,stroke:#40a02b,color:#232634
    classDef bridge fill:#e5c890,stroke:#df8e1d,color:#232634
    class E1,E2,E3,E4,E5,E6,E7,E8,S1,S3,S5 effect
    class O1,O2,O3,S2,S4 optic
    class B bridge
```

```java
// Fetch user (effect) → navigate to address (optics) →
// extract postcode (optics) → validate (effect)
EitherPath<AppError, String> result =
    userService.findById(userId)           // EitherPath<AppError, User>
        .focus(UserFocus.address())        // EitherPath<AppError, Address>
        .focus(AddressFocus.postcode())    // EitherPath<AppError, String>
        .via(code -> validatePostcode(code));
```

Effects and structure, composition and navigation, one vocabulary. **[Discover Optics Integration →](https://higher-kinded-j.github.io/latest/effect/focus_integration.html)**

---

## What's in the Library

* **[Effect Path API](https://higher-kinded-j.github.io/latest/effect/ch_intro.html)**: one railway vocabulary across absence, typed errors, exceptions, accumulating validation, deferred I/O and virtual-thread concurrency, where javac [rejects a step](https://higher-kinded-j.github.io/latest/effect/capabilities.html#the-family-parameter) of another kind of Path, or one with an error the chain does not carry; `ForPath` comprehensions; [`Ref`, `Promise` and `memoize()`](https://higher-kinded-j.github.io/latest/monads/vtask_shared_state.html) for state that tasks share; and [path-native resilience](https://higher-kinded-j.github.io/latest/resilience/ch_intro.html) (`withRetry` / `withTimeout` / `withCircuitBreaker` / `withBulkhead`) that treats a business `Left` as a value, never as a failure to retry. See the [path types at a glance](https://higher-kinded-j.github.io/latest/home.html#path-types-at-a-glance).
* **[Optics](https://higher-kinded-j.github.io/latest/optics/ch_intro.html)**: the most comprehensive optics implementation available for Java. Write a record, add `@GenerateLenses` and `@GenerateFocus`, and the processor writes a typed path builder: `UserFocus.address().street().name().set("New Street", user)`. Each step is itself a path, and the lists and optionals that hold records chain the same way. Lenses, prisms, isos, affines, traversals, folds and setters; sealed types, collections and [types you don't own](https://higher-kinded-j.github.io/latest/optics/importing_optics.html) (Jackson, JOOQ, Immutables, Lombok, AutoValue, Protocol Buffers); filtered and indexed traversals; and [33 container types](https://higher-kinded-j.github.io/latest/optics/focus_containers.html) widening to the right path type automatically. Every optic type takes a `@Nullable` focus, so optics over nullable fields pass a nullness checker.
* **[Mapping at the Boundary](https://higher-kinded-j.github.io/latest/mapping/ch_intro.html)**: `@GenerateMapping` generates both directions for records, beans and generic wires (a total `build`, and an accumulating `parse` that locates every bad field) and the PATCH write-backs. It maps [protobuf-java messages](https://higher-kinded-j.github.io/latest/mapping/beans.html#protobuf-java-messages), and the openapi-generator models and Lombok builders in the [generated-client checklist](https://higher-kinded-j.github.io/latest/mapping/beans.html#generated-client-checklist). A [stock codec vocabulary](https://higher-kinded-j.github.io/latest/mapping/codecs.html#standard-codecs) means a typical boundary needs no hand-written conversions, and specs nest [across modules](https://higher-kinded-j.github.io/latest/mapping/structure.html#across-modules). [Mapper at a Glance](https://higher-kinded-j.github.io/latest/mapping/at_a_glance.html) sets it against MapStruct and Bean Validation.
* **[Effect Handlers](https://higher-kinded-j.github.io/latest/effect/effect_handlers_intro.html)**: define domain operations as data with `@EffectAlgebra`, compose them with `@ComposeEffects`, and interpret the same program for production, testing, dry-run or audit. Mock-free testing via `Id` interpreters; `ProgramAnalyser` inspects a program before any side effect runs.
* **[Testing with hkj-test](https://higher-kinded-j.github.io/latest/tooling/test_assertions.html)**: fluent AssertJ assertions for every type in the library (`assertThatEither(result).isRight().hasRight(42)`), the optic and mapping laws for your own types, and a `SteppableClock` for deterministic time. `import module org.higherkindedj.test;` brings it all into scope.
* **[Foundations](https://higher-kinded-j.github.io/latest/hkts/foundations_intro.html)**: a simulation of higher-kinded types by defunctionalisation (`Functor`, `Applicative`, `Monad` and friends written once across `Optional`, `List`, `CompletableFuture`, `VTask` and your own types), plus the core types and the [monad transformers and MTL capabilities](https://higher-kinded-j.github.io/latest/transformers/ch_intro.html) for the cases the Path API does not fit. `Either`, `Try`, `Validated`, the lazy types and every Path over them refuse a `null` value or error, and `Unit` stands for a step with nothing to return. Most applications start with Effect Paths and never look down here.

---

## Spring Boot

The **hkj-spring-boot-starter** lets controllers return functional types directly, with zero configuration:

```gradle
dependencies {
    implementation("io.github.higher-kinded-j:hkj-spring-boot-starter:LATEST_VERSION")
}
```

```java
@RestController
@RequestMapping("/api/users")
public class UserController {

    @GetMapping("/{id}")
    public Either<DomainError, User> getUser(@PathVariable String id) {
        return userService.findById(id);
        // Right(user) → HTTP 200 with JSON
        // Left(UserNotFoundError) → HTTP 404 with error details
    }

    @PostMapping
    public Validated<NonEmptyList<FieldError>, User> createUser(@RequestBody UserDto dto) {
        return userCodec.parse(dto);
        // Valid(user) → HTTP 200
        // Invalid(errors) → one HTTP 422 listing EVERY bad field by path
    }
}
```

### Thymeleaf integration

The **hkj-spring-boot-thymeleaf** module adds `#maybe` and `#validated` expression objects to Thymeleaf templates. Read a `Maybe` without manually unwrapping it in the controller, or inspect a `Validated` value and its errors directly in the template.

Add the module alongside the Spring Boot starter and Thymeleaf starter:

```gradle
dependencies {
    implementation("io.github.higher-kinded-j:hkj-spring-boot-starter:LATEST_VERSION")
    implementation("io.github.higher-kinded-j:hkj-spring-boot-thymeleaf:LATEST_VERSION")
    implementation("org.springframework.boot:spring-boot-starter-thymeleaf")
}
```

Use `#maybe` to inspect optional values and `#validated` to check validation state or read its value and errors. The `value` and `error` methods return a `Maybe`, which can be read using `#maybe`:

```html
<span th:text="${#maybe.orElse(#validated.value(form.email), 'invalid')}">
    ada@example.com
</span>

<ul>
    <li th:each="problem : ${#maybe.orNull(#validated.error(form.email))}"
        th:text="${problem}">needs a domain</li>
</ul>
```

See the [Thymeleaf and htmx guide](https://higher-kinded-j.github.io/latest/spring/thymeleaf_and_htmx.html) for the complete integration and runnable showcase.

An error type can [state its own status](https://higher-kinded-j.github.io/latest/spring/spring_boot_integration.html#error-status-mapping) with `@ErrorStatus(409)` or `HttpStatusCarrier`, from `hkj-spring-boot-http`, which depends on nothing from Spring, so a shared API module can declare it. A type that states none can still be read by its name, so `UserNotFoundError` gives 404.

When one service calls another, `@HkjHttpClient` generates a declarative client that returns Effect Paths and decodes the response back into a typed error, so the error channel survives the network hop:

```java
@HttpExchange("/users")
@HkjHttpClient
public interface UserClientApi {

    @GetExchange("/{id}")
    EitherPath<DomainError, User> getUser(@PathVariable String id);
    // HTTP 200 → Right(user); HTTP 404 → Left(UserNotFoundError), decoded from the response
}
```

The client is generated at compile time by `io.github.higher-kinded-j:hkj-spring-boot-client-processor`, and a dependency never adds to the processor path, so the starter cannot bring it. Add it to Gradle's `annotationProcessor` or to Maven's `<annotationProcessorPaths>` beside `hkj-processor-plugins`, or enable `spring` on the HKJ build plugin (`spring = true`, `<spring>true</spring>`), which adds the starter and the processor together.

See [Spring Boot Integration](https://higher-kinded-j.github.io/latest/spring/spring_boot_integration.html), [Thymeleaf and htmx](https://higher-kinded-j.github.io/latest/spring/thymeleaf_and_htmx.html), [Declarative HTTP Clients](https://higher-kinded-j.github.io/latest/spring/declarative_http_clients.html) and the [Migration Guide](https://higher-kinded-j.github.io/latest/spring/migrating_to_functional_errors.html).

---

## Why Higher-Kinded-J?

Modern Java handed you records, sealed interfaces, and pattern matching. What it didn't hand you is a way to make them *compose*: errors that chain instead of nest, validation that collects every failure instead of stopping at the first, deep immutable updates in one line instead of nested `with…` calls, and typed errors that survive a network hop. Higher-Kinded-J is the missing layer, and each capability replaces something you already reach for today:

| Instead of… | Today you reach for | Higher-Kinded-J gives you |
|-------------|---------------------|---------------------------|
| Nested `Optional`, thrown exceptions, and validation that stops at the first error | the standard library | one railway vocabulary (`map` / `via` / `recover`) across absence, typed errors, async, and **accumulating** validation |
| `Option` / `Either` / `Try` from **Vavr** | the FP library most Java developers know | the same core types **plus** higher-kinded abstraction, a full optics suite, monad transformers, and an effect system, built natively on modern Java (records, sealed types, virtual threads), where Vavr keeps a Java 8 foundation |
| A mapper in one place and validation in another | **MapStruct** with Bean Validation, or converter classes per pair | `@GenerateMapping`: one declaration gives both directions, and each field's conversion is its check, so `parse` locates every bad field, a `null` included. Records, beans, protobuf messages and generic wires, a stock codec vocabulary and generated PATCH write-backs, all law-checked ([Coming from MapStruct and Bean Validation](https://higher-kinded-j.github.io/latest/mapping/from_mapstruct.html)) |
| **Resilience4j** annotations for retry / circuit-breaker / bulkhead | AOP-style resilience | the same policies as composable path combinators (`withRetry` / `withCircuitBreaker` / `withBulkhead`) that treat a business `Left` as a value, never as a failure to retry |
| Hand-written `wither` / copy-constructor updates on records | manual boilerplate | generated lenses, prisms, and traversals: the most comprehensive optics available for Java |

And unlike any of those tools, effects and data navigation speak **the same language**: the Effect-Optics bridge above is something no other Java library offers. For how the optics measure against Functional Java, Fugue and Derive4J, see the [comparison table](https://higher-kinded-j.github.io/latest/home.html#why-higher-kinded-j).

---

## Learn by Doing

Nineteen interactive tutorial journeys with hands-on exercises and immediate test feedback:

| Journey | Focus | Exercises |
|---------|-------|-----------|
| [Core: Foundations](https://higher-kinded-j.github.io/latest/tutorials/coretypes/foundations_journey.html) | HKT simulation, Functor, Monad | 37 |
| [Effect API](https://higher-kinded-j.github.io/latest/tutorials/effect/effect_journey.html) | Effect paths, ForPath, Contexts | 17 |
| [Monad Transformers](https://higher-kinded-j.github.io/latest/tutorials/transformers/transformers_journey.html) | When Path isn't enough, async + absence, MTL | 29 |
| [Concurrency: VTask](https://higher-kinded-j.github.io/latest/tutorials/concurrency/vtask_journey.html) | Virtual threads, VTaskPath, Par | 28 |
| [Optics: Focus DSL](https://higher-kinded-j.github.io/latest/tutorials/optics/focus_dsl_journey.html) | Type-safe path navigation | 90 |
| [Optics: Boundary Mapping](https://higher-kinded-j.github.io/latest/tutorials/optics/boundary_mapping_journey.html) | Sparse updates, `@GenerateMapping`, the 422 leg, edge cases | 24 |

[View all nineteen →](https://higher-kinded-j.github.io/latest/tutorials/tutorials_intro.html)

---

## Project Structure

```mermaid
graph TD;
    root["higher-kinded-j (root)"] --> hkj_api["hkj-api"];
    root --> hkj_annotations["hkj-annotations"];
    root --> hkj_core["hkj-core"];
    root --> hkj_processor["hkj-processor"];
    hkj_processor --> hkj_processor_plugins["hkj-processor-plugins"];
    root --> hkj_checker["hkj-checker"];
    root --> hkj_bom["hkj-bom"];
    root --> plugins["plugins"];
    plugins --> hkj_gradle_plugin["hkj-gradle-plugin"];
    plugins --> hkj_maven_plugin["hkj-maven-plugin"];
    root --> hkj_spring["hkj-spring"];
    hkj_spring --> hkj_spring_http["http"];
    hkj_spring --> hkj_spring_autoconfigure["autoconfigure"];
    hkj_spring --> hkj_spring_starter["starter"];
    hkj_spring --> hkj_spring_client["client"];
    hkj_spring --> hkj_spring_client_processor["client-processor"];
    hkj_spring --> hkj_spring_openapi["openapi"];
    hkj_spring --> hkj_spring_example["examples"];
    root --> hkj_test["hkj-test"];
    root --> hkj_openrewrite["hkj-openrewrite"];
    root --> hkj_benchmarks["hkj-benchmarks"];
    root --> hkj_examples["hkj-examples"];
    root --> hkj_book["hkj-book"];
```

* **hkj-api**: Public API for HKTs and Optics
* **hkj-annotations**: Annotations for code generation (`@GenerateLenses`, etc.)
* **hkj-core**: Core implementation of HKT simulation, Effect Path API, and Optics
* **hkj-processor**: Annotation processor for generating boilerplate
* **hkj-processor-plugins**: Extensible plugins for code generation
* **hkj-checker**: Javac compiler plugin that catches Path type mismatches and other HKJ misuse at compile time
* **hkj-bom**: Bill of Materials that aligns the versions of the library modules: `hkj-api`, `hkj-core`, the annotations and processors, `hkj-checker`, `hkj-test`, the Spring modules and `hkj-openrewrite`
* **hkj-gradle-plugin**: Gradle plugin for one-line project setup
* **hkj-maven-plugin**: Maven plugin for automated build configuration
* **hkj-spring**: Spring Boot integration (autoconfigure, starter, `http`, whose annotations let an error type state its HTTP status, the `@HkjHttpClient` client and its processor, and example applications)
* **hkj-test**: AssertJ assertion helpers for HKJ types (test-scope dependency)
* **hkj-openrewrite**: OpenRewrite recipes for automated migrations
* **hkj-benchmarks**: JMH benchmarks for performance testing
* **hkj-examples**: Examples demonstrating all features
* **hkj-book**: Documentation built with mdbook

---

## History

**Higher-Kinded-J evolved from a simulation** originally created for the blog post [Higher Kinded Types with Java and Scala](https://blog.scottlogic.com/2025/04/11/higher-kinded-types-with-java-and-scala.html). Since then it has grown into a comprehensive functional programming toolkit, with the Effect Path API providing the unifying layer that connects HKTs, type classes, and optics into a coherent whole.

---

## Contributing

Contributions are very welcome! See [CONTRIBUTING.md](CONTRIBUTING.md) for details.

**Areas for Contribution:**

* Enhance the Effect Path API with new patterns and Path types
* Improve annotation processor capabilities
* Add HKT simulations for more Java types
* Extend optics with new combinators
* Create more examples and tutorials
* Improve documentation

**How to Contribute:**

1. Fork the repository
2. Create a feature branch
3. Implement and test your changes
4. Submit a Pull Request

If you're unsure where to start, feel free to open a GitHub Issue first.
