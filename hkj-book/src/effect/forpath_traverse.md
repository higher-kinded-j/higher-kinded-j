# ForPath Traverse

A common pattern in effectful programming is having a collection of items where each item needs to be processed through an effect: validating every field in a form, fetching details for every ID in a list, or parsing every line in a file. Without `traverse`, you'd break out of the comprehension, process the collection separately, and thread the result back in. The `traverse()`, `sequence()`, and `flatTraverse()` methods let you do this *inline*, keeping the entire pipeline in one fluent chain.

## Traverse: Apply an Effect to Every Element

`traverse()` takes a collection from the accumulated value, applies an effectful function to each element, and collects the results. The function hands back a `Kind` rather than a `Path`, which is why these snippets reach for `MAYBE.just` and `EITHER.widen` where the rest of the chapter reaches for `Path`. If any element's effect fails, the entire computation short-circuits according to the Path type's semantics.

### MaybePath with Traverse

Here every positive number is scaled by 10. If any element were non-positive, the whole result would be `Nothing`:

<!-- verify -->
```java
var listTraverse = ListTraverse.INSTANCE;

MaybePath<Kind<ListKind.Witness, Integer>> result =
    ForPath.from(Path.just(LIST.widen(List.of(1, 2, 3))))
        .traverse(listTraverse,
            numbers -> numbers,        // the accumulated value is not a tuple yet
            n -> n > 0 ? MAYBE.just(n * 10) : MAYBE.<Integer>nothing())
        .yield((original, transformed) -> transformed);

// Result: Just([10, 20, 30])
// If any element fails the check, the entire result is Nothing.
```

### EitherPath with Traverse

The same all-or-nothing pattern works with `EitherPath`, where failure carries a descriptive error message:

<!-- verify -->
```java
EitherPath<String, Kind<ListKind.Witness, String>> result =
    ForPath.from(Path.<String, Kind<ListKind.Witness, String>>right(
            LIST.widen(List.of("alice", "bob"))))
        .traverse(listTraverse,
            names -> names,
            name -> name.length() > 2
                ? EITHER.<String, String>widen(Either.right(name.toUpperCase()))
                : EITHER.<String, String>widen(Either.left("Name too short: " + name)))
        .yield((original, uppercased) -> uppercased);

// Result: Right(["ALICE", "BOB"])
```

## Sequence: Flip the Nesting

Sometimes you already have a collection of effectful values (e.g., a `List<MaybePath<Integer>>`) and need to "turn it inside-out" into a single effect containing the collection (`MaybePath<List<Integer>>`). `sequence()` does exactly this; it's equivalent to `traverse` with the identity function.

## FlatTraverse: Traverse and Flatten

When the mapping function itself returns a nested collection (e.g., each element produces a list), `flatTraverse()` traverses *and* flattens in one step, avoiding an intermediate nested structure.

<!-- verify -->
```java
// sequence: flip Structure<Effect<A>> to Effect<Structure<A>>
MaybePath<Kind<ListKind.Witness, Integer>> sequenced =
    ForPath.from(Path.just(LIST.widen(
            List.of(MAYBE.just(1), MAYBE.just(2), MAYBE.just(3)))))
        .sequence(listTraverse, maybes -> maybes)
        .yield((original, collected) -> collected);

// flatTraverse: traverse then flatten
MaybePath<Kind<ListKind.Witness, Integer>> flat =
    ForPath.from(Path.just(LIST.widen(List.of(1, 2, 3))))
        .flatTraverse(listTraverse, Instances.monadZero(list()),
            numbers -> numbers,
            n -> MAYBE.just(LIST.widen(List.of(n, n * 10))))
        .yield((original, flattened) -> flattened);

// Result: Just([1, 10, 2, 20, 3, 30])
```

## VResultPath: Return `allSucceed` from a Step {#vresultpath-allsucceed}

A `VResultPath` comprehension has no `traverse`, `sequence` or `flatTraverse`, since those take `Kind` values. To call a path once for each element, return `VResultPath.allSucceed` from a `from` step:

<!-- verify -->
```java
VResultPath<String, List<Integer>> reserved =
    ForPath.from(Path.<String, List<String>>vresultRight(List.of("sku-1", "sku-2")))
        .from(skus -> VResultPath.allSucceed(skus.stream().map(sku -> reserve(sku)).toList()))
        .yield((skus, quantities) -> quantities);
```

It runs the calls at once, and the first `Left` cancels the rest. `allSucceedAccumulating` runs them all and keeps every typed error, though a call that throws fails it and cancels the rest.

~~~admonish example title="See Example Code"
[ForTraverseComprehensionExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/basic/expression/ForTraverseComprehensionExample.java)
~~~

~~~admonish tip title="See Also"
- For the underlying type-class-based traverse within `For` comprehensions, see [Traversing inside a chain](../functional/for_comprehension.md#traversing-inside-a-chain).
- For a detailed introduction to `Traverse`, `Foldable`, and `sequenceA`, see [Foldable & Traverse](../functional/foldable_and_traverse.md).
~~~

---

**Previous:** [ForPath Parallel Composition](forpath_par.md)
**Next:** [Advanced Effects](advanced_effects.md)
