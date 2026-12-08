// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.client.processor;

import com.palantir.javapoet.AnnotationSpec;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import java.lang.annotation.ElementType;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.PackageElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.PrimitiveType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.WildcardType;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import javax.lang.model.util.SimpleAnnotationValueVisitor14;
import javax.lang.model.util.Types;

/**
 * Writes an annotation the client carries, or inherits, into generated source as it was written,
 * and says whether the package the client is generated in can write it.
 *
 * <p>javapoet's {@link AnnotationSpec#get(AnnotationMirror)} leaves out an array written empty,
 * which changes the annotation where the member's default is not empty, and does not compile where
 * the member has no default. {@link #copyOf} keeps it, at any depth.
 *
 * <p>A client restates the methods it inherits, and a base interface in another package may have
 * annotated them with something only that package can name. {@link #writabilityIn} reads that from
 * the annotation alone, so each place that copies one decides from the same reading. {@link
 * #copiesOf} writes one declaration's annotations from it: those the package cannot write are left
 * out, and the warnings a deprecated one draws are suppressed. {@link #suppressing} merges into
 * them what the rest of the declaration draws, such as a deprecated method it overrides or a
 * deprecated type it names.
 */
final class AnnotationSpecs {

  private static final ClassName SUPPRESS_WARNINGS = ClassName.get(SuppressWarnings.class);

  /** An array written empty, as {@link #copyOf} writes it. */
  private static final CodeBlock EMPTY_ARRAY = CodeBlock.of("{}");

  /** An annotation, or a part of one, that the package can write with no warning. */
  private static final Writable CLEAN = new Writable(Set.of());

  private AnnotationSpecs() {
    // Utility class - prevent instantiation
  }

  /**
   * Where a copy is written, which the annotation type's {@code @Target} on this classpath has to
   * admit: a class file may have been compiled against a version that admitted it there, and the
   * version here may not. An annotation type with no {@code @Target} applies to every declaration
   * and to no type use (JLS 9.6.4.1). One whose {@code @Target} names a constant this JDK's {@code
   * ElementType} lacks is admitted at no place: javac refuses it on any declaration, and a copy
   * cannot tell a type use on a declaration from one inside a type.
   *
   * <p>Only the copy itself is written there. An annotation nested as the value of another's member
   * is written where no target applies, so the walk reads the place at the top alone.
   */
  enum Place {
    /**
     * The generated interface's declaration, a type-level annotation. {@code TYPE_USE} admits a
     * type declaration too.
     */
    TYPE("a type", ElementType.TYPE, ElementType.TYPE_USE),

    /**
     * A generated method's declaration. A {@code TYPE_USE} annotation alone written there would
     * apply to the return type, where Spring does not read it, so it does not count.
     */
    METHOD("a method", ElementType.METHOD),

    /** A generated method's parameter, which, as for a method, a {@code TYPE_USE} alone misses. */
    PARAMETER("a parameter", ElementType.PARAMETER),

    /** A type the client restates, such as a parameter's or the return type. */
    TYPE_USE("a type use", ElementType.TYPE_USE);

    private final String described;
    private final Set<String> admitting;

    Place(String described, ElementType... admitting) {
      this.described = described;
      this.admitting =
          Stream.of(admitting).map(ElementType::name).collect(Collectors.toUnmodifiableSet());
    }

    /**
     * Whether an annotation type admits this place, given the kinds its {@code @Target} names: one
     * of them covers it and this JDK knows each, or it has none and this is a declaration.
     */
    private boolean admits(Optional<List<String>> kinds) {
      return kinds
          .map(named -> unknownIn(named).isEmpty() && named.stream().anyMatch(admitting::contains))
          .orElse(this != TYPE_USE);
    }

    /** The first of these kinds that this JDK's {@code ElementType} lacks, if any. */
    private static Optional<String> unknownIn(List<String> kinds) {
      return kinds.stream().filter(kind -> !ELEMENT_TYPE_NAMES.contains(kind)).findFirst();
    }

    /**
     * The kinds an annotation type's {@code @Target} names, by constant name, or nothing where it
     * has none.
     *
     * <p>{@code @Target} is found among the type's annotations by its element's name alone, which
     * completes none of the others: one naming a type the classpath lacks would draw a warning that
     * {@code -Werror} makes fatal. Its kinds are read by name too, as reading a constant this JDK's
     * {@code ElementType} lacks, from a class file a later JDK wrote, as an enum would throw.
     */
    private static Optional<List<String>> targetOf(Element annotationType) {
      return annotationType.getAnnotationMirrors().stream()
          .filter(
              meta ->
                  meta.getAnnotationType().asElement() instanceof TypeElement type
                      && type.getQualifiedName().contentEquals(TARGET))
          .findFirst()
          .map(target -> kindsOf(target).toList());
    }

    /**
     * The kinds a {@code @Target} names, by constant name. A value that is no constant, one javac
     * could not resolve in source, names none.
     */
    private static Stream<String> kindsOf(AnnotationMirror target) {
      return target.getElementValues().values().stream()
          .flatMap(
              value ->
                  value.getValue() instanceof List<?> kinds
                      ? kinds.stream().map(AnnotationValue.class::cast)
                      : Stream.of(value))
          .flatMap(
              kind ->
                  kind.getValue() instanceof VariableElement constant
                      ? Stream.of(constant.getSimpleName().toString())
                      : Stream.empty());
    }
  }

