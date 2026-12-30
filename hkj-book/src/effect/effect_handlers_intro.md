# Effect Handlers: Programs as Data

<!-- source: Kurt Vonnegut, Slaughterhouse-Five (1969), Billy Pilgrim's letter about the Tralfamadorians; wording checked in studies that quote it -->
> *"All moments, past, present, and future, always have existed, always will exist."*
>
> — Kurt Vonnegut, *Slaughterhouse-Five*

Billy Pilgrim experiences every moment of his life simultaneously; nothing is executed in sequence, everything simply *is*. A Free monad program has the same quality: its instructions, from charging a card to sending a receipt, are data in a tree, or wait inside a function the tree holds. No side effect has fired. No network call has been made. The workflow can be transformed, and inspected as far as its first unanswered step. Only when an interpreter walks the tree does a single timeline, production, test, audit, or dry-run, materialise from the structure. Traditional dependency injection chooses the timeline at compile time; effect handlers let the program contain all of them at once.

---

~~~admonish info title="What You'll Learn"
- Why dependency injection falls short for multi-interpretation workflows
- How effect handlers relate to Higher-Kinded-J's existing capabilities
- The core idea: programs as data structures built from records and sealed interfaces
- How this connects to Data Oriented Programming in modern Java
- A terminology bridge mapping FP concepts to familiar Java equivalents
- When to use effect handlers and when to stick with simpler approaches
~~~

## The Problem: When Dependency Injection Is Not Enough

Consider a familiar Spring service. A `PaymentService` depends on four external systems: a payment gateway, a fraud detector, an accounting ledger, and a notification sender.

<!-- verify -->
```java
@Service
public class PaymentService {

    private static final int THRESHOLD = 80;

    @Autowired private PaymentGateway gateway;
    @Autowired private FraudDetector fraud;
    @Autowired private AccountingLedger ledger;
    @Autowired private NotificationSender notifications;

    public PaymentResult processPayment(Customer customer, Money amount) {
        RiskScore risk = fraud.checkTransaction(amount, customer);
        if (risk.exceeds(THRESHOLD)) {
            notifications.alertFraudTeam(customer, risk);
            return PaymentResult.declined("High risk");
        }
        Money balance = ledger.getBalance(customer.accountId());
        if (balance.lessThan(amount)) {
            return PaymentResult.declined("Insufficient funds");
        }
        ChargeResult charge = gateway.charge(amount, customer.paymentMethod());
        ledger.recordTransaction(customer.accountId(), amount);
        notifications.sendReceipt(customer, charge);
        return PaymentResult.success(charge.transactionId());
    }
}
```

Spring's `@Autowired` lets you swap implementations for testing. But the business needs more than implementation swapping:

| Requirement | Spring DI | Effect Handlers |
|---|---|---|
| Swap to test doubles | Yes | Yes |
| Inspect the workflow before execution (count calls, estimate cost) | No | Yes |
| Guarantee every operation is handled at compile time | No | Yes |
| Run the same logic as a fee estimate without charging | Manual second service | Same program, different interpreter |
| Add audit logging without modifying business logic | AOP proxy (runtime) | Interpreter wrapping (compile-time) |

The root cause is that the Spring service **executes immediately**. Each method call fires a side effect the moment it runs. You cannot step back and ask "what would this program do?" because it has already done it.

Effect handlers solve this by separating *description* from *execution*. The business logic becomes a data structure, a tree of instructions. Interpreters walk the tree and decide what each instruction means. Different interpreters produce different behaviours from the same program.

---

## Where This Fits: Effects, Optics, and Handlers

Higher-Kinded-J provides two core capabilities for modern Java:

- **[Effect Path API](effect_path_overview.md)**: Composable error handling with railway-oriented pipelines. Success travels one track, failure travels another. Operations like `map`, `via`, and `recover` work identically across all effect types.

- **[Focus DSL / Optics](../optics/focus_dsl.md)**: Reading and changing immutable data. A lens, a prism or a traversal holds the way to a part of a value, so a change deep inside a record needs no hand-written copy at each level.

