# Tree Traversals: Every Node of a Tree

_Reach every node of a tree, whether nested in a record, flat in a table or behind a lookup._

~~~admonish info title="What You'll Learn"
- Choose between `nested`, `rows` and `reachable` from the shape your tree arrives in
- Rewrite every node of a nested record, with `TreeTraversals.nested` or from the leaves up
- List flat rows depth-first, and rewrite a loaded subtree, with `TreeTraversals.rows`
- Walk children found by a lookup with `TreeTraversals.reachable`, safe against a loop and limited in depth
- Predict what each walk does with a cycle, a shared key and a very deep tree
~~~

~~~admonish example title="See Example Code"
**The code on this page is [TreesBook.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/book/optics/trees/TreesBook.java) and its [TreesBookTest.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/example/book/optics/trees/TreesBookTest.java)**: the page includes them, so the build compiles and runs them.
~~~

A tree is a structure whose parts have the type of the whole: a category holds categories. [Traversals](traversals.md) reach every element of a list, and stop there. A hand-written walk of a tree has to settle three things each time: where the children are, what stops a loop, and how deep to go. `TreeTraversals` settles them once, for each of the three shapes a tree reaches a program in.

| The tree arrives as | Use | You get |
|---|---|---|
| A record holding a list of its own type | `nested(children)` | A `Traversal` over every node |
| A flat list of rows, each naming its parent | `rows(key, parentKey)` | A `Traversal` over every row, depth-first |
| A start node and a lookup of children | `reachable(key, children)` | A read-only `Fold` over every node reached |

The examples on this page use these imports:

``` java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/optics/trees/TreesBook.java:imports}}
```

---

## A tree nested in a record

A category that holds its sub-categories is the nested shape:

``` java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/optics/trees/CategoryNode.java:category_node}}
```

`CategoryNodeTraversals.children()` visits the immediate children. `CategoryNodeTraversals.childrenNested()` visits the root and every descendant. The processor builds the lens for `TreeTraversals.nested` itself. Here we use `@GenerateLenses` for the name so we can read or rewrite it across the whole tree:

``` java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/optics/trees/TreesBook.java:nested}}
```

The walk visits a parent before its children, and siblings in list order. A write rebuilds the tree in the same shape, so `nested` changes what nodes hold and never how many there are.

~~~admonish warning title="A function cannot change a node's children through `nested`"
The compiler accepts a function that prunes or adds children, and `nested` replaces that part of its answer with the children it walked:

``` java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/optics/trees/TreesBook.java:discarded}}
```

To change the children of one node, modify through the `children` lens. To change the tree's shape at every level, [rewrite it from the leaves up](#rewriting-bottom-up).
~~~

---

## Rows that name their parent

A table stores the same tree flat: one row for each category, with its parent's code and the list of its ancestors.

``` java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/optics/trees/CategoryRow.java:category_row}}
```