  private static final String TARGET = "java.lang.annotation.Target";

  /** The names of this JDK's {@code ElementType} constants, the kinds its javac knows. */
  private static final Set<String> ELEMENT_TYPE_NAMES =
      Stream.of(ElementType.values())
          .map(ElementType::name)
          .collect(Collectors.toUnmodifiableSet());

  /**
   * Whether a package can write an annotation: its type, each member written, and every class, enum
   * constant and annotation its values name. Only the members written count, as javapoet writes no
   * others.
   */
  sealed interface Writability permits Writable, Unwritable {

    /** Both parts together: the first that cannot be written, or else the warnings of both. */
    default Writability and(Writability other) {
      return switch (this) {
        case Unwritable unwritable -> unwritable;
        case Writable mine ->
            switch (other) {
              case Unwritable unwritable -> unwritable;
              case Writable theirs ->
                  new Writable(
                      Stream.concat(mine.warnings().stream(), theirs.warnings().stream())
                          .collect(Lint.inNameOrder()));
            };
      };
    }
  }

  /**
   * The package can write the annotation. Where a part of it is deprecated, the copy draws a
   * warning there that the author never wrote, and {@code warnings} holds what it draws; it is
   * empty for a clean copy.
   */
  record Writable(Set<Lint> warnings) implements Writability {

    Writable {
      EnumSet<Lint> copy = EnumSet.noneOf(Lint.class);
      copy.addAll(warnings);
      warnings = Collections.unmodifiableSet(copy);
    }
  }

  /** The package cannot write the annotation, for the reason a part of it gives. */
  sealed interface Unwritable extends Writability
      permits Missing, Unresolved, Skewed, UnknownTargetKind, NotPublic {}

  /**
   * The annotation names {@code named}, a type javac could not resolve. A class file can name a
   * type its own module could see and this one cannot. Where the class file does not name it
   * itself, {@code where} says how the annotation reaches it, read between commas after its name:
   * "in the type of inner(), which @com.example.Tagged leaves to its default", "in the bound of
   * value(), which @com.example.Bounded declares", "a supertype of com.example.Strong", or "in a
   * supertype of com.example.Strong", for one in a type argument of that supertype.
   */
  record Missing(String named, Optional<String> where) implements Unwritable {

    Missing {
      Objects.requireNonNull(named, "named");
      Objects.requireNonNull(where, "where");
    }

    /** A type the annotation names in a value it sets, or in its own type. */
    Missing(String named) {
      this(named, Optional.empty());
    }
  }

  /**
   * In source, a value set on {@code member} of the annotation type {@code annotation} names a
   * class or a constant javac could not resolve. javac hands it over as a mark with no name, so the
   * member is what can be named.
   */
  record Unresolved(String annotation, String member) implements Unwritable {}

  /**
   * The annotation was written against another version of {@code type} than this compilation's
   * classpath has. {@code differs} says how the version here differs, read after the type's name:
   * "has no constant HIGH", "has no member level()", "declares level() as another type", "declares
   * since() with no default", "declares value() as java.lang.Class&lt;? extends
   * com.example.Handler&gt;, which does not take com.example.Plain.class", "no longer applies to a
   * method", or "is no longer an annotation interface". A class value's own type may be the other
   * version, one that no longer extends the member's bound.
   */
  record Skewed(String type, String differs) implements Unwritable {}

  /**
   * The {@code @Target} of {@code type} on this compilation's classpath names {@code kind}, a
   * constant this JDK's {@code ElementType} lacks, as a class file a later JDK wrote may. javac
   * refuses the annotation on any declaration, so no place admits it.
   */
  record UnknownTargetKind(String type, String kind) implements Unwritable {}

  /**
   * The annotation names {@code named}, a type or enum constant that is private, or not public and
   * in another package, so the package cannot name it. {@code inPackage} says whether it is
   * declared in the package, where package access would do.
   */
  record NotPublic(String named, boolean inPackage) implements Unwritable {}

  /** The annotation as written, each member in the order it was written. */
  static AnnotationSpec copyOf(AnnotationMirror annotation) {
    // javapoet writes each value, one block per array element; only an empty array and a nested
    // annotation, which may hold one, are written here instead.
    Map<String, List<CodeBlock>> written = AnnotationSpec.get(annotation).members();
    AnnotationSpec.Builder copy =
        AnnotationSpec.builder(
            ClassName.get((TypeElement) annotation.getAnnotationType().asElement()));
    annotation
        .getElementValues()
        .forEach(
            (member, value) -> {
              String name = member.getSimpleName().toString();
              List<CodeBlock> blocks = written.getOrDefault(name, List.of());
              value.accept(
                  new SimpleAnnotationValueVisitor14<Void, Void>() {
                    @Override
                    protected Void defaultAction(Object unusedValue, Void unused) {
                      copy.addMember(name, blockOf(value, blocks.getFirst()));
                      return null;
                    }

                    @Override
                    public Void visitArray(List<? extends AnnotationValue> values, Void unused) {
                      if (values.isEmpty()) {
                        copy.addMember(name, EMPTY_ARRAY);
                      }
                      for (int i = 0; i < values.size(); i++) {
                        copy.addMember(name, blockOf(values.get(i), blocks.get(i)));
                      }
                      return null;
                    }
                  },
                  null);
            });
    return copy.build();
  }

