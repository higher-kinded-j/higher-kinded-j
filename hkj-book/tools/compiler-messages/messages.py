"""The mapping compiler-message catalogue, as data: one entry per message, each with the
reproducer that provokes it. build_messages.py compiles every reproducer, captures the message
the processor really prints, and renders the page from it."""

FIXTURE_IMPORTS = """import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.higherkindedj.hkt.error.ErrorEnvelope;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.validated.FieldError;
import org.higherkindedj.hkt.validated.Validated;
import org.higherkindedj.optics.Getter;
import org.higherkindedj.optics.annotations.Flatten;
import org.higherkindedj.optics.annotations.GenerateErrorEnvelope;
import org.higherkindedj.optics.annotations.GenerateMapping;
import org.higherkindedj.optics.annotations.GenerateMerge;
import org.higherkindedj.optics.annotations.MapField;
import org.higherkindedj.optics.annotations.MapKey;
import org.higherkindedj.optics.annotations.MappingSpec;
import org.higherkindedj.optics.annotations.OptionalBridge;
import org.higherkindedj.optics.annotations.ReadOnly;
import org.higherkindedj.optics.annotations.Unmapped;
import org.higherkindedj.optics.annotations.UpdateSpec;
import org.higherkindedj.optics.validated.StandardCodecs;
import org.higherkindedj.optics.validated.ValidatedPrism;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.openapitools.jackson.nullable.JsonNullable;
"""

FIXTURE_TYPES = """record EmailAddress(String value) {}

final class EmailCodecs {
  static final ValidatedPrism<String, EmailAddress> EMAIL =
      ValidatedPrism.of(
          raw ->
              raw.contains("@")
                  ? Validated.validNel(new EmailAddress(raw))
                  : Validated.invalidNel(FieldError.of("not an email address")),
          EmailAddress::value);

  static final ValidatedPrism<String, Optional<EmailAddress>> OPTIONAL_EMAIL =
      ValidatedPrism.of(
          raw ->
              raw.isEmpty()
                  ? Validated.validNel(Optional.empty())
                  : EMAIL.parse(raw).map(Optional::of),
          email -> email.map(EmailAddress::value).orElse(""));

  private EmailCodecs() {}
}

final class LabelCodecs {
  static final ValidatedPrism<Map<String, String>, Map<Locale, String>> LABELS =
      ValidatedPrism.of(
          raw -> Validated.validNel(Map.of()),
          labels -> Map.of());

  private LabelCodecs() {}
}
"""

