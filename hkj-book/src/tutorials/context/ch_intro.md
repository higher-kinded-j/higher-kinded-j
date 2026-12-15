# Context Journey

~~~admonish info title="What We'll Learn"
- Working with `ScopedValue`-backed contexts as composable values
- Threading request, security, and trace contexts through a workflow without `ThreadLocal`
- Reading a request's context in the tasks that `Par` and `Scope` fork
- Combining contexts with the Effect Path API for production-shaped flows
~~~

**Tutorials**: 6 | **Exercises**: 59 | **Prerequisites**: complete the [Effect API Journey](../effect/effect_journey.md) and the [Concurrency: VTask Journey](../concurrency/vtask_journey.md) first.
<!-- exercises: context/Tutorial01_ContextBasics context/Tutorial02_ContextComposition context/Tutorial03_RequestContextPatterns context/Tutorial04_SecurityContextPatterns context/Tutorial05_ContextWithVTask context/Tutorial06_AdvancedContextPatterns -->

~~~admonish tip title="Where This Fits in the Bigger Picture"
A `Context` is the value-level form of "the request id, principal, or trace id every part of this workflow needs". In production, [One Line, Six Layers](../../hkts/one_line_six_layers.md) almost always runs inside one or more contexts: `RequestContext` for tracing, `SecurityContext` for the principal, custom `Context` for tenant or feature-flag state. This journey teaches the patterns.

A task that `Par` or `Scope` forks sees the keys the library registers, such as `RequestContext`'s. Register a key of your own with `ContextPropagation.register`, as [A key of your own](../../monads/context_scoped.md#a-key-of-your-own) shows.

Each tutorial opens with a Pain → Promise header showing the imperative-Java pattern (`ThreadLocal`, MDC, `SecurityContextHolder`) the value-level Context replaces.
~~~

## Tutorials

| # | Tutorial | Focus |
|---|----------|-------|
| 01 | Context Basics | `ScopedValue`-backed contexts, read with `Context.ask` and `asks` |
| 02 | Context Composition | `flatMap`, the Functor / Monad / Applicative instance |
| 03 | RequestContext Patterns | Distributed tracing, request id propagation |
| 04 | SecurityContext Patterns | Authentication and authorisation as values |
| 05 | Context with VTask | A request's context in forked tasks |
| 06 | Advanced Context Patterns | Error handling and recovery |

## Running the Tutorials

```bash
./gradlew :hkj-examples:tutorialTest --tests "*tutorial.context.*"

# Solutions
./gradlew :hkj-examples:test --tests "*solutions.context.*"

# Per-journey progress
./gradlew :hkj-examples:tutorialProgress
```

---

**Previous:** [Scope & Resource](../concurrency/scope_resource_journey.md)
**Next:** [Effect Handlers](../effecthandlers/ch_intro.md)