  /** One value as written: javapoet's block, or a nested annotation copied by {@link #copyOf}. */
  private static CodeBlock blockOf(AnnotationValue value, CodeBlock written) {
    return value.accept(
        new SimpleAnnotationValueVisitor14<CodeBlock, Void>(written) {
          @Override
          public CodeBlock visitAnnotation(AnnotationMirror nested, Void unused) {
            return CodeBlock.of("$L", copyOf(nested));
          }
        },
        null);
  }

  /**
   * The annotations one generated declaration carries, each as written, with the warnings their
   * deprecated parts would draw there suppressed, together with {@code drawn}, what the rest of the
   * declaration draws, such as a deprecated method it overrides or a deprecated type it names.
   */
  static List<AnnotationSpec> copiesOf(
      List<? extends AnnotationMirror> annotations,
      Place place,
      String targetPackage,
      Elements elements,
      Types types,
      Set<Lint> drawn) {
    return copiesOf(
        annotations, place, targetPackage, elements, types, AnnotationSpecs::copyOf, drawn);
  }

  /**
   * The annotations one generated declaration carries, each written by {@code copy}, with the
   * warnings their deprecated parts would draw there suppressed on that declaration. The
   * suppression covers the whole declaration, as {@code @SuppressWarnings} does. A deprecation
   * belongs where the annotation is written, as javac reports it there, so the copy keeps the
   * annotation, which Spring reads, and drops only the warning. A {@code @SuppressWarnings} the
   * declaration already carries takes the categories in, since a declaration can carry only one.
   *
   * <p>An annotation the package cannot write is left out. The processor refuses the client first
   * for one Spring could read, which would change the request; an annotation Spring never reads is
   * the compiler's alone, and leaving it out changes nothing Spring sends. In source, an annotation
   * javac could not resolve waits for the round that brings its type, so none is left out here that
   * a later round would have resolved.
   */
  static List<AnnotationSpec> copiesOf(
      List<? extends AnnotationMirror> annotations,
      Place place,
      String targetPackage,
      Elements elements,
      Types types,
      Function<AnnotationMirror, AnnotationSpec> copy) {
    return copiesOf(annotations, place, targetPackage, elements, types, copy, Set.of());
  }

  private static List<AnnotationSpec> copiesOf(
      List<? extends AnnotationMirror> annotations,
      Place place,
      String targetPackage,
      Elements elements,
      Types types,
      Function<AnnotationMirror, AnnotationSpec> copy,
      Set<Lint> drawn) {
    Walk walk = new Walk(targetPackage, elements, types);
    record Reading(AnnotationMirror annotation, Writability writability) {}
    List<Reading> readings =
        annotations.stream()
            .map(annotation -> new Reading(annotation, walk.at(place, annotation)))
            .toList();
    // In name order, as the enum declares them, so the copy reads the same on every run.
    Set<Lint> warnings =
        Stream.concat(
                drawn.stream(),
                readings.stream()
                    .flatMap(
                        reading ->
                            reading.writability() instanceof Writable writable
                                ? writable.warnings().stream()
                                : Stream.empty()))
            .collect(Lint.inNameOrder());
    List<AnnotationSpec> copies =
        readings.stream()
            .filter(reading -> reading.writability() instanceof Writable)
            .map(reading -> copy.apply(reading.annotation()))
            .toList();
    return suppressing(warnings, copies);
  }

  /**
   * One declaration's annotations with the given lint categories suppressed on it: merged into the
   * {@code @SuppressWarnings} among them, after the categories it names, or added after them where
   * there is none, since a declaration can carry only one. With no categories, the annotations as
   * they are.
   *
   * @param warnings the categories the declaration draws, written in name order
   * @param annotations the annotations the declaration carries otherwise, in the order written
   * @return the annotations to write
   */
  static List<AnnotationSpec> suppressing(Set<Lint> warnings, List<AnnotationSpec> annotations) {
    if (warnings.isEmpty()) {
      return annotations;
    }
    List<CodeBlock> wanted =
        warnings.stream().collect(Lint.inNameOrder()).stream()
            .map(warning -> CodeBlock.of("$S", warning.category()))
            .toList();
    if (annotations.stream().noneMatch(AnnotationSpecs::isSuppressWarnings)) {
      return Stream.concat(annotations.stream(), Stream.of(suppressWarnings(wanted))).toList();
    }
    return annotations.stream()
        .map(
            annotation ->
                isSuppressWarnings(annotation)
                    ? suppressWarnings(
                        Stream.concat(
                                annotation.members().getOrDefault("value", List.of()).stream()
                                    .filter(block -> !block.equals(EMPTY_ARRAY)),
                                wanted.stream())
                            .toList())
                    : annotation)
        .toList();
  }

  private static boolean isSuppressWarnings(AnnotationSpec annotation) {
    return annotation.type().equals(SUPPRESS_WARNINGS);
  }

