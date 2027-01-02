# Taming JSON with Jackson

_Declare the shapes a `JsonNode` can take, and read and write JSON through generated prisms with no casts._

> *"The art of programming is the art of organising complexity, of mastering multitude and avoiding its bastard chaos."*
>
> – Edsger W. Dijkstra

~~~admonish info title="What You'll Learn"
- Write a spec interface for `JsonNode` whose annotated methods generate a class of static prisms
- Choose `@InstanceOf` for real subtypes, or `@MatchWhen` for a check-and-extract API
- Compose field access and array traversal from the generated prisms in a plain class, not a `default` method
- Predict which type arguments an `@InstanceOf` prism over a generic target may promise
- Declare a generic spec interface, and predict which type parameters each generated method carries
- Share one optic between the specs of several external types
~~~

~~~admonish example title="See Example Code"
[JsonNodeOpticsSpec.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/book/optics/JsonNodeOpticsSpec.java) | [JsonPaths.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/book/optics/JsonPaths.java) | [JsonApiBook.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/book/optics/JsonApiBook.java) | [SpecMixinsBook.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/book/optics/mixins/SpecMixinsBook.java)

The page includes these directly, so the build compiles the code it shows from them. The output comments were produced by running the class.
~~~

---

Dijkstra's words ring especially true when facing JSON: a nested, dynamically-typed structure with optional fields, variable array contents, and no compile-time guarantees. The imperative approach fights that with defensive code, null checks upon null checks, type assertions, deeply nested conditionals.

Spec interfaces take the other path. You declare the *shapes* the data might take, the processor generates type-safe prisms for them, and navigation becomes composition. Here is the destination first, on a real API response:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/optics/JsonApiBook.java:read}}
```

No null checks, no casts, no nested conditionals. And the write direction is the same paths, run backwards:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/optics/JsonApiBook.java:write}}
```

---

## Why `JsonNode` Resists Auto-Detection

Point `@ImportOptics` at `JsonNode` and it has nothing to work with:

1. **No sealed hierarchy.** `ObjectNode`, `ArrayNode` and `StringNode` exist, but `JsonNode` is not sealed, so the processor cannot enumerate the variants.
2. **No copy strategy to detect.** `ObjectNode` and `ArrayNode` are mutable, and `deepCopy()` will isolate an edit, which is what `JsonPaths.field` below does before calling `set`. What is missing is anything declarative: no builder, no withers, no all-args constructor for the processor to rebuild a changed node through.
3. **Predicate-based type checks.** Jackson offers `isObject()` and `isArray()`, which auto-detection has no rule for.

Types like this need you to say what you want. That is a **spec interface**.

---

## The Spec Interface

An interface extending `OpticsSpec<S>`, with one annotated abstract method per optic:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/optics/JsonNodeOpticsSpec.java:spec}}
```

`@InstanceOf` tells the processor to generate a prism that matches when the node is an instance of the given class, rebuilding through identity. From this declaration you get a class of static prisms:

<!-- verify -->
```java
Prism<JsonNode, ObjectNode>  object  = JsonNodeOptics.object();
Prism<JsonNode, ArrayNode>   array   = JsonNodeOptics.array();
Prism<JsonNode, StringNode>  text    = JsonNodeOptics.text();
Prism<JsonNode, NumericNode> numeric = JsonNodeOptics.numeric();
Prism<JsonNode, BooleanNode> bool    = JsonNodeOptics.bool();
```

~~~admonish note title="The generated class name"
An interface whose name ends in `Spec` loses that suffix: `JsonNodeOpticsSpec` generates `JsonNodeOptics`. Any other name gains `Impl` instead, so `JsonOptics` would generate `JsonOpticsImpl`, and an interface called just `Spec` generates `SpecImpl`. Naming the interface `...Spec` is the convention worth following: it keeps the name you actually call short.
~~~

A spec can also inherit optic methods, so several specs share one declaration: see [Sharing Optics Between Specs](#sharing-optics-between-specs).

---

## Building Richer Tools

The generated prisms are primitives. Real JSON work wants field access, array traversal and value extraction, which are compositions of those primitives. Put them in an ordinary utility class:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/optics/JsonPaths.java:field}}
```

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/optics/JsonPaths.java:elements}}
```

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/optics/JsonPaths.java:values}}
```

