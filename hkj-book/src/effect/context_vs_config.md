<!-- description: Choose between Context, which reads a value bound to the running thread, and ConfigContext, which passes an environment explicitly through a transformer. -->

# Context vs ConfigContext: Choosing the Right Tool

<!-- source: Anton Chigurh (Javier Bardem), No Country for Old Men (2007), written and directed by Joel and Ethan Coen; the novel has "led you to this" -->
> *"If the rule you followed brought you to this, of what use was the rule?"*
>
> — Anton Chigurh, *No Country for Old Men*

Both `Context<R, A>` and `ConfigContext<F, R, A>` let code read a value without passing it down through every method, and a test can supply its own. They suit different values, though, and the wrong choice costs you later. Request data in a `ConfigContext` does not follow a forked task into the methods it calls, so you pass it on yourself. Start-up configuration in a `Context` must be bound at every entry point, and a read fails at run time where it is not.

<!-- source: Graham Greene, The End of the Affair (1951), the opening sentence -->
> *"A story has no beginning or end: arbitrarily one chooses that moment of experience from which to look back or from which to look ahead."*
>
> — Graham Greene, *The End of the Affair*

Choose by where your story begins. Does your environment value exist at application startup, passed through a call chain? Or does it belong to a request, and to the tasks forked for it? The answer determines your tool.

~~~admonish info title="What You'll Learn"
- The fundamental difference between Context and ConfigContext
- When thread propagation semantics matter
- How to choose the right tool for common scenarios
- Using both together in the same application
- Migration patterns between the two approaches
~~~

---

## The Core Difference

### ConfigContext: Explicit Parameter Passing

`ConfigContext<F, R, A>` wraps `ReaderT<F, R, A>`: a monad transformer that threads an environment `R` through a computation. The environment is provided explicitly when you run the computation.

<!-- verify -->
```java
// Define a computation that needs configuration
ConfigContext<IOKind.Witness, DatabaseConfig, User> fetchUser =
    ConfigContext.io(config ->
        userRepository.findById(userId, config.connectionString()));

// Provide configuration at runtime -- must pass explicitly
User user = fetchUser.runWithSync(productionConfig);
```

**Key characteristic:** The configuration flows through the call chain because you pass it at `runWithSync()`. Any code that needs the config must be part of the `ConfigContext` computation.

### Context: Implicit Thread-Scoped Propagation

`Context<R, A>` reads from a `ScopedValue<R>`: Java's thread-scoped value container. The value is bound to a scope and automatically available to all code in that scope. Tasks forked by [`Par`](../monads/vtask_monad.md#parallel-composition-with-par) and [`Scope`](../monads/vtask_scope.md), which run them at the same time on virtual threads, see it too, once you [register the key](../monads/context_scoped.md#a-key-of-your-own). [Some threads see no binding](context_request.md#integration-with-vtask-and-scope), such as the one `runAsync` starts.

<!-- verify -->
```java
// Define a scoped value
static final ScopedValue<DatabaseConfig> DB_CONFIG = ScopedValue.newInstance();

// Define a computation that reads from it
Context<DatabaseConfig, User> fetchUser =
    Context.asks(DB_CONFIG, config ->
        userRepository.findById(userId, config.connectionString()));

// Bind value to a scope -- implicitly available everywhere in scope
User user = ScopedValue
    .where(DB_CONFIG, productionConfig)
    .call(() -> fetchUser.run());
```

**Key characteristic:** The configuration is available implicitly within the scope. Code doesn't need to be part of a computation chain; any code executing in the scope can access the value.

---

## When Thread Propagation Matters

The critical difference emerges with virtual threads and structured concurrency.

### ConfigContext: Must Pass Explicitly to Forked Tasks

`ConfigContext.io` hands the environment to the function you give it. A lambda inside that function can read it, in a forked task too. A method the lambda calls cannot, unless you pass it on:

<!-- verify -->
```java
ConfigContext<IOKind.Witness, RequestInfo, Result> process =
    ConfigContext.io(requestInfo -> {
        // requestInfo is available here...

        return Scope.<PartialResult>allSucceed()
            .fork(VTask.delay(() -> {
                // ❌ fetchData() cannot see requestInfo: nothing passed it on
                return fetchData();
            }))
            .fork(VTask.delay(() -> {
                // ❌ Nor can fetchMoreData()
                return fetchMoreData();
            }))
            .join()
            .map(parts -> Result.combine(parts.get(0), parts.get(1)))
            .run();
    });
```

So pass it to each method that a forked task calls:

<!-- verify -->
```java
ConfigContext<IOKind.Witness, RequestInfo, Result> process =
    ConfigContext.io(requestInfo -> {
        // Each lambda captures requestInfo and passes it on
        return Scope.<PartialResult>allSucceed()
            .fork(VTask.delay(() -> fetchData(requestInfo)))      // Pass explicitly
            .fork(VTask.delay(() -> fetchMoreData(requestInfo)))  // Pass explicitly
            .join()
            .map(parts -> Result.combine(parts.get(0), parts.get(1)))
            .run();
    });
```

### Context: Automatic Inheritance in Forked Tasks

A registered key needs no passing. `ContextPropagation` is in `org.higherkindedj.hkt.propagation`:

<!-- verify -->
```java
static final ScopedValue<RequestInfo> REQUEST = ScopedValue.newInstance();

static {
    // Register the key once, so the tasks a Scope forks see its binding
    ContextPropagation.register(REQUEST);
}

VTask<Result> process = VTask.delay(() -> {
    return Scope.<PartialResult>allSucceed()
        .fork(VTask.delay(() -> {
            // ✓ REQUEST is bound here, and in any code this task calls
            RequestInfo info = REQUEST.get();
            return fetchData(info);
        }))
        .fork(() -> {
            // ✓ Also available here
            RequestInfo info = REQUEST.get();
            return fetchMoreData(info);
        })
        .join()
        .map(Result::combine)
        .run();
});

// Bind once, and each task the Scope forks sees it
Result result = ScopedValue
    .where(REQUEST, requestInfo)
    .call(() -> process.run());
```

```
┌─────────────────────────────────────────────────────────────────────┐
│                   Thread Propagation Comparison                     │
│                                                                     │
│   ConfigContext (ReaderT)              Context (ScopedValue)        │
│   ─────────────────────                ─────────────────────        │
│                                                                     │
│   runWithSync(config)                  ScopedValue.where(KEY, val)  │
│         │                                      │                    │
│         ▼                                      ▼                    │
│   ┌───────────┐                        ┌───────────┐                │
│   │  Parent   │                        │  Parent   │                │
│   │config = ✓ │                        │ KEY = ✓   │                │
│   └─────┬─────┘                        └─────┬─────┘                │
│         │                                    │                      │
│    fork │ fork                          fork │ fork                 │
│         │                                    │                      │
│   ┌─────┴─────┐                        ┌─────┴─────┐                │
│   │           │                        │           │                │
│   ▼           ▼                        ▼           ▼                │
│ ┌─────┐   ┌─────┐                  ┌─────┐   ┌─────┐                │
│ │Child│   │Child│                  │Child│   │Child│                │
│ │ ❌   │   │ ❌   │                  │ ✓   │   │ ✓   │                │
│ │     │   │     │                  │KEY  │   │KEY  │                │
│ │Must │   │Must │                  │auto │   │auto │                │
│ │pass │   │pass │                  │     │   │     │                │
│ └─────┘   └─────┘                  └─────┘   └─────┘                │
│                                                                     │
│   Children don't inherit            Children inherit automatically  │
│   Must pass explicitly              once KEY is registered          │
│                                                                     │
└─────────────────────────────────────────────────────────────────────┘
```

---

## Decision Guide

### The Key Question

> **"Does this value belong to the request, and to the tasks forked for it?"**

