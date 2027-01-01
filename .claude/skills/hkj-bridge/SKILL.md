---
name: hkj-bridge
description: "Integrate HKJ effects with optics: .focus() on EitherPath/MaybePath/TryPath/IOPath/ValidationPath, FocusPath.toEitherPath(), AffinePath.toMaybePath(), TraversalPath.toListPath(), ValidatedPrism parse/parsePath smart constructors (parse-don't-validate), Edits.accumulate().applyPath() and Edits.combine() for sparse multi-edits and REST PATCH, validation pipelines combining Focus DSL with Effect Path error handling"
---

# Higher-Kinded-J Bridge: Effects + Optics Integration

You are helping a developer combine HKJ's Effect Path API with the Focus DSL / Optics system. The bridge API lets you cut between two domains: structural navigation (optics) and computational effects (paths).

## When to load supporting files

- If the user wants a **complete before/after example**, load `reference/capstone-example.md`
- For **Effect Path API basics** (choosing paths, operators), suggest `/hkj-guide`
- For **optics annotation setup** (@GenerateFocus, @GenerateLenses), suggest `/hkj-optics`

---

## Two Directions

```
    OPTICS DOMAIN                         EFFECTS DOMAIN
    FocusPath<S, A>     ──toXxxPath()──>  MaybePath<A>
    AffinePath<S, A>    ──toXxxPath()──>  EitherPath<E, A>
    TraversalPath<S, A> ──toXxxPath()──>  ListPath<A>

    MaybePath<A>        <──.focus()────   FocusPath<S, A>
    EitherPath<E, A>    <──.focus()────   AffinePath<S, A>

    ACCUMULATING CROSSINGS (Directions 3 and 4)
    ValidatedPrism<S,A> ──.parse(s)─────> Validated<NEL<FieldError>, A>
    ValidatedPrism<S,A> ──.parsePath(s)─> ValidationPath<NEL<FieldError>, A>
    Edits.accumulate()  ──.applyPath(s)─> ValidationPath<NEL<FieldError>, S>
    Edits.combine()     ───stays here───  Update<S>          (never crosses)
```

---

## Direction 1: Optics -> Effects

Use `toXxxPath()` methods on Focus paths to start an effect pipeline from data navigation.

### FocusPath (always one focus -> each bridge succeeds for a non-null focus; a null focus gives Nothing from toMaybePath and throws from the one-argument toEitherPath/toTryPath)

```java
FocusPath<User, String> namePath = UserFocus.name();

MaybePath<String> name     = namePath.toMaybePath(user);      // Just("Alice")
EitherPath<E, String> name = namePath.toEitherPath(user);     // Right("Alice")
TryPath<String> name       = namePath.toTryPath(user);        // Success("Alice")
IdPath<String> name        = namePath.toIdPath(user);         // Id("Alice")
```

A `FocusPath` built with `FocusPath.of` over a lens to a `@Nullable` field has a focus that may be
null. An Effect Path's value type is non-null, so use a form that says what a null becomes:
`toEitherPath(user, error)` (or its `Supplier` form), `toTryPath(user, exceptionSupplier)`, or
`toMaybePath`. A generated Focus class already widens such a field to an `AffinePath`.

### AffinePath (may not have a value -> may fail)

<!-- verify -->
```java
AffinePath<User, String> emailPath = UserFocus.email();

// MaybePath: absence becomes Nothing (no error needed)
emailPath.toMaybePath(user);                                  // Just("a@b.com") or Nothing

// EitherPath: provide error for absent case
emailPath.toEitherPath(user, new AppError("No email"));          // Right("a@b.com") or Left(error)

// TryPath: provide exception supplier
emailPath.toTryPath(user, () -> new MissingEmailException()); // Success or Failure
```

### TraversalPath (zero or more values)

<!-- verify -->
```java
TraversalPath<Company, User> employees = CompanyFocus.employees();

ListPath<User> all    = employees.toListPath(company);    // Non-null values as list
StreamPath<User> stream = employees.toStreamPath(company); // Non-null values, streamed again on each run
MaybePath<User> first = employees.toMaybePath(company);   // First value or Nothing
```

### Bridge Method Summary