Each is a prism composed with a hand-written `Affine` or `Traversal`, and the result types tell the story: `field` may miss (an `Affine`), `elements` may hit many (a `Traversal`).

~~~admonish warning title="Composed optics do not belong in the spec interface"
A `default` method on a spec interface looks like the natural home for these, but it is not: the processor cannot read a method body during annotation processing, so there is nothing for the generated class to carry. The processor rejects one at the declaration, naming the two homes composition does have. Keep the spec interface to annotated abstract methods, and build everything else either in a `static` method on the interface or, as here, in a normal class; both call the generated statics.
~~~

---

## A Real Pipeline: API Response Processing

The response this page works on:

```json
{
  "status": "success",
  "data": {
    "users": [
      { "id": 1, "name": "Alice", "email": "alice@example.com", "age": 32 },
      { "id": 2, "name": "Bob",   "email": "bob@example.com",   "age": 28 },
      { "id": 3, "name": "Carol", "email": "carol@example.com", "age": 45 }
    ],
    "page": 1
  }
}
```

Name the paths once, at the top of the class, and the business logic reads as intent:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/optics/JsonApiBook.java:paths}}
```

Those four constants are the whole abstraction. `Traversals.getAll` reads through them, `Traversals.modify` writes through them, and `filtered` narrows them, exactly as shown at the top of this page.

~~~admonish tip title="Why this matters"
The JSON structure is now stated in one place. When the API moves `users` under a `payload` wrapper, you change one composition and every reader and writer follows. Compare the defensive version, where the shape is restated at every access site as a chain of `has()` and `isArray()` checks, and a structural change means finding all of them.
~~~

~~~admonish note title="Composing a Traversal with an Affine"
`traversal.andThen(affine)` composes directly and gives a `Traversal`: an element where the affine finds nothing is left unchanged. [Composition Rules](composition_rules.md#composition-rules-table) has the result for every pair.
~~~

---

## `@InstanceOf` versus `@MatchWhen`

**`@InstanceOf`** is for hierarchies whose variants are real Java subtypes:

<!-- verify -->
```java
@InstanceOf(ObjectNode.class)
Prism<JsonNode, ObjectNode> object();
// generates: node instanceof ObjectNode o ? Optional.of(o) : Optional.empty()
```

**`@MatchWhen`** is for libraries that expose a check-then-extract pair instead of subtypes:

<!-- verify -->
```java
@MatchWhen(predicate = "isObject", getter = "asObject")
Prism<Value, ObjectValue> object();
// generates: value.isObject() ? Optional.of(value.asObject()) : Optional.empty()
```

Both produce a `Prism`, so both compose the same way afterwards. Pick by what the library gives you: a type to test, or a method to ask.

~~~admonish warning title="The focus has to be a variant, not the value it carries"
A prism runs both ways. The generated one builds back with identity (it returns the value it narrowed), so the focus must be a type the source accepts:

<!-- verify:rejects "focuses 'String', which is not a 'Value'" -->
```java
@ImportOptics
interface ValueOpticsSpec extends OpticsSpec<Value> {

    @MatchWhen(predicate = "isString", getter = "asString")
    Prism<Value, String> string();   // rejected: a String is not a Value
}
```

There is nothing the processor could rebuild a `Value` from a bare `String` with. Focus the variant that carries it, such as `StringValue` or `TextNode`, and read the payload with a lens or a further optic. Where the value type really is the point, write that prism by hand with `Prism.of` and a build side that constructs the source, such as `TextNode::valueOf`.
~~~

### Parameterised Targets {#parameterised-targets}

`@InstanceOf` takes a class constant, which is always raw, and the generated test runs after erasure. A parameterised target may therefore only be narrowed to the type arguments the source type *pins down*: the ones a value of that source type must already have had to reach the test at all.

```mermaid
flowchart TD
    accTitle: When a parameterised prism target is allowed
    accDescr: An InstanceOf prism onto Circle of T is accepted when the source S carries the argument Circle is reached under, as Shape of T does when Circle of X implements Shape of X, and javac then checks the test. When S is a Shape that declares nothing, it is rejected: declare Circle of a wildcard, or use MatchWhen.
    T@{ shape: hex, label: "@InstanceOf(Circle.class)<br/>Prism&lt;S, Circle&lt;T&gt;&gt;" } --> Q{"Does S carry the<br/>argument Circle is<br/>reached under?"}
    Q -->|"Shape&lt;T&gt;, and<br/>Circle&lt;X&gt; implements Shape&lt;X&gt;"| P["source instanceof Circle&lt;T&gt;<br/>javac checks it"]
    Q -->|"Shape, which<br/>declares nothing"| E["Rejected: declare<br/>Circle&lt;?&gt;, or use @MatchWhen"]

    classDef decision fill:#e5c890,stroke:#df8e1d,color:#232634
    classDef rw fill:#a6d189,stroke:#40a02b,color:#232634
    classDef tier fill:#a6d189,stroke:#40a02b,color:#232634
    classDef error fill:#e78284,stroke:#d20f39,color:#232634
    class T rw
    class Q decision
    class P tier
    class E error
