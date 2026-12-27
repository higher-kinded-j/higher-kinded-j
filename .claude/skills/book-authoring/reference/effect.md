# The Effect Chapter

Read `docs/EFFECT-CHAPTER-GUIDE.md` first. It holds the chapter's rules: its three reading lanes,
which chapter owns a topic, what each kind of page carries, and how a claim about behaviour is
proved. This file adds the order to work in and the traps the chapter has met.

## Moving or adding a page

1. **Change `SUMMARY.md` first.** The order there is the reading order. The Ship pages sit directly
   under the chapter, and nesting a page under a group's first page puts it in that group.
2. **Update the lists** on the chapter intro: its routing table and Chapter Contents.
3. **Regenerate the footers** with `python3 .github/scripts/chapter_footers.py effect`, which covers
   `resilience/` too, since `SUMMARY.md` nests it in the chapter. Never edit a Previous or Next
   link by hand. The four transformer-wrapper contexts keep their files in `effect/`, but
   `SUMMARY.md` lists them in the Transformers chapter, so run the tool for `transformers` too.
4. **Folded a page into another?** Add a redirect in `hkj-book/book.toml`. A redirect to a page
   carries the reader's `#fragment` across, so keep the folded headings' ids there, as the ForPath
   page does. Where those ids would clash with the page's own, give the folded headings new ids
   and redirect to the folded section, which sends every old deep link to that section, as
   OptionalPath's does. Where the new page teaches the material under headings of its own, as
   Identity does for IdPath, redirect to the page and add `legacy-anchors.js` entries keyed by
   the new page with each old id. Then search the book, the skills and `hkj-checker` for links to the
   old page: the checker's messages link to this chapter.
5. **Removed a heading?** Add its old `page.html#id` to `hkj-book/theme/legacy-anchors.js`. Take
   the new id from the anchor check's `slug()`, never by hand.

## Adding a Path type, a capability or a conversion

1. Add a new Path to `PATHS` in `BookPathCapabilityTest`, with the page its row links to. Add a new
   capability to `BOXES`, and to `COLUMNS` with the page section its heading links to.
2. Run `./gradlew :hkj-examples:bookVerify --tests '*BookPath*'`. A failure prints the new text.
   Copy the table into `golden/effect-capabilities.md.golden`, and the hierarchy into the mermaid
   fence on `capabilities.md`.
3. Give a deferred Path a row in the "Runs with" table on `capabilities.md`.
4. The conversion test names each conversion that `conversions.md` lacks. Write its row by hand. For
   a conversion from one deferred Path to another, also add a source to `deferredConversions()`.

## Traps the chapter has met

Where a trap names a page, the book states and proves it there. Check that page before repeating
the claim, since the library can change under it.

- **The fluent order of a resilience chain is its nesting order**: `withCircuitBreaker`,
  `withRetry`, `withBulkhead`, `withTimeout`, innermost first. `BookResilienceOrderTest` refuses
  another order. The one exception is the breaker straight after the retry, with the comment the
  Style Guide's Resilience Chains section names.
- **A fork sees registered keys only.** A task that `Par`, `Scope` or a parallel Path operator
  forks sees the caller's bindings of registered `ScopedValue` keys and registered thread-locals,
  and no other plain `ThreadLocal`. With the `hkj-structured-jdk25` module it sees every binding.
  `RequestCrossingTest` runs every operator the table on `context_request.md` lists, so add a row
  to the table and the test together.
- **Every `race` takes the first success.** `IOPath.race`, `VTaskPath.race`, `PathOps.raceIO` and
  `raceVTask` all wait past a failure, so a timer path that throws sets no time limit:
  `withTimeout` does. (`composition.md#racing-computations`)
- **`IOPath`'s parallel operators wait for the paths they cancel.** A path that ignores interrupts
  holds the result back, even under `withTimeout`; `detachOnCancel()` lets the caller go on.
- **On `IOPath`, `VTaskPath` and `VResultPath`, a recovery does not see an interrupt.** `recover`,
  `handleError` and their siblings let a cancelled run reach the caller with the interrupt status
  set. A `CompletableFuturePath`'s `recover` is given the `InterruptedException` like any other
  failure.
- **`Path.maybe` unwraps an `Optional`**, and a `Maybe`; it holds any other value as it is, null
  becoming `Nothing`. (`compiler_errors.md#path-maybe-optional`)
- **A deferred Path that nothing runs does nothing.** A page that shows one dropped on purpose says
  so on the line. The snippet gate runs the HKJ checker, whose `discarded-effect` check refuses a
  Path or `VTask` built as a bare statement, so mark that fence
  `verify:rejects "This IOPath is built but never used"`, with the dropped type in place of
  `IOPath`, and quote the message in visible text. The check reads declared return types, so it
  skips a method that returns a type parameter of its class or interface, such as `Supplier.get()`:
  a fence dropping one stays a plain `verify`. A method's own type parameter, as on `Either.fold`,
  is still checked. (`tooling/compile_checks.md` lists what the check reads.)
- **A `map` that nests an effect draws a warning only from a lambda returning the same kind of
  Path.** Mark that fence `verify:reports "map() here nests the effect"`. The check does not read a
  method reference, nor a lambda returning another kind of Path, so a fence showing either stays a
  plain `verify`. (`compiler_errors.md#map-nests-effect`)
- **No check measures a diagram's width.** Render the page and look: a mermaid diagram over 750px is
  scaled down until its labels are too small to read. Use `TD`, shorten the labels, and in a
  subgraph with no edge to the rest write `direction TB`, or its nodes are laid out sideways. A
  railway is at most 44 columns.
- **`OrderError` is shared with Foundations, and its switches are exhaustive.** A new case fails to
  compile in `EitherBook`, `BifunctorBook` and the Core Types capstone tutorial until each handles
  it, and two Foundations pages include those switches. A case that only this chapter's steps
  report goes in `CheckoutError`, which those switches handle in one arm, and only when a step
  needs it.
- **Draw one run's railway with `RailTrace`**, from `org.higherkindedj.example.book.effect`. It
  follows an `EitherPath` and a `VResultPath`, and sees only the path it is handed: observe the
  path `withTimeout` returns to draw a time limit's `Left`. Start a new trace for a second run.