# (group title, group id, [entries]). README.md beside this file describes each entry's fields.
GROUPS = [
    ("Spec members", "spec-members", [
        dict(id="no-wire-counterpart",
             heading="domain field 'X.y' has no wire counterpart named 'y'",
             fragment="has no wire counterpart named",
             meaning="A domain component has no wire component of the same name, and no rename points it at one.",
             fix="Rename one side so the names match, or add a rename to the spec, such as `@MapField(to = \"fullName\") String name();`. Where the component already has a leaf, put the `@MapField` on the leaf instead, as [Renamed and converted](basics.md#renamed-and-converted) shows.",
             rule=("Renames", "basics.md#renames-mapfield"),
             code="""record Author(String name) {}

record AuthorDto(String fullName) {}

@GenerateMapping
interface AuthorMapping extends MappingSpec<Author, AuthorDto> {}"""),
        dict(id="no-usable-source",
             heading="target field 'XDto.y' has no usable source",
             fragment="has no usable source",
             meaning="A wire component's type differs from its domain counterpart's, and nothing converts between them.",
             fix="Add the method the message spells out, or put it in place of the one the message names, a `default ValidatedPrism` that parses the field: a [standard codec](codecs.md#standard-codecs) such as `StandardCodecs.uuid()`, or your own. Where one side is a primitive, the message asks for its wrapper type first. A `List` against a `Set` lands here too, because elements map only when both sides declare the same container. So does a `Page<int[]>` against a spec over `Page<T[]>`, since no type argument is a primitive: declare a spec for that pair. So does a `Page<String>` against `NumberPageMapping<T extends Number>`, whose bound refuses `String`: the message names the bound, and [A bounded spec covers only what its bounds admit](rules.md#generic-spec-bounds) says what to declare. Where the message says nothing in the pair binds a spec's [type parameter](#type-parameter-not-in-the-pair), remove that parameter if the message says to; if not, declare a spec of your own.",
             rule=("Validated leaves", "basics.md#validated-leaves"),
             code="""record Customer(String name, EmailAddress email) {}

record CustomerDto(String name, String email) {}

@GenerateMapping
interface CustomerMapping extends MappingSpec<Customer, CustomerDto> {}"""),
        dict(id="leaf-names-no-component",
             heading="leaf 'x' names no component of Y",
             fragment="names no component of",
             marker="A leaf is a zero-parameter",
             display="leaf '…' names no component of",
             meaning="A leaf declared on the spec is named after nothing the domain has, which is usually a typo.",
             fix="Rename it after the component it parses. The message names that component when the leaf's name is close to it, or is its name with an accessor prefix, `getEmail` for `email`. Make the method `private` or `static` if it is a helper.",
             rule=("How the two `default` families are told apart", "rules.md#how-the-two-default-families-are-told-apart"),
             code="""record Customer(String name, EmailAddress email) {}

record CustomerDto(String name, String email) {}

@GenerateMapping
interface CustomerMapping extends MappingSpec<Customer, CustomerDto> {
  default ValidatedPrism<String, EmailAddress> emial() {
    return EmailCodecs.EMAIL;
  }
}"""),
        dict(id="redeclares-the-mapping",
             heading="abstract method 'x' redeclares the mapping itself",
             fragment="redeclares the mapping itself",
             meaning="The spec declares a mapping method, as a MapStruct mapper would; here the spec declares only vocabulary, and the Impl generates the methods.",
             fix="Delete the method, and call the generated Impl's `build` or `parse`.",
             rule=("Your first mapping", "basics.md#your-first-mapping"),
             code="""record Author(String name) {}

record AuthorDto(String name) {}

@GenerateMapping
interface AuthorMapping extends MappingSpec<Author, AuthorDto> {
  AuthorDto toDto(Author author);
}"""),
        dict(id="collides-with-a-generated-member",
             heading="'build(X)' collides with the 'build' member the generated XImpl emits",
             fragment="collides with the",
             meaning="The spec declares a method the generated Impl also declares, so it would be overridden or break the generated file.",
             fix="Rename the method, or remove it and rely on the generated one. To change how one component maps, declare a leaf named after it.",
             rule=("Validated leaves", "basics.md#validated-leaves"),
             code="""record Author(String name) {}

record AuthorDto(String name) {}

@GenerateMapping
interface AuthorMapping extends MappingSpec<Author, AuthorDto> {
  default AuthorDto build(Author author) {
    return new AuthorDto(author.name());
  }
}"""),
        dict(id="wire-has-more-components",
             heading="'XDto' has more components than 'X'",
             fragment="has more components than",
             meaning="The wire has components nothing on the domain fills, so `build` cannot write them. The message names each one.",
             fix="Remove the extra wire components, add domain components to match, derive them with `default Getter` methods, or spread a nested domain record across them with `@Flatten`.",
             rule=("Derived wire fields", "basics.md#derived-wire-fields"),
             code="""record Author(String name) {}

record AuthorDto(String name, String email) {}

@GenerateMapping
interface AuthorMapping extends MappingSpec<Author, AuthorDto> {}"""),
        dict(id="projection-field-has-no-domain-source",
             heading="projection field 'XDto.y' has no domain source",
             fragment="has no domain source",
             meaning="A wire with fewer components than the domain maps as a projection, and one of its components is named after nothing the domain has.",
             fix="Align the component names, or add a `@MapField` rename, on the component's leaf where it has one.",
             rule=("Renames", "basics.md#renames-mapfield"),
             code="""record Customer(String name, EmailAddress email) {}

record CustomerDto(String nmae) {}

@GenerateMapping
interface CustomerMapping extends MappingSpec<Customer, CustomerDto> {}"""),
        dict(id="rename-names-no-component",
             heading="@MapField(to = \"y\") on 'x' names no component of XDto",
             fragment="names no component of",
             marker="Point 'to' at an existing wire component",
             display="@MapField(to = …) on '…' names no component of",
             meaning="A rename's `to` names nothing the wire has, which is usually a typo.",
             fix="Point `to` at an existing wire component; the message lists them.",
             rule=("Renames", "basics.md#renames-mapfield"),
             code="""record Author(String name) {}

record AuthorDto(String fullName) {}

@GenerateMapping
interface AuthorMapping extends MappingSpec<Author, AuthorDto> {
  @MapField(to = "fulName")
  String name();
}"""),
        dict(id="derived-field-names-no-component",
             heading="derived field method 'x' names no component of XDto",
             fragment="names no component of",
             marker="its name must be the wire component build fills",
             display="derived field method '…' names no component of",
             meaning="A derived field is named after nothing the wire has, which is usually a typo.",
             fix="Rename the method after the wire component it derives, or remove it.",
             rule=("Derived wire fields", "basics.md#derived-wire-fields"),
             code="""record Recipient(String first, String last) {}

record RecipientDto(String first, String last, String displayName) {}

@GenerateMapping
interface RecipientMapping extends MappingSpec<Recipient, RecipientDto> {
  default Getter<Recipient, String> dispalyName() {
    return Getter.of(r -> r.first() + " " + r.last());
  }
}"""),
        dict(id="both-map-to-one-wire-component",
             heading="domain components 'x' and 'y' both map to wire component 'y'",
             fragment="both map to wire component",
             meaning="A rename points at a wire component another domain component already fills by name.",
             fix="Point the rename at a different wire component.",
             rule=("Renames", "basics.md#renames-mapfield"),
             code="""record Applicant(String first, String name) {}

record ApplicantDto(String name, String other) {}

@GenerateMapping
interface ApplicantMapping extends MappingSpec<Applicant, ApplicantDto> {
  @MapField(to = "name")
  String first();
}"""),
        dict(id="rename-already-claimed",
             heading="@MapField(to = \"y\") on 'x' targets a wire component another rename already claims",
             fragment="targets a wire component another rename already claims",
             meaning="Two renames point at one wire component, and each wire component takes exactly one source.",
             fix="Point each rename at a different wire component.",
             rule=("Renames", "basics.md#renames-mapfield"),
             code="""record Recipient(String first, String last) {}

record ShippingLabelDto(String name) {}

@GenerateMapping
interface ShippingLabelMapping extends MappingSpec<Recipient, ShippingLabelDto> {
  @MapField(to = "name")
  String first();

  @MapField(to = "name")
  String last();
}"""),
        dict(id="neither-rename-leaf-bridge",
             heading="abstract method 'x' is neither a rename, a leaf, nor a bridge",
             fragment="is neither a rename, a leaf, nor a bridge",
             meaning="An abstract method on the spec carries nothing that says what it declares, so the generated Impl cannot implement it.",
             fix="Give it a `default` body, make it a `@MapField` rename, or mark it `@OptionalBridge`.",
             rule=("Renames", "basics.md#renames-mapfield"),
             code="""record Recipient(String first, String last) {}

record RecipientDto(String first, String last, String displayName) {}

@GenerateMapping
interface RecipientMapping extends MappingSpec<Recipient, RecipientDto> {
  String displayName();
}"""),
        dict(id="mapfield-neither-marker-nor-leaf",
             heading="@MapField method 'x' is neither a marker nor a leaf",
             fragment="is neither a marker nor a leaf",
             marker="where the component also converts",
             display="@MapField method '…' is neither a marker nor a leaf",
             meaning="A `@MapField` method has a body, and is not the component's leaf, so it is neither shape a rename takes.",
             fix="Make it the component's leaf, a zero-parameter `default` method returning `ValidatedPrism<Wire, Domain>`, or remove the body to leave a rename marker. The message names the change the method's shape needs.",
             rule=("Renamed and converted", "basics.md#renamed-and-converted"),
             code="""record Customer(String name, EmailAddress email) {}

record MailingListCustomerDto(String name, String emailAddress) {}

@GenerateMapping
interface MailingListCustomerMapping extends MappingSpec<Customer, MailingListCustomerDto> {
  @MapField(to = "emailAddress")
  default EmailAddress email(String raw) {
    return new EmailAddress(raw);
  }
}"""),
        dict(id="getter-named-after-domain",
             heading="default method 'x' returns a Getter but is named after a domain component",
             fragment="returns a Getter but is named after a domain component",
             meaning="A derived field carries the name of a domain component, where the processor expects a leaf.",
             fix="Name it after the wire-only component it derives, or return a `ValidatedPrism` to make it a leaf.",
             rule=("How the two `default` families are told apart", "rules.md#how-the-two-default-families-are-told-apart"),
             code="""record Author(String name) {}

record AuthorDto(String name) {}

@GenerateMapping
interface AuthorMapping extends MappingSpec<Author, AuthorDto> {
  default Getter<Author, String> name() {
    return Getter.of(author -> author.name().toUpperCase(Locale.ROOT));
  }
}"""),
        dict(id="projection-with-derived-fields",
             heading="'XDto' combines a projection with derived fields",
             fragment="combines a projection with derived fields",
             meaning="A wire with fewer components than the domain (a projection) also declares a derived field, and the write-back could never keep a value `build` recomputes.",
             fix="Drop the derived field and map the smaller wire as a plain projection, or give the wire every domain component.",
             rule=("Derived fields and the emission tiers", "rules.md#derived-fields-and-the-emission-tiers"),
             code="""record BadgeHolder(String name, String department, int age) {}

record NameTagDto(String name, String label) {}

@GenerateMapping
interface NameTagMapping extends MappingSpec<BadgeHolder, NameTagDto> {
  default Getter<BadgeHolder, String> label() {
    return Getter.of(holder -> holder.name() + " (" + holder.department() + ")");
  }
}"""),
        dict(id="own-type-parameters",
             heading="abstract method 'x' declares type parameters of its own",
             fragment="declares type parameters of its own",
             meaning="An abstract leaf, rename or marker declares its own `<R>`, which the generated Impl has nowhere to declare.",
             fix="Give the method a concrete type. Element types belong on the spec's own type parameters.",
             rule=("The boundaries of a generic spec", "rules.md#generic-boundaries"),
             code="""record Page<T>(List<T> items, int total) {}

record PageView<T>(List<T> entries, int total) {}

@GenerateMapping
interface PageViewMapping<T> extends MappingSpec<Page<T>, PageView<T>> {
  @MapField(to = "entries")
  <R> List<R> items();
}"""),
        dict(id="cannot-be-reached",
             heading="@MapField method 'x' names 'Y', which cannot be reached from 'p'",
             fragment="which cannot be reached from",
             marker="method 'sku' names 'Sku', which cannot be reached from",
             display="method '…' names '…', which cannot be reached from",
             meaning="A rename, leaf or marker names a type the spec's package cannot see, and the Impl is generated in that package.",
             fix="In the spec's package, remove `private` from the type and any class enclosing it. From another package, make the type and the classes enclosing it `public`, or, when none is `private`, declare the spec in the type's package.",
             rule=("Every type a mapping crosses is visible from the spec's package", "rules.md#visible-from-the-spec-package"),
             code="""class Shop {
  private record Sku(String value) {}

  record Item(Sku sku) {}

  record ItemDto(Sku code) {}

  @GenerateMapping
  interface ItemMapping extends MappingSpec<Item, ItemDto> {
    @MapField(to = "code")
    Sku sku();
  }
}"""),
        dict(id="component-cannot-be-reached",
             heading="record component 'x' of 'X' names 'Y', which cannot be reached from 'p'",
             fragment="cannot be reached from",
             marker="record component 'sku' of 'Item' names 'Sku', which cannot be reached from",
             display="record component '…' of '…' names '…', which cannot be reached from",
             meaning="A type the mapping crosses is hidden from the spec's package, where the Impl is generated. The subject names where: a record component or bean property, a type parameter, a builder, or a merge's target or source component. Where the hidden type is the spec itself, its domain or wire, a permitted subtype or a merge target, the message reads `domain type 'Item' cannot be reached from 'p'`.",
             fix="In the spec's package, remove `private` from the type and any class enclosing it. From another package, make the type and the classes enclosing it `public`, or, when none is `private`, declare the spec in the type's package.",
             rule=("Every type a mapping crosses is visible from the spec's package", "rules.md#visible-from-the-spec-package"),
             code="""class Shop {
  private record Sku(String value) {}

  record Item(Sku sku) {}

  record ItemDto(Sku sku) {}

  @GenerateMapping
  interface ItemMapping extends MappingSpec<Item, ItemDto> {}
}"""),
        dict(id="impl-constant-on-a-spec", kind="warning",
             heading="'X.y' holds the generated XImpl in a constant, which can read null",
             fragment="holds the generated",
             meaning="A spec, or a mix-in it extends, keeps its generated Impl in a constant, MapStruct-style. The constant can read `null`, depending on which class a program uses first.",
             fix="Keep the Impl in the calling code: a local, or a `private static final` field on the class that calls it. Annotate a constant you keep on purpose `@SuppressWarnings(\"impl-constant\")`.",
             rule=("A spec never holds its Impl in a constant", "rules.md#impl-constant-on-a-spec"),
             code="""record Warehouse(String code, int bays) {}

record WarehouseDto(String code, int bays) {}

@GenerateMapping
interface WarehouseMapping extends MappingSpec<Warehouse, WarehouseDto> {
  WarehouseMappingImpl MAPPER = WarehouseMappingImpl.INSTANCE;
}"""),
        dict(id="names-a-waiting-specs-impl",
             heading="generated nothing for 'X', which names YImpl: no round wrote it, as Y, the spec it is generated from, cannot be generated before X is",
             fragment="no round wrote it",
             display="generated nothing for '…', which names …Impl: no round wrote it",
             meaning="The spec names another spec's Impl where the processor reads it, such as a default method's return type, and that spec names this one's in turn, directly or through other specs. A spec waits for the round that writes such an Impl, since before then the processor would read it as any type at all, so neither is written. Where the other spec waits for something else that never came, the message says it `waits too`. javac also reports the named Impl as `cannot find symbol`. After an earlier error, or a warning under `-Werror`, the message is not given, since that ended the rounds.",
             fix="Use the spec interface as the type in place of its Impl, as in `default QuayMapping quays() { return QuayMappingImpl.INSTANCE; }`: no spec waits for what a method body names. A `static` or `private` method works too, as the Impl does not inherit it. Where the message says `waits too`, correct what that spec waits for, and both are generated.",
             rule=("Mapping over types other processors generate", "../tooling/manual_setup.md#mapping-over-types-other-processors-generate"),
             code="""record Berth(String code) {}

record BerthDto(String code) {}

@GenerateMapping
interface BerthMapping extends MappingSpec<Berth, BerthDto> {
  default QuayMappingImpl quays() {
    return QuayMappingImpl.INSTANCE;
  }
}

record Quay(String name) {}

record QuayDto(String name) {}

@GenerateMapping
interface QuayMapping extends MappingSpec<Quay, QuayDto> {
  default BerthMappingImpl berths() {
    return BerthMappingImpl.INSTANCE;
  }
}"""),
    ]),
    ("Optional fields", "optional-fields", [
        dict(id="add-optional-bridge",
             heading="... has no usable source ... Add '@OptionalBridge ...' to the spec",
             fragment="Add '@OptionalBridge",
             meaning="A domain `Optional` faces a plain wire component, and the spec has not said that `null` means *absent*.",
             fix="Add the `@OptionalBridge` marker the message spells out. The whole-`Optional` leaf it offers second also compiles, but reports a `null` as a field error instead of reading it as empty.",
             rule=("Optional fields: `@OptionalBridge`", "absence.md#optional-bridge"),
             code="""record Reader(String name, Optional<String> nickname) {}

record ReaderDto(String name, String nickname) {}

@GenerateMapping
interface ReaderMapping extends MappingSpec<Reader, ReaderDto> {}"""),
        dict(id="bridges-to-a-primitive",
             heading="@OptionalBridge on 'x' bridges to the primitive record component 'x'",
             fragment="bridges to the primitive",
             meaning="The bridged wire component is a primitive, which cannot hold the `null` an empty `Optional` becomes.",
             fix="Declare the wire component as the wrapper type, `Integer` for an `int`.",
             rule=("A bridged component must take `null`", "rules.md#bridged-component-nullable"),
             code="""record Reader(String name, Optional<Integer> age) {}

record ReaderDto(String name, int age) {}

@GenerateMapping
interface ReaderMapping extends MappingSpec<Reader, ReaderDto> {
  @OptionalBridge
  Optional<Integer> age();
}"""),
        dict(id="declared-non-null",
             heading="domain field 'X.y' is Optional<T>, bridged to the record component 'XDto.y', which is declared non-null",
             fragment="which is declared non-null",
             meaning="The bridged wire component is declared non-null, by an annotation or by a JSpecify `@NullMarked` scope.",
             fix="Mark it `@Nullable`, since it carries absence. Otherwise drop the `Optional`, or encode absence in a leaf over the whole `Optional`.",
             rule=("A bridged component must take `null`", "rules.md#bridged-component-nullable"),
             code="""record Reader(String name, Optional<String> nickname) {}

record ReaderDto(String name, @NonNull String nickname) {}

@GenerateMapping
interface ReaderMapping extends MappingSpec<Reader, ReaderDto> {
  @OptionalBridge
  Optional<String> nickname();
}"""),
        dict(id="nullable-copied-into-non-null",
             heading="domain field 'X.y' is declared @Nullable, and build copies it to the record component 'XDto.y', which is declared non-null",
             fragment="and build copies it to",
             meaning="A same-typed component is copied as it is, so the `null` the domain may hold would be written into a site declared non-null, by an annotation or by a JSpecify `@NullMarked` scope.",
             fix="Mark the wire component `@Nullable` (on a Lombok bean, its field), or declare the domain component non-null. Where only the record's own accessor is declared `@Nullable`, the message names it, and that accessor is the one to declare non-null.",
             rule=("A `@Nullable` component is not copied into a non-null one", "rules.md#nullable-copy-into-non-null"),
             code="""record Reader(String name, @Nullable String nickname) {}

record ReaderDto(String name, @NonNull String nickname) {}

@GenerateMapping
interface ReaderMapping extends MappingSpec<Reader, ReaderDto> {}"""),
        dict(id="nullable-where-build-throws",
             heading="domain field 'X.y' is declared @Nullable, and build converts it through the leaf 'y()'",
             fragment="and build converts",
             meaning="A leaf, a nested spec or a lifted container throws on the `null` the domain may hold, in the component or in its elements or keys, so `build` would fail when it meets one.",
             fix="Hold the component as an `Optional` the bridge carries, or declare it, or the elements or keys the message names, non-null.",
             rule=("A `@Nullable` component is not handed to what throws on it", "rules.md#nullable-where-build-throws"),
             code="""record Reader(String name, @Nullable EmailAddress email) {}

record ReaderDto(String name, @Nullable String email) {}

@GenerateMapping
interface ReaderMapping extends MappingSpec<Reader, ReaderDto> {
  default ValidatedPrism<String, EmailAddress> email() {
    return EmailCodecs.EMAIL;
  }
}"""),
        dict(id="nullable-handed-to-a-throwing-site",
             heading="domain field 'X.y' is declared @Nullable, and build hands it to the getter-only bean property 'y'",
             fragment="and build hands it to",
             meaning="A getter-only list, a Lombok `@Singular` builder method or a protobuf-java setter throws on the `null` the domain may hold, whatever the wire declares.",
             fix="Declare the component non-null. Or take the fix line's other fix where it has one: `@Singular(ignoreNullCollections = true)`, or an `Optional` over a message field with `hasX()`.",
             rule=("A `@Nullable` component is not handed to what throws on it", "rules.md#nullable-where-build-throws"),
             code="""record Reader(String name, @Nullable List<String> tags) {}

class ReaderBean {
  private String name;
  private final List<String> tags = new ArrayList<>();

  public String getName() { return name; }
  public void setName(String name) { this.name = name; }
  public List<String> getTags() { return tags; }
}

@GenerateMapping
interface ReaderMapping extends MappingSpec<Reader, ReaderBean> {}"""),
        dict(id="nullable-elements-copied-into-non-null",
             heading="domain field 'X.y' declares its elements @Nullable, and build copies them to the record component 'XDto.y'",
             fragment="@Nullable, and build copies them to",
             meaning="A same-typed container is copied as it is, and so is a key a map passes through as it converts its values. So a `null` element or key the domain may hold, or one inside a key, would land where the wire's type rules it out.",
             fix="Mark the wire's element or key type `@Nullable`, or declare the domain's non-null. Where only the record's own accessor declares them `@Nullable`, the message names it, and that accessor is the one to declare them non-null on.",
             rule=("Nullable elements are not copied into ones declared non-null", "rules.md#nullable-elements-into-non-null"),
             code="""record Reader(String name, List<@Nullable String> tags) {}

record ReaderDto(String name, List<@NonNull String> tags) {}

@GenerateMapping
interface ReaderMapping extends MappingSpec<Reader, ReaderDto> {}"""),
        dict(id="nullable-optional-into-build",
             heading="domain field 'X.y' is declared @Nullable, and build maps the value it holds",
             fragment="and build maps the value it holds",
             meaning="An `Optional` already says a value is absent by being empty, and `build` maps the one it is handed, so it would throw on a `null` `Optional`.",
             fix="Declare the `Optional` non-null, and hold an absent value as an empty one.",
             rule=("A `@Nullable` component is not handed to what throws on it", "rules.md#nullable-where-build-throws"),
             code="""record Reader(String name, @Nullable Optional<EmailAddress> email) {}

record ReaderDto(String name, @Nullable String email) {}

@GenerateMapping
interface ReaderMapping extends MappingSpec<Reader, ReaderDto> {
  @OptionalBridge
  default ValidatedPrism<String, EmailAddress> email() {
    return EmailCodecs.EMAIL;
  }
}"""),
        dict(id="nullable-passed-through-a-lifted-map",
             heading="domain field 'X.y' declares its keys @Nullable, and build passes them through as it converts the values through the leaf 'y()'",
             fragment="and build passes them through",
             meaning="A map whose values a leaf or a spec converts is built entry by entry, and that build throws on a `null` key, whatever the wire declares. One whose keys a `@MapKey` leaf converts throws on a `null` value.",
             fix="Declare the keys, or the values, the message names non-null. Where only the record's own accessor declares them `@Nullable`, the message names it, and that accessor is the one to declare them non-null on.",
             rule=("A `@Nullable` component is not handed to what throws on it", "rules.md#nullable-where-build-throws"),
             code="""record Reader(String name, Map<@Nullable String, EmailAddress> emails) {}

record ReaderDto(String name, Map<@Nullable String, String> emails) {}

@GenerateMapping
interface ReaderMapping extends MappingSpec<Reader, ReaderDto> {
  default ValidatedPrism<String, EmailAddress> emails() {
    return EmailCodecs.EMAIL;
  }
}"""),
        dict(id="nullable-argument-into-a-spec",
             heading="domain field 'X.y' declares the type argument T @Nullable, and build passes it to the spec 'YMapping'",
             fragment="declares the type argument",
             meaning="A nested spec's `build` takes the value as the spec declares its domain, so a type argument the domain declares `@Nullable` may not stand where the spec rules a `null` out.",
             fix="Declare the type argument non-null, or let the spec's own types take the `null`, where the fix line says.",
             rule=("A nullable type argument does not cross a nested spec that rules it out", "rules.md#nullable-argument-across-a-spec"),
             code="""record Slot<T extends @Nullable Object>(T value) {}

record SlotView(String value) {}

@GenerateMapping
interface SlotViewMapping extends MappingSpec<Slot<@NonNull String>, SlotView> {}

record Reader(String name, Slot<@Nullable String> email) {}

record ReaderDto(String name, SlotView email) {}

@GenerateMapping
interface ReaderMapping extends MappingSpec<Reader, ReaderDto> {}"""),
        dict(id="nullable-argument-built-by-a-spec",
             heading="the spec 'YMapping' builds YDto<T> with the type argument T @Nullable from 'X.y', and build copies it to the record component 'XDto.y'",
             fragment="with the type argument",
             meaning="A nested spec builds its wire as it declares it, its type variables standing for the domain's arguments, so a `@Nullable` one lands where the wire's site rules a `null` out.",
             fix="Mark the wire's type argument `@Nullable`, or declare the domain's non-null.",
             rule=("A nullable type argument does not cross a nested spec that rules it out", "rules.md#nullable-argument-across-a-spec"),
             code="""record Box<T extends @Nullable Object>(T value) {}

record BoxDto<T extends @Nullable Object>(T value) {}

@GenerateMapping
interface BoxMapping<T extends @Nullable Object> extends MappingSpec<Box<T>, BoxDto<T>> {}

record Reader(String name, Box<@Nullable String> email) {}

record ReaderDto(String name, BoxDto<@NonNull String> email) {}

@GenerateMapping
interface ReaderMapping extends MappingSpec<Reader, ReaderDto> {}"""),
        dict(id="bridged-leaf-over-whole-optional",
             heading="@OptionalBridge leaf 'x' is declared over the whole Optional",
             fragment="is declared over the whole Optional",
             meaning="A bridged leaf converts the element the bridge found, but this one is declared over the `Optional` itself.",
             fix="Declare the leaf over the element types, or drop `@OptionalBridge` to keep a leaf over the whole `Optional`.",
             rule=("Optional fields: `@OptionalBridge`", "absence.md#optional-bridge"),
             code="""record Reader(String name, Optional<EmailAddress> email) {}

record ReaderDto(String name, String email) {}

@GenerateMapping
interface ReaderMapping extends MappingSpec<Reader, ReaderDto> {
  @OptionalBridge
  default ValidatedPrism<String, Optional<EmailAddress>> email() {
    return EmailCodecs.OPTIONAL_EMAIL;
  }
}"""),
        dict(id="redundant-on-a-bean-wire", kind="note",
             heading="@OptionalBridge on 'x' is redundant on a bean wire",
             fragment="is redundant on a bean wire",
             meaning="A bean wire bridges a domain `Optional` without the marker, so the annotation changes nothing.",
             fix="Remove it. A marker that a record-wire sibling also needs belongs on a shared mix-in, where it draws no note.",
             rule=("Optional fields: `@OptionalBridge`", "absence.md#optional-bridge"),
             code="""record Reviewer(String name, Optional<String> nickname) {}

class ReviewerBean {
  private String name;
  private String nickname;

  public String getName() { return name; }
  public void setName(String name) { this.name = name; }
  public String getNickname() { return nickname; }
  public void setNickname(String nickname) { this.nickname = nickname; }
}

@GenerateMapping
interface ReviewerMapping extends MappingSpec<Reviewer, ReviewerBean> {
  @OptionalBridge
  Optional<String> nickname();
}"""),
    ]),
    ("Shared vocabulary", "shared-vocabulary", [
        dict(id="mix-in-is-a-spec",
             heading="mix-in 'X' is itself a mapping spec",
             fragment="is itself a mapping spec",
             meaning="A spec extends another spec as if it were a vocabulary; a spec generates an Impl, a mix-in only shares members.",
             fix="Move the shared renames and leaves onto a plain interface, and extend that instead.",
             rule=("Mix-in shapes the processor refuses", "rules.md#refused-mix-in-shapes"),
             code="""record Author(String name) {}

record AuthorDto(String name) {}

record Publisher(String name) {}

record PublisherDto(String name) {}

@GenerateMapping
interface PublisherMapping extends MappingSpec<Publisher, PublisherDto> {}

@GenerateMapping
interface AuthorMapping extends MappingSpec<Author, AuthorDto>, PublisherMapping {}"""),
        dict(id="extended-raw",
             heading="mix-in 'X' is extended raw by the spec",
             fragment="is extended raw by",
             meaning="A generic mix-in is extended without its type arguments, so every member it contributes arrives erased.",
             fix="Name the type arguments where the mix-in is extended, as `extends Renames<String>`.",
             rule=("A generic mix-in reached raw", "rules.md#a-generic-mix-in-reached-raw"),
             code="""interface Renames<T> {
  @MapField(to = "fullName")
  T name();
}

record Author(String name) {}

record AuthorDto(String fullName) {}

@SuppressWarnings("rawtypes")
@GenerateMapping
interface AuthorMapping extends MappingSpec<Author, AuthorDto>, Renames {}"""),
        dict(id="reached-through-raw",
             heading="mix-in 'X' is reached through 'Y', which the spec extends raw",
             fragment="which the spec extends raw",
             marker="extends raw",
             meaning="A generic mix-in sits behind an interface the spec extends raw, and the erasure reaches every member below it.",
             fix="Name the type arguments on the clause the message names, as `extends Middle<String>`: that is the line to edit, not the mix-in whose members went missing.",
             rule=("A generic mix-in reached raw", "rules.md#a-generic-mix-in-reached-raw"),
             code="""interface Renames<T> {
  @MapField(to = "fullName")
  T name();
}

interface Middle<T> extends Renames<T> {}

record Author(String name) {}

record AuthorDto(String fullName) {}

@SuppressWarnings("rawtypes")
@GenerateMapping
interface AuthorMapping extends MappingSpec<Author, AuthorDto>, Middle {}"""),
        dict(id="conflicting-renames",
             heading="component 'x' has conflicting renames",
             fragment="has conflicting renames",
             meaning="Two mix-ins rename the same component to different wire components, and neither overrides the other.",
             fix="Declare the rename on the spec itself, which overrides both, or align the mix-ins on one target.",
             rule=("Inheriting one member twice", "rules.md#inheriting-one-member-twice"),
             code="""interface BylineNames {
  @MapField(to = "fullName")
  String name();
}

interface DisplayNames {
  @MapField(to = "displayName")
  String name();
}

record Author(String name) {}

record AuthorDto(String fullName, String displayName) {}

@GenerateMapping
interface AuthorMapping
    extends MappingSpec<Author, AuthorDto>, BylineNames, DisplayNames {}"""),
    ]),
    ("Containers", "containers", [
        dict(id="array-constructor",
             heading="field 'x' is an array whose element type T cannot name an array constructor",
             fragment="cannot name an array constructor",
             meaning="Lifting an array builds a new one, and Java cannot create an array of a type variable or a parameterised type.",
             fix="Declare the component as a `List` on both sides, or map the arrays whole with the leaf the message spells out.",
             rule=("What lifts, and what does not", "rules.md#what-lifts"),
             code="""record Tag(String value) {}

record TagDto(String value) {}

@GenerateMapping
interface TagMapping extends MappingSpec<Tag, TagDto> {}

record Board(List<Tag>[] rows) {}

record BoardDto(List<TagDto>[] rows) {}

@GenerateMapping
interface BoardMapping extends MappingSpec<Board, BoardDto> {}"""),
        dict(id="key-leaf-never-runs",
             heading="@MapKey(\"x\") leaf 'xKey()' never runs",
             fragment="never runs",
             meaning="A key leaf sits beside a leaf over the whole `Map`, which is tried first, so the key leaf would never convert anything.",
             fix="Follow the message: drop the whole-map leaf (the values then copy, where their types match, or take the value leaf it offers), or drop the key leaf to keep converting the map whole.",
             rule=("A key leaf beside a whole-map leaf", "rules.md#key-leaf-beside-a-whole-map-leaf"),
             code="""record Banner(Map<Locale, String> labels) {}

record BannerDto(Map<String, String> labels) {}

@GenerateMapping
interface BannerMapping extends MappingSpec<Banner, BannerDto> {
  default ValidatedPrism<Map<String, String>, Map<Locale, String>> labels() {
    return LabelCodecs.LABELS;
  }

  @MapKey("labels")
  default ValidatedPrism<String, Locale> labelKeys() {
    return StandardCodecs.locale();
  }
}"""),
        dict(id="raw-map",
             heading="@MapKey(\"x\") names a raw Map component",
             fragment="names a raw Map component",
             meaning="A key leaf converts the key type, and a raw `Map` declares none.",
             fix="Declare both type arguments on the component, such as `Map<Locale, String>`.",
             rule=("What lifts, and what does not", "rules.md#what-lifts"),
             code="""@SuppressWarnings("rawtypes")
record Banner(Map labels) {}

@SuppressWarnings("rawtypes")
record BannerDto(Map labels) {}

@GenerateMapping
interface BannerMapping extends MappingSpec<Banner, BannerDto> {
  @MapKey("labels")
  default ValidatedPrism<String, Locale> labelKeys() {
    return StandardCodecs.locale();
  }
}"""),
        dict(id="more-than-one-spec",
             heading="field 'x' matches more than one mapping spec",
             fragment="matches more than one mapping spec",
             meaning="Two specs map the same pair, and neither is the more specific. Both are declared for exactly the pair, or both are generic, over one shape or over pairs that overlap. So a component of that pair has no single spec to nest through.",
             fix="Remove the duplicate spec, declare a spec for exactly the pair where both are generic, or add the leaf the message spells out, delegating to the spec you mean.",
             rule=("The most specific spec for a pair is used", "rules.md#generic-spec-precedence"),
             code="""record Merchant(String id, String name) {}

record MerchantDto(String id, String name) {}

@GenerateMapping
interface MerchantMapping extends MappingSpec<Merchant, MerchantDto> {}

@GenerateMapping
interface LegacyMerchantMapping extends MappingSpec<Merchant, MerchantDto> {}

record Storefront(String url, Merchant merchant) {}

record StorefrontDto(String url, MerchantDto merchant) {}

@GenerateMapping
interface StorefrontMapping extends MappingSpec<Storefront, StorefrontDto> {}"""),
        dict(id="subtype-has-no-spec",
             heading="permitted subtype 'X' of 'Y' has no mapping spec",
             fragment="has no mapping spec",
             meaning="A sealed pair has a domain subtype that no spec maps, so the generated switch would miss a case.",
             fix="Declare a spec for the subtype pair, in this module or in a dependency compiled with `hkj-processor`. Where the message names a spec that maps the pair but cannot take part, change that spec instead, since a second one would make the pair ambiguous. The exceptions are a dependency's spec, over which your own takes precedence, and a spec with [a type parameter its pair never names](#type-parameter-not-in-the-pair) that takes its prism through `of(...)`. Declare your own for either.",
             rule=("Sealed hierarchies", "structure.md#sealed-hierarchies"),
             code="""sealed interface Payment permits Card, Bank {}

record Card(String pan) implements Payment {}

record Bank(String iban) implements Payment {}

sealed interface PaymentDto permits CardDto, BankDto {}

record CardDto(String pan) implements PaymentDto {}

record BankDto(String iban) implements PaymentDto {}

@GenerateMapping
interface CardMapping extends MappingSpec<Card, CardDto> {}

@GenerateMapping
interface PaymentMapping extends MappingSpec<Payment, PaymentDto> {}"""),
        dict(id="subtype-never-produced",
             heading="permitted subtype 'X' of 'Y' is never produced",
             fragment="is never produced",
             meaning="A sealed wire has a subtype that no spec maps a domain subtype to, so `parse` would have nowhere to send it.",
             fix="Add a domain subtype and a spec mapping it to the wire subtype, or remove the wire subtype from the sealed interface.",
             rule=("Sealed hierarchies", "structure.md#sealed-hierarchies"),
             code="""sealed interface Payment permits Card, Bank {}

record Card(String pan) implements Payment {}

record Bank(String iban) implements Payment {}

sealed interface PaymentDto permits CardDto, BankDto, CashDto {}

record CardDto(String pan) implements PaymentDto {}

record BankDto(String iban) implements PaymentDto {}

record CashDto(String currency) implements PaymentDto {}

@GenerateMapping
interface CardMapping extends MappingSpec<Card, CardDto> {}

@GenerateMapping
interface BankMapping extends MappingSpec<Bank, BankDto> {}

@GenerateMapping
interface PaymentMapping extends MappingSpec<Payment, PaymentDto> {}"""),
        dict(id="subtype-targeted-twice",
             heading="permitted subtype 'X' of 'Y' is targeted by more than one domain subtype",
             fragment="is targeted by more than one domain subtype",
             meaning="Two domain subtypes map to one wire subtype, so `parse` could not tell which to build.",
             fix="Give each domain subtype its own wire subtype.",
             rule=("Sealed hierarchies", "structure.md#sealed-hierarchies"),
             code="""sealed interface Payment permits Card, Bank, StoreCard {}

record Card(String pan) implements Payment {}

record Bank(String iban) implements Payment {}

record StoreCard(String pan) implements Payment {}

sealed interface PaymentDto permits CardDto, BankDto {}

record CardDto(String pan) implements PaymentDto {}

record BankDto(String iban) implements PaymentDto {}

@GenerateMapping
interface CardMapping extends MappingSpec<Card, CardDto> {}

@GenerateMapping
interface BankMapping extends MappingSpec<Bank, BankDto> {}

@GenerateMapping
interface StoreCardMapping extends MappingSpec<StoreCard, CardDto> {}

@GenerateMapping
interface PaymentMapping extends MappingSpec<Payment, PaymentDto> {}"""),
        dict(id="no-meaning-on-a-sealed-mapping",
             heading="leaf 'x' has no meaning on a sealed mapping",
             fragment="has no meaning on a sealed mapping",
             meaning="A sealed spec declares a leaf, derived field, rename or marker, but a dispatch has no components to bind it to.",
             fix="Move the method onto the spec of the subtype pair it belongs to.",
             rule=("Spec members on a sealed mapping", "rules.md#how-the-two-default-families-are-told-apart"),
             code="""sealed interface Channel permits EmailChannel {}

record EmailChannel(EmailAddress address) implements Channel {}

sealed interface ChannelDto permits EmailChannelDto {}

record EmailChannelDto(String address) implements ChannelDto {}

@GenerateMapping
interface EmailChannelMapping extends MappingSpec<EmailChannel, EmailChannelDto> {
  default ValidatedPrism<String, EmailAddress> address() {
    return EmailCodecs.EMAIL;
  }
}

@GenerateMapping
interface ChannelMapping extends MappingSpec<Channel, ChannelDto> {
  default ValidatedPrism<String, EmailAddress> address() {
    return EmailCodecs.EMAIL;
  }
}"""),
    ]),
    ("Flattening", "flattening", [
        dict(id="spreads-a-shared-name",
             heading="@Flatten on 'x' spreads a component 'y' that 'Z' also has",
             fragment="spreads a component",
             meaning="A flattened record has a component named like one of the domain's own, so both would claim the same wire component.",
             fix="Rename one of the two record components, or, where two groups spread one record type, flatten only one of them and nest the other.",
             rule=("Names in a flattened group", "rules.md#names-in-a-flattened-group"),
             code="""record Address(String street, String city, String postcode) {}

record CollectionPoint(String name, String city, Address address) {}

record CollectionPointDto(String name, String street, String city, String postcode) {}

@GenerateMapping
interface CollectionPointMapping extends MappingSpec<CollectionPoint, CollectionPointDto> {
  @Flatten
  Address address();
}"""),
        dict(id="spreads-across-a-bean",
             heading="@Flatten on 'x' spreads across a bean-shaped wire (not supported yet)",
             fragment="spreads across a bean-shaped wire",
             meaning="A flattened group is read from and written to record components, and this wire is a bean.",
             fix="Map the pair with a record wire.",
             rule=("Where a flattened component can appear", "rules.md#where-flattening-applies"),
             code="""record Address(String street, String city, String postcode) {}

record CollectionPoint(String name, Address address) {}

class CollectionPointBean {
  private String name;
  private String street;
  private String city;
  private String postcode;

  public String getName() { return name; }
  public void setName(String name) { this.name = name; }
  public String getStreet() { return street; }
  public void setStreet(String street) { this.street = street; }
  public String getCity() { return city; }
  public void setCity(String city) { this.city = city; }
  public String getPostcode() { return postcode; }
  public void setPostcode(String postcode) { this.postcode = postcode; }
}

@GenerateMapping
interface CollectionPointMapping extends MappingSpec<CollectionPoint, CollectionPointBean> {
  @Flatten
  Address address();
}"""),
        dict(id="flattens-a-group-member",
             heading="@Flatten on 'x' names a component of the flattened group 'y' (not supported yet)",
             fragment="names a component of the flattened group",
             meaning="A second marker tries to spread a record that sits inside a group already spread, and spreading is one level deep.",
             fix="Give the inner pair a spec of its own, against a nested wire component, or move the inner record's components into `Address` itself.",
             rule=("Where a flattened component can appear", "rules.md#where-flattening-applies"),
             code="""record Geo(String lat) {}

record Address(String street, String city, String postcode, Geo geo) {}

record CollectionPoint(String name, Address address) {}

record CollectionPointDto(String name, String street, String city, String postcode, String lat) {}

@GenerateMapping
interface CollectionPointMapping extends MappingSpec<CollectionPoint, CollectionPointDto> {
  @Flatten
  Address address();

  @Flatten
  Geo geo();
}"""),
    ]),
    ("Bean wires", "bean-wires", [
        dict(id="bean-domain",
             heading="the domain type argument 'X' is a bean-shaped class, which this mapper does not support on the domain side",
             fragment="does not support on the domain side",
             meaning="The domain is a bean, but `parse` builds the domain through a record's canonical constructor.",
             fix="Make the domain a record, or a sealed interface of records, and map the bean as the wire.",
             rule=("How a bean is read and written", "rules.md#how-a-bean-is-read-and-written"),
             code="""class Author {
  private String name;

  public String getName() { return name; }
  public void setName(String name) { this.name = name; }
}

record AuthorDto(String name) {}

@GenerateMapping
interface AuthorMapping extends MappingSpec<Author, AuthorDto> {}"""),
        dict(id="setter-with-no-getter",
             heading="bean property 'x' on 'Y' has a setter but no getter, or a getter but no setter, so the mapping leaves it out",
             fragment="so the mapping leaves it out",
             meaning="An accessor has no partner, and leaving it out would drop a domain component, or on a PATCH bean ignore a value the client sends.",
             fix="Add the missing accessor, or correct the misspelt one the message names. A getter `parse` should read and `build` leave out takes a `@ReadOnly` marker, and an accessor meant to stay out an `@Unmapped` one.",
             rule=("When an unpaired accessor is refused", "rules.md#unpaired-accessors"),
             code="""record Author(String name, String email) {}

class AuthorBean {
  private String name;
  private String email;

  public String getName() { return name; }
  public void setName(String name) { this.name = name; }
  public String getEmial() { return email; }
  public void setEmail(String email) { this.email = email; }
}

@GenerateMapping
interface AuthorMapping extends MappingSpec<Author, AuthorBean> {}"""),
        dict(id="word-is-no-accessor",
             heading="'Y' declares getx(), which is not read as the getter of 'x'",
             fragment="not read as the",
             meaning="A method shaped like an accessor runs on in lower case after its prefix, as `getaway()` does, so it is a word rather than an accessor. Nothing else on the bean reads or writes the domain component in its place.",
             fix="Rename the method as the message offers, `getAway()` for `getaway()`. Where it is not meant to carry the component, name its property in an `@Unmapped` marker.",
             rule=("A method that only starts like an accessor", "rules.md#word-accessors"),
             code="""record Trip(String away, String up) {}

class TripBean {
  private String away;
  private String up;

  public String getaway() { return away; }
  public void setAway(String away) { this.away = away; }
  public String getUp() { return up; }
  public void setUp(String up) { this.up = up; }
}

@GenerateMapping
interface TripMapping extends MappingSpec<Trip, TripBean> {}"""),
        dict(id="read-and-written-at-different-types",
             heading="bean property 'x' on 'Y' is read and written at different types",
             fragment="is read and written at different types",
             meaning="A getter and the setter or builder setter that shares its name take the property at different types, and no overload of the writer takes the getter's type.",
             fix="Give the writer, or one of its overloads, the getter's type where they are declared.",
             rule=("How a bean is read and written", "rules.md#how-a-bean-is-read-and-written"),
             code="""record Author(String name, int age) {}

class AuthorBean {
  private String name;
  private int age;

  public String getName() { return name; }
  public void setName(String name) { this.name = name; }
  public int getAge() { return age; }
  public void setAge(String age) { this.age = Integer.parseInt(age); }
}

@GenerateMapping
interface AuthorMapping extends MappingSpec<Author, AuthorBean> {}"""),
        dict(id="unmapped-names-no-accessor",
             heading="@Unmapped method 'x' names no accessor 'Y' leaves out",
             fragment="names no accessor",
             meaning="An `@Unmapped` marker names something the bean does not leave unpaired, which is usually a misspelling.",
             fix="Name the marker after the property of the accessor meant to stay out, which the message lists, or remove it. For a marker named after the accessor itself, `setStamp` for `stamp`, the message offers the property.",
             rule=("Accessors meant to stay out", "beans.md#accessors-meant-to-stay-out"),
             code="""record Merchant(String id, String name) {}

class MerchantPatchBean {
  private String id;
  private String name;

  public String getId() { return id; }
  public String getName() { return name; }
  public void setName(String name) { this.name = name; }
}

@GenerateMapping
interface MerchantPatchMapping extends UpdateSpec<Merchant, MerchantPatchBean> {
  @Unmapped
  String ident();
}"""),
        dict(id="unmapped-names-a-mapped-property",
             heading="@Unmapped method 'x' names a property 'Y' maps",
             fragment="names a property",
             meaning="An `@Unmapped` marker names a property the bean both reads and writes, so the mapping carries it anyway.",
             fix="Remove the marker. To leave the property out, remove one of its accessors.",
             rule=("Accessors meant to stay out", "beans.md#accessors-meant-to-stay-out"),
             code="""record Merchant(String id, String name) {}

class MerchantBean {
  private String name;
  private String id;

  public String getName() { return name; }
  public void setName(String name) { this.name = name; }
  public String getId() { return id; }
  public void setId(String id) { this.id = id; }
}

@GenerateMapping
interface MerchantMapping extends MappingSpec<Merchant, MerchantBean> {
  @Unmapped
  String id();
}"""),
        dict(id="unmapped-marker-on-a-one-way-bean",
             heading="@Unmapped method 'x' has nothing to leave out: 'Y' is only read",
             fragment="has nothing to leave out",
             meaning="An `@Unmapped` marker sits on a bean that is only read, or only written, whose accessors are each a property of their own, so none is left unpaired.",
             fix="Remove the marker. On a bean that is only written, fill a writer no domain component names with a derived field, or remove that writer.",
             rule=("What `@Unmapped` withholds", "rules.md#what-unmapped-withholds"),
             code="""record Author(String name) {}

class AuthorView {
  public String getName() { return "Ada"; }
  public String getNickname() { return "A"; }
}

@GenerateMapping
interface AuthorViewMapping extends MappingSpec<Author, AuthorView> {
  @Unmapped
  String nickname();
}"""),
        dict(id="read-only-names-no-getter",
             heading="@ReadOnly method 'x' names no getter 'Y' leaves unpaired",
             fragment="names no getter",
             meaning="A `@ReadOnly` marker names no getter the bean declares without a setter, which is usually a misspelling.",
             fix="Name the marker after the getter's property, which the message lists, or remove it. For a marker named after the getter itself, `getId` for `id`, the message offers the property.",
             rule=("What `@ReadOnly` reads", "rules.md#what-readonly-reads"),
             code="""record Merchant(String id, String name) {}

class MerchantModel {
  private String id;
  private String name;

  public String getId() { return id; }
  public String getName() { return name; }
  public void setName(String name) { this.name = name; }
}

@GenerateMapping
interface MerchantModelMapping extends MappingSpec<Merchant, MerchantModel> {
  @ReadOnly
  String idd();
}"""),
        dict(id="read-only-names-a-mapped-property",
             heading="@ReadOnly method 'x' names a property 'Y' maps",
             fragment="names a property",
             display="@ReadOnly method '…' names a property",
             meaning="A `@ReadOnly` marker names a property the bean both reads and writes, so the mapping writes it anyway.",
             fix="Remove the marker. To leave the property unwritten, remove its setter from the bean.",
             rule=("What `@ReadOnly` reads", "rules.md#what-readonly-reads"),
             code="""record Merchant(String id, String name) {}

class MerchantModel {
  private String id;
  private String name;

  public String getId() { return id; }
  public void setId(String id) { this.id = id; }
  public String getName() { return name; }
  public void setName(String name) { this.name = name; }
}

@GenerateMapping
interface MerchantModelMapping extends MappingSpec<Merchant, MerchantModel> {
  @ReadOnly
  String id();
}"""),
        dict(id="read-only-on-a-record",
             heading="@ReadOnly method 'x' has nothing to mark read-only: 'Y' is a record",
             fragment="has nothing to mark read-only",
             meaning="A `@ReadOnly` marker sits on a record wire, or a bean crossed one way, which has no getter without a setter for it to read.",
             fix="Remove the marker. On a record, `build` writes every component, and `parse` reads it.",
             rule=("What `@ReadOnly` reads", "rules.md#what-readonly-reads"),
             code="""record Merchant(String id, String name) {}

record MerchantDto(String id, String name) {}

@GenerateMapping
interface MerchantMapping extends MappingSpec<Merchant, MerchantDto> {
  @ReadOnly
  String id();
}"""),
        dict(id="read-only-nested-both-ways",
             heading="... has no usable source. 'X' maps this pair but has a read-only property 'y' (no asValidatedPrism) ...",
             fragment="has a read-only property",
             meaning="A projection nests a spec with two halves, which has no whole prism for its write-back, since its `parse` cannot read back what its `build` leaves out. A generic mapping, or an element-mapped spec's `of(...)`, refuses one the same way. The spec may have taken its halves from a spec it nests, which the message names.",
             fix="Nest it in a mapping that builds and parses its whole domain, which takes two halves too, or where a mapping only parses or only builds. The message spells out a leaf joining its halves for a mapping that must nest it anyway, at the cost of its own round trip.",
             rule=("Nesting a mapping with two halves", "rules.md#nesting-two-halves"),
             code="""record Merchant(String id, String name) {}

class MerchantModel {
  private String id;
  private String name;

  public String getId() { return id; }
  public String getName() { return name; }
  public void setName(String name) { this.name = name; }
}

@GenerateMapping
interface MerchantModelMapping extends MappingSpec<Merchant, MerchantModel> {
  @ReadOnly
  String id();
}

record Storefront(String url, Merchant merchant, String tagline) {}

class StorefrontModel {
  private String url;
  private MerchantModel merchant;

  public String getUrl() { return url; }
  public void setUrl(String url) { this.url = url; }
  public MerchantModel getMerchant() { return merchant; }
  public void setMerchant(MerchantModel merchant) { this.merchant = merchant; }
}

@GenerateMapping
interface StorefrontModelMapping extends MappingSpec<Storefront, StorefrontModel> {}"""),
        dict(id="maps-as-two-halves", kind="note",
             heading="'X' maps as two halves: the generated Impl carries parse, build, asValidatedParse() and asValidatedBuild(), and no asValidatedPrism()",
             fragment="maps as two halves",
             meaning="A mapping that builds and parses nests, or dispatches to, a spec with a read-only property, so its own `parse` cannot read back what its `build` wrote. It takes the two halves, each nesting through that spec's half, and the note names the spec.",
             fix="Nothing, unless you need `asValidatedPrism()`: law-check each half with its `MappingLaws` overload. A leaf joining the nested spec's halves keeps the whole prism, at the cost of a round trip that loses the read-only property.",
             rule=("Nesting a mapping with two halves", "rules.md#nesting-two-halves"),
             code="""record Merchant(String id, String name) {}

class MerchantModel {
  private String id;
  private String name;

  public String getId() { return id; }
  public String getName() { return name; }
  public void setName(String name) { this.name = name; }
}

@GenerateMapping
interface MerchantModelMapping extends MappingSpec<Merchant, MerchantModel> {
  @ReadOnly
  String id();
}

record Storefront(String url, Merchant merchant) {}

class StorefrontModel {
  private String url;
  private MerchantModel merchant;

  public String getUrl() { return url; }
  public void setUrl(String url) { this.url = url; }
  public MerchantModel getMerchant() { return merchant; }
  public void setMerchant(MerchantModel merchant) { this.merchant = merchant; }
}

@GenerateMapping
interface StorefrontModelMapping extends MappingSpec<Storefront, StorefrontModel> {}"""),
        dict(id="read-only-on-a-projection",
             heading="'Y' maps as a projection, which has no parse to read the read-only property 'x'",
             fragment="which has no parse to read",
             meaning="A bean with a `@ReadOnly` property still lacks a property for some domain component, so it maps as a projection, which has no `parse`.",
             fix="Give the bean a property for each missing component, or replace `@ReadOnly` with `@Unmapped` to map the projection.",
             rule=("What `@ReadOnly` reads", "rules.md#what-readonly-reads"),
             code="""record Merchant(String id, String name, String email) {}

class MerchantModel {
  private String id;
  private String name;

  public String getId() { return id; }
  public String getName() { return name; }
  public void setName(String name) { this.name = name; }
}

@GenerateMapping
interface MerchantModelMapping extends MappingSpec<Merchant, MerchantModel> {
  @ReadOnly
  String id();
}"""),
        dict(id="read-only-on-a-sparse-update",
             heading="@ReadOnly method 'x' has no meaning on a sparse update",
             fragment="has no meaning on a sparse update",
             meaning="A `@ReadOnly` marker sits on an `UpdateSpec`, which builds nothing to leave the property out of.",
             fix="Replace `@ReadOnly` with `@Unmapped` to leave the accessor out of the update, or remove the marker.",
             rule=("What `@ReadOnly` reads", "rules.md#what-readonly-reads"),
             code="""record Merchant(String id, String name) {}

class MerchantPatchBean {
  private String id;
  private String name;

  public String getId() { return id; }
  public String getName() { return name; }
  public void setName(String name) { this.name = name; }
}

@GenerateMapping
interface MerchantPatchMapping extends UpdateSpec<Merchant, MerchantPatchBean> {
  @ReadOnly
  String id();
}"""),
        dict(id="getter-only-list-build",
             heading="bean property 'x' on 'Y' is a getter-only List, which a build cannot fill (not supported yet)",
             fragment="which a build cannot fill",
             meaning="A getter-only `List` is raw or has a wildcard, so the generated `addAll` that fills it cannot be written.",
             fix="Return the domain component's type from the getter where that `List` names its element type, or give the property a setter where the component declares the same raw or wildcard type.",
             rule=("A getter-only `List` must name its element type", "rules.md#getter-only-list-element-type"),
             code="""record Wishlist(List<String> items) {}

@SuppressWarnings("rawtypes")
class WishlistBean {
  private List items;

  public List getItems() {
    if (items == null) {
      items = new ArrayList();
    }
    return items;
  }
}

@GenerateMapping
interface WishlistMapping extends MappingSpec<Wishlist, WishlistBean> {}"""),
        dict(id="bridged-to-a-getter-only-list",
             heading="domain field 'X.y' is Optional<List<T>>, bridged to the getter-only bean property 'y' (not supported yet)",
             fragment="bridged to the getter-only bean property",
             meaning="A domain `Optional` faces a getter-only `List`, which creates its list on first call and so can never read as absent.",
             fix="Drop the `Optional` so the empty list carries the meaning, or give the property a setter and a getter that returns what was set.",
             rule=("A getter-only `List` refuses the bridge", "rules.md#getter-only-list-refuses-the-bridge"),
             code="""record Wishlist(Optional<List<String>> items) {}

class WishlistBean {
  private List<String> items;

  public List<String> getItems() {
    if (items == null) {
      items = new ArrayList<>();
    }
    return items;
  }
}

@GenerateMapping
interface WishlistMapping extends MappingSpec<Wishlist, WishlistBean> {}"""),
        dict(id="bridged-to-a-singular-collection",
             heading="domain field 'X.y' is Optional<List<T>>, bridged to the @Singular bean property 'y' (not supported yet)",
             fragment="bridged to the @Singular bean property",
             meaning="A domain `Optional` faces a Lombok `@Singular` collection, which is never `null`, so absence can be neither written nor read back.",
             fix="Drop the `Optional` so the empty collection carries the meaning, or drop `@Singular` so the builder stores the collection it is given.",
             rule=("A Lombok `@Singular` collection", "rules.md#singular-collections"),
             code="""record Wishlist(Optional<List<String>> items) {}

// A builder shaped like the one Lombok's @Value @Builder writes for a @Singular List<String> items.
final class WishlistDto {
  private final List<String> items;

  private WishlistDto(List<String> items) { this.items = items; }

  public List<String> getItems() { return items; }

  public static Builder builder() { return new Builder(); }

  public static final class Builder {
    private final List<String> items = new ArrayList<>();

    public Builder item(String item) { items.add(item); return this; }
    public Builder items(Collection<? extends String> items) { this.items.addAll(items); return this; }
    public Builder clearItems() { items.clear(); return this; }
    public WishlistDto build() { return new WishlistDto(List.copyOf(items)); }
  }
}

@GenerateMapping
interface WishlistMapping extends MappingSpec<Wishlist, WishlistDto> {}"""),
        dict(id="protobuf-field-without-presence",
             heading="domain field 'X.y' is Optional<T>, bridged to the field 'y' of the protobuf-java message 'Z', which does not track whether it is set",
             fragment="which does not track whether it is set",
             meaning="A domain `Optional` faces a message field with no `hasX()`: a proto3 scalar declared without `optional`, a repeated field or a map field. Unset, it reads its default, so an empty `Optional` would read back as present.",
             fix="Drop the `Optional`, so the field's default stands for nothing, or declare the field `optional` in its `.proto` file, so protoc generates `hasX()`. Where the `.proto` file is not yours, as for `Timestamp`, give the component a leaf over the whole `Optional`, a `ValidatedPrism<Long, Optional<Long>>` that reads `0` as empty.",
             rule=("A field with no `hasX()` refuses the bridge", "rules.md#protobuf-field-without-presence"),
             code="""record Stamp(Optional<Long> seconds, int nanos) {}

@GenerateMapping
interface StampMapping extends MappingSpec<Stamp, com.google.protobuf.Timestamp> {}"""),
        dict(id="protobuf-oneof-member",
             heading="domain field 'X.y' is T, and fills 'y', a member of the oneof 'z' of the protobuf-java message 'Z'",
             fragment="a member of the oneof",
             meaning="A plain component or a derived field fills a oneof member. Setting one member clears the others, so `build` would keep only the last it wrote.",
             fix="Declare every component that fills a member of the oneof as an `Optional`, and remove a derived field that fills one. Or map the whole oneof to one component named after it, of a sealed type.",
             rule=("A oneof maps to a sealed type, or member by member", "rules.md#protobuf-oneof-members"),
             code="""// Value's oneof 'kind' has six members; the domain fills 'stringValue' with a plain String.
record JsonMembers(
    Optional<com.google.protobuf.NullValue> nullValue,
    Optional<Double> numberValue,
    String stringValue,
    Optional<Boolean> boolValue,
    Optional<com.google.protobuf.Struct> structValue,
    Optional<com.google.protobuf.ListValue> listValue) {}

@GenerateMapping
interface JsonMembersMapping extends MappingSpec<JsonMembers, com.google.protobuf.Value> {}"""),
        dict(id="protobuf-oneof-unsealed",
             heading="domain field 'X.y' is T, and names the oneof 'y' of the protobuf-java message 'Z', which maps to a sealed interface or an Optional of one",
             fragment="which maps to a sealed interface or an Optional of one",
             meaning="A domain component named after a oneof maps the whole oneof, and only a sealed type holds one of its members at a time.",
             fix="Declare the component as a sealed interface with a record named after each member, or an `Optional` of one. To map each member to an `Optional` of its own instead, rename the component.",
             rule=("A oneof maps to a sealed type, or member by member", "rules.md#protobuf-oneof-members"),
             code="""// Value's oneof is named 'kind', as this String component is.
record JsonField(String kind) {}

@GenerateMapping
interface JsonFieldMapping extends MappingSpec<JsonField, com.google.protobuf.Value> {}"""),
        dict(id="protobuf-oneof-variant-not-record",
             heading="the variant 'X' of 'Y', which domain field 'Z.z' maps a oneof to, is not a record",
             fragment="maps a oneof to, is not a record",
             meaning="`parse` builds the variant a member's value becomes through a record's canonical constructor, so every variant of the sealed type must be a record.",
             fix="Make the variant a record.",
             rule=("A oneof maps to a sealed type, or member by member", "rules.md#protobuf-oneof-members"),
             code="""sealed interface Json {
  record NullValue(com.google.protobuf.NullValue value) implements Json {}
  record NumberValue(double value) implements Json {}
  record StringValue(String value) implements Json {}
  record BoolValue(boolean value) implements Json {}
  record StructValue(com.google.protobuf.Struct value) implements Json {}
  final class ListValue implements Json {}
}

record JsonField(Json kind) {}

@GenerateMapping
interface JsonFieldMapping extends MappingSpec<JsonField, com.google.protobuf.Value> {}"""),
        dict(id="protobuf-oneof-unpaired",
             heading="the variants of 'Y' do not pair with the members of the oneof 'z' of 'Z', which domain field 'X.z' maps",
             fragment="do not pair with the members of the oneof",
             meaning="Each member of the oneof pairs with the variant named after it, `Locker` with `locker`, and a member or a variant is left without its partner.",
             fix="Name a record of the sealed type after each member, and rename or remove a variant that names none.",
             rule=("A oneof maps to a sealed type, or member by member", "rules.md#protobuf-oneof-members"),
             code="""// Value's oneof 'kind' has a member 'listValue', and no member named 'items'.
sealed interface Json {
  record NullValue(com.google.protobuf.NullValue value) implements Json {}
  record NumberValue(double value) implements Json {}
  record StringValue(String value) implements Json {}
  record BoolValue(boolean value) implements Json {}
  record StructValue(com.google.protobuf.Struct value) implements Json {}
  record Items(com.google.protobuf.ListValue value) implements Json {}
}

record JsonField(Json kind) {}

@GenerateMapping
interface JsonFieldMapping extends MappingSpec<JsonField, com.google.protobuf.Value> {}"""),
        dict(id="protobuf-oneof-variant-unfilled",
             heading="the variant 'X' of 'Y' pairs with the oneof member 'x', of type T, and nothing fills it from one",
             fragment="and nothing fills it from one",
             meaning="A member's value becomes its variant through a spec for the pair, or fills the variant's one component when that component has the member's type. The variant has neither.",
             fix="Give the variant one component of the member's type. For a member holding a message, you can instead declare a spec mapping the variant to it.",
             rule=("A oneof maps to a sealed type, or member by member", "rules.md#protobuf-oneof-members"),
             code="""// The member 'numberValue' is a double.
sealed interface Json {
  record NullValue(com.google.protobuf.NullValue value) implements Json {}
  record NumberValue(String value) implements Json {}
  record StringValue(String value) implements Json {}
  record BoolValue(boolean value) implements Json {}
  record StructValue(com.google.protobuf.Struct value) implements Json {}
  record ListValue(com.google.protobuf.ListValue value) implements Json {}
}

record JsonField(Json kind) {}

@GenerateMapping
interface JsonFieldMapping extends MappingSpec<JsonField, com.google.protobuf.Value> {}"""),
        dict(id="protobuf-oneof-held-twice",
             heading="domain field 'X.x' fills 'x', a member of the oneof that domain field 'X.y' maps whole",
             fragment="a member of the oneof that domain field",
             meaning="A component fills a member that another component, named after the oneof, already holds as its variant. A oneof maps whole or member by member, never both.",
             fix="Remove the component, or map each member to an `Optional` of its own in place of the sealed component.",
             rule=("A oneof maps to a sealed type, or member by member", "rules.md#protobuf-oneof-members"),
             code="""// Json.kind holds the member 'stringValue' as its variant StringValue.
sealed interface Json {
  record NullValue(com.google.protobuf.NullValue value) implements Json {}
  record NumberValue(double value) implements Json {}
  record StringValue(String value) implements Json {}
  record BoolValue(boolean value) implements Json {}
  record StructValue(com.google.protobuf.Struct value) implements Json {}
  record ListValue(com.google.protobuf.ListValue value) implements Json {}
}

record JsonField(Json kind, Optional<String> stringValue) {}

@GenerateMapping
interface JsonFieldMapping extends MappingSpec<JsonField, com.google.protobuf.Value> {}"""),
        dict(id="protobuf-oneof-method",
             heading="'y()' is named after domain field 'X.y', which maps the oneof 'y' through its variants, so nothing calls it",
             fragment="through its variants, so nothing calls it",
             meaning="A leaf, or another method, is named after a component that maps a oneof. The component is read and written through its variants, so the method would validate nothing.",
             fix="Remove the method. To refuse a member's value, check it in its variant's constructor.",
             rule=("A oneof maps to a sealed type, or member by member", "rules.md#protobuf-oneof-members"),
             code="""sealed interface Json {
  record NullValue(com.google.protobuf.NullValue value) implements Json {}
  record NumberValue(double value) implements Json {}
  record StringValue(String value) implements Json {}
  record BoolValue(boolean value) implements Json {}
  record StructValue(com.google.protobuf.Struct value) implements Json {}
  record ListValue(com.google.protobuf.ListValue value) implements Json {}
}

record JsonField(Json kind) {}

@GenerateMapping
interface JsonFieldMapping extends MappingSpec<JsonField, com.google.protobuf.Value> {
  default ValidatedPrism<String, Json> kind() {
    return ValidatedPrism.of(
        text -> Validated.invalidNel(FieldError.of("unused")), json -> json.toString());
  }
}"""),
        dict(id="singular-adder-not-told-apart",
             heading="the singular adder of the @Singular collection 'x' on 'Y' cannot be told apart",
             fragment="cannot be told apart",
             meaning="A builder with no getters has several writers that might be a `@Singular` collection's adder. The processor knows an adder by a regular English singular, `tag` for `tags`, so it cannot pick out `person` for `people`.",
             fix="Drop `@Singular` from the collection, so the builder takes it whole; a class that cannot change needs a hand-written request bean.",
             rule=("A Lombok `@Singular` collection", "rules.md#singular-collections"),
             code="""record PhotoShoot(List<String> people, List<String> media) {}

// A builder shaped like the one Lombok's @Builder writes for two @Singular lists, each given an
// adder name of its own.
final class PhotoShootRequest {
  private final List<String> people;
  private final List<String> media;

  private PhotoShootRequest(List<String> people, List<String> media) {
    this.people = people;
    this.media = media;
  }

  public static Builder builder() { return new Builder(); }

  public static final class Builder {
    private final List<String> people = new ArrayList<>();
    private final List<String> media = new ArrayList<>();

    public Builder person(String person) { people.add(person); return this; }
    public Builder people(Collection<? extends String> people) { this.people.addAll(people); return this; }
    public Builder clearPeople() { people.clear(); return this; }
    public Builder medium(String medium) { media.add(medium); return this; }
    public Builder media(Collection<? extends String> media) { this.media.addAll(media); return this; }
    public Builder clearMedia() { media.clear(); return this; }
    public PhotoShootRequest build() { return new PhotoShootRequest(List.copyOf(people), List.copyOf(media)); }
  }
}

@GenerateMapping
interface PhotoShootMapping extends MappingSpec<PhotoShoot, PhotoShootRequest> {}"""),
        dict(id="reads-some-writes-others",
             heading="'X' is not a usable bean-shaped wire: no property it reads is one it can write",
             fragment="no property it reads is one it can write",
             meaning="The bean reads some names and writes others, which fits neither a two-way nor a one-way mapping.",
             fix="Pair each getter with its setter, which a misspelling usually explains, or remove the accessors of the direction the wire never crosses.",
             rule=("How a bean's direction is read", "rules.md#how-a-beans-direction-is-read"),
             code="""record Author(String name, String email) {}

class AuthorBean {
  private String name;
  private String email;

  public String getName() { return name; }
  public void setEmail(String email) { this.email = email; }
}

@GenerateMapping
interface AuthorMapping extends MappingSpec<Author, AuthorBean> {}"""),
    ]),
    ("Sparse PATCH", "sparse-patch", [
        dict(id="extends-both-tiers",
             heading="'X' extends both 'MappingSpec<...>' and 'UpdateSpec<...>'",
             fragment="extends both 'MappingSpec",
             meaning="One spec asks for both tiers, and the two emit disjoint members, so no Impl can answer both.",
             fix="Declare a spec per tier, and let a plain mix-in carry the renames and leaves they share.",
             rule=("One tier per spec", "rules.md#one-tier-per-spec"),
             code="""record Author(String name) {}

class AuthorPatch {
  private String name;

  public String getName() { return name; }
  public void setName(String name) { this.name = name; }
}

@GenerateMapping
interface AuthorMapping
    extends MappingSpec<Author, AuthorPatch>, UpdateSpec<Author, AuthorPatch> {}"""),
        dict(id="primitive-patch-property",
             heading="the wire property 'x' is primitive and can never be absent",
             fragment="is primitive and can never be absent",
             meaning="A PATCH property is a primitive, which always carries a value, so an omitted field could not be told apart from one sent as `0`.",
             fix="Declare the property as the wrapper type, `Integer` for an `int`.",
             rule=("No primitive wire property", "rules.md#no-primitive-patch-property"),
             code="""record Author(String name, int age) {}

class AuthorPatch {
  private String name;
  private int age;

  public String getName() { return name; }
  public void setName(String name) { this.name = name; }
  public int getAge() { return age; }
  public void setAge(int age) { this.age = age; }
}

@GenerateMapping
interface AuthorPatchMapping extends UpdateSpec<Author, AuthorPatch> {}"""),
        dict(id="record-patch-wire",
             heading="the wire 'X' is a record, which a sparse UpdateSpec cannot map",
             fragment="which a sparse UpdateSpec cannot map",
             meaning="A PATCH wire is a record, whose components are always present, so absence cannot be expressed.",
             fix="Use a bean-shaped PATCH DTO with wrapper-typed properties, or a full `MappingSpec` if you meant a total mapping.",
             rule=("No record wire", "rules.md#no-record-patch-wire"),
             code="""record Customer(String name, EmailAddress email) {}

record CustomerPatchDto(String name, String email) {}

@GenerateMapping
interface CustomerPatchDtoMapping extends UpdateSpec<Customer, CustomerPatchDto> {}"""),
        dict(id="getter-only-list-patch",
             heading="bean property 'x' on 'Y' is a getter-only List<T>, which cannot carry a sparse update's absence (not supported yet)",
             fragment="cannot carry a sparse update's absence",
             meaning="A getter-only `List` never reads `null`, so a request that omits it would clear the domain value.",
             fix="Give the property a setter, and a getter that answers `null` until it is set.",
             rule=("No getter-only `List` property", "rules.md#no-getter-only-list-on-a-patch"),
             code="""record Wishlist(List<String> items) {}

class WishlistPatch {
  private List<String> items;

  public List<String> getItems() {
    if (items == null) {
      items = new ArrayList<>();
    }
    return items;
  }
}

@GenerateMapping
interface WishlistPatchMapping extends UpdateSpec<Wishlist, WishlistPatch> {}"""),
        dict(id="protobuf-field-names-no-component",
             heading="the fields [x] of the protobuf-java message 'Z' name no component of X",
             fragment="name no component of",
             marker="of the protobuf-java message 'Timestamp' name no component of",
             display="fields […] of the protobuf-java message '…' name no component of",
             meaning="An `UpdateSpec` over a message applies the fields a `FieldMask` names, and a mask may name any field, so each one needs a domain component to write into. Every such field is listed at once.",
             fix="Add a component named after each field, or a `@MapField` rename to it from one. A oneof's members take one component named after the oneof, of a sealed type. A field a derived field fills, from a mix-in the spec shares with a `MappingSpec`, needs none.",
             rule=("A protobuf-java message updates through its `FieldMask`", "rules.md#protobuf-fieldmask-update"),
             code="""// Timestamp has the fields 'seconds' and 'nanos'.
record Stamp(long seconds) {}

@GenerateMapping
interface StampPatch extends UpdateSpec<Stamp, com.google.protobuf.Timestamp> {}"""),
        dict(id="singular-collection-patch",
             heading="bean property 'x' on 'Y' is a @Singular collection, which cannot carry a sparse update's absence (not supported yet)",
             fragment="is a @Singular collection",
             meaning="A Lombok `@Singular` collection is built empty when nothing is added, so a request that omits it would clear the domain value.",
             fix="Drop `@Singular`, so the builder stores the collection it is given and leaves it `null` until set.",
             rule=("A Lombok `@Singular` collection", "rules.md#singular-collections"),
             code="""record Wishlist(List<String> items) {}

// A builder shaped like the one Lombok's @Value @Builder writes for a @Singular List<String> items.
final class WishlistPatch {
  private final List<String> items;

  private WishlistPatch(List<String> items) { this.items = items; }

  public List<String> getItems() { return items; }

  public static Builder builder() { return new Builder(); }

  public static final class Builder {
    private final List<String> items = new ArrayList<>();

    public Builder item(String item) { items.add(item); return this; }
    public Builder items(Collection<? extends String> items) { this.items.addAll(items); return this; }
    public Builder clearItems() { items.clear(); return this; }
    public WishlistPatch build() { return new WishlistPatch(List.copyOf(items)); }
  }
}

@GenerateMapping
interface WishlistPatchMapping extends UpdateSpec<Wishlist, WishlistPatch> {}"""),
        dict(id="optional-on-a-patch",
             heading="the wire property 'x' bridges the domain Optional component X.x, which a sparse update cannot express",
             fragment="which a sparse update cannot express",
             meaning="A plain PATCH property faces a domain `Optional`, and `null` already means *leave unchanged*, so nothing is left to mean *set to empty*.",
             fix="Declare the property as an `Optional`, with the field starting `null` rather than `Optional.empty()`.",
             rule=("No plain property bridged to a domain `Optional`", "rules.md#no-optional-bridge-on-a-patch"),
             code="""record CustomerProfile(String name, Optional<String> nickname, Optional<EmailAddress> altEmail) {}

class CustomerProfilePatchBean {
  private String name;
  private String nickname;

  public String getName() { return name; }
  public void setName(String name) { this.name = name; }
  public String getNickname() { return nickname; }
  public void setNickname(String nickname) { this.nickname = nickname; }
}

@GenerateMapping
interface CustomerProfilePatchMapping
    extends UpdateSpec<CustomerProfile, CustomerProfilePatchBean> {}"""),
        dict(id="jsonnullable-value-no-source",
             heading="the wire property 'x' (JsonNullable<T>) holds a T, which cannot be written into X.x (Y)",
             fragment="which cannot be written into",
             meaning="A `JsonNullable` PATCH property's sent value parses as a plain property of the type it holds, and nothing converts that type into the component.",
             fix="Declare the leaf the message names, over the type the `JsonNullable` holds, such as `default ValidatedPrism<String, EmailAddress> email()`.",
             rule=("A `JsonNullable` property keeps, clears or sets", "rules.md#no-jsonnullable-patch-property"),
             code="""record Customer(String name, EmailAddress email) {}

// A nullable property as openapi-generator's spring generator writes it.
class CustomerPatchModel {
  private JsonNullable<String> email = JsonNullable.undefined();

  public JsonNullable<String> getEmail() { return email; }
  public void setEmail(JsonNullable<String> email) { this.email = email; }
}

@GenerateMapping
interface CustomerPatchModelMapping extends UpdateSpec<Customer, CustomerPatchModel> {}"""),
    ]),
    ("Generic specs", "generic-specs", [
        dict(id="generic-bean-or-patch",
             heading="'X' is generic, which a bean-wire mapping does not support yet",
             fragment="is generic, which a bean-wire mapping does not support yet",
             display="is generic, which a … does not support yet",
             meaning="The spec, its domain or its wire declares type parameters on a bean-wire mapping, a sparse UpdateSpec or a sealed mapping (the message names which), which is not supported yet, even at a concrete instantiation.",
             fix="Declare the spec and the types it maps without type parameters. Outside a sparse `UpdateSpec`, a generic type can instead be a record, mapped record to record.",
             rule=("The boundaries of a generic spec", "rules.md#generic-boundaries"),
             code="""record Page<T>(List<T> items, int total) {}

class PageBean<T> {
  private List<T> items;
  private int total;

  public List<T> getItems() { return items; }
  public void setItems(List<T> items) { this.items = items; }
  public int getTotal() { return total; }
  public void setTotal(int total) { this.total = total; }
}

@GenerateMapping
interface PageBeanMapping<T> extends MappingSpec<Page<T>, PageBean<T>> {}"""),
        dict(id="type-parameter-not-in-the-pair",
             heading="type parameter 'T' of 'X' is named by neither side of its pair",
             fragment="is named by neither side of its pair",
             meaning="The spec declares a type parameter that its domain and wire types never name. A mapping that uses the spec works out its type arguments from those types, so it could never find this one.",
             fix="Remove the type parameter, or name it in the pair, as `PageMapping<T>` does over `Page<T>` and `PageDto<T>`. If another parameter's bound names it, give that one a bound that does not, such as `C extends Comparable<?>`. A spec over two concrete types that takes its prism from the caller, through an abstract leaf, keeps its type parameter and is not refused.",
             rule=("The boundaries of a generic spec", "rules.md#generic-boundaries"),
             code="""record Circle(int radius) {}

record CircleDto(int radius) {}

@GenerateMapping
interface CircleMapping<T> extends MappingSpec<Circle, CircleDto> {}"""),
        dict(id="type-parameter-of-the-enclosing-class",
             heading="'X' names the type parameter 'T' of 'Y', the class it is nested in",
             fragment="the class it is nested in",
             meaning="The spec is nested in a generic class, and its pair names an inner class of that class without a type argument. Written alone, `Basket` means `Shop<C>.Basket`, and the generated `Impl`, which is outside `Shop`, has no `C`.",
             fix="Write the type argument out, as `Shop<String>.Basket`, or as `Shop<S>.Basket` with a type parameter `S` that the spec declares and its pair names.",
             rule=("The boundaries of a generic spec", "rules.md#generic-boundaries"),
             code="""record Page<T>(T item) {}

record PageDto<T>(T item) {}

class Shop<C> {
  class Basket {}

  @GenerateMapping
  interface BasketPageMapping extends MappingSpec<Page<Basket>, PageDto<Basket>> {}
}"""),
        dict(id="abstract-leaf-needs-a-generic-spec",
             heading="abstract leaf 'x' needs a generic spec",
             fragment="needs a generic spec",
             meaning="A concrete spec declares a leaf with no body, and only an element-mapped generic spec defers a leaf to `of(...)`.",
             fix="Give the leaf a `default` body, or make the spec generic in the element types.",
             rule=("The boundaries of a generic spec", "rules.md#generic-boundaries"),
             code="""record Customer(String name, EmailAddress email) {}

record CustomerDto(String name, String email) {}

@GenerateMapping
interface CustomerMapping extends MappingSpec<Customer, CustomerDto> {
  ValidatedPrism<String, EmailAddress> email();
}"""),
    ]),
    ("Merge and error envelopes", "merge-and-error-envelopes", [
        dict(id="merge-component-ambiguous",
             heading="@GenerateMerge: target component 'x' is ambiguous: [...] both carry it",
             fragment="both carry it",
             meaning="Two or more sources carry a component the target needs (the message says `all carry it` for three or more), and every target component takes exactly one source.",
             fix="Rename the component on all but one source.",
             rule=("How a merge fills", "rules.md#how-a-merge-fills"),
             code="""record Customer(String name, EmailAddress email) {}

record Account(String name, String accountId, BigDecimal balance) {}

record Settings(boolean darkMode) {}

record Dashboard(String name, String accountId, boolean darkMode) {}

@GenerateMerge
interface DashboardAssembly {
  Dashboard assemble(Customer customer, Account account, Settings settings);
}"""),
        dict(id="merge-element-mapped",
             heading="@GenerateMerge: target component 'x' nests the element-mapped 'Y', but the element pair (A, B) for its leaf 'z' has no mapping",
             fragment="nests the element-mapped 'Y', but the element pair",
             display="nests the element-mapped '…', but the element pair",
             marker="nests the element-mapped 'CodecPageMapping', but the element pair",
             meaning="The spec for the pair takes a prism for its elements through `of(...)`, and nothing here converts them. A mapping's component is refused the same way, beginning `field 'x' nests the element-mapped`.",
             fix="Add the leaf the message spells out, over one element, or over the whole pair where one leaf cannot supply every element, or declare a spec for the element pair.",
             rule=("How an element-mapped spec nests", "rules.md#element-mapped-nesting"),
             code="""record Page<T>(List<T> items, int total) {}

record PageDto<T>(List<T> items, int total) {}

@GenerateMapping
interface CodecPageMapping<T, TDto> extends MappingSpec<Page<T>, PageDto<TDto>> {
  ValidatedPrism<TDto, T> items();
}

record Ranking(String board) {}

record RawScoreFeed(PageDto<String> scores) {}

record Leaderboard(String board, Page<Integer> scores) {}

@GenerateMerge
interface LeaderboardMerge {
  Validated<NonEmptyList<FieldError>, Leaderboard> merge(Ranking ranking, RawScoreFeed feed);
}"""),
        dict(id="merge-plain-return",
             heading="@GenerateMerge: 'x' uses fallible fills but declares a plain 'T' return",
             fragment="uses fallible fills but declares a plain",
             meaning="A merge converts through a leaf, which can fail, but its signature promises a plain value.",
             fix="Declare the `Validated<NonEmptyList<FieldError>, T>` return the message spells out.",
             rule=("How a merge fills", "rules.md#how-a-merge-fills"),
             code="""record Contact(String email) {}

record Account(String accountId, BigDecimal balance) {}

record Summary(EmailAddress email, String accountId) {}

@GenerateMerge
interface SummaryMerge {
  Summary merge(Contact contact, Account account);

  default ValidatedPrism<String, EmailAddress> email() {
    return EmailCodecs.EMAIL;
  }
}"""),
        dict(id="merge-validated-identity",
             heading="@GenerateMerge: 'x' declares a Validated return but every fill is an identity copy",
             fragment="declares a Validated return but every fill is an identity copy",
             meaning="Every fill copies its source, so the merge cannot fail, but its signature says it can.",
             fix="Declare the plain target return, or give a component a leaf that can fail, which makes the `Validated` return true.",
             rule=("How a merge fills", "rules.md#how-a-merge-fills"),
             code="""record Customer(String name, EmailAddress email) {}

record Account(String accountId, BigDecimal balance) {}

record Settings(boolean darkMode) {}

record Dashboard(String name, String accountId, boolean darkMode) {}

@GenerateMerge
interface DashboardAssembly {
  Validated<NonEmptyList<FieldError>, Dashboard> assemble(
      Customer customer, Account account, Settings settings);
}"""),
        dict(id="merge-nullable-into-non-null",
             heading="@GenerateMerge: source component 'X.y' is declared @Nullable, and the merge copies it to the record component 'Z.y', which is declared non-null",
             fragment="and the merge copies it to",
             meaning="A plain merge copies each source value as it is, so the `null` the source may hold would be written into a target component declared non-null.",
             fix="Mark the target component `@Nullable`, declare the source component non-null, or add a leaf for it and return `Validated`, so the merge, now fallible, reports the `null` as `must not be null`. Where only the source record's own accessor is declared `@Nullable`, the message names it, and that accessor is the one to declare non-null.",
             rule=("A `@Nullable` component is not copied into a non-null one", "rules.md#nullable-copy-into-non-null"),
             code="""record Gift(String item, @Nullable String note) {}

record Giver(String sender) {}

record GiftTag(String item, @NonNull String note, String sender) {}

@GenerateMerge
interface GiftTagAssembly {
  GiftTag assemble(Gift gift, Giver giver);
}"""),
        dict(id="merge-unfilled",
             heading="@GenerateMerge: target component 'x' is not filled by any source",
             fragment="is not filled by any source",
             meaning="No source has a component of that name, and a merge matches by name only: it has no rename.",
             fix="Rename a source component to match, or add a source that carries it.",
             rule=("How a merge fills", "rules.md#how-a-merge-fills"),
             code="""record Wishlist(List<String> items) {}

record Customer(String name, EmailAddress email) {}

record WishlistView(List<String> items, String customerName) {}

@GenerateMerge
interface WishlistViewAssembly {
  WishlistView assemble(Wishlist wishlist, Customer customer);
}"""),
        dict(id="envelope-primitive-context",
             heading="@GenerateErrorEnvelope: context component 'x' of 'C' is a primitive",
             fragment="is a primitive",
             meaning="The all-absent context holds `null` in every component, which a primitive cannot.",
             fix="Declare the component as a reference type, `Integer` for an `int`.",
             rule=("Error envelope rules", "rules.md#error-envelope-rules"),
             code="""record LookupContext(String orderId, int attempt) {}

@GenerateErrorEnvelope
sealed interface LookupError {
  record NotFound(String id, ErrorEnvelope<LookupContext> envelope) implements LookupError {}
}"""),
        dict(id="envelope-variant-not-a-record",
             heading="@GenerateErrorEnvelope: permitted variant 'X' of 'Y' is a class, not a record",
             fragment="is a class, not a record",
             meaning="The companion builds each variant from its record components, and this variant is a class.",
             fix="Make the variant a record carrying its own components and one `ErrorEnvelope<...>`.",
             rule=("Error envelope rules", "rules.md#error-envelope-rules"),
             code="""record LookupContext(String orderId) {}

@GenerateErrorEnvelope
sealed interface LookupError permits NotFound {}

final class NotFound implements LookupError {}"""),
        dict(id="envelope-generic",
             heading="@GenerateErrorEnvelope: 'X' is generic, which this companion does not support",
             fragment="which this companion does not support",
             meaning="The error hierarchy declares type parameters, which the generated factories would have no way to name.",
             fix="Declare the hierarchy, its variants and the context without type parameters.",
             rule=("Error envelope rules", "rules.md#error-envelope-rules"),
             code="""record LookupContext(String orderId) {}

@GenerateErrorEnvelope
sealed interface LookupError<T> {
  record NotFound<T>(T id, ErrorEnvelope<LookupContext> envelope) implements LookupError<T> {}
}"""),
        dict(id="envelope-cannot-be-reached",
             heading="@GenerateErrorEnvelope: context record 'X' cannot be reached from 'p'",
             fragment="cannot be reached from",
             marker="context record 'OrderTracking.LookupContext' cannot be reached from",
             display="@GenerateErrorEnvelope: … cannot be reached from",
             meaning="A type the envelope companion names is hidden from the hierarchy's package, where the companion is generated: the context record here, or the hierarchy, a variant, or a component of either.",
             fix="Remove `private` from the class the message names.",
             rule=("Error envelope rules", "rules.md#error-envelope-rules"),
             code="""class OrderTracking {
  private record LookupContext(String orderId) {}

  @GenerateErrorEnvelope
  sealed interface LookupError {
    record NotFound(String id, ErrorEnvelope<LookupContext> envelope) implements LookupError {}
  }
}"""),
    ]),
    ("Your build's Java level", "java-level", [
        dict(id="below-java-16",
             heading="this compilation is at Java 8, where javac reads a record as a plain class",
             fragment="where javac reads a record as a plain class",
             display="this compilation is at Java 8",
             release="8",
             meaning="The build compiles at Java 15 or earlier, whatever JDK runs it, so the processor refuses every `@GenerateMapping` and `@GenerateMerge` in it. A Maven build that sets neither a release nor a source compiles at Java 8.",
             fix="Compile at Java 25 or later: `<maven.compiler.release>25</maven.compiler.release>` in the POM's properties, or javac's `--release 25`.",
             rule=("A spec is compiled at the release the library is built on", "rules.md#java-level"),
             code="""final class Order {}
final class OrderDto {}

@GenerateMapping interface OrderMapping extends MappingSpec<Order, OrderDto> {}"""),
    ]),
    ("At your call site", "at-your-call-site", [
        dict(id="no-impl-class",
             heading="cannot find symbol: class XMappingImpl",
             fragment="cannot find symbol",
             display="cannot find symbol … class XMappingImpl",
             marker="class AuthorMappingImpl",
             meaning="The generated Impl does not exist. Most often the spec was refused, which writes no Impl, so every use of it reports this too. It is missing too where the spec waited for something that never came: a type or constant another processor was to write, or [another spec's Impl](#names-a-waiting-specs-impl). javac then also reports that type or constant as `cannot find symbol`. Where only a class file names the type, the spec reports it instead: `generated nothing for '…'`. See [Mapping over types other processors generate](../tooling/manual_setup.md#mapping-over-types-other-processors-generate).",
             fix="If the build also printed a `@GenerateMapping:` error, fix that first. If javac reports a type or constant the spec names as `cannot find symbol`, supply it, for example by adding the processor that writes it to the processor path. Otherwise annotate the spec, and check that `hkj-processor` is on the annotation processor path, not only the compile classpath. Called as `AuthorMappingImpl.INSTANCE.build(...)`, the same cause reads `package AuthorMappingImpl does not exist`.",
             rule=("Your first mapping", "basics.md#your-first-mapping"),
             code="""record Author(String name) {}

record AuthorDto(String name) {}

interface AuthorMapping extends MappingSpec<Author, AuthorDto> {}

AuthorMappingImpl mapper = AuthorMappingImpl.INSTANCE;"""),
        dict(id="no-such-surface",
             heading="cannot find symbol: method asIso()",
             fragment="cannot find symbol",
             display="cannot find symbol … method asIso()",
             marker="method asIso()",
             meaning="The Impl has no such method, because your spec's shape does not support it: a leaf withholds `asIso()`, a projection has no `parse`, a one-directional bean has only `build` or only `parse`, and an `UpdateSpec` has only `updateFrom`. A mapping with a read-only property, or nesting or dispatching to one, has `asValidatedParse()` and `asValidatedBuild()` in place of `asValidatedPrism()`. A record wire component declared `@Nullable`, whose domain component is [declared non-null](rules.md#where-a-nullable-record-component-lands), withholds `asIso()` too, and on a projection `asLens()`, which `patch` replaces.",
             fix="Call a method your spec's shape gets; [the method table](tiers.md#which-methods-your-spec-gets) says when each appears.",
             rule=("Which methods your spec gets", "tiers.md#which-methods-your-spec-gets"),
             code="""record Customer(String name, EmailAddress email) {}

record CustomerDto(String name, String email) {}

@GenerateMapping
interface CustomerMapping extends MappingSpec<Customer, CustomerDto> {
  default ValidatedPrism<String, EmailAddress> email() {
    return EmailCodecs.EMAIL;
  }
}

var iso = CustomerMappingImpl.INSTANCE.asIso();"""),
    ]),
]