| Source Path | Method | Result |
|-------------|--------|--------|
| `FocusPath<S, A>` | `.toMaybePath(S)` | `Just(a)`, or `Nothing` for a null focus |
| `FocusPath<S, A>` | `.toEitherPath(S)` | `Right(a)`; throws for a null focus |
| `FocusPath<S, A>` | `.toEitherPath(S, E)` | `Right(a)`, or `Left(e)` for a null focus |
| `FocusPath<S, A>` | `.toEitherPath(S, Supplier)` | As above, error built only for a null focus |
| `FocusPath<S, A>` | `.toTryPath(S)` | `Success(a)`; throws for a null focus |
| `FocusPath<S, A>` | `.toTryPath(S, Supplier)` | `Success(a)`, or `Failure` for a null focus |
| `FocusPath<S, A>` | `.toIdPath(S)` | `Id(a)`; throws for a null focus |
| `AffinePath<S, A>` | `.toMaybePath(S)` | `Just(a)` or `Nothing` |
| `AffinePath<S, A>` | `.toEitherPath(S, E)` | `Right(a)` or `Left(e)` |
| `AffinePath<S, A>` | `.toEitherPath(S, Supplier)` | `Right(a)` or `Left(e)`, error built only when absent |
| `AffinePath<S, A>` | `.toTryPath(S, Supplier)` | `Success(a)` or `Failure` |
| `AffinePath<S, A>` | `.toOptionalPath(S)` | `Optional.of(a)` or empty |
| `TraversalPath<S, A>` | `.toListPath(S)` | Non-null values as list |
| `TraversalPath<S, A>` | `.toStreamPath(S)` | The non-null values, streamed again on each run |
| `TraversalPath<S, A>` | `.toMaybePath(S)` | First value, or `Nothing` if none or null |

---

## Direction 2: Effects -> Optics

Use `.focus()` on effect paths to navigate into the contained value's structure.

### Basic focus() with FocusPath

<!-- verify -->
```java
EitherPath<AppError, User> userResult = fetchUser(userId);
FocusPath<User, String> namePath = UserFocus.name();

// Navigate into the user's name
EitherPath<AppError, String> nameResult = userResult.focus(namePath);
// Left(error) stays Left(error), Right(user) becomes Right(user.name())
```

### focus() with AffinePath (may fail)

```java
AffinePath<User, String> emailPath = UserFocus.email();

// EitherPath: provide error for absent case
EitherPath<AppError, String> email =
    userResult.focus(emailPath, new AppError("Email not configured"));

// MaybePath: absence just becomes Nothing
MaybePath<String> email = userMaybe.focus(emailPath);

// TryPath: provide exception supplier
TryPath<String> email =
    userTry.focus(emailPath, () -> new MissingEmailException());
```

### Effect-Specific Behaviour Table

| Effect Path | FocusPath (always present) | AffinePath (may be absent) |
|------------|--------------------------|--------------------------|
| `EitherPath<E, S>` | `.focus(fp)` -> `EitherPath<E, A>` | `.focus(ap, error)` -> `EitherPath<E, A>` |
| `MaybePath<S>` | `.focus(fp)` -> `MaybePath<A>` | `.focus(ap)` -> `MaybePath<A>` |
| `TryPath<S>` | `.focus(fp)` -> `TryPath<A>` | `.focus(ap, exSupplier)` -> `TryPath<A>` |
| `IOPath<S>` | `.focus(fp)` -> `IOPath<A>` | `.focus(ap, exSupplier)` -> `IOPath<A>` |
| `ValidationPath<E, S>` | `.focus(fp)` -> `ValidationPath<E, A>` | `.focus(ap, error)` -> `ValidationPath<E, A>` |

A null focus reads as absent in the AffinePath column, and in the FocusPath column for `MaybePath`.
The other FocusPath rows take only a non-null focus, so give a focus that may be null to the
AffinePath column as `fp.nullable()`, with that row's error or exception supplier.

---

## Direction 3: ValidatedPrism, the Smart-Constructor Bridge

`org.higherkindedj.optics.validated.ValidatedPrism<S, A>` is the parse-don't-validate optic: `S` is the
raw/wire shape, `A` is the parsed domain type. It crosses **both ways**, and both crossings land in the
accumulating world:

