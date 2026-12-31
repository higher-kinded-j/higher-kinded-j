# Many Edits at Once

_Apply several edits as one update, or check a REST `PATCH` and report every bad field at once._

~~~admonish info title="What You'll Learn"
- Combine edits at different paths into one reusable update with `Edits.combine`
- Write a sparse update, where a `null` field means "leave it alone", with no `if` per field
- Check every field of a REST `PATCH` with `Edits.accumulate`, and report all the bad ones together
- Edit fields a record's constructor checks together, so it sees only the final values
- Compare two full values with `Edits.diff`, and get edits that also say what changed
~~~

~~~admonish example title="See Example Code"
**The code on this page is [MultiEditBook.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/book/optics/MultiEditBook.java)**: the page includes it directly, so the build compiles and runs it.
~~~

---

## The problem

A path makes one edit at a time. The everyday case is several edits at once, and the classic one is a REST `PATCH` of an order line that trims the SKU, bumps the quantity and sets a new price. The request body is a `LineItemPatch(sku, qtyDelta, price)`, each component `null` when the client did not send it. By hand that means threading the value through every step, guarding each optional field with an `if`, and, if you validate at all, throwing on the first bad field:

``` java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/optics/MultiEditBook.java:before}}
```

Three pains recur: one `if` per optional field, the value re-threaded by hand at every step, and validation that stops at the first error instead of collecting them all. If you use MapStruct for this, its answer is `@MappingTarget` with `NullValuePropertyMappingStrategy.IGNORE`, and [Coming from MapStruct](../mapping/from_mapstruct.md#from-mapstruct) sets the two side by side.

---

## The solution: two entry points

The `org.higherkindedj.optics.edit` package folds all of that into two operations. Which one you reach for depends only on whether any edit can *fail*:

| Entry point | Reach for it when | Returns |
|---|---|---|
| `Edits.combine(...)` | every edit is always safe (no validation) | one reusable `Update<S>` |
| `Edits.accumulate(...)` | some edits validate their input (a REST `PATCH`) | a patch you apply to get `Validated<NonEmptyList<FieldError>, S>` |

Those are the whole API for a request, with one more form of `accumulate` for [fields a constructor checks together](#fields-a-constructor-checks-together). When you hold two full values and no request, [`Edits.diff`](#from-two-full-values-editsdiff) makes the edits that either entry point takes. The rest of this page is how each one behaves, and how the compiler keeps a validating edit from slipping into `combine` by accident.

---

## Edits that cannot fail: `Edits.combine` {#pure-multi-edit-editscombine}

Each `Edit` factory pairs an optic (a `FocusPath`, a `Setter` or a `Lens`) with a value or function. A generated lens fits every component, including a `@Nullable`, `Optional` or collection one taken whole. `combine` joins them, in order, into one `Update<LineItem>`: a function from line to line that you can name and reuse. The factories are static imports from `org.higherkindedj.optics.edit.Edit`:

<!-- verify -->
```java
import static org.higherkindedj.optics.edit.Edit.*;
```

With them in scope, each `modify` names one edit, and `combine` joins the edits into one update:

``` java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/optics/MultiEditBook.java:combine}}
```

Only pure `Edit`s fit `combine`'s signature; a fallible edit is rejected **at compile time**, so validation failures can never be silently dropped.

---

## Sparse updates: absent means "leave it alone"

The `…IfPresent` factories treat `null` as *absent*: the edit changes nothing, so a sparse request DTO lands one-to-one with no `if` ceremony:

``` java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/optics/MultiEditBook.java:sparse}}
```

Each request field maps to exactly one slot; an absent field simply contributes nothing to the fold:

```mermaid
flowchart TD
    accTitle: A sparse request, field by field
    accDescr: A request with no SKU and a quantity delta of 3. The absent SKU changes nothing and the quantity grows by 3, so the line comes back with its quantity changed and its SKU untouched.
    Req["LineItemPatch<br/>sku: null, qtyDelta: 3"]
    Req --> S["sku absent<br/>no change"]
    Req --> Q["qtyDelta present<br/>quantity += 3"]
    S --> Out["line': quantity changed,<br/>SKU untouched"]
    Q --> Out

    classDef tier fill:#a6d189,stroke:#40a02b,color:#232634
    classDef out fill:#a6d189,stroke:#40a02b,color:#232634
    class Req,S,Q tier
    class Out out
```

~~~admonish warning title="Absent and null are deliberately the same"
A sparse edit cannot *clear* a field: `setIfPresent(path, null)` means "no change requested", not "set to null". This suits non-null domain models. Clearing is asked for by name: where a component is declared `@Nullable`, `Edit.clear` writes `null`. The functions given to `modifyIfPresent`/`parseIfPresent` are never invoked with `null`.
~~~

---

## Validated PATCH: `Edits.accumulate`

`parseIfPresent` parses the incoming value first, and a generated path locates any failure **automatically** from its own label. The parser you hand it has exactly the shape of a [`ValidatedPrism`](validated_prism.md)'s `parse`, so a boundary defined once as a prism passes its `parse` here. This request's SKU and price are both bad:

~~~admonish example title="The two parsers" collapsible=true
``` java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/optics/MultiEditBook.java:parsers}}
```
~~~

``` java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/optics/MultiEditBook.java:accumulate}}
```

`accumulate` checks **every** edit independently and reports **all** the bad fields at once, each named by its path. The errors arrive in edit order on the `NonEmptyList`, as in the [accumulating assembly](../monads/validated_assembly.md), and one patch can hold any number of edits.

~~~admonish tip title="Generated paths label themselves"
A path from a `@GenerateFocus` companion carries its record-component name as a **segment**: `LineItemFocus.sku()` is labelled `"sku"`. Composing paths joins the segments, so `OrderFocus.customer().email().value()` is `"customer.email.value"`, which `segments()` and `pathString()` return. `parseIfPresent` locates failures with them **automatically**, so a generated path needs no `.at(...)`. An explicit `.at(label)` still prepends outward, for a hand-written optic or extra context, as `FieldError.at` does.
~~~

To carry on in an Effect Path, `applyPath(line)` is the `ValidationPath` twin of `apply(line)`, and `toValidated()` exposes the folded `Update` itself for reuse.

~~~admonish tip title="Generate this when the shape is regular"
When the request DTO's fields line up one-to-one with a domain record, the common REST PATCH case, you need not hand-write the fold at all. `@GenerateMapping` on an [`UpdateSpec<Domain, Wire>`](../mapping/beans_patch.md#sparse-patch-write-back-updatespec) generates this `Edits.accumulate` over the present fields, in its [construct-once form](#fields-a-constructor-checks-together). It returns `updateFrom(wire) : Edits.Accumulated<Domain>`, with the same `apply`, `applyPath` and `toValidated`. Reach for the hand-written `Edits` here when the edits are irregular (a `qtyDelta` that *modifies*, coupled fields, a computed target); reach for `UpdateSpec` when each present field maps to one slot.
~~~

---

## How the split stays compile-time safe

`combine` accepts only pure edits; `accumulate` accepts both. That is not a rule you have to remember: it is carried by the type of each edit. `set`, `modify`, and the `…IfPresent` forms produce an `Edit` (cannot fail); `parseIfPresent` produces a `FallibleEdit` (may fail). Passing a `FallibleEdit` to `combine` does not compile, so a validation failure can never be silently dropped.

```mermaid
flowchart TD
    accTitle: How combine and accumulate tell the edits apart
    accDescr: parseIfPresent makes a FallibleEdit, which may fail. set, modify and the IfPresent forms make an Edit, which cannot fail, and every Edit is also a FallibleEdit. Edits.diff makes a Change, which is an Edit too. Edits.combine takes only Edits, so a FallibleEdit there is a compile error; Edits.accumulate takes both.
    FE["FallibleEdit&lt;S&gt;<br/>may fail: carries Validated&lt;NEL&lt;FieldError&gt;, Update&lt;S&gt;&gt;"]
    ED["Edit&lt;S&gt;<br/>cannot fail: carries the Update&lt;S&gt; directly"]
    P["FallibleEdit.Parsed<br/>from parseIfPresent"] --> FE
    I["Edit.Infallible<br/>from set, modify, …IfPresent"] --> ED
    CH["Change<br/>from Edits.diff"] --> ED
    ED --> FE

    C["Edits.combine(Edit…)<br/>only pure edits fit:<br/>a FallibleEdit is a compile error"]
    A["Edits.accumulate(FallibleEdit…)<br/>both fit: a pure edit<br/>is one that always validates"]
    ED --> C
    FE --> A

    classDef tier fill:#a6d189,stroke:#40a02b,color:#232634
    classDef out fill:#a6d189,stroke:#40a02b,color:#232634
    class FE,ED,P,I,CH tier
    class C,A out
```

---

## Semantics: validate everything, then write once

An accumulated patch works in two phases:

1. **Validate**: each edit's incoming value is checked independently. Validation never sees a source, so every check runs, and one patch applies to many sources.
2. **Apply**: only if every edit validated, the writes run as a single left-to-right fold.

```mermaid
flowchart TD
    accTitle: Validate everything, then write once
    accDescr: In phase 1 each edit is checked on its own, with no source: an absent SKU is a valid no-op, the price is parsed, and a present quantity delta is a valid write. If every edit is valid, phase 2 runs the writes as one left-to-right fold; otherwise the result is Invalid with every bad field located.
    subgraph one["Phase 1: validate each edit independently, no source involved"]
        direction LR
        S1["setIfPresent(SKU, null)<br/>absent, so no change"] --> V1["Valid, a no-op"]
        S2["parseIfPresent(PRICE, raw)<br/>the parser runs"] --> V2["Valid(write)<br/>or Invalid(errors)"]
        S3["modifyIfPresent(QTY, 3)<br/>present → write"] --> V3["Valid(write)"]
    end
    one --> Q{"every edit Valid?"}
    Q -->|"yes"| Ok["Phase 2: one left-to-right<br/>fold: Valid(line'), only<br/>the present fields written"]
    Q -->|"no"| Bad["Invalid(NEL[price: …])<br/>every bad field, located"]

    classDef tier fill:#a6d189,stroke:#40a02b,color:#232634
    classDef decision fill:#e5c890,stroke:#df8e1d,color:#232634
    classDef bad fill:#e78284,stroke:#d20f39,color:#232634
    class S1,S2,S3,V1,V2,V3,Ok tier
    class Q decision
    class Bad bad
```

Application order is observable only when paths overlap: disjoint paths commute; an edit at an overlapping path sees the previous edit's result (a `modify` reads the *current* value at application time). Genuinely coupled fields belong in one atomic edit (see [Coupled Fields](coupled_fields.md) and `Lens.paired`), or, when a record's constructor checks them against each other, [onto a focus](#fields-a-constructor-checks-together).

---

## Fields a constructor checks together {#fields-a-constructor-checks-together}

Each write through a record's path builds a new record, so the constructor sees every value the fold passes through. Take a `PriceBand`, a catalogue price band in pence, whose constructor refuses `floor > ceiling`. It cannot move from `PriceBand(100, 300)` to `PriceBand(500, 1000)` one end at a time: writing the floor first builds `PriceBand(500, 300)`, and the constructor throws before the ceiling is written, although the final band is valid.

`Edits.accumulate(focus, edits...)` takes a `Lens` to a value carrying the fields the edits set, with no check of its own, here `Bounds`. The request `move` asks for a floor of 500 and a ceiling of 1000. The edits write onto that value, and the lens sets it back once, so the constructor sees only the final values:

``` java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/optics/MultiEditBook.java:focus_records}}
```

``` java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/optics/MultiEditBook.java:focus}}
```

```mermaid
flowchart TD
    accTitle: One record per edit, or one record in all
    accDescr: With plain accumulate, setting the floor to 500 on PriceBand(100, 300) builds PriceBand(500, 300), which the constructor refuses. With accumulate onto the Bounds focus, the floor and ceiling are written onto Bounds(100, 300) in turn, giving Bounds(500, 1000), and the lens sets it back once as PriceBand(500, 1000).
    %% declared in reverse: the layout places the last subgraph on the left
    subgraph once["accumulate(bounds, edits…): one PriceBand in all"]
        direction TB
        B1["Bounds(100, 300)"] -->|"floor = 500"| B2["Bounds(500, 300)"] -->|"ceiling = 1000"| B3["Bounds(500, 1000)"] -->|"set once"| B4["PriceBand(500, 1000)"]
    end
    subgraph each["accumulate(edits…): one record per edit"]
        direction TB
        A1["PriceBand(100, 300)"] -->|"floor = 500"| A2["PriceBand(500, 300)<br/>the constructor throws"]
    end

    classDef tier fill:#a6d189,stroke:#40a02b,color:#232634
    classDef bad fill:#e78284,stroke:#d20f39,color:#232634
    class A1,B1,B2,B3,B4 tier
    class A2 bad
```

`@GenerateMapping` on an [`UpdateSpec`](../mapping/beans_patch.md#fields-a-constructor-checks-together) generates exactly this: its `updateFrom` writes onto the components a PATCH can set and constructs the domain record once.

~~~admonish tip title="You can ship now"
You can now update nested records, check what you write, and apply a PATCH that reports every bad field. The [Capstone](capstone.md) that follows puts these pieces together, and [When the constructor refuses](#when-the-constructor-refuses) is the fine print of this page.
~~~

~~~admonish question title="Checkpoint: two edits on one path" id="check-edits-overlap"
What quantity does `Edits.combine(modify(QUANTITY, q -> q + 1), modify(QUANTITY, q -> q * 2))` leave on a line of quantity 3?
~~~

~~~admonish success title="Answer and why" collapsible=true id="check-edits-overlap-answer"
**8.** The writes run left to right, and an edit at an overlapping path sees the previous edit's result: 3 becomes 4, then 8.

Where this lives: [Semantics: validate everything, then write once](#semantics-validate-everything-then-write-once).
~~~

~~~admonish question title="Checkpoint: one bad field" id="check-edits-write-once"
A PATCH sends a blank SKU, a `qtyDelta` of 2 and the price `forty`. With this page's parsers and `Edits.accumulate`, is the line's quantity changed?
~~~

~~~admonish success title="Answer and why" collapsible=true id="check-edits-write-once-answer"
**No.** The result is `Invalid(NonEmptyList[sku: not a SKU, price: not a price])`, and an `Invalid` carries no line. The writes run only when every edit validated, so the good `qtyDelta` is not applied either.

Where this lives: [Semantics: validate everything, then write once](#semantics-validate-everything-then-write-once).
~~~

---

## From two full values: `Edits.diff` {#from-two-full-values-editsdiff}

A sparse request names the fields to write. Some writers have no such request. A form submits a whole line, and a merge re-reads the stored line and works out a new one. Each holds two full values, and still wants what the PATCH has: one update that writes only what changed, and a list of the changes for the history.

`Edits.diff(prior, next, fields...)` compares the two values at each path you list. It returns one `Change` for each field that differs, in the order you listed them. Here `stored` is the line a form loaded, and `submitted` is what it sends back, with a new quantity and price. Meanwhile another writer has renamed the line, so `reRead` carries a new SKU:

``` java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/optics/MultiEditBook.java:diff}}
```

A `Change` is two things at once:

- **It records what changed.** `pathString()`, `before()` and `after()` are the line a history keeps, and `toString()` joins them as `quantity: 1 -> 4`. In a list over several fields the two values read as `Object`, since each change has its own type.
- **It is a pure `Edit`** that sets `after` at its path. A list of changes goes to `Edits.combine` or `Edits.accumulate` as hand-written edits do.

A sparse PATCH gets the same history by comparing the stored line with the patched one. A create has no stored value to compare with. Compare it with a default value, and expect no change for a field the default already holds.

A field you leave out of the list is neither compared nor written, and nothing reports it. Keep the list beside the record, and hold it with a test that replays one value onto another.

A comparison and a sparse request part on a field sent back unchanged. A request that resubmits the SKU still writes it with `setIfPresent`, over the rename. The comparison sees no difference in the SKU and leaves the rename alone.

The writes still go one field at a time. For fields a constructor checks together, compare the unchecked value on each side, `bounds.get(prior)` and `bounds.get(next)`. Pass those changes to [`Edits.accumulate(bounds, …)`](#fields-a-constructor-checks-together), which builds the record once.

[What a comparison promises](#what-a-comparison-promises) has its rules, and says which paths fit.

---

## The fine print {#the-fine-print}

### When the constructor refuses {#when-the-constructor-refuses}

The edits validate exactly as they do in `accumulate`, and their errors are reported alone: the record is constructed only once every edit validated. After that, `apply` treats each kind of exception its own way:

| What happens | What `apply` returns |
|---|---|
| Setting the focus back throws a `RuntimeException`: the constructor refusing the final values | An unlabelled `FieldError` carrying the exception's message, or `not a valid PriceBand` when the message is missing or blank |
| An edit's own function, or reading the focus, throws | Nothing: the exception propagates, since only setting the focus back is guarded |
| Every edit is absent | The source as it is, without setting the focus |

`toValidated()` hands back an `Update` that writes onto the focus and sets it back once. An `Update` has no error channel, so a refusal throws from it.

The edits' errors are located relative to the focus. Where the focus is a nested component rather than the source's own fields, add the component's name to each edit with `.at("band")`, so their errors and the source agree on where they are.

### What a comparison promises {#what-a-comparison-promises}

Three rules hold for the changes [`Edits.diff`](#from-two-full-values-editsdiff) returns. They assume paths over separate parts of the value, or one inside another. A path computed from several parts, such as a total, can compare equal while one of its terms differs, and writing that term then changes the total.

| Rule | What it says |
|---|---|
| Replay | Applied to `prior`, the changes give every listed field its value in `next`. List every field and the result equals `next` |
| Identity | Where every listed field compares equal there are no changes, and nothing is written |
| Locality | Applied to any other value, the changes write the fields that differed and leave everything outside them as that value has it |

The paths you list set the depth. `OrderFocus.customer()` reports a customer that differs as one change, and writes the whole customer. `OrderFocus.customer().email()` reports and writes the email alone.

Each path is a `FocusPath`, which reads one value. The generated path for a collection such as a `List` or a `Set`, for an `Optional` or a `Maybe`, or for a `@Nullable` field reaches inside it, so it does not fit. Nor does the path for any other container the companion steps into, such as an `Either`. To compare such a field whole, wrap its lens from the `Lenses` class and name it, as in `FocusPath.of(OrderLenses.lines(), "lines")`. Add `@GenerateLenses` if the record lacks it. Without the name, the change has no path to report.

Two values are compared with `equals`, so `40.0` and `40.00` are different `BigDecimal` prices. An array has no `equals` of its own, so keep a `List` where a field is compared.

---

~~~admonish info title="Key Takeaways"
* **`Edits.combine` joins edits that cannot fail into one reusable `Update<S>`.** A fallible edit does not compile there.
* **An absent value changes nothing.** The `…IfPresent` forms take a sparse request field by field, with no `if`.
* **`Edits.accumulate` checks every edit and reports every bad field.** The errors arrive located and in edit order, and a patch holds any number of edits.
* **A patch validates first, then writes once.** Validation never sees the source, and the writes run left to right only when every edit passed.
* **Overlapping paths see earlier writes.** Fields that must change together belong in one atomic edit, such as `Lens.paired`.
* **`Edits.accumulate(focus, …)` builds the record once.** A constructor that checks fields against each other sees only the final values, and its refusal is an `Invalid`.
* **`Edits.diff` turns two full values into edits.** Each `Change` writes one field that differs, and records its path and both values.
~~~

~~~admonish info title="Hands-On Learning"
Practise combined edits, sparse patches and the all-errors-at-once validated PATCH in [Tutorial 24: Multi-Edit and Sparse Updates](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/tutorial/optics/Tutorial24_MultiEdit.java) (5 exercises).
~~~

~~~admonish tip title="See Also"
- [Updates That Can Fail](fluent_api.md): one field or one list at a time, through `OpticOps`
- [Semigroup and Monoid](../functional/semigroup_and_monoid.md): the `Update` monoid that powers `combine`
- [Accumulating Assembly](../monads/validated_assembly.md): the same all-errors-at-once model for *constructing* values
- [Coupled Fields](coupled_fields.md): atomic updates of interdependent fields
- [Sparse PATCH (`UpdateSpec`)](../mapping/beans_patch.md#sparse-patch-write-back-updatespec): generate this `Edits.accumulate` fold when the DTO maps one-to-one
~~~

---

**Previous:** [Updates That Can Fail](fluent_api.md)
**Next:** [Capstone: An Order Desk](capstone.md)