  /**
   * {@code @SuppressWarnings} naming each category once, in the order given. A {@code CodeBlock} is
   * equal to another that reads the same.
   */
  private static AnnotationSpec suppressWarnings(List<CodeBlock> categories) {
    AnnotationSpec.Builder builder = AnnotationSpec.builder(SUPPRESS_WARNINGS);
    for (CodeBlock category : categories.stream().distinct().toList()) {
      builder.addMember("value", category);
    }
    return builder.build();
  }

  /**
   * Whether {@code targetPackage} can write the annotation at {@code place}, and what writing it
   * there draws. A part that cannot be written decides it, the first met in the order written: the
   * annotation's type, its shape on this classpath, the place, then each member and its value. A
   * deprecation is read as {@link Deprecations#drawnBy} reads it: from {@code @Deprecated}, and
   * from the mark javac keeps for a javadoc {@code @deprecated} tag, in source and in a class file
   * alike.
   *
   * @param types the round's type utilities, which read a class value against its member's bound
   */
  static Writability writabilityIn(
      AnnotationMirror annotation,
      Place place,
      String targetPackage,
      Elements elements,
      Types types) {
    return new Walk(targetPackage, elements, types).at(place, annotation);
  }

  /**
   * Whether {@code targetPackage} can write the type-use annotation with no warning: one the client
   * restates is kept only then. A deprecation is read as {@link #writabilityIn} reads it, a javadoc
   * tag included.
   */
  static boolean writesCleanlyIn(
      AnnotationMirror annotation, String targetPackage, Elements elements, Types types) {
    return writabilityIn(annotation, Place.TYPE_USE, targetPackage, elements, types)
            instanceof Writable writable
        && writable.warnings().isEmpty();
  }

  /**
   * One reading: the package the copy is written into, the round's element utilities, which read a
   * deprecation, and its type utilities, which read a class value against its member's bound.
   *
   * <p>hkj-processor's {@code ProcessorUtils.writable} keeps the same rules for the type-use
   * annotations generated optics restate, in the forms that take {@code Types} and {@code
   * Elements}, and its {@code writableTypeUse} reads {@code @Target} as {@link Place} does, apart
   * from three differences: it answers only yes or no, where this gives the reason a refusal names;
   * it needs no check that a member is declared, since a member javac made up has no type, which no
   * value fits; and it leaves off an annotation that leaves to its default a member typed as an
   * enum this classpath lacks, which {@code missingIn} lets through. A change to one belongs in the
   * other.
   */
  private record Walk(String targetPackage, Elements elements, Types types) {

    /** An annotation copied onto {@code place}, which its type has to admit. */
    Writability at(Place place, AnnotationMirror annotation) {
      DeclaredType type = annotation.getAnnotationType();
      return readingOf(
          annotation, Stream.of(ofType(type), shapeOf(type, annotation), placeOf(type, place)));
    }

    /**
     * An annotation written as the value of another's member, where its type's {@code @Target}
     * plays no part.
     */
    Writability nested(AnnotationMirror annotation) {
      DeclaredType type = annotation.getAnnotationType();
      return readingOf(annotation, Stream.of(ofType(type), shapeOf(type, annotation)));
    }

    /** The annotation's own parts, then each member written and its value. */
    private Writability readingOf(AnnotationMirror annotation, Stream<Writability> own) {
      DeclaredType type = annotation.getAnnotationType();
      return Stream.of(
              own,
              annotation.getElementValues().entrySet().stream()
                  .map(
                      entry ->
                          memberOf(type, entry.getKey())
                              .and(
                                  ofValue(
                                      entry.getValue(),
                                      entry.getKey(),
                                      entry.getKey().getReturnType()))))
          .flatMap(parts -> parts)
          .reduce(CLEAN, Writability::and);
    }

    /**
     * Whether the annotation type on this classpath can take the annotation as written: it is an
     * annotation interface still, each member it declares with no default is set, and each member
     * left to its default has a type this classpath has. javac reads the type of every member, set
     * or not, where it compiles the copy, though a class file holds only the values set; one it
     * lacks fails the build with no file or line to it. A member defaulting to constants of an enum
     * it lacks draws only a warning there, so {@link #missingIn} lets it through.
     */
    private Writability shapeOf(DeclaredType type, AnnotationMirror annotation) {
      if (type.getKind() != TypeKind.DECLARED) {
        return CLEAN;
      }
      Element element = type.asElement();
      if (element.getKind() != ElementKind.ANNOTATION_TYPE) {
        return new Skewed(nameOf(element), "is no longer an annotation interface");
      }
      return ElementFilter.methodsIn(element.getEnclosedElements()).stream()
          .filter(member -> !annotation.getElementValues().containsKey(member))
          .map(
              member ->
                  member.getDefaultValue() == null
                      ? new Skewed(
                          nameOf(element),
                          "declares " + member.getSimpleName() + "() with no default")
                      : missingIn(member))
          .reduce(CLEAN, Writability::and);
    }

