# Glossary of Functional Programming Terms

~~~admonish info title="What This Section Covers"
- Key terminology used throughout Higher-Kinded-J documentation
- Explanations tailored for mid-level Java developers
- Practical examples to reinforce understanding
- Quick reference for concepts you encounter whilst coding
~~~

This glossary provides clear, practical explanations of functional programming and Higher-Kinded-J concepts. Each term includes Java-friendly explanations and examples where helpful.


---

## [Type System & Higher-Kinded Types](glossary/type-system.md)

Variance, higher-kinded type simulation, witnesses, and phantom types.

[Contravariant](glossary/type-system.md#contravariant), [Covariant](glossary/type-system.md#covariant), [Defunctionalisation](glossary/type-system.md#defunctionalisation), [Higher-Kinded Type (HKT)](glossary/type-system.md#higher-kinded-type-hkt), [Invariant](glossary/type-system.md#invariant), [Kind](glossary/type-system.md#kind), [Phantom Type](glossary/type-system.md#phantom-type), [Type Constructor](glossary/type-system.md#type-constructor), [TypeArity](glossary/type-system.md#typearity), [Variance Summary Table](glossary/type-system.md#variance-summary-table), [Witness Type](glossary/type-system.md#witness-type), [WitnessArity](glossary/type-system.md#witnessarity)

## [Type Classes](glossary/type-classes.md)

Functor, Monad, and the rest of the abstraction hierarchy.

[Alternative](glossary/type-classes.md#alternative), [Applicative](glossary/type-classes.md#applicative), [Bifunctor](glossary/type-classes.md#bifunctor), [Coyoneda](glossary/type-classes.md#coyoneda), [Foldable](glossary/type-classes.md#foldable), [Free Applicative](glossary/type-classes.md#free-applicative), [Functor](glossary/type-classes.md#functor), [Instances Facade](glossary/type-classes.md#instances-facade), [Map Fusion](glossary/type-classes.md#map-fusion), [Monad](glossary/type-classes.md#monad), [Monad Transformer](glossary/type-classes.md#monad-transformer), [MonadError](glossary/type-classes.md#monaderror), [MonadReader](glossary/type-classes.md#monadreader), [MonadState](glossary/type-classes.md#monadstate), [MonadWriter](glossary/type-classes.md#monadwriter), [MonadZero](glossary/type-classes.md#monadzero), [Monoid](glossary/type-classes.md#monoid), [Natural Transformation](glossary/type-classes.md#natural-transformation), [Profunctor](glossary/type-classes.md#profunctor), [Selective](glossary/type-classes.md#selective), [Semigroup](glossary/type-classes.md#semigroup), [Traverse](glossary/type-classes.md#traverse), [Update](glossary/type-classes.md#update)

## [Data & Core Effect Types](glossary/data-effects.md)

Core data structures and the effect types built on them.

[Choice](glossary/data-effects.md#choice), [Cons](glossary/data-effects.md#cons), [Const](glossary/data-effects.md#const), [Either](glossary/data-effects.md#either), [EitherOrBoth](glossary/data-effects.md#eitherorboth), [IO](glossary/data-effects.md#io), [Maybe](glossary/data-effects.md#maybe), [NonEmptyList](glossary/data-effects.md#nonemptylist), [Reader](glossary/data-effects.md#reader), [Snoc](glossary/data-effects.md#snoc), [State](glossary/data-effects.md#state), [TimeSource](glossary/data-effects.md#timesource), [Try](glossary/data-effects.md#try), [Tuple](glossary/data-effects.md#tuple), [Unit](glossary/data-effects.md#unit), [Validated](glossary/data-effects.md#validated), [VStream](glossary/data-effects.md#vstream), [VTask](glossary/data-effects.md#vtask), [Writer](glossary/data-effects.md#writer)

## [Effect Paths & Effect Handlers](glossary/effect-paths.md)

The Effect Path API and the Free-monad effect-handler machinery.

[BoundSet](glossary/effect-paths.md#boundset), [CompletableFuturePath](glossary/effect-paths.md#completablefuturepath), [@ComposeEffects](glossary/effect-paths.md#composeeffects), [Continuation-Passing Style (CPS)](glossary/effect-paths.md#continuation-passing-style-cps), [Effect](glossary/effect-paths.md#effect), [Effect Algebra](glossary/effect-paths.md#effect-algebra), [Effect Path](glossary/effect-paths.md#effect-path), [Effect-Optics Bridge](glossary/effect-paths.md#effect-optics-bridge), [@EffectAlgebra](glossary/effect-paths.md#effectalgebra), [EitherF](glossary/effect-paths.md#eitherf), [EitherOrBothPath](glossary/effect-paths.md#eitherorbothpath), [EitherPath](glossary/effect-paths.md#eitherpath), [foldMap](glossary/effect-paths.md#foldmap), [Free Monad](glossary/effect-paths.md#free-monad), [FreeApPath](glossary/effect-paths.md#freeappath), [FreePath](glossary/effect-paths.md#freepath), [GenericPath](glossary/effect-paths.md#genericpath)

[IdPath](glossary/effect-paths.md#idpath), [Inject](glossary/effect-paths.md#inject), [Interpreter (Effect Handler)](glossary/effect-paths.md#interpreter-effect-handler), [IOPath](glossary/effect-paths.md#iopath), [LazyPath](glossary/effect-paths.md#lazypath), [Leg](glossary/effect-paths.md#leg), [ListPath](glossary/effect-paths.md#listpath), [mapK](glossary/effect-paths.md#mapk), [MaybePath](glossary/effect-paths.md#maybepath), [NonDetPath](glossary/effect-paths.md#nondetpath), [OptionalPath](glossary/effect-paths.md#optionalpath), [Path](glossary/effect-paths.md#path), [ProgramAnalyser](glossary/effect-paths.md#programanalyser), [Railway-Oriented Programming](glossary/effect-paths.md#railway-oriented-programming), [ReaderPath](glossary/effect-paths.md#readerpath), [recover](glossary/effect-paths.md#recover), [StreamPath](glossary/effect-paths.md#streampath), [TrampolinePath](glossary/effect-paths.md#trampolinepath), [TryPath](glossary/effect-paths.md#trypath), [ValidationPath](glossary/effect-paths.md#validationpath), [via](glossary/effect-paths.md#via), [VResultPath](glossary/effect-paths.md#vresultpath), [VStreamPath](glossary/effect-paths.md#vstreampath), [VTaskPath](glossary/effect-paths.md#vtaskpath), [WithStatePath](glossary/effect-paths.md#withstatepath), [WriterPath](glossary/effect-paths.md#writerpath)

## [Optics, Validation & Mapping](glossary/optics.md)

Lenses, prisms, traversals, the Focus DSL, and record mapping.

**Optics:** [Affine](glossary/optics.md#affine), [andThen](glossary/optics.md#andthen), [At](glossary/optics.md#at), [Each](glossary/optics.md#each), [Focus DSL](glossary/optics.md#focus-dsl), [Focus path type](glossary/optics.md#focus-path-type), [FocusPath](glossary/optics.md#focuspath), [Fold](glossary/optics.md#fold), [Getter](glossary/optics.md#getter), [Iso (Isomorphism)](glossary/optics.md#iso-isomorphism), [Ixed](glossary/optics.md#ixed), [Lens](glossary/optics.md#lens), [modifyF](glossary/optics.md#modifyf), [Navigator](glossary/optics.md#navigator), [Path widening](glossary/optics.md#path-widening), [Prism](glossary/optics.md#prism), [Setter](glossary/optics.md#setter), [Traversal](glossary/optics.md#traversal)

**Validation and mapping:** [Edits](glossary/optics.md#edits), [ErrorEnvelope](glossary/optics.md#errorenvelope), [FieldError](glossary/optics.md#fielderror), [@GenerateAssembly](glossary/optics.md#generateassembly), [@GenerateErrorEnvelope](glossary/optics.md#generateerrorenvelope), [@GenerateMapping](glossary/optics.md#generatemapping), [@GenerateMerge](glossary/optics.md#generatemerge), [MappingLaws](glossary/optics.md#mappinglaws), [MappingSpec](glossary/optics.md#mappingspec), [Parse, Don't Validate](glossary/optics.md#parse-dont-validate), [StandardCodecs](glossary/optics.md#standardcodecs), [UpdateSpec](glossary/optics.md#updatespec), [Validated Assembly](glossary/optics.md#validated-assembly), [ValidatedPrism](glossary/optics.md#validatedprism)

## [Concurrency & Resilience](glossary/concurrency.md)

Virtual-thread concurrency, structured scopes, and resilience.

[Bracket Pattern](glossary/concurrency.md#bracket-pattern), [Bulkhead](glossary/concurrency.md#bulkhead), [Circuit Breaker](glossary/concurrency.md#circuit-breaker), [Memoise (VTask)](glossary/concurrency.md#memoise-vtask), [Promise (VTask)](glossary/concurrency.md#promise-vtask), [Ref (VTask)](glossary/concurrency.md#ref-vtask), [Resilience Combinators](glossary/concurrency.md#resilience-combinators), [Resource (VTask)](glossary/concurrency.md#resource-vtask), [Retry](glossary/concurrency.md#retry), [Saga](glossary/concurrency.md#saga), [Scope](glossary/concurrency.md#scope), [ScopeJoiner](glossary/concurrency.md#scopejoiner), [Structured Concurrency](glossary/concurrency.md#structured-concurrency), [Virtual Thread](glossary/concurrency.md#virtual-thread)

---

**Previous:** [More Functional Thinking](reading.md)
**Next:** [Type System & HKT](glossary/type-system.md)