Effect Handlers open a third dimension. Each of the three answers a question of its own:

| Capability | The question it answers |
|---|---|
| Effect Path API | How does a computation succeed or fail? |
| Focus DSL and optics | How is nested data read and changed? |
| Effect Handlers | Which operations does the domain have, and what does each one do when it runs? |

~~~admonish note title="A Complementary Capability"
Effect Paths and Optics remain the primary entry points for most Higher-Kinded-J users. Effect Handlers are for teams that need multi-interpretation workflows: services where the same business logic must run in production, test, dry-run, and audit modes without code duplication. If your service has a single execution mode and straightforward testing needs, you may not need effect handlers at all.
~~~

All three capabilities share the same building blocks: records, sealed interfaces, and composition. They also work together: an effect handler program can use optics to navigate nested data structures and effect paths to propagate errors at the boundary.

---

## The Idea: Programs as Data Structures

If you have used sealed interfaces and records, you already know the foundation.

An *effect algebra* is a sealed interface where each permitted record represents an operation. This is standard Data Oriented Programming:

<!-- verify -->
```java
@EffectAlgebra
public sealed interface PaymentGatewayOp<A>
    permits PaymentGatewayOp.Authorise,
            PaymentGatewayOp.Charge,
            PaymentGatewayOp.Refund {

  record Authorise<A>(Money amount, PaymentMethod method,
      Function<AuthorisationToken, A> k) implements PaymentGatewayOp<A> { /* ... */ }

  record Charge<A>(Money amount, PaymentMethod method,
      Function<ChargeResult, A> k) implements PaymentGatewayOp<A> { /* ... */ }

  record Refund<A>(TransactionId txId, Money amount,
      Function<RefundResult, A> k) implements PaymentGatewayOp<A> { /* ... */ }
}
```

Each record carries its parameters (the data the operation needs) and a *continuation function* `k` that transforms the result. When you chain these operations together using `flatMap`, you build a tree:

<pre class="hkj-ascii-diagram" role="img" aria-label="A program as a tree of three nested FlatMapped nodes, for a payment that goes through. Each holds a Suspend with one operation, and a function that takes its answer and builds the rest. The operations are CheckTransaction, whose answer is the risk, then GetBalance, whose answer is the balance, then Charge, whose answer is the result. The last function gives Pure of the result.">
FlatMapped
├─ Suspend: CheckTransaction
└─ risk ->
   FlatMapped
   ├─ Suspend: GetBalance
   └─ balance ->
      FlatMapped
      ├─ Suspend: Charge
      └─ result -> Pure(result)
</pre>

In words: a `Suspend` holds one operation, and `Pure` a finished result. A `FlatMapped` joins an operation to the function that builds the rest from its answer. These are the first three calls of `processPayment`, for a payment that goes through. After a high risk or a low balance, that function builds a different rest, with no `Charge` in it. Until an answer arrives, only the first call can be seen.

This tree is the program. It is an ordinary Java data structure. No side effect has occurred. The tree records *what* the program intends to do, not *how* to do it.

Because the program is data, you can:

- **Inspect it** before execution: count its operations, identify error recovery points, estimate cost. A count is a lower bound, as [Program Analysis](effect_handlers.md#program-analysis) explains
- **Transform it** by composing interpreters: wrap every operation with audit logging, add retry logic
- **Interpret it** in different modes: production (real services), testing (pure values), quoting (fee estimation), auditing (record every step)

Just as optics represent *data access* as composable values, effect handlers represent *domain operations* as composable data.

---

## The DOP Connection: Where Modern Java Is Heading

Java's evolution toward Data Oriented Programming provides exactly the building blocks that effect handlers need:

| Java Feature | DOP Usage | Effect Handler Usage |
|---|---|---|
| **Records** | Immutable data carriers | Operation definitions with parameters |
| **Sealed interfaces** | Exhaustive type hierarchies | Closed sets of operations (effect algebras) |
| **Pattern matching** | Deconstructing data | Interpreting operations in handlers |

These are standard Java patterns, applied to domain workflows. A `switch` expression over a sealed interface is how you write an interpreter:

<!-- verify -->
```java
// This is just pattern matching, standard Java DOP
public <A> Kind<IOKind.Witness, A> apply(PaymentGatewayOp<A> op) {
    return switch (op) {
        case PaymentGatewayOp.Authorise<A> auth -> handleAuthorise(auth);
        case PaymentGatewayOp.Charge<A> charge -> handleCharge(charge);
        case PaymentGatewayOp.Refund<A> refund -> handleRefund(refund);
    };
}
```

If you add a new operation to the sealed interface, every interpreter must handle it or the code will not compile. This is the same exhaustiveness guarantee that `switch` expressions provide for any sealed type.

Higher-Kinded-J's `@EffectAlgebra` annotation processor generates the boilerplate (the Kind marker, Functor instance, smart constructors, and interpreter skeleton) so you can focus on defining operations and writing interpreters.

---

## Terminology Bridge: FP Concepts in Java Terms

Effect handler documentation uses terms from functional programming that may be unfamiliar. Each maps directly to a Java concept you already know.

| FP Term | Java Equivalent | One-Liner |
|---|---|---|
| **Effect algebra** | Sealed interface + records | A closed set of operations |
| **Continuation (CPS)** | `Function` parameter on each record | Like `thenApply` on `CompletableFuture` |
| **`mapK`** | Optional method on each record | Like `Stream.map` but for an instruction |
| **Natural transformation** | An interpreter | Converts DSL instructions to real actions |
| **`EitherF`** | Union type for composing algebras | Like `Either` but for type constructors |
| **Free monad** | The program tree | A data structure of sequenced instructions |
| **`foldMap`** | Tree-walking interpreter runner | Like `Stream.reduce` for programs |

### Effect Algebra

A sealed interface annotated with `@EffectAlgebra` where each permitted record represents a domain operation. The sealed modifier guarantees that the set of operations is closed: the compiler knows every possible instruction. This is the same pattern that Effect Path uses for error types.

### Continuation-Passing Style (CPS)

Each operation record includes a `Function` parameter (conventionally named `k`) that transforms the operation's natural result type to the generic type parameter `A`. If `Charge` naturally produces a `ChargeResult`, the continuation `Function<ChargeResult, A>` lets callers transform that result inline. This is the same idea as `CompletableFuture.thenApply`: chain a transformation onto a value that does not exist yet.

### `mapK`

An optional method on each record that maps a function over the operation's result, as `Stream.map` does over a collection. The generated Functor maps a continuation without it, so you write `mapK` only for a record that holds `A` in another type, such as `List<A>`.

### Natural Transformation (Interpreter)

A function that converts each instruction in your DSL into an action in a target monad. A production interpreter converts `Charge` into an `IO` action that calls Stripe. A test interpreter converts `Charge` into an `Id` value with a canned result. The abstract skeleton is generated by `@EffectAlgebra`; you fill in the handler methods.

### `EitherF`

A union type lifted to the type constructor level. When your program uses multiple effect algebras (payments, fraud, ledger, notifications), `EitherF` composes them into a single type via right-nesting. The `@ComposeEffects` annotation generates this composition automatically.

### Free Monad

The data structure (`Free<F, A>`) that represents a program as a tree of instructions. Three node types: `Pure` (return a value), `Suspend` (an instruction to execute), and `FlatMapped` (sequence two programs). Because the program is data, it can be inspected, transformed, and interpreted in different ways.

### `foldMap`

The method that interprets a Free monad program. It traverses the instruction tree, applies a natural transformation (interpreter) to each `Suspend` node, and combines results using the target monad's `flatMap`. A deep program runs into a monad such as `Id`, `Writer` or `IO` without overflowing the stack. This is how you "run" the program: `program.foldMap(interpreter, monad)`. With a lazy target such as `IO`, it gives an `IO` that has not run yet, and you run that in turn.

~~~admonish tip title="Glossary"
For quick-reference definitions, see the [Effect Handlers glossary entries](../glossary/effect-paths.md).
~~~

---

## Where Effect Handlers Shine (and Where They Don't)

### When to Use Effect Handlers

| Scenario | Why Handlers Help |
|---|---|
| Services with multiple external dependencies | Each dependency becomes an effect algebra; interpreters handle them uniformly |
| Multiple execution modes (production, test, audit, dry-run) | Same program, different interpreters |
| Audit and replay requirements | Program tree can be logged, serialised, and replayed |
| Mock-free testing | `Id` monad interpreters return pure values; no mocking framework needed |
| Compile-time exhaustiveness | Sealed interfaces guarantee every operation is handled |

### When Not to Use Effect Handlers

| Scenario | Why Simpler Approaches Suffice |
|---|---|
| Simple CRUD services | Spring DI works well; the overhead of effect algebras is not justified |
| Performance-critical hot paths | Free monad allocates intermediate objects; measure before committing |
| Single-interpretation services | If you only run in production mode, the abstraction adds complexity without benefit |
| Teams new to the pattern | Introduce gradually; start with Effect Paths and Optics first |

### How It Fits Spring

The *functional core / imperative shell* pattern applies directly:

```mermaid
flowchart TD
    accTitle: One Free program inside a Spring controller that picks its interpreters
    accDescr: A Spring controller, the imperative shell, holds a Free program, the functional core, which is business logic with no side effects. The controller runs the program with interpreters it picks. In production they are IO interpreters that call the real services. For a quote they are Id interpreters that only work out the fee and charge nothing. Outside the controller, a test runs the same program with Id interpreters that give fixed values.
    subgraph shell["The imperative shell: a controller picks the interpreters"]
        subgraph core["The functional core: a Free program"]
            P["business logic,<br/>with no side effects"]
        end
        P -->|"in production"| IO["IO interpreters:<br/>the real services"]
        P -->|"for a quote"| Q["Id interpreters:<br/>work out the fee only"]
    end
    P -->|"in a test"| T["Id interpreters:<br/>fixed values"]

    classDef domain fill:#a6d189,stroke:#40a02b,color:#232634
    classDef process fill:#8caaee,stroke:#1e66f5,color:#232634
    class P domain
    class IO,Q,T process
```

The Free program is the functional core: pure, testable, inspectable. The Spring controller is the imperative shell that selects the interpreter and executes the result. Optics handle data navigation within the program; Effect Paths handle error propagation at the edges.

| Feature | Spring DI | Effect Handlers |
|---|---|---|
| Program inspection | No | Yes (`ProgramAnalyser`) |
| Exhaustive checking | No | Yes (sealed interfaces) |
| Multiple interpretations | Manual wiring | Built-in (`foldMap`) |
| Compositional decoration | Limited (AOP) | Yes (interpreter wrapping) |
| Mock-free testing | No (needs Mockito) | Yes (`Id` monad) |

---

## What's Next

~~~admonish info title="Hands-On Learning"
Practise building programs, and running one program through different interpreters, in the [Effect Handlers journey](../tutorials/effecthandlers/ch_intro.md) (19 exercises).
~~~

~~~admonish tip title="See Also"
- **[Effect Handler Reference](effect_handlers.md)**: Technical reference for `@EffectAlgebra`, `@ComposeEffects`, Free monad programs, and interpreter patterns
- **[Payment Processing Example](../examples/payment_processing.md)**: Complete worked example with four interpretation modes (production, testing, quote, high-risk decline)
- **[FreePath](path_free.md)**: Fluent Effect Path API wrapper for Free monad programs
~~~

---

**Previous:** [Context vs ConfigContext](context_vs_config.md)
**Next:** [Effect Handler Reference](effect_handlers.md)