```

A generic hierarchy pins its own argument, so the prism can promise it. `T` is the spec's own type parameter, and `Circle<X> implements Shape<X>` is what lets the test check it:

<!-- verify -->
```java
sealed interface Shape<X> permits Circle {}
record Circle<X>(X tag) implements Shape<X> {}

@ImportOptics
interface ShapeOpticsSpec<T> extends OpticsSpec<Shape<T>> {

    @InstanceOf(Circle.class)
    Prism<Shape<T>, Circle<T>> circle();
    // generates: source instanceof Circle<T> t ? Optional.of(t) : Optional.empty()
}
```

A base that says nothing about the argument pins nothing. Every instantiation passes the same test, so the same declaration is rejected:

<!-- verify:rejects "which the test cannot narrow to" -->
```java
class Shape {}
class Circle<X> extends Shape {}

@ImportOptics
interface ShapeOpticsSpec<T> extends OpticsSpec<Shape> {

    @InstanceOf(Circle.class)
    Prism<Shape, Circle<T>> circle();   // rejected: nothing checks T
}
```

Widened to the wildcard, which is what the test earns, it is accepted, and the spec needs no type parameter of its own once the prism stops promising one:

<!-- verify -->
```java
@ImportOptics
interface ShapeOpticsSpec extends OpticsSpec<Shape> {

    @InstanceOf(Circle.class)
    Prism<Shape, Circle<?>> circle();
    // generates: source instanceof Circle<?> t ? Optional.of(t) : Optional.empty()
}
```

~~~admonish info title="Where the argument matters"
Widening to `Circle<?>` keeps the prism, at the cost of the argument. Where you need the argument, `@MatchWhen` is the sound alternative: it narrows through a predicate and getter of the source type, so the argument is the source's to honour rather than the test's to invent.
~~~

An inner class of a generic class is narrowed by the same rule, its enclosing class's arguments included. A source that pins nothing of `Outer`'s earns a `Plain` of some `Outer`:

<!-- verify -->
```java
class Node<U> {}

class Outer<X> {

    class Plain extends Node<String> {}
}

@ImportOptics
interface NodeOpticsSpec extends OpticsSpec<Node<String>> {

    @InstanceOf(Outer.Plain.class)
    Prism<Node<String>, Outer<?>.Plain> plain();
    // generates: source instanceof Outer<?>.Plain t ? Optional.of(t) : Optional.empty()
}
```

Where the source pins `Outer`'s argument, through `Node<X>` in the class's own clause or through a source that is an inner class of `Outer` too, the test names it, as in `Outer<String>.Sub`. An inner class whose parameter's bound is one the source leaves free, as in `Inner<Y extends X>`, has no test that can be written, and the processor refuses it, as [a bound the source leaves free](compiler_errors.md#instanceof-unwritable-bound) explains.

A pinned argument must also be within its parameter's bound, since javac refuses the test otherwise. `Gauge<Y extends Number> extends Node<Y>` reached from a `Node<U>` is tested as `Gauge<U>`, so the spec declares `U extends Number` for the prism to be written:

<!-- verify -->
```java
class Node<U> {}

class Gauge<Y extends Number> extends Node<Y> {}

@ImportOptics
interface NodeOpticsSpec<U extends Number> extends OpticsSpec<Node<U>> {