If **yes** → Use `Context` with `ScopedValue`, and register its key
If **no** → Use `ConfigContext` (or plain parameter passing)

### Scenario-Based Recommendations

| Scenario | Recommended | Reasoning |
|----------|-------------|-----------|
| **Request trace ID** | Context | Must follow forked tasks for distributed tracing |
| **User authentication** | Context | A check in a forked task must see the same user |
| **Request locale** | Context | Formatting should be consistent across parallel ops |
| **Database config** | ConfigContext | Set once at startup, no thread propagation needed |
| **Feature flags** | ConfigContext | App-level config, doesn't need per-thread inheritance |
| **API base URLs** | ConfigContext | Static configuration, passed explicitly |
| **Tenant ID (multi-tenant)** | Context | Data access in a forked task must use the same tenant |
| **Transaction** | Neither | Spring binds a transaction to the thread that began it, so a forked task runs outside it: keep its work on that thread |
| **Logging configuration** | ConfigContext | Static, doesn't vary per request |
| **Request deadline/timeout** | Context | Must be visible to all forked operations |

### Decision Flowchart

```
                    What kind of value is it?
                              │
              ┌───────────────┴───────────────┐
              │                               │
       Per-Request                    Application-Level
       (varies per call)              (same for all calls)
              │                               │
              │                               ▼
              │                        ConfigContext
              │                     (or plain parameters)
              │
              ▼
    Will you fork virtual threads?
              │
       ┌──────┴──────┐
       │             │
      Yes            No
       │             │
       ▼             ▼
    Context     Either works
                (Context for consistency,
                 ConfigContext if already using)
```

---

## Detailed Comparison

