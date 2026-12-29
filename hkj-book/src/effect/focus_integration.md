<!-- description: Use a Focus path inside an Effect Path with focus(), and start an Effect Path from a Focus path with toEitherPath: a nested field of a result that may have failed, with no unwrapping. -->

# Effects with Optics

_Reaching into the value an effect holds, and starting an effect from a value you hold._

<!-- source: Philip Pullman, The Subtle Knife (1997); Giacomo Paradisi explains the knife to Will; wording checked in two editions -->
> *"'The other edge,' the old man went on, 'is more subtle still. With it you can cut an opening out of this world altogether.'"*
>
> — Philip Pullman, *The Subtle Knife*

The Focus DSL and Effect Paths are two worlds with an opening between them. A Focus path says where a value sits inside a record. An Effect Path says whether there is a value at all, and what went wrong if there is not.

The opening is one call, from either side:

- **From an Effect Path**, `focus()` goes to a part of the value it holds.
- **From a value you hold**, a Focus path's `toXxxPath` methods start an Effect Path.

~~~admonish info title="In this section"
These two pages show how the Effect Path API and the [Optics chapter](../optics/ch_intro.md) meet:

- **This page**: `focus()` on an Effect Path, which is what application code writes on a Path, and the way in from a Focus path.
- **[Worked Example: Effects Meet Optics](capstone_focus_effect.md)**: one change to a stored order, written by hand and then with both.

[Bridging to Effect Paths](../optics/focus_effects.md#bridging-to-effect-paths), in the Optics chapter, is the home of the bridge itself: every `toXxxPath` method, and what a null focus becomes. This page assumes the [Focus DSL](../optics/focus_dsl.md) and the Effect chapter's read-in-order pages.
~~~

~~~admonish info title="What You'll Learn"
- Reach a nested field of a value that an effect holds, with `focus()`
- Say what an absent focus becomes on each Path
- Start an effect from a value you hold and a Focus path
- Choose which of the two to start from
~~~

~~~admonish example title="See Example Code"
**The code on this page is [FocusEffectBook.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/book/effect/focus/FocusEffectBook.java) and its [FocusEffectBookTest.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/example/book/effect/focus/FocusEffectBookTest.java)** - the page includes them directly, so they are compiled and tested with the library.
~~~

The examples use two Focus paths into an order: one to a field that is always there (a `FocusPath`), and one to a line that may not be (an `AffinePath`).

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/focus/FocusEffectBook.java:paths}}
```

## Direction 1: Optics → Effects

When you hold the order and want a chain that can fail, a Focus path's `toXxxPath` methods start one. A path whose focus may be absent asks what absence becomes:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/focus/FocusEffectBook.java:to_effect}}
```

`toMaybePath` takes absence as it is. `toEitherPath` asks for the error that names it. The Optics chapter lists [every bridge method](../optics/focus_effects.md#direction-1-focus-path-to-effect-path) on `FocusPath`, `AffinePath` and `TraversalPath`, and [what a null focus becomes](../optics/focus_effects.md#a-focus-that-may-be-null) on each.

## Direction 2: Effects → Optics

When a call has already returned an effect, `focus()` reaches into the value it holds.

### Basic focus() Usage

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/focus/FocusEffectBook.java:focus}}
```

Nothing is unwrapped. If the search found the order, the result holds its email address. If the search failed, the result holds the same failure, and the path was never used.

### focus() with AffinePath

A path whose focus may be absent needs an answer for that case, and what the answer is depends on the effect. An `EitherPath` takes the error to fail with:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/focus/FocusEffectBook.java:quantity}}
```

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/focus/FocusEffectBook.java:focus_affine}}
```

The two failures stay apart: an order that is not there gives `NoSuchOrder`, and an order with no such line gives `NoSuchLine`.

### Effect-Specific focus() Behaviour

| Effect Type | FocusPath Result | AffinePath (absent) Result |
|-------------|------------------|---------------------------|
| `MaybePath<A>` | `MaybePath<B>` (Just) | `MaybePath<B>` (Nothing) |
| `EitherPath<E, A>` | `EitherPath<E, B>` (Right) | `EitherPath<E, B>` (Left with provided error) |
| `TryPath<A>` | `TryPath<B>` (Success) | `TryPath<B>` (Failure with provided exception) |
| `IOPath<A>` | `IOPath<B>` | `IOPath<B>` (throws on run) |
| `ValidationPath<E, A>` | `ValidationPath<E, B>` (Valid) | `ValidationPath<E, B>` (Invalid with error) |
| `IdPath<A>` | `IdPath<B>` | `MaybePath<B>` (path type changes) |

A focus that may be null needs care in the FocusPath column, as [Direction 2: `EffectPath.focus()`](../optics/focus_effects.md#direction-2-effectpathfocus) shows.

## Practical Patterns

### Nested Service Results {#pattern-2-nested-service-results}

A service call returns an effect, and the value you want is three records down. One `focus` for each level reads as the route to it:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/focus/FocusEffectBook.java:nested}}
```

A Focus path composed ahead of time does the same in one step, as `EMAIL` does at the top of this page. Compose the path when the route is reused, and chain `focus` when each level's type helps the reader.

## When to Use Which

| You have | Use |
|----------|----------|
| A value in your hand, and a chain that can fail to start | `path.toXxxPath(source)` |
| A value inside an effect a call returned, and a field of it to reach | `effectPath.focus(opticPath)` |

## Composing Both Directions

The two fit in one chain. Here a search is an effect, the route to the address is a path, and the check on the address is an effect again:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/focus/FocusEffectBook.java:both}}
```

[Worked Example: Effects Meet Optics](capstone_focus_effect.md) takes this further: it reads through a path, checks, and writes back through a path.

~~~admonish info title="Hands-On Learning"
Practise Focus-Effect bridging in [Tutorial 14: Focus-Effect Bridge](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/tutorial/optics/Tutorial14_FocusEffectBridge.java).
~~~

~~~admonish tip title="See Also"
- [Worked Example: Effects Meet Optics](capstone_focus_effect.md): one change to a stored order, before and after
- [Bridging to Effect Paths](../optics/focus_effects.md#bridging-to-effect-paths): every bridge method, in the Optics chapter
- [Focus DSL](../optics/focus_dsl.md): how a Focus path is built
- [The Railway](effect_path_overview.md): the railway model every Path follows
~~~

---

**Previous:** [Cookbook](patterns.md)
**Next:** [Worked Example: Effects Meet Optics](capstone_focus_effect.md)