    @InstanceOf(Gauge.class)
    Prism<Node<U>, Gauge<U>> gauge();
    // generates: source instanceof Gauge<U> t ? Optional.of(t) : Optional.empty()
}
```

Left unbounded, `U` makes the processor refuse the prism at the spec method, as it does where the source fixes the argument outside the bound, such as `Gauge` reached from a `Node<String>`. Where one bound will do, the message gives the declaration to write, as [an argument outside its bound](compiler_errors.md#instanceof-out-of-bound) shows.

A class whose declaration and the source write two different types in one place, as `Grid<Y> extends Node<Y[]>` and a `Node<int[]>` do, is refused at the spec method too, since the test would never match. [A test that would never match](compiler_errors.md#instanceof-never-matches) shows the fix.

---

## Layering Domain Optics

The paths above are still shaped like the JSON. One more layer names them in the language of the domain, so the rest of the code never mentions `field("data")` at all:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/optics/UserJson.java:facade}}
```

Now a service reads `UserJson.emails()`, and the wire format is an implementation detail of one class. (`USER_EMAILS`, `USER_AGES` and `PAGE` are package-private, so this facade sits in the same package as them; in your own code make them `public` or put the facade alongside.)

---

## Generic Spec Interfaces

A spec interface can carry type parameters of its own, and the source type can name them:

<!-- verify -->
```java
@ImportOptics
public interface CartonOpticsSpec<U> extends OpticsSpec<Carton<U>> {
    @Wither("withLabel")
    Lens<Carton<U>, String> label();
}
```

generates `public static <U> Lens<Carton<U>, String> label()`. The parameters are the *spec's*, not the source type's, so you name them: `Carton<T>`'s own `T` never appears.

Each method declares the parameters **its own** source and focus types reach, which is what makes the two edges work:

| the spec declares | the method | why |
|---|---|---|
| `<U>`, source `Carton<U>` | `static <U> Lens<Carton<U>, String>` | reached by the source type |
| nothing, source `Carton<String>` | `static Lens<Carton<String>, String>` | a concrete instantiation reaches nothing |
| `<T>`, source `Shape` | `static <T> Prism<Shape, Circle<T>>` | reached by the **focus** alone |
| `<T, UNUSED>`, source `Carton<T>` | `static <T> Lens<Carton<T>, String>` | `UNUSED` is reached by neither |

The third row is worth noting: the source type need not be generic at all. A prism or traversal whose *focus* is parameterised brings the parameter in on its own.

One parameter is carried without being reached directly: one that a kept parameter's bound names, since the bound has to resolve. `interface SubjectOpticsSpec<T, V extends List<T>> extends OpticsSpec<Carton<V>>` focused through `V` generates `static <T, V extends List<T>> Lens<Carton<V>, String> label()`: `T` appears nowhere in the signature's source or focus, and is declared anyway so that `V`'s bound means something.

An optic method cannot declare parameters of its own. The source type is fixed by `OpticsSpec<S>`, so nothing could ever bind them, and the declaration is rejected rather than generating a method no call could resolve:

<!-- verify:rejects "declares its own type parameters" -->
```java
@ImportOptics
interface CartonOpticsSpec extends OpticsSpec<Carton<String>> {

    @Wither("withContent")
    <X> Lens<Carton<String>, X> content();
}
```

---

## Sharing Optics Between Specs {#sharing-optics-between-specs}

External types often have a property in common. Say a carrier's client library has a `Parcel` and a `Pallet`, each with a `reference()` and a builder. Declare that lens once, on a generic interface of your own:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/optics/mixins/Referenced.java:mixin}}
```

Each spec then extends it for its own source type:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/optics/mixins/ParcelOpticsSpec.java:spec}}
```

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/optics/mixins/PalletOpticsSpec.java:spec}}
```

`ParcelOptics` has `grams()` and `reference()`, and `PalletOptics` has `reference()`. Each `reference()` is a lens over that spec's own type:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/optics/mixins/SpecMixinsBook.java:use}}
```

`Referenced` carries no `@ImportOptics`, so nothing is generated for it alone. [Database Records with JOOQ](copy_strategies.md) covers `@ViaBuilder`, and an inherited optic may carry any other strategy or hint annotation too.

The processor reads what a spec inherits like this:

| Where | The processor |
|---|---|
| A spec extends `Base<Parcel>`, where `Base<S>` extends `OpticsSpec<S>` | reads a spec over `Parcel` |
| A spec extends `Identified<Parcel, UUID>`, where `Identified<S, A>` declares a `Lens<S, A>` | gives the optic that focus, so types whose ids differ can share it |
| A spec extends another `@ImportOptics` spec | generates a class for each, the extending one with the optics of both |
| The spec declares an optic it also inherits | uses the spec's own, so redeclare one where a type needs another strategy |
| Two interfaces declare an optic with the same type and the same strategy or hint annotations | generates it once |
| Two interfaces declare it differently, and neither extends the other | refuses the spec. Declare the optic on the spec, or rename one where no one method could return both types |
| An inherited optic is a `default` method | refuses the spec, as it does for a `default` of the spec's own |
| An inherited method returns no optic, or has parameters or type parameters of its own | leaves it alone, or refuses the spec where a strategy or hint annotation is on it |

An optic that suits one source type may not suit the next: `Referenced<Crate>` needs a `Crate` with a builder. The processor reports that at the spec and names the interface, so you see it in your own source even when `Referenced` comes from a dependency. [Its entry in Compiler Errors](compiler_errors.md#importoptics-inherited-optic) shows the message.

---

## The fine print: error reporting

A raw optic answers "is it there?" and nothing more: a missing field and a field of the wrong type both come back as an empty `Optional`. When you need to know *which* it was, the answer is not a special optic but the surrounding machinery:

- **[ValidatedPrism](validated_prism.md)** parses instead of matching, returning `Validated<NonEmptyList<FieldError>, A>` with a located error per failure.
- **[`OpticOps` validation methods](fluent_api.md#part-2-validation-aware-modification)** run a validating function through a traversal, accumulating every failure.
- **[Mapping at the Boundary](../mapping/ch_intro.md)** is the whole-boundary answer: a generated `parse` that reports every bad field at once, each located by path.

Reach for optics to *navigate*, and for one of those to *diagnose*.

---

## Beyond Jackson

The same pattern fits any external type that resists auto-detection: Protocol Buffers (`@MatchWhen` on the generated `hasX`/`getX` oneof accessors, where the field is a message type rather than a scalar), XML DOM (prisms for element types), compiler or parser ASTs, and awkward legacy library types. The next page covers the other half of the story, the copy strategies (`@ViaBuilder`, `@Wither`, `@ViaConstructor`, `@ViaCopyAndSet`) that give you lenses rather than prisms.

---

~~~admonish info title="Key Takeaways"
* **A spec interface declares primitives, nothing more.** One annotated abstract method per optic, and the processor generates a class of statics.
* **`@InstanceOf` for real subtypes, `@MatchWhen` for check-and-extract APIs.** Both yield prisms.
* **Composed helpers belong in a plain class**, or in a `static` method on the spec interface. A `default` method is rejected at the declaration, because its body cannot be carried into the generated class.
* **A `Spec` suffix is stripped from the generated name**, so `JsonNodeOpticsSpec` gives you `JsonNodeOptics`; any other name gains `Impl`.
* **An interface can share an optic between specs.** Declare it once over a type parameter `S`, and each spec extends it for its own source type.
* **Name the paths once.** Structure lives in the composition, so an API change is a one-line edit rather than a search.
~~~

~~~admonish example title="Testing a spec interface's optics"
The generated prisms are ordinary optics, so the law harness applies:

<!-- verify -->
```java
PrismLaws.assertPrismLaws(JsonNodeOptics.object(), anObjectNode, aStringNode);
```

See [Test Assertions](../tooling/test_assertions.md#optic-laws) for the full family.
~~~

~~~admonish tip title="See Also"
- [Optics for External Types](importing_optics.md): `@ImportOptics` and what auto-detection covers
- [Database Records with JOOQ](copy_strategies.md): `@ViaBuilder` and the other copy strategies
- [Validated Prisms](validated_prism.md): parsing rather than matching, with located errors
~~~

~~~admonish tip title="Further Reading"
- **Jackson**: [jackson-databind](https://github.com/FasterXML/jackson-databind): core databinding. Jackson 3.x moved the packages from `com.fasterxml.jackson` to `tools.jackson`, and renamed `TextNode` to `StringNode`
- **Gson**: [github.com/google/gson](https://github.com/google/gson): the same spec-interface pattern fits its `JsonElement` hierarchy
- **Jakarta JSON Processing**: [jakarta.ee](https://jakarta.ee/specifications/jsonp/): the standard API, another `@InstanceOf` candidate
~~~

---

**Previous:** [Optics for External Types](importing_optics.md)
**Next:** [Database Records with JOOQ](copy_strategies.md)