    /**
     * A member left to its default whose type, or array component, this classpath lacks. One that
     * defaults to constants of an enum the classpath lacks, one or an array of them, is the
     * exception: javac warns of them where it reads the annotation, copied or not, and compiles the
     * copy.
     */
    private static Writability missingIn(ExecutableElement member) {
      TypeMirror type = member.getReturnType();
      TypeMirror component = type instanceof ArrayType array ? array.getComponentType() : type;
      return component.getKind() == TypeKind.ERROR && !namesConstants(member.getDefaultValue())
          ? new Missing(
              component.toString(),
              Optional.of(
                  "in the type of "
                      + member.getSimpleName()
                      + "(), which @"
                      + nameOf(member.getEnclosingElement())
                      + " leaves to its default"))
          : CLEAN;
    }

    /**
     * Whether a default names enum constants alone: one, or an array of at least one. javac only
     * warns of a constant of an enum it lacks; an empty array gives it nothing to read the type
     * from, and fails.
     */
    private static boolean namesConstants(AnnotationValue value) {
      return value.getValue() instanceof List<?> values
          ? !values.isEmpty()
              && values.stream()
                  .allMatch(
                      element -> ((AnnotationValue) element).getValue() instanceof VariableElement)
          : value.getValue() instanceof VariableElement;
    }

    /**
     * Whether the annotation type on this classpath admits {@code place}. One javac could not
     * resolve has no {@code @Target} to read, and is missing besides. One whose {@code @Target}
     * names a constant this JDK's {@code ElementType} lacks admits no place, whichever else it
     * names, and is reported for that constant.
     */
    private Writability placeOf(DeclaredType type, Place place) {
      if (type.getKind() != TypeKind.DECLARED) {
        return CLEAN;
      }
      Element element = type.asElement();
      Optional<List<String>> kinds = Place.targetOf(element);
      return kinds
          .flatMap(Place::unknownIn)
          .<Writability>map(kind -> new UnknownTargetKind(nameOf(element), kind))
          .orElseGet(
              () ->
                  place.admits(kinds)
                      ? CLEAN
                      : new Skewed(nameOf(element), "no longer applies to " + place.described));
    }

    /**
     * A member written: one the annotation type on this classpath declares, and whether it is
     * deprecated. javac makes up a member a class file names that the type lacks.
     */
    private Writability memberOf(DeclaredType type, ExecutableElement member) {
      return type.getKind() == TypeKind.DECLARED
              && !type.asElement().getEnclosedElements().contains(member)
          ? new Skewed(nameOf(type.asElement()), "has no member " + member.getSimpleName() + "()")
          : deprecationOf(member);
    }