Give `rows` a function for a row's key and one for its parent's key, as an `Optional`. Where your row holds a nullable parent id and not an `Optional`, pass `row -> Optional.ofNullable(row.parentId())`, and read [the fine print](#rows-irregular-input) if the key and the parent key differ in type. The traversal it returns focuses every row of a list, a parent before its children whatever order the list is in, unless the parent keys form a cycle. Reading through it is the depth-first listing:

``` java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/optics/trees/TreesBook.java:rows}}
```

A row starts a tree when it has no parent, or when its parent is not in the list. The second case is a loaded subtree: its top row still names the parent it has in the table. Moving a category means rewriting the ancestors of every row under it, which is one `modify` over the rows you loaded:

``` java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/optics/trees/TreesBook.java:move}}
```

A write puts each row back where it was read, so the list keeps its order and size, and a function that returns null for a row throws a `NullPointerException`. For a plain `modify` the result is therefore what `Traversals.forList()` gives. The depth-first order shows in `getAll`, in the order effects run under `modifyF`, and in order-sensitive tools such as `Traversals.partsOf`. The move is such a `modify`, so `forList()` would return the same rows. `rows` earns its place when the order matters: when a parent must be read, validated or logged before its children.

---

## Children behind a lookup

Sometimes a node does not hold its children and no list holds the whole tree: the children come from a query, a registry or a map. `reachable` takes the lookup and returns a [Fold](folds.md) from a start node over everything the lookup reaches:

``` java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/optics/trees/TreesBook.java:reachable}}
```

Each code here is its own key, so the lookup is all `reachable` needs. Where a node makes a poor key, such as a record whose `equals` compares more than the walk needs, pass a function for its key before the lookup.

It is a `Fold` because a lookup can read a node's children and has nowhere to write them back. Each key is visited once, so a lookup that loops ends that branch instead of the program. An optional last argument limits the depth: the start node is at depth zero, and `reachable` never looks up the children of a node at the limit. A search such as `find` or `exists` stops the walk, and its lookups, at the answer.

The lookup can lead anywhere, not only down: one that returns a type's supertype walks an inheritance chain upwards.

---

## Where a node sits: its depth and ancestors {#indexed-walks}

A plain walk hands your function the node alone. Each factory has an indexed form that hands it the node's `Trail` as well:

| Plain | Indexed | You get |
|---|---|---|
| `nested` | `nestedIndexed` | An `IndexedTraversal` over every node |
| `rows` | `rowsIndexed` | An `IndexedTraversal` over every row |
| `reachable` | `reachableIndexed` | A read-only `IndexedFold` over every node reached |

`trail.depth()` is the number of steps from the root, and `trail.ancestors()` lists the nodes on the way down, root first. The root has depth zero and no ancestors. The depth is all an indented listing needs:

``` java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/optics/trees/TreesBook.java:indented}}
```

An indexed form takes the same arguments as its plain one and visits the same nodes in the same order. The trail is an index like a list's position, so `imodify`, `filterIndex` and `findWithIndex` work as [Indexed Optics](indexed_optics.md) shows. For example, `everyNode.filterIndex(trail -> trail.depth() == 1)` focuses the root's children.

---

## Rewriting from the leaves up {#rewriting-bottom-up}

Sometimes a parent must see its rewritten children, as when a folder's total is worked out from its children's totals. Three functions on `TreeTraversals` rewrite a nested record that way. None of them is an optic.

| You want | Use | Your function gives |
|---|---|---|
| One pass, with a plain function | `transform(children, f, root)` | The new node |
| One pass, with an effect at each node | `transformM(children, f, root, monad)` | An effect holding the new node |
| Rules applied until none fires | `rewrite(children, rule, root)` | The new node, or empty to leave it |

### With an effect

Use `transformM` where the new node needs something that can fail, or comes from a service or a counter. Here each category takes its label from a lookup:

``` java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/optics/trees/TreesBook.java:transform_m}}
```

The effects run children first, and siblings in list order. With `Either` or `Optional`, the first failure ends the walk, and your function is not called again.

### Until no rule fires

Use `rewrite` where one change can make room for another. The rule returns the new node, or `Optional.empty()` to leave the node as it is:

``` java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/optics/trees/TreesBook.java:rewrite}}
```

Dropping the archive leaves `garden` with one sub-category, so the second rule then fires on it. When a rule fires, `rewrite` first rewrites the children of the result. Then it tries the rule on the result again.

~~~admonish warning title="A rule that cycles or grows for ever never returns"
- **Say "leave it" with `Optional.empty()`.** A rule that returns the node it was given throws an `IllegalArgumentException`.
- **Nothing else stops a rule.** One that swaps two names back and forth never returns, and nor does one that always adds a child.
- **Keep the rule pure.** A node that is finished is not offered to it again, even where a later result holds it.
- **Finished nodes stay in memory.** `rewrite` keeps each one until it returns, even one that a later rule drops.
~~~

---

~~~admonish tip title="You can ship now"
You can list or rewrite every node of a nested record, indent a listing by depth, list table rows depth-first and rewrite a loaded subtree, and walk a lookup without fear of a loop. The rest of this page is for when you need the precise contracts.
~~~

---

## The fine print

### What does the function passed to `nested` see, and keep? {#nested-function-contract}

- **The function sees each node as the source holds it.** Its children are the original children, not rewritten ones.
- **To see the rewritten children, use `TreeTraversals.transform(children, f, root)`.** It is a function beside the optics, not an optic: it calls `f` on each node after all its descendants.
- **The function's answer supplies the node's own data.** The rebuilt node's children are always the traversed originals, so children the function adds or removes are replaced. An answer of null throws a `NullPointerException`.
- **The laws hold for functions that leave a node's children alone.** That means a function that neither changes the children nor reads them to decide another component. `nested(children).andThen(lens)` onto another component is lawful for every function.
- **The nodes must form a tree.** `nested` has no guard against children that lead back to an ancestor, and on such input it does not finish. A record whose children list can still change can be added to that list; one that copies the list with `List.copyOf` cannot.
- **No node may be null.** A null child throws a `NullPointerException`, and `List.copyOf` refuses one when the record is built.

### What does `rows` do with a cycle or a shared key? {#rows-irregular-input}

| The list holds | What `rows` does |
|---|---|
| Rows no root reaches, as when parent keys form a cycle | Visits them after the trees, in list order, each followed by its unvisited descendants, so a row can come before its parent |
| A row that names itself as its parent | Visits it once, as the cycle of one that it is |
| Two rows with the same key | Puts the rows naming that key as parent under the first of the two it visits |
| A null row | Throws a `NullPointerException` before any row is focused |
| Keys and parent keys that are never equal | Treats every row as a root, so the walk is in list order |

The last case is the one the compiler can miss. It refuses a `Long` key beside an `Optional<Integer>` parent key from two method references. It accepts them from a lambda whose body is a generic call, such as `Optional.ofNullable(...)`, by widening the key type. Writing the types, as in `TreeTraversals.<String, CategoryRow>rows(...)`, holds a lambda to them too.

Every row is focused exactly once, whatever keys and parent keys the rows hold. `rows` does not report a cycle. Where a cycle is an error, check for it before the walk.

`rows` works the order out from the rows as it reads them. A function that changes a row's key or its parent's therefore changes the order of the next walk, and the traversal laws hold for functions that leave both alone. `rows(key, parentKey).andThen(lens)` onto another component is lawful for every function.

### How is depth counted when two paths reach a node? {#reachable-depth}

`reachable` counts depth along the path it takes, and it walks depth-first. A node with two parents is visited under the first, at that path's depth. If that depth is the limit, its children are not looked up, even where the other path is shorter. On a tree, where each node has one parent, the question does not arise.

`reachable` does not report a key it skipped or a limit it reached, so a walk cut short reads like a complete one.

### What must the lookup return? {#reachable-lookup-contract}

Return an empty result, never null, for a node with no children, and never one that holds a null node: `reachable` throws a `NullPointerException` otherwise, as `nested` does. Do not change a result, or hand the same one to a later lookup, until the fold finishes.

A key function must not give null either, in `rows` or in `reachable`. Both throw a `NullPointerException` that names the function.

### How deep can a tree be? {#tree-depth}

All three walks keep their own stack, so the depth of a tree is bounded by memory and not by the thread's stack. The rewrites differ only where an effect is involved:

| Function | What a deep tree costs |
|---|---|
| `nested`, `rows` | Memory. Their effects combine as `forList()` combines a list of the same length, so an applicative that is safe over a long list is safe here |
| `reachable`, `transform`, `rewrite` | Memory |
| `transformM` | What the monad's `flatMap` costs. The binds nest only as deep as the logarithm of the number of nodes, so `VStream` is safe. `Stream` is not: Java's own `Stream.flatMap` overflows on a long chain of calls |

A nested record's own `equals`, `hashCode` and `toString` still recurse, so comparing or printing a very deep tree can overflow where walking it does not.

### Does my function see a node's depth? {#tree-node-depth}

Yes, through [the indexed form](#indexed-walks) of the walk, which passes a `Trail` beside each node. The plain forms pass the node alone, and build no trail.

| You ask | The answer |
|---|---|
| Which version of the ancestors does it hold? | The nodes as they were before the modify, never ones your function has rewritten |
| What does a trail cost to read? | `depth()` reads a field. `ancestors()` builds its list on each call, so calling it for every node of a deep chain takes time quadratic in the chain's length |
| Where does `rowsIndexed` count from? | Every row a walk starts from has depth zero and no ancestors. A root is one. So is the row where the walk enters a cycle that no root reaches, although its parent is in the list |
| Which path does `reachableIndexed` follow? | The one the walk takes, as [How is depth counted](#reachable-depth) describes |
| When are two trails equal? | Only when they are the same object. To compare two, compare their `depth()` and `ancestors()` |

### Which lists come back? {#tree-lists}

Unmodifiable ones, as from `Traversals.forList()`:

| Factory | The list it builds |
|---|---|
| `nested` | Each rebuilt node's children, unmodifiable |
| `rows` | The rebuilt list of rows, unmodifiable |

---

~~~admonish info title="Key Takeaways"
* **The shape of the tree picks the factory**: `nested` for a record, `rows` for a flat list, `reachable` for a lookup
* **`nested` and `rows` write as well as read**: a write keeps the tree's shape and the list's order
* **`reachable` only reads**: a lookup has nowhere to write children back, so its type is `Fold`
* **The indexed forms add a `Trail`**: each node's depth, and its ancestors from the root down
* **`transform`, `transformM` and `rewrite` go from the leaves up**: a parent sees its rewritten children
* **No depth overflows a walk, and neither `rows` nor `reachable` loops**: `rows` focuses each row once, `reachable` visits each key once, and all three keep their own stack
~~~

~~~admonish tip title="See Also"
- [Traversals](traversals.md): the optic `nested` and `rows` return, and what its laws ask
- [Folds](folds.md): the queries and aggregates a `reachable` fold supports
- [Indexed Optics](indexed_optics.md): what else an `IndexedTraversal` and an `IndexedFold` can do
- [Common Data Structures](common_data_structure_traversals.md): `forList` and the other ready-made traversals
~~~

---

**Previous:** [List Decomposition](list_decomposition.md)
**Next:** [Precision and Filtering](ch3_intro.md)