| Aspect | ConfigContext | Context                                   |
|--------|---------------|-------------------------------------------|
| **Underlying mechanism** | `ReaderT` monad transformer | `ScopedValue` API                         |
| **Thread inheritance** | No (must pass explicitly) | Yes, for [registered keys](../monads/context_scoped.md#a-key-of-your-own) |
| **Scope definition** | `runWithSync(value)` call | `ScopedValue.where().run()` block         |
| **Multiple values** | Single `R` type (use record for multiple) | Multiple `ScopedValue`s, each independent |
| **Type safety** | Compile-time via generics | The value's type at compile time; an unbound key fails at run time |
| **Effect integration** | Built-in (`IOKind.Witness`) | Convert with `toVTask()`                  |
| **Composability** | Via `flatMap`, `map` | Via `flatMap`, `map`                      |
| **Testing** | Pass mock at `runWithSync()` | Bind mock in `ScopedValue.where()`        |
| **Layer** | Layer 2 (Effect Context) | Core effect type                          |

---

## Common Patterns

### Pattern 1: Application Config with ConfigContext

<!-- verify -->
```java
// Define configuration record
record AppConfig(
    String databaseUrl,
    String apiBaseUrl,
    int maxConnections,
    Duration timeout
) {}

// Use ConfigContext for app-level config
ConfigContext<IOKind.Witness, AppConfig, User> getUser(String id) {
    return ConfigContext.io(config -> {
        var connection = connect(config.databaseUrl());
        return connection.query("SELECT * FROM users WHERE id = ?", id);
    });
}

// At application startup
AppConfig appConfig = loadConfig();
User user = getUser("123").runWithSync(appConfig);
```

### Pattern 2: Request Context with Context

<!-- verify -->
```java
// A key of the application's own, beside the library's RequestContext.TRACE_ID
public final class RequestKeys {
    public static final ScopedValue<String> USER_ID = ScopedValue.newInstance();

    static {
        // Register the key once, so the tasks Par and Scope fork see its binding
        ContextPropagation.register(USER_ID);
    }
}

// Use Context for request-scoped data
public class OrderProcessor {
    private static final Logger log = new Logger();

    private final OrderRepository orderRepository = new OrderRepository();

    public VTask<Order> createOrder(OrderRequest request) {
        return VTask.delay(() -> {
            String traceId = RequestContext.TRACE_ID.get();
            String userId = RequestKeys.USER_ID.get();

            log.info("[{}] Creating order for user {}", traceId, userId);
            return orderRepository.create(request, userId);
        });
    }
}

// At request handling
public Try<Order> handleRequest(HttpRequest request) {
    return ScopedValue
        .where(RequestContext.TRACE_ID, request.traceId())
        .where(RequestKeys.USER_ID, request.userId())
        .call(() -> new OrderProcessor().createOrder(new OrderRequest("sku-1")).runSafe());
}
```

### Pattern 3: Using Both Together

Most applications need both: application-level configuration and request-scoped context.

<!-- verify -->
```java
public class OrderController {
    private String extractUserId(HttpRequest request) {
        return request.userId();
    }

    private Principal authenticate(HttpRequest request) {
        return request::userId;
    }

    private OrderRequest parseBody(HttpRequest request) {
        return new OrderRequest("sku-1");
    }

    // App config via ConfigContext
    private final ConfigContext<IOKind.Witness, AppConfig, OrderService> serviceFactory =
        ConfigContext.io(config -> new OrderService(config.databaseUrl()));

    // Request handler combines both
    public Response createOrder(HttpRequest request, AppConfig appConfig) {
        // 1. Create service with app config
        OrderService service = serviceFactory.runWithSync(appConfig);

        // 2. Bind request context and process
        return ScopedValue
            .where(RequestContext.TRACE_ID, request.traceId())
            .where(RequestKeys.USER_ID, extractUserId(request))
            .where(SecurityContext.PRINCIPAL, authenticate(request))
            .call(() -> {
                // Service methods can read the keys bound here
                Order order = service.createOrder(parseBody(request)).run();
                return Response.ok(order);
            });
    }
}
```

```
┌─────────────────────────────────────────────────────────────────────┐
│                    Combined Usage Pattern                           │
│                                                                     │
│   Application Startup                                               │
│   ┌─────────────────────────────────────────────────────────────┐   │
│   │  AppConfig loaded from environment/files                    │   │
│   │  Services created with ConfigContext.runWithSync(config)    │   │
│   └─────────────────────────────────────────────────────────────┘   │
│                              │                                      │
│                              ▼                                      │
│   Per Request                                                       │
│   ┌─────────────────────────────────────────────────────────────┐   │
│   │  ScopedValue.where(TRACE_ID, ...)                           │   │
│   │             .where(USER_ID, ...)                            │   │
│   │             .where(PRINCIPAL, ...)                          │   │
│   │             .call(() -> {                                   │   │
│   │                 // Services use app config (injected)       │   │
│   │                 // Operations read request context          │   │
│   │                 // Forked tasks see the registered keys     │   │
│   │             });                                             │   │
│   └─────────────────────────────────────────────────────────────┘   │
│                                                                     │
│   ConfigContext: Application-level, passed at startup               │
│   Context: Request-level, bound per request, registered for forks   │
│                                                                     │
└─────────────────────────────────────────────────────────────────────┘
```

---

## Migration Patterns

### From ConfigContext to Context

If you find yourself manually passing context to every forked task, consider migrating to `Context`:

<!-- verify -->
```java
// Before: Manual propagation
ConfigContext<IOKind.Witness, RequestInfo, Result> process =
    ConfigContext.io(info -> {
        return Scope.<Data>allSucceed()
            .fork(() -> fetch1(info))  // Must pass
            .fork(() -> fetch2(info))  // Must pass
            .fork(() -> fetch3(info))  // Must pass
            .join()
            .map(Result::fromData)
            .run();
    });

// After: Automatic propagation
static final ScopedValue<RequestInfo> REQUEST_INFO = ScopedValue.newInstance();

static {
    // Register the key once, so the tasks a Scope forks see its binding
    ContextPropagation.register(REQUEST_INFO);
}

VTask<Result> inherited = Scope.<Data>allSucceed()
    .fork(() -> {
        RequestInfo info = REQUEST_INFO.get();  // Available automatically
        return fetch1(info);
    })
    .fork(() -> {
        RequestInfo info = REQUEST_INFO.get();  // Available automatically
        return fetch2(info);
    })
    .fork(() -> {
        RequestInfo info = REQUEST_INFO.get();  // Available automatically
        return fetch3(info);
    })
    .join()
    .map(Result::fromData);

// Usage
Result result = ScopedValue
    .where(REQUEST_INFO, requestInfo)
    .call(() -> inherited.run());
```

### From Context to ConfigContext

If you're using `Context` for static configuration that doesn't need thread propagation, `ConfigContext` may be simpler:

<!-- verify -->
```java
// Before: ScopedValue for static config (overkill)
static final ScopedValue<DatabaseConfig> DB_CONFIG = ScopedValue.newInstance();

VTask<User> getUser = VTask.delay(() -> {
    DatabaseConfig config = DB_CONFIG.get();
    return userRepo.find(config);
});

// Must bind everywhere
ScopedValue.where(DB_CONFIG, config).call(() -> getUser.run());

// After: ConfigContext for static config (appropriate). No binding at the call site;
// the configuration arrives when the computation is run.

ConfigContext<IOKind.Witness, DatabaseConfig, User> getUserFromConfig =
    ConfigContext.io(config -> userRepo.find(config));

// Pass once
User user = getUserFromConfig.runWithSync(config);
```

---

## Anti-Patterns to Avoid

### Anti-Pattern 1: Using ConfigContext for Request Data

<!-- verify -->
```java
// ❌ Bad: Request data via ConfigContext
ConfigContext<IOKind.Witness, RequestInfo, Response> handler =
    ConfigContext.io(info -> new Response(200));

// Problem: Every forked task needs explicit passing
// Problem: Easy to forget, causing bugs
```

### Anti-Pattern 2: Using Context for Static Config

<!-- verify -->
```java
// ❌ Bad: Static config via ScopedValue
static final ScopedValue<DatabaseUrl> DB_URL = ScopedValue.newInstance();

// Problem: Must bind at every entry point
// Problem: No benefit from thread inheritance for static data
// Problem: More boilerplate than necessary
```

### Anti-Pattern 3: Mixing Indiscriminately

<!-- verify -->
```java
// ❌ Bad: Some request data in ConfigContext, some in Context
// Inconsistent, confusing, easy to make mistakes

// ✓ Good: Clear separation
// - All request-scoped data: Context (ScopedValue)
// - All app-level config: ConfigContext (or constructor injection)
```

---

## Summary

| Use Case | Tool | Why |
|----------|------|-----|
| Request trace/correlation IDs | Context | Must propagate to forked tasks |
| User authentication/security | Context | Must propagate to forked tasks |
| Request locale/timezone | Context | Must propagate to forked tasks |
| Tenant ID (multi-tenant) | Context | Must propagate to forked tasks |
| Database connection config | ConfigContext | Static, no propagation needed |
| API endpoints/URLs | ConfigContext | Static, no propagation needed |
| Feature flags | ConfigContext | Static, no propagation needed |
| Logging configuration | ConfigContext | Static, no propagation needed |

**The rule of thumb:**
- **Changes per-request** and **read by the request's forked tasks** → `Context`
- **Set at startup** and **passed through call chain** → `ConfigContext`

~~~admonish tip title="See Also"
- [Context Effect](../monads/context_scoped.md) - Core Context documentation
- [RequestContext Patterns](context_request.md) - Request tracing and metadata
- [SecurityContext Patterns](context_security.md) - Authentication and authorisation
- [ConfigContext](effect_contexts_config.md) - Configuration dependency injection
- [Effect Contexts Overview](effect_contexts.md) - Layer 2 effect wrappers
~~~

---

**Previous:** [SecurityContext](context_security.md)
**Next:** [Effect Handlers](effect_handlers_intro.md)