    /**
     * A value, read against the type its member declares, as javac would take it written in source.
     * A class file written against another version of the annotation type can hold a value the
     * member on this classpath declares otherwise: one javac accepts as written, such as an {@code
     * int} where the member is now a {@code long}, an {@code int} that fits where it is now a
     * {@code byte}, or a single value where it is now an array of its kind, is copied as it stands.
     *
     * <p>In source, javac hands over a class literal or a constant it could not resolve as a mark
     * that visits as a string but, unlike a string, is not written in quotes.
     */
    private Writability ofValue(
        AnnotationValue value, ExecutableElement member, TypeMirror declared) {
      if (unresolvedMark(value)) {
        return new Unresolved(nameOf(member.getEnclosingElement()), member.toString());
      }
      if (declared instanceof ArrayType array && !(value.getValue() instanceof List)) {
        return ofValue(value, member, array.getComponentType());
      }
      // A member this classpath declares with a type it lacks cannot be written whatever its value,
      // as hkj-processor's twin leaves it off.
      if (declared.getKind() == TypeKind.ERROR) {
        return new Missing(declared.toString());
      }
      // javac makes up a member a class file sets that the type lacks, typed as null; that member
      // is reported on its own.
      Writability otherType =
          declared.getKind() == TypeKind.NULL
              ? CLEAN
              : new Skewed(
                  nameOf(member.getEnclosingElement()),
                  "declares " + member.getSimpleName() + "() as another type");
      return value.accept(
          new SimpleAnnotationValueVisitor14<Writability, Void>(CLEAN) {
            @Override
            public Writability visitBoolean(boolean value, Void unused) {
              return widens(TypeKind.BOOLEAN, declared.getKind()) ? CLEAN : otherType;
            }

            @Override
            public Writability visitByte(byte value, Void unused) {
              return widens(TypeKind.BYTE, declared.getKind()) || fits(value, declared.getKind())
                  ? CLEAN
                  : otherType;
            }

            @Override
            public Writability visitChar(char value, Void unused) {
              return widens(TypeKind.CHAR, declared.getKind()) || fits(value, declared.getKind())
                  ? CLEAN
                  : otherType;
            }

            @Override
            public Writability visitShort(short value, Void unused) {
              return widens(TypeKind.SHORT, declared.getKind()) || fits(value, declared.getKind())
                  ? CLEAN
                  : otherType;
            }

            @Override
            public Writability visitInt(int value, Void unused) {
              return widens(TypeKind.INT, declared.getKind()) || fits(value, declared.getKind())
                  ? CLEAN
                  : otherType;
            }

            @Override
            public Writability visitLong(long value, Void unused) {
              return widens(TypeKind.LONG, declared.getKind()) ? CLEAN : otherType;
            }

            @Override
            public Writability visitFloat(float value, Void unused) {
              return widens(TypeKind.FLOAT, declared.getKind()) ? CLEAN : otherType;
            }

            @Override
            public Writability visitDouble(double value, Void unused) {
              return widens(TypeKind.DOUBLE, declared.getKind()) ? CLEAN : otherType;
            }

            @Override
            public Writability visitString(String string, Void unused) {
              return isNamed(declared, "java.lang.String") ? CLEAN : otherType;
            }

            @Override
            public Writability visitType(TypeMirror type, Void unused) {
              if (!isNamed(declared, "java.lang.Class")) {
                return otherType;
              }
              Writability named = ofType(type);
              DeclaredType classType = (DeclaredType) declared;
              if (!(named instanceof Writable) || unbounded(classType)) {
                return named;
              }
              // javac cannot read the bound where it names a type this classpath lacks, or meets
              // one
              // in the search between the class value and its bound: it says that type is missing
              // where it compiles the copy. Asking javac first would throw where it completes it.
              Optional<Missing> missing = missingBehind(classType, type, member);
              if (missing.isPresent()) {
                return missing.get();
              }
              if (takesClassOf(classType, type)) {
                return named;
              }
              // javac found the class, but cannot read a type argument of it the bound needs, as
              // for Holder<Gone> against Holder<? extends CharSequence>; isAssignable answers no.
              Optional<Missing> inArguments = missingInArgumentsBehind(classType, type);
              return inArguments.isPresent()
                  ? inArguments.get()
                  : new Skewed(
                      nameOf(member.getEnclosingElement()),
                      "declares "
                          + member.getSimpleName()
                          + "() as "
                          + member.getReturnType()
                          + ", which does not take "
                          + type
                          + ".class");
            }

            @Override
            public Writability visitEnumConstant(VariableElement constant, Void unused) {
              // An enum javac could not resolve still names its constant, under an unresolved type,
              // and a constant the enum on this classpath lacks is one javac made up.
              TypeMirror enumType = constant.getEnclosingElement().asType();
              if (enumType.getKind() == TypeKind.ERROR) {
                return new Missing(enumType.toString());
              }
              if (!sameElement(declared, constant.getEnclosingElement())) {
                return otherType;
              }
              return constant.getKind() == ElementKind.ENUM_CONSTANT
                  ? nestingOf(constant)
                  : new Skewed(
                      nameOf(constant.getEnclosingElement()),
                      "has no constant " + constant.getSimpleName());
            }

            @Override
            public Writability visitAnnotation(AnnotationMirror nested, Void unused) {
              return nested.getAnnotationType().getKind() == TypeKind.ERROR
                      || sameElement(declared, nested.getAnnotationType().asElement())
                  ? nested(nested)
                  : otherType;
            }

            @Override
            public Writability visitArray(List<? extends AnnotationValue> values, Void unused) {
              if (!(declared instanceof ArrayType array)) {
                return otherType;
              }
              return values.stream()
                  .map(element -> ofValue(element, member, array.getComponentType()))
                  .reduce(CLEAN, Writability::and);
            }
          },
          null);
    }

    /**
     * Whether a member declared {@code declared}, {@code Class} or an invocation of it, takes the
     * class literal of {@code type}, as javac decides where the copy is written: the literal's
     * type, {@code Class<Integer>} for {@code int.class} and {@code Class<Void>} for {@code
     * void.class}, is assignable to it. A narrowed bound, or a class that no longer extends it, is
     * one a class file compiled against another version can hold.
     */
    private boolean takesClassOf(DeclaredType declared, TypeMirror type) {
      return types.isAssignable(
          types.getDeclaredType((TypeElement) declared.asElement(), literalOf(type)), declared);
    }

    /**
     * The type argument of a class literal's type: {@code Integer} for {@code int.class}, {@code
     * Void} for {@code void.class}, and the erasure of any other.
     */
    private TypeMirror literalOf(TypeMirror type) {
      return type.getKind() == TypeKind.VOID
          ? elements.getTypeElement("java.lang.Void").asType()
          : type.getKind().isPrimitive()
              ? types.boxedClass((PrimitiveType) type).asType()
              : types.erasure(type);
    }

    /**
     * Whether a member typed {@code Class} takes any class: raw, or with an unbounded wildcard. Its
     * bound needs no reading, and neither do the class's supertypes.
     */
    private static boolean unbounded(DeclaredType declared) {
      return declared.getTypeArguments().stream()
          .allMatch(
              argument ->
                  argument instanceof WildcardType wildcard
                      && wildcard.getExtendsBound() == null
                      && wildcard.getSuperBound() == null);
    }

    /**
     * The first type this classpath lacks that {@code member} names in its bound, or that javac
     * meets searching between the class value and its bound, before the class it looks for. Each is
     * read by its kind, which completes nothing.
     */
    private Optional<Missing> missingBehind(
        DeclaredType declared, TypeMirror type, ExecutableElement member) {
      Optional<Missing> inBound =
          partsOf(declared)
              .filter(part -> part.getKind() == TypeKind.ERROR)
              .findFirst()
              .map(
                  part ->
                      new Missing(
                          part.toString(),
                          Optional.of(
                              "in the bound of "
                                  + member.getSimpleName()
                                  + "(), which @"
                                  + nameOf(member.getEnclosingElement())
                                  + " declares")));
      if (inBound.isPresent()) {
        return inBound;
      }
      return searchFor(declared, literalOf(type))
          .flatMap(
              search ->
                  search
                      .firstMet()
                      .filter(met -> met.getKind() == TypeKind.ERROR)
                      .map(
                          met ->
                              new Missing(
                                  met.toString(), Optional.of("a supertype of " + search.from()))));
    }

