<!-- description: Find the Effect Path page that answers a question: what a Path type can do, how to convert between Path types, what a compiler message means, and what Paths cost in production. -->

# Look It Up

_Find the question you hold, then go to the page that answers it._

The pages a returning reader comes back to, holding a question rather than reading in order.

| You hold | Go to |
|---|---|
| A Path type, and you want to know whether it can `recover`, `zipWith` or run later | [Capability Interfaces](capabilities.md) |
| A Path that is built and never run, and a message that says so | [Capability Interfaces: discarded effect](capabilities.md#discarded-effect) |
| One Path type, and you need another | [Type Conversions](conversions.md) |
| A compiler message from a Path chain | [Common Compiler Errors](compiler_errors.md) |
| A stack trace through a Path, a `StackOverflowError`, or a question about what a Path allocates | [Production Readiness](production_readiness.md) |
| A job, and you want the Path type for it | [Path Types Overview](path_types.md) |
| `try`/`catch`, a null check or a `CompletableFuture` chain, and you want its Path form | [Coming from try/catch, Optional and CompletableFuture](migration_cookbook.md) |
| A resilience chain, and you want the order of its steps | [Combined Patterns](../resilience/combined.md) |
| A common service problem, and you want a recipe for it | [Cookbook](patterns.md) |

Most lookups start from one fact: a Path type either has an operation or it does not, and when it does not, a conversion usually reaches a Path that has it. [Capability Interfaces](capabilities.md) says which operations each Path type has, and [Type Conversions](conversions.md) how to get from one to another.

---

**Previous:** [Combined Patterns](../resilience/combined.md)
**Next:** [Capability Interfaces](capabilities.md)