- `parse(S)` -> `Validated<NonEmptyList<FieldError>, A>`: optics -> accumulating effect
- `parsePath(S)` -> `ValidationPath<NonEmptyList<FieldError>, A>`: optics -> Path world, straight into a pipeline
- `build(A)` -> `S`: **total**, cannot fail (a parsed value can always be rendered back)

<!-- verify -->
```java
ValidatedPrism<String, EmailAddress> emailPrism = ValidatedPrism.of(
    raw -> raw.contains("@")
        ? Validated.validNel(new EmailAddress(raw))
        : Validated.invalidNel(FieldError.of("must contain @")),
    EmailAddress::value);                                  // the total build side

Validated<NonEmptyList<FieldError>, EmailAddress> v = emailPrism.parse(rawEmail);
ValidationPath<NonEmptyList<FieldError>, EmailAddress> p = emailPrism.parsePath(rawEmail);
String wire = emailPrism.build(email);                     // total
```

### Member Summary

| Member | Result | Notes |
|--------|--------|-------|
| `ValidatedPrism.of(parse, build)` | `ValidatedPrism<S, A>` | `parse: S -> Validated<NEL<FieldError>, A>`, `build: A -> S` |
| `ValidatedPrism.fromIso(Iso<S, A>)` | `ValidatedPrism<S, A>` | An `Iso` never fails; lifts for free |
| `ValidatedPrism.fromPrism(Prism<S, A>, FieldError)` | `ValidatedPrism<S, A>` | Supply the reason a non-match reports |
| `ValidatedPrism.canonical(message, parse, render)` | `ValidatedPrism<S, A>` | Wrap a throwing parser; render defines the canon, spellings it cannot reproduce reject (section law guarded per value; injective render stays your obligation) |
| `StandardCodecs.uuid()` / `localDate()` / `enumByName(Class)` / ... | `ValidatedPrism<String, X>` | Stock lawful codecs for the standard families; see `/hkj-mapping` |
| `.parse(S)` | `Validated<NEL<FieldError>, A>` | Accumulates every reason |
| `.parsePath(S)` | `ValidationPath<NEL<FieldError>, A>` | The bridge into the effects world |
| `.build(A)` | `S` | Total |
| `.parseAll(List<? extends @Nullable S>)` | `Validated<NEL<FieldError>, List<A>>` | Failures accumulate, located by index; a `null` element is one |
| `.parseValues(Map<? extends @Nullable K, ? extends @Nullable S>)` | `Validated<NEL<FieldError>, Map<K, A>>` | Failures located by key; a `null` key or value is one |
| `.buildAll(List<? extends A>)` | `List<S>` | Total |
| `.toPrism()` / `.toAffine()` | `Prism<S, A>` / `Affine<S, A>` | Drop back to plain optics (reasons discarded) |

### Composition (and the one deliberate hole)

| Compose with | Method | Behaviour |
|--------------|--------|-----------|
| `ValidatedPrism<A, B>` | `.andThen(other)` | **Short-circuits**: the second parse never sees a failed first |
| `Iso<A, B>` | `.andThen(iso)` | Free: an `Iso` cannot fail |
| `Prism<A, B>` | `.andThen(prism, FieldError reason)` | Non-match reports `reason` |
| `Lens<A, B>` | **not provided** | Deliberate: a `Lens` has no total `B -> S` build, so the result could not honour `build` |

That hole is a design constraint, not an omission. If you want to combine *sibling* fields (rather than
narrow deeper), do not reach for prism composition; assemble them with `Validated.fields()`, which is
the accumulating construct:

<!-- verify -->
```java
Validated<NonEmptyList<FieldError>, Customer> customer =
    Validated.fields()
        .field("name",  namePrism.parse(dto.name()))
        .field("email", emailPrism.parse(dto.email()))
        .apply(Customer::new);       // both failures reported, not just the first
```

Laws: `ValidatedPrismLaws.assertValidatedPrismLaws(prism, matching, nonMatching)` in hkj-test.

---

## Direction 4: Edits for Sparse Multi-Edit Across the Boundary

`org.higherkindedj.optics.edit.Edits` applies a *set* of edits to one immutable value, where each edit
may be absent (a `null` incoming field is a no-op, not an overwrite). It is the REST-PATCH building block,
and its two terminals are the bridge:

| Terminal | Returns | Domain |
|----------|---------|--------|
| `Edits.combine(Edit<S>...)` | `Update<S>` (a named `S -> S`) | **Stays in optics**: pure, infallible, composable |
| `Edits.accumulate(FallibleEdit<S>...).apply(S)` | `Validated<NEL<FieldError>, S>` | Crosses into the accumulating effect |
| `Edits.accumulate(...).applyPath(S)` | `ValidationPath<NEL<FieldError>, S>` | Crosses into the **Path** world |
| `Edits.accumulate(...).toValidated()` | `Validated<NEL<FieldError>, Update<S>>` | The validated *function*, applied later |
| `Edits.accumulate(Lens<S, A> focus, FallibleEdit<A>...).apply(S)` | `Validated<NEL<FieldError>, S>` | Writes onto the focus, sets it back once; a refused set is an `Invalid` |

**That split is the bridge.** `combine` is the answer when nothing can fail; `accumulate` is the answer
when a leaf parses, because parsing can fail and failures must accumulate. `Edit<S> extends
FallibleEdit<S>`, so infallible leaves mix freely into `accumulate(...)`. The fold is homogeneous, so
unlike the assembly builders there is **no arity ceiling**.

Each write through a record's path constructs a new record, so a constructor that checks fields
against each other (`lo <= hi`) sees every intermediate value, and moving both ends of a range throws
halfway. Give `accumulate` a focus first: a `Lens` (a `FocusPath`'s `toLens()` will do) from the
record to a second record carrying those fields with no check of its own. The leaves still take that
record's paths (`EndsFocus.lo()`), the edits write onto it, and the lens sets it back once; a
`RuntimeException` from that set becomes an unlabelled `FieldError` carrying its message.
`UpdateSpec`'s `updateFrom` is generated this way.

### The Leaf Factories: Read This Twice

The leaf factories take a **`FocusPath<S, A>`, a `Setter<S, A>` or a `Lens<S, A>`.** The idiomatic
source is a generated `@GenerateFocus` path (`OrderFocus.email()`): the path carries a **label**, and that
label is what lets a parse failure locate itself in the output without a manual `.at(...)`. A generated
lens (`OrderLenses.tags()`) serves a component whose path is not a `FocusPath`, such as a `@Nullable`,
`Optional` or collection one taken whole.

| Factory | Returns | Behaviour |
|---------|---------|-----------|
| `Edit.set(FocusPath\|Setter\|Lens, A)` | `Edit<S>` | Always writes |
| `Edit.clear(FocusPath\|Lens)` | `Edit<S>` | Writes `null`; the focus must be `@Nullable` |
| `Edit.modify(FocusPath\|Setter\|Lens, Function<A, A>)` | `Edit<S>` | Always transforms |
| `Edit.setIfPresent(FocusPath\|Setter\|Lens, @Nullable A)` | `Edit<S>` | `null` -> no-op |
| `Edit.modifyIfPresent(FocusPath\|Setter\|Lens, @Nullable B, BiFunction<B, A, A>)` | `Edit<S>` | `null` -> no-op |
| `Edit.parseIfPresent(FocusPath\|Setter\|Lens, @Nullable B, Function<B, Validated<NEL<FieldError>, A>>)` | `FallibleEdit<S>` | `null` -> no-op; otherwise parse, and a failure is located |

```java
// PATCH body: every field nullable. Absent means "leave alone".
ValidationPath<NonEmptyList<FieldError>, Order> patched =
    Edits.accumulate(
            Edit.setIfPresent(OrderFocus.notes(), req.notes()),
            Edit.parseIfPresent(OrderFocus.email(), req.email(), emailPrism::parse),
            Edit.parseIfPresent(OrderFocus.postcode(), req.postcode(), postcodePrism::parse))
        .applyPath(order);          // <- lands in the effects world, accumulating

// Shell: fold the Path into a response. Both bad fields are reported, not just the first.
return patched.fold(this::badRequest, repository::save);
```

Pure counterpart (nothing can fail, so it never leaves the optics world):

<!-- verify -->
```java
Update<Order> confirm = Edits.combine(
    Edit.set(OrderFocus.status(), OrderStatus.CONFIRMED),
    Edit.modify(OrderFocus.total(), total -> total.multiply(0.9)));

Order confirmed = confirm.apply(order);     // pure S -> S
```

Only `FocusPath` carries segments, so only the `FocusPath` overloads auto-locate a failure; the `Setter`
and `Lens` overloads produce an unlabelled `FieldError`. Re-label a fallible leaf explicitly with
`FallibleEdit.at(String)`. A bare `Lens` can also carry a label of its own:
`FocusPath.of(lens, "email")`.

---

## When to Use focus() vs via() vs map()

| Operator | Use When | Example |
|----------|----------|---------|
| `.map(fn)` | Transforming the value with a plain function | `.map(User::name)` |
| `.focus(optic)` | Navigating into a nested structure | `.focus(UserFocus.address())` |
| `.via(fn)` | Chaining to another effectful computation | `.via(user -> validateUser(user))` |

**Key difference**: `.map()` works with any function. `.focus()` preserves the optic's type-safety and composes naturally for deep navigation chains. `.via()` chains to another Path.

---

## Practical Patterns

### Pattern 1: Extract and Validate

<!-- verify -->
```java
EitherPath<AppError, String> validatedPostcode =
    fetchUser(userId)                              // EitherPath<AppError, User>
        .focus(UserFocus.address())                // EitherPath<AppError, Address>
        .focus(AddressFocus.postcode())            // EitherPath<AppError, String>
        .via(code -> validatePostcode(code));      // EitherPath<AppError, String>
```

### Pattern 2: Safe Deep Access

<!-- verify -->
```java
MaybePath<String> managerEmail =
    Path.maybe(department)
        .focus(DepartmentFocus.manager())          // AffinePath: manager may not exist
        .focus(EmployeeFocus.email());             // AffinePath: email may be Optional
```

### Pattern 3: Batch Processing with Traversals

<!-- verify -->
```java
ListPath<String> allEmails =
    CompanyFocus.departments()                     // TraversalPath
        .via(DepartmentFocus.employees())          // TraversalPath
        .via(EmployeeFocus.email())                // TraversalPath (Optional unwrapped)
        .toListPath(company);
```

### Pattern 4: Complete Pipeline (Fetch -> Navigate -> Validate -> Save)

<!-- verify -->
```java
EitherPath<AppError, Order> result =
    fetchUser(userId)                              // EitherPath<AppError, User>
        .focus(UserFocus.address())                // navigate to address
        .via(addr -> validateAddress(addr))        // validate
        .via(addr -> geocodeAddress(addr))         // enrich
        .map(geo -> createOrder(geo, items));      // transform
```

---

## ForPath + Focus DSL

Focus paths integrate with ForPath comprehensions via `.focus()`:

<!-- verify -->
```java
EitherPath<AppError, OrderResult> result = ForPath.from(fetchUser(id))
    .focus(UserFocus.address())                    // navigate within comprehension
    .from(t -> validateAddress(t._2()))            // steps take the tuple so far: _2 is the address
    .yield((user, address, validated) -> createOrder(user, validated));
```

---

## Common Mistakes

1. **Using `map` for structural navigation**: `.map(User::address)` works but loses optic composability. Prefer `.focus(UserFocus.address())` to enable further `.focus()` chaining.
2. **Forgetting error parameter for AffinePath**: `eitherPath.focus(affinePath)` won't compile; you need `eitherPath.focus(affinePath, errorValue)` because EitherPath needs an error for the absent case.
3. **Wrong direction**: If you have data and want an effect, use `optic.toXxxPath(source)`. If you have an effect and want to navigate, use `effectPath.focus(optic)`.
4. **Expecting a location from a raw `Lens`**: a `Lens` works with every `Edit` factory, but a failed parse through one has no location until you add `.at("email")`. A generated `@GenerateFocus` path (`OrderFocus.email()`), where there is one, locates it by itself.
5. **Reaching for `Edits.combine()` when a leaf can fail**: `combine` returns `Update<S>` and has no failure channel. The moment one leaf is a `parseIfPresent`, you want `Edits.accumulate(...).applyPath(s)`.
6. **Trying to compose a `ValidatedPrism` with a `Lens`**: not provided, by design (no total `B -> S` build). To combine sibling fields, assemble with `Validated.fields()` instead of composing optics.