    /**
     * The first type this classpath lacks among the type arguments of the supertype javac finds
     * where it reads a class value against its member's bound, for the reason a refusal gives once
     * javac has answered no. It names the first, which is the one to add where the bound needs it,
     * though in some generic shapes the bound turns on another argument. hkj-processor has no twin:
     * it leaves the annotation off for either reason.
     */
    private Optional<Missing> missingInArgumentsBehind(DeclaredType declared, TypeMirror type) {
      return searchFor(declared, literalOf(type))
          .flatMap(
              search ->
                  search
                      .firstMet()
                      .flatMap(
                          met ->
                              partsOf(met)
                                  .filter(part -> part.getKind() == TypeKind.ERROR)
                                  .findFirst())
                      .map(
                          part ->
                              new Missing(
                                  part.toString(),
                                  Optional.of("in a supertype of " + search.from()))));
    }

    /**
     * Where javac looks for one class among another's supertypes, to read a class value against its
     * member's bound: for the class an extends bound names among the value's supertypes, or for the
     * value among the supertypes of the class a super bound names. Each side is read past as many
     * array levels as both have. It looks nowhere for an exact type argument, which it checks
     * another way; nor for {@code Object}, which every class extends; nor where an array is left on
     * one side only, which javac reads by an array's own supertypes, always present, or answers no
     * to; nor where either side is a primitive.
     */
    private static Optional<ClassSearch> searchFor(DeclaredType declared, TypeMirror literal) {
      Optional<WildcardType> wildcard =
          declared.getTypeArguments().stream()
              .findFirst()
              .filter(argument -> argument.getKind() == TypeKind.WILDCARD)
              .map(WildcardType.class::cast);
      if (wildcard.isEmpty()) {
        return Optional.empty();
      }
      TypeMirror extendsBound = wildcard.get().getExtendsBound();
      TypeMirror superBound = wildcard.get().getSuperBound();
      // The search runs from the lower type to the upper one. A wildcard that reaches here has a
      // bound: an unbounded one takes any class, and is answered before.
      TypeMirror from = extendsBound != null ? literal : superBound;
      TypeMirror to = extendsBound != null ? extendsBound : literal;
      while (from.getKind() == TypeKind.ARRAY && to.getKind() == TypeKind.ARRAY) {
        from = ((ArrayType) from).getComponentType();
        to = ((ArrayType) to).getComponentType();
      }
      if (from.getKind() != TypeKind.DECLARED || to.getKind() != TypeKind.DECLARED) {
        return Optional.empty();
      }
      TypeElement sought = (TypeElement) ((DeclaredType) to).asElement();
      return sought.getQualifiedName().contentEquals("java.lang.Object")
          ? Optional.empty()
          : Optional.of(new ClassSearch(from, sought));
    }

    /** A search javac makes: for {@code sought} among the supertypes of {@code from}. */
    private record ClassSearch(TypeMirror from, TypeElement sought) {

      /** What javac meets first in this search, as {@link Walk#firstMet} reads it. */
      Optional<TypeMirror> firstMet() {
        return Walk.firstMet(from, sought, sought.getKind().isInterface(), new HashSet<>());
      }
    }

    /**
     * What javac meets first, looking for {@code sought} among the supertypes of {@code type} in
     * its own order: the class itself, then its superclass's line, then, where {@code sought} is an
     * interface, each interface in the order declared. A type the classpath lacks is met where
     * javac would have to complete it, which fails the build; one past the class sought is never
     * read. Nothing is met where the class is not among them at all. Each class is read once: one
     * met again adds nothing it did not add the first time, and class files of two versions can
     * form a cycle, which javac reports, if at all, only after the processors run.
     */
    private static Optional<TypeMirror> firstMet(
        TypeMirror type, Element sought, boolean interfaces, Set<Element> visited) {
      if (type.getKind() == TypeKind.ERROR) {
        return Optional.of(type);
      }
      if (type.getKind() != TypeKind.DECLARED) {
        return Optional.empty();
      }
      TypeElement element = (TypeElement) ((DeclaredType) type).asElement();
      if (element.equals(sought)) {
        return Optional.of(type);
      }
      if (!visited.add(element)) {
        return Optional.empty();
      }
      return Stream.concat(
              Stream.of(element.getSuperclass()),
              interfaces ? element.getInterfaces().stream() : Stream.empty())
          .map(supertype -> firstMet(supertype, sought, interfaces, visited))
          .flatMap(Optional::stream)
          .findFirst();
    }

