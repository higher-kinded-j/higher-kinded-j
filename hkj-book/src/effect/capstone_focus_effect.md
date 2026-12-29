<!-- description: One change to a stored order in Java, written by hand and then with an Effect Path and a Focus path: find, navigate, check and rebuild, with a typed error for each way it can fail. -->

# Worked Example: Effects Meet Optics

<!-- source: John W. Tukey, Exploratory Data Analysis (1977), the preface; wording checked in books that quote it -->
> *"The greatest value of a picture is when it forces us to notice what we never expected to see."*
>
> — John Tukey, *Exploratory Data Analysis*

The picture here is one method, drawn twice. Side by side, the two versions show what the first one hides: the single line of business logic.

~~~admonish info title="What You'll Learn"
- Combine an Effect Path and a Focus path in one method
- Compare it line for line with the version written by hand
- Choose `focus()` inside a chain, or `toEitherPath()` to start one
- Write a change back through a path, without rebuilding the records by hand
~~~

~~~admonish example title="See Example Code"
**The code on this page is [SetQuantityBook.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/book/effect/focus/SetQuantityBook.java) and its [FocusEffectBookTest.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/example/book/effect/focus/FocusEffectBookTest.java)** - the page includes them directly, so they are compiled and tested with the library.
~~~

## The Scenario

A customer rings to change how many of one item their order holds. The order service keeps orders as nested immutable records, the same ones the Optics chapter uses. An `Order` holds a `Customer` and a list of `LineItem`s, and a `LineItem` holds a SKU, a quantity and a price.

**The task:** given an order's id, an item's SKU and a new quantity, return the order with that line's quantity changed. The method must:

1. Find the order (there may be none with that id)
2. Find the line for the item (the order may not hold one)
3. Check the new quantity
4. Return the changed order, or a typed error that says what went wrong

The errors are a sealed type of their own:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/focus/EditError.java:edit_error}}
```

## The Imperative Approach

Here is the method in plain Java. It works, and the one line of business logic, "set this line's quantity", is hard to find in it:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/focus/SetQuantityBook.java:by_hand}}
```

Four concerns share one block: searching, checking for absence, validating, and building every record again to change one number. Add a field to `Order` and step 4 must change, though it has nothing to do with quantities.

## The HKJ Approach

The same method, with an Effect Path for what can go wrong and Focus paths for where the data is:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/focus/SetQuantityBook.java:with_paths}}
```

Each line has one job. `find` gives the order or `NoSuchOrder`. `lineFor(sku)` is a Focus path to the line, and `toEitherPath` turns "no such line" into `NoSuchLine`. `checkQuantity` refuses a quantity of less than one. `setAll` writes the new quantity through a path, and every other field of the order is carried over untouched.

Here it is for a good change, and for each way it can fail:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/focus/SetQuantityBook.java:outcomes}}
```

A test runs both versions on those four cases and holds that they agree, outcome for outcome. It also holds that the change touches one line and leaves the rest of the order as it was.

~~~admonish note title="Why two paths to the same line?"
`lineFor(sku)` ends in `headOption()`, which makes it an `AffinePath`: zero or one line, and so a path that can say "not there". `quantityOfLine(sku)` is a `TraversalPath`, which writes to every line it matches. The read wants the first, to report an absent line; the write wants the second.

As a rule of thumb: use optics for *where* the data lives, and an effect for *whether* the step can go on.
~~~

## What Happened

<pre class="hkj-railway-diagram" role="img" aria-label="The four steps of setQuantity. On the success track: find, the line, the check, then setAll, ending in an Order. Each of the first three can move to the failure track: NoSuchOrder, NoSuchLine, BadQuantity.">
<span class="hkj-rail-ok"><b>Right</b> find ══ line ══ check ══ setAll ═▶</span>
<span class="hkj-rail-err">         ╲       ╲        ╲</span>
<span class="hkj-rail-err"><b>Left</b>  ────────────────────────────▶</span>
<span class="hkj-rail-err">  NoSuchOrder NoSuchLine BadQuantity</span>
</pre>

| Step | Operator | What happens |
|------|----------|--------------|
| `find(orders, id)` | the entry | `Right(order)`, or `Left(NoSuchOrder)` |
| `lineFor(sku).toEitherPath(order, ...)` | optics into an effect | the line, or `Left(NoSuchLine)` when the order holds none |
| `.via(line -> checkQuantity(quantity))` | a step that may refuse | the quantity, or `Left(BadQuantity)` |
| `.map(valid -> quantityOfLine(sku).setAll(valid, order))` | a change on the success track | the order, built again by the path |

The first failure ends the chain, so an order that is missing is reported before a quantity that is wrong.

## The Two Directions

This example uses one of the two directions [Effects with Optics](focus_integration.md) describes, and a companion method uses the other.

**Optics → Effects.** `setQuantity` holds the order by the time it needs the line, so it starts from the path: `lineFor(sku).toEitherPath(order, error)`.

**Effects → Optics.** A method that only reads never needs to hold the order. It stays inside the effect and reaches in with `focus()`:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/focus/SetQuantityBook.java:current}}
```

## Key Takeaways

~~~admonish info title="Key Takeaways"
* **Effects and optics solve different problems.** An effect handles what might go wrong. An optic says where the data is. Used together, each line of a method does one of the two.
* **An absent focus needs an answer.** Where a path may find nothing, `toEitherPath` and `focus` each take the error for that case, so absence cannot be forgotten.
* **A path writes as well as reads.** `setAll` builds the changed order, and a new field on the record changes nothing here.
* **The difference from the version by hand is structural.** That version mixes searching, checking and rebuilding in one block; this one gives each its own line.
~~~

~~~admonish tip title="See Also"
- [Effects with Optics](focus_integration.md): `focus()` on each Path, and the way in from a Focus path
- [The Railway](effect_path_overview.md): the railway model and its three moves
- [Focus DSL](../optics/focus_dsl.md): how a Focus path is built
- [Many Edits at Once](../optics/multi_edit.md): several changes to one record, each checked
~~~

---

**Previous:** [Effects with Optics](focus_integration.md)
**Next:** [Advanced Paths](advanced_topics.md)