    /** A type and every type it is written with: its arguments, their bounds and components. */
    private static Stream<TypeMirror> partsOf(TypeMirror type) {
      // Dispatched on the kind, as TypeNames' walk is, not on the interface a mirror implements.
      Stream<TypeMirror> inner =
          switch (type.getKind()) {
            case DECLARED, ERROR ->
                ((DeclaredType) type).getTypeArguments().stream().map(TypeMirror.class::cast);
            case ARRAY -> Stream.of(((ArrayType) type).getComponentType());
            case WILDCARD ->
                Stream.of(
                        ((WildcardType) type).getExtendsBound(),
                        ((WildcardType) type).getSuperBound())
                    .filter(Objects::nonNull);
            default -> Stream.empty();
          };
      return Stream.concat(Stream.of(type), inner.flatMap(Walk::partsOf));
    }

    /**
     * A type: resolved, with every type in its nesting visible from the package. A primitive can be
     * written, and an array where its component can.
     */
    private Writability ofType(TypeMirror type) {
      return switch (type.getKind()) {
        case DECLARED -> nestingOf(((DeclaredType) type).asElement());
        case ARRAY -> ofType(((ArrayType) type).getComponentType());
        case ERROR -> new Missing(type.toString());
        default -> CLEAN;
      };
    }

    /** An element and each type it is nested in: visible from the package, and whether current. */
    private Writability nestingOf(Element element) {
      return Stream.iterate(
              element,
              current -> current.getKind() != ElementKind.PACKAGE,
              Element::getEnclosingElement)
          .map(this::visibilityOf)
          .reduce(CLEAN, Writability::and);
    }

    private Writability visibilityOf(Element element) {
      Set<Modifier> modifiers = element.getModifiers();
      boolean inPackage = packageOf(element).equals(targetPackage);
      return modifiers.contains(Modifier.PRIVATE)
              || (!modifiers.contains(Modifier.PUBLIC) && !inPackage)
          ? new NotPublic(nameOf(element), inPackage)
          : deprecationOf(element);
    }

    /** The warning writing an element draws: none, or the one its deprecation says. */
    private Writability deprecationOf(Element element) {
      return new Writable(Deprecations.drawnBy(Stream.of(element), elements));
    }
  }

  private static boolean isNamed(TypeMirror type, String qualifiedName) {
    return type.getKind() == TypeKind.DECLARED
        && ((TypeElement) ((DeclaredType) type).asElement())
            .getQualifiedName()
            .contentEquals(qualifiedName);
  }

  private static boolean sameElement(TypeMirror type, Element element) {
    return type.getKind() == TypeKind.DECLARED && ((DeclaredType) type).asElement().equals(element);
  }

  /**
   * Whether a value of one primitive kind can be written where a member declares another: the same
   * kind, or a widening javac applies to a constant written in source.
   */
  private static boolean widens(TypeKind from, TypeKind to) {
    return from == to
        || switch (from) {
          case BYTE -> WIDER_THAN_BYTE.contains(to);
          case SHORT, CHAR -> WIDER_THAN_SHORT.contains(to);
          case INT -> WIDER_THAN_INT.contains(to);
          case LONG -> WIDER_THAN_LONG.contains(to);
          case FLOAT -> to == TypeKind.DOUBLE;
          default -> false;
        };
  }

  /**
   * Whether an integral constant fits a member declared {@code byte}, {@code short} or {@code
   * char}, where javac narrows a constant written in source.
   */
  private static boolean fits(int value, TypeKind to) {
    return switch (to) {
      case BYTE -> value == (byte) value;
      case SHORT -> value == (short) value;
      case CHAR -> value == (char) value;
      default -> false;
    };
  }

  private static final Set<TypeKind> WIDER_THAN_LONG = Set.of(TypeKind.FLOAT, TypeKind.DOUBLE);
  private static final Set<TypeKind> WIDER_THAN_INT =
      Set.of(TypeKind.LONG, TypeKind.FLOAT, TypeKind.DOUBLE);
  private static final Set<TypeKind> WIDER_THAN_SHORT =
      Set.of(TypeKind.INT, TypeKind.LONG, TypeKind.FLOAT, TypeKind.DOUBLE);
  private static final Set<TypeKind> WIDER_THAN_BYTE =
      Set.of(TypeKind.SHORT, TypeKind.INT, TypeKind.LONG, TypeKind.FLOAT, TypeKind.DOUBLE);

  /** A type's qualified name, or a member's, such as an enum constant, under its type's. */
  private static String nameOf(Element element) {
    return element instanceof TypeElement type
        ? type.getQualifiedName().toString()
        : nameOf(element.getEnclosingElement()) + "." + element.getSimpleName();
  }

  /** The package a type is declared in, walked out from the type itself. */
  private static String packageOf(Element element) {
    Element current = element;
    while (current.getKind() != ElementKind.PACKAGE) {
      current = current.getEnclosingElement();
    }
    return ((PackageElement) current).getQualifiedName().toString();
  }

  /**
   * Whether an annotation value is javac's mark for one it could not resolve. In source, javac
   * hands over a class literal or a constant it could not resolve as a mark that visits as a string
   * but, unlike a string, is not written in quotes. hkj-processor's {@code
   * ProcessorUtils.unresolvedMark} answers the same way; a change to one belongs in the other.
   */
  static boolean unresolvedMark(AnnotationValue value) {
    return value.getValue() instanceof String && !value.toString().startsWith("\"");
  }
}
