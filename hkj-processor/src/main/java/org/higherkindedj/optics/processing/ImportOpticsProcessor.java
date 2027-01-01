// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing;

import com.google.auto.service.AutoService;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.Processor;
import javax.annotation.processing.RoundEnvironment;
import javax.annotation.processing.SupportedAnnotationTypes;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.PackageElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.TypeParameterElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import javax.tools.Diagnostic;
import org.higherkindedj.optics.annotations.ImportOptics;
import org.higherkindedj.optics.processing.external.ExternalLensGenerator;
import org.higherkindedj.optics.processing.external.ExternalPrismGenerator;
import org.higherkindedj.optics.processing.external.SpecAnalysis;
import org.higherkindedj.optics.processing.external.SpecHierarchy;
import org.higherkindedj.optics.processing.external.SpecInterfaceAnalyser;
import org.higherkindedj.optics.processing.external.SpecInterfaceGenerator;
import org.higherkindedj.optics.processing.external.TypeAnalysis;
import org.higherkindedj.optics.processing.external.TypeKindAnalyser;
import org.higherkindedj.optics.processing.internal.Diagnostics;
import org.higherkindedj.optics.processing.internal.HiddenTypes;
import org.higherkindedj.optics.processing.internal.InterfaceMembers;
import org.higherkindedj.optics.processing.internal.Reachability;
import org.higherkindedj.optics.processing.internal.Reachability.Crossing;
import org.higherkindedj.optics.processing.spi.TraversableGenerator;
import org.higherkindedj.optics.processing.util.ProcessorUtils;

/**
 * Annotation processor for {@link ImportOptics}.
 *
 * <p>This processor generates optics for external types that you do not own. It supports two modes:
 *
 * <h2>1. Package/Type Annotation with Class List</h2>
 *
 * <p>When applied to a package (via {@code package-info.java}) or type with a class list, it
 * analyses each referenced class and generates appropriate optics:
 *
 * <ul>
 *   <li>Records → Lens per component (in {@code <TypeName>Lenses.java})
 *   <li>Sealed interfaces → Prism per permitted subtype (in {@code <TypeName>Prisms.java})
 *   <li>Enums → Prism per constant (in {@code <TypeName>Prisms.java})
 *   <li>Classes with wither methods → Lens per wither (in {@code <TypeName>Lenses.java})
 * </ul>
 *
 * <h2>2. Spec Interface</h2>
 *
 * <p>When applied to an interface extending {@code OpticsSpec<S>}, itself or through another
 * interface, it generates a utility class implementing the optics defined by the interface's
 * abstract methods, those it inherits from the interfaces it extends included. This supports:
 *
 * <ul>
 *   <li>Explicit copy strategies: {@code @ViaBuilder}, {@code @Wither}, {@code @ViaConstructor},
 *       {@code @ViaCopyAndSet}
 *   <li>Prism hints: {@code @InstanceOf}, {@code @MatchWhen}
 *   <li>Traversal hints: {@code @TraverseWith}, {@code @ThroughField}
 * </ul>
 */
@AutoService(Processor.class)
@SupportedAnnotationTypes("org.higherkindedj.optics.annotations.ImportOptics")
public class ImportOpticsProcessor extends AbstractProcessor {

  /** What makes a class one with wither methods, for the refusals that find none. */
  private static final String WITHER_METHODS_ARE =
      "A class has wither methods when a public 'withX' hands back the class, under its own type"
          + " arguments, as a subtype, or as a retag the call infers back to it, beside a public"
          + " 'x()', 'getX()' or 'isX()' returning exactly what 'withX' takes. A name that runs on"
          + " in lower case after 'with', such as 'withdraw', is a word rather than a wither, and"
          + " 'with2D' pairs nothing, since its lens would be named '2D', which no method can be.";

  @Override
  public SourceVersion getSupportedSourceVersion() {
    return SourceVersion.latestSupported();
  }

  /** Creates a new ImportOpticsProcessor. */
  public ImportOpticsProcessor() {}

  private static final String IMPORT_OPTICS_FQN =
      "org.higherkindedj.optics.annotations.ImportOptics";

  private static final String INSTANCE_OF_FQN = "org.higherkindedj.optics.annotations.InstanceOf";

  /** The importers met but not processed yet: arriving this round, or waiting for a type. */
  private final Set<WaitingImporters.Key> unprocessed = new LinkedHashSet<>();

  /**
   * The qualified names of the top-level types the rounds so far brought as root elements. javac
   * hides one a class file names where another processor writes it (see {@link HiddenTypes}).
   */
  private final Set<String> brought = new HashSet<>();

  /** The classes the importers read this round generate (see {@link #companionNames}). */
  private final Set<String> companions = new HashSet<>();

  /** The traversal generators on the processor path, loaded once. */
  private final List<TraversableGenerator> generators = new ArrayList<>();

  @Override
  public synchronized void init(ProcessingEnvironment processingEnv) {
    super.init(processingEnv);
    generators.addAll(
        GeneratorRegistry.load(
            processingEnv.getElementUtils(),
            getClass().getClassLoader(),
            processingEnv.getMessager()));
  }

  /**
   * Processes each importer once every type it names resolves. One naming a type another processor
   * has not written yet waits for a later round (see {@link WaitingImporters}), as does a spec that
   * needs a supertype a class file names (see {@link #waitsForSupertype}) or a type it compares
   * lacks (see {@link #waitsForCompared}), or one whose mix-in, read from a class file, names a
   * type javac has not found.
   */
  @Override
  public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
    Elements elements = processingEnv.getElementUtils();
    roundEnv
        .getElementsAnnotatedWith(ImportOptics.class)
        .forEach(element -> unprocessed.add(WaitingImporters.Key.of(elements, element)));
    ElementFilter.typesIn(roundEnv.getRootElements())
        .forEach(type -> brought.add(type.getQualifiedName().toString()));
    // A file written in the last round draws a warning. An importer still waiting there names a
    // type that never resolved, or was cut short by an error that ended the rounds early; javac
    // reports both, but for a type only a class file names, which javac does not report. So a spec
    // held for a supertype of that kind is read there after all, to report what it lacks: it is
    // held only because it cannot be read, and writes nothing. One held for a type its mix-in names
    // is refused there for that type.
    boolean over = roundEnv.processingOver();
    if (over && roundEnv.errorRaised()) {
      return true;
    }
    List<Element> importers = unprocessed.stream().map(key -> key.in(elements)).toList();
    companions.clear();
    companions.addAll(companionNames(importers));
    WaitingImporters waiting = waitingImporters();
    for (Element element : importers) {
      // ImportOptics is not @Inherited, so every element met carries it itself.
      AnnotationMirror importOptics = ProcessorUtils.findAnnotation(element, IMPORT_OPTICS_FQN);
      List<AnnotationValue> listed = listedClasses(importOptics);
      Optional<WaitingImporters.Missing> missing = waiting.missingFrom(element, listed);
      if (missing.isPresent()) {
        if (over) {
          refuseMissing(element, missing.get());
        }
      } else if (!waiting.waits(element, listed)
          && !waitsForCompared(waiting, element, importOptics)
          && waitsForSupertype(element, importOptics) == over) {
        unprocessed.remove(WaitingImporters.Key.of(elements, element));
        importFrom(element, importOptics);
      }
    }
    return true;
  }

  /**
   * Refuses a spec one of whose mix-ins, read from a class file, names a type no round brought.
   * javac reports nothing for one an optic or its annotation names there, and the optic could not
   * be written.
   */
  private void refuseMissing(Element spec, WaitingImporters.Missing missing) {
    String mixin = missing.mixin().getSimpleName().toString();
    // Only an interface is held for what its mix-ins name.
    List<TypeElement> extended = SpecHierarchy.extendedToReach((TypeElement) spec, missing.mixin());
    Diagnostics.error(
        processingEnv.getMessager(),
        spec,
        "@ImportOptics",
        "'"
            + spec.getSimpleName()
            + (extended.contains(missing.mixin())
                ? "' extends '"
                : "' inherits through " + Diagnostics.joinTypes(extended) + " from '")
            + mixin
            + "', which names '"
            + missing.type()
            + "', a type this compilation cannot find.",
        "A spec has the optics of each interface it extends, and '"
            + mixin
            + "' is read from a class file, so the types it names have to be on the compile"
            + " classpath too.",
        "Add the dependency that has '"
            + missing.type()
            + "' to the compile classpath"
            + SpecInterfaceAnalyser.orLeaveOff((TypeElement) spec, missing.mixin())
            + ".");
  }

  /**
   * The classes the given importers generate, by qualified and by simple name: a companion for each
   * class an importer lists, and a spec's own generated class. A missing type named like one of
   * them is written by this processor, so no importer waits for it.
   */
  private Set<String> companionNames(List<Element> importers) {
    Set<String> names = new HashSet<>();
    for (Element importer : importers) {
      AnnotationMirror importOptics = ProcessorUtils.findAnnotation(importer, IMPORT_OPTICS_FQN);
      String target = targetPackage(importOptics, defaultPackageOf(importer));
      generatedNames(processingEnv.getTypeUtils(), importer, importOptics)
          .forEach(simpleName -> addCompanion(names, target, simpleName));
    }
    return names;
  }

  /**
   * The simple names of the classes an importer generates: a spec's own generated class, and a
   * companion for each class it lists. The optics generators exempt them too (see {@link
   * WaitingOptics}), so a type one generates for may name a class an importer writes. An interface
   * that lists nothing imports nothing unless it is a spec, so it is named as one before the
   * interface that makes it one is written.
   *
   * @param types the type utilities of the compilation
   * @param importer the element carrying {@code @ImportOptics}
   * @param importOptics its annotation
   * @return the names, in the order the annotation gives them
   */
  static Stream<String> generatedNames(
      Types types, Element importer, AnnotationMirror importOptics) {
    Stream<String> spec =
        importer instanceof TypeElement type
                && type.getKind() == ElementKind.INTERFACE
                && (listedClasses(importOptics).isEmpty() || SpecHierarchy.isSpecInterface(type))
            ? Stream.of(SpecInterfaceGenerator.generatedClassName(type.getSimpleName().toString()))
            : Stream.empty();
    Stream<String> listed =
        listedClasses(importOptics).stream()
            .map(AnnotationValue::getValue)
            .filter(TypeMirror.class::isInstance)
            .map(entry -> types.asElement((TypeMirror) entry))
            .filter(TypeElement.class::isInstance)
            .map(entry -> entry.getSimpleName().toString())
            .flatMap(simpleName -> Stream.of(simpleName + "Lenses", simpleName + "Prisms"));
    return Stream.concat(spec, listed);
  }

  private static void addCompanion(Set<String> names, String targetPackage, String simpleName) {
    names.add(simpleName);
    names.add(targetPackage.isEmpty() ? simpleName : targetPackage + "." + simpleName);
  }

  /** The package an importer generates into when its annotation names none. */
  private String defaultPackageOf(Element importer) {
    return importer instanceof PackageElement pkg
        ? pkg.getQualifiedName().toString()
        : packageOf(importer);
  }

  private void importFrom(Element element, AnnotationMirror importOptics) {
    switch (element.getKind()) {
      case PACKAGE -> processPackage((PackageElement) element, importOptics);
      case INTERFACE, CLASS -> processImporter((TypeElement) element, importOptics);
      default -> reportPlacement(element);
    }
  }

  /**
   * Refuses {@code @ImportOptics} on a record, an enum or an annotation interface, naming which: to
   * the language each is a kind of class or interface, so the kind found is what tells them apart.
   */
  private void reportPlacement(Element element) {
    String kind =
        switch (element.getKind()) {
          case RECORD -> "record";
          case ENUM -> "enum";
          default -> "annotation interface";
        };
    Diagnostics.error(
        processingEnv.getMessager(),
        element,
        "@ImportOptics",
        "cannot be applied to " + kind + " '" + element.getSimpleName() + "'.",
        "It is read on a package-info.java, on a class or interface listing the types to import,"
            + " or on an interface extending OpticsSpec<S>, and not on "
            + (kind.equals("record") ? "a " : "an ")
            + kind
            + ".",
        "Move the annotation to a package-info.java, or to a class or interface that is not a"
            + " record, an enum or an annotation interface.");
  }

  private void processPackage(PackageElement pkg, AnnotationMirror importOptics) {
    List<AnnotationValue> listed = listedClasses(importOptics);
    if (listed.isEmpty()) {
      reportNothingImported(pkg, importOptics);
    } else {
      importListed(pkg, importOptics, listed, defaultPackageOf(pkg));
    }
  }

  /**
   * An interface extending {@code OpticsSpec<S>}, itself or through another, is a spec, and any
   * other class or interface listing classes imports them. A class listing none that reaches {@code
   * OpticsSpec} goes to the analyser, which says why it cannot be read as a spec. An interface
   * javac hides is refused, as javac shows none of the supertypes that tell a spec from one listing
   * classes, and so is one listing none that extends an interface javac hides, which may be the way
   * to its {@code OpticsSpec}.
   */
  private void processImporter(TypeElement type, AnnotationMirror importOptics) {
    List<AnnotationValue> listed = listedClasses(importOptics);
    if (HiddenTypes.hidden(type) && type.getKind() == ElementKind.INTERFACE) {
      refuseHiddenInterface(type);
    } else if (SpecHierarchy.isSpecInterface(type)) {
      processSpecInterface(type, importOptics, listed);
    } else if (!listed.isEmpty()) {
      importListed(type, importOptics, listed, packageOf(type));
    } else if (SpecHierarchy.opticsSpecOf(processingEnv.getTypeUtils(), type).isPresent()
        || extendsHidden(type)) {
      processSpecInterface(type, importOptics, listed);
    } else {
      reportNothingImported(type, importOptics);
    }
  }

  /** Whether an interface extends one javac hides, itself or through another. */
  private boolean extendsHidden(TypeElement type) {
    return type.getKind() == ElementKind.INTERFACE && hiddenMixins(type).findAny().isPresent();
  }

  /** The interfaces a type extends, itself or through another, that javac hides. */
  private Stream<TypeElement> hiddenMixins(TypeElement type) {
    return SpecHierarchy.superInterfaces(type).stream()
        .flatMap(mixin -> hiding(mixin.asType()).stream());
  }

  private String packageOf(Element element) {
    return processingEnv.getElementUtils().getPackageOf(element).getQualifiedName().toString();
  }

  /** The package the annotation names for what it generates, or {@code defaultPackage}. */
  private static String targetPackage(AnnotationMirror importOptics, String defaultPackage) {
    String written = ProcessorUtils.getAnnotationString(importOptics, "targetPackage", "");
    return written.isEmpty() ? defaultPackage : written;
  }

  /**
   * Processes a spec interface to generate optics, or reports why it cannot: a class is refused by
   * the analyser.
   *
   * @param specInterface the type read as a spec
   * @param importOptics its {@code @ImportOptics}
   * @param listed the classes the annotation lists, which a spec does not read
   */
  private void processSpecInterface(
      TypeElement specInterface, AnnotationMirror importOptics, List<AnnotationValue> listed) {
    boolean listsClasses = !listed.isEmpty();
    if (listsClasses) {
      reportClassList(specInterface, importOptics);
    }

    String targetPackage = targetPackage(importOptics, packageOf(specInterface));
    // A class written as a spec is refused for that alone, and nothing is read of it.
    if (specInterface.getKind() == ElementKind.INTERFACE
        && (refusesHiddenRead(specInterface)
            || refusesHiddenSupertype(specInterface, targetPackage))) {
      return;
    }

    CompanionAwareTypes companionAwareTypes =
        new CompanionAwareTypes(
            processingEnv.getTypeUtils(), this::generated, comparisons()::answer);
    CompanionAwareEnvironment companionAwareEnvironment =
        new CompanionAwareEnvironment(processingEnv, companionAwareTypes);
    SpecInterfaceAnalyser analyser = new SpecInterfaceAnalyser(companionAwareEnvironment);

    Optional<SpecAnalysis> analysisOpt = analyser.analyse(specInterface, targetPackage);

    if (analysisOpt.isEmpty() || listsClasses) {
      // Errors already reported, by the analyser or for the class list
      return;
    }

    SpecAnalysis analysis = analysisOpt.get();
    // The generated class implements the spec and writes each optic's type out in full, the source
    // type and every focus with it.
    if (!Reachability.check(
        processingEnv,
        "@ImportOptics",
        specInterface,
        Reachability.companion(targetPackage, packageOf(specInterface)),
        Stream.of(
                Stream.of(Reachability.declared(specInterface)),
                Reachability.bounds(specInterface),
                Stream.of(
                    Crossing.over(
                        "source type '"
                            + ProcessorUtils.simpleTypeName(analysis.sourceType())
                            + "'",
                        analysis.sourceType())),
                analysis.opticMethods().stream()
                    .flatMap(optic -> opticCrossings(specInterface, optic)))
            .flatMap(Function.identity()))) {
      return;
    }

    SpecInterfaceGenerator generator = new SpecInterfaceGenerator(processingEnv);

    generator.generate(analysis, targetPackage, specInterface);
  }

  /**
   * The types the generated class names for one optic: its own type, as the spec has it, where a
   * mix-in's type parameters are the spec's arguments, and the class an {@code @InstanceOf} prism
   * tests for.
   */
  private Stream<Crossing> opticCrossings(
      TypeElement specInterface, SpecAnalysis.OpticMethodInfo optic) {
    Element declaring = optic.method().getEnclosingElement();
    String subject =
        "optic '"
            + optic.methodName()
            + "'"
            + (declaring.equals(specInterface)
                ? ""
                : ", inherited from '" + declaring.getSimpleName() + "',");
    return Stream.concat(
            Stream.of(
                ProcessorUtils.returnTypeIn(
                    processingEnv.getTypeUtils(),
                    (DeclaredType) specInterface.asType(),
                    optic.method())),
            Stream.ofNullable(optic.prismHintInfo().targetType()))
        .map(named -> Crossing.member(subject, named).inHeaderOf(specInterface));
  }

  /**
   * Reports a spec interface that also lists classes to import. A spec reads its source type from
   * {@code OpticsSpec<S>}, so a class list beside it would go unread.
   */
  private void reportClassList(TypeElement specInterface, AnnotationMirror importOptics) {
    Diagnostics.reportAt(
        processingEnv.getMessager(),
        Diagnostic.Kind.ERROR,
        specInterface,
        importOptics,
        ProcessorUtils.getAnnotationValue(importOptics, "value"),
        "@ImportOptics",
        "'"
            + specInterface.getSimpleName()
            + "' extends "
            + SpecHierarchy.opticsSpecOf(processingEnv.getTypeUtils(), specInterface)
                .map(ProcessorUtils::simpleTypeName)
                .orElse("OpticsSpec")
            + " and also lists classes to import.",
        "A spec generates the optics its methods declare for the type its OpticsSpec<S> names,"
            + " and does not read a class list, so the classes listed would get none.",
        "Move the class list to a package-info.java or to another class or interface, or remove"
            + " it.");
  }

  /** Generates optics for each class an importer lists. */
  private void importListed(
      Element importer,
      AnnotationMirror importOptics,
      List<AnnotationValue> listed,
      String defaultPackage) {
    String targetPackage = targetPackage(importOptics, defaultPackage);
    // A boolean element's value prints as true or false.
    boolean allowMutable =
        Boolean.parseBoolean(
            ProcessorUtils.getAnnotationString(importOptics, "allowMutable", "false"));
    for (TypeElement imported : typesToImport(importer, importOptics, listed)) {
      processType(imported, targetPackage, allowMutable, importer);
    }
  }

  /**
   * The types the companion of one imported type names: a record and its components, a sealed
   * interface and its permitted subtypes, an enum, or a class with a wither and the fields it
   * reads. A type the processor refuses names nothing.
   */
  private Stream<Crossing> importedCrossings(TypeElement type, TypeAnalysis analysis) {
    return switch (analysis.typeKind()) {
      case RECORD -> Reachability.record(type, type.getRecordComponents());
      case SEALED_INTERFACE -> Reachability.sum(processingEnv.getTypeUtils(), type);
      case ENUM -> Stream.of(Reachability.declared(type));
      case WITHER_CLASS ->
          Stream.of(
                  Stream.of(Reachability.declared(type)),
                  Reachability.bounds(type),
                  analysis.fields().stream()
                      .map(
                          field ->
                              Crossing.member(
                                  "field '" + field.name() + "' of '" + type.getSimpleName() + "'",
                                  field.type())))
              .flatMap(Function.identity());
      case UNSUPPORTED -> Stream.empty();
    };
  }

  private void processType(
      TypeElement typeElement, String targetPackage, boolean allowMutable, Element sourceElement) {

    TypeKindAnalyser typeAnalyser =
        new TypeKindAnalyser(processingEnv.getTypeUtils(), this::generated);
    ExternalLensGenerator lensGenerator = new ExternalLensGenerator(processingEnv, generators);
    ExternalPrismGenerator prismGenerator = new ExternalPrismGenerator(processingEnv);

    if (refusesHidden(typeElement, sourceElement)) {
      return;
    }
    // Asked before the shape, not after a wither pairs: read from a class file, a hidden
    // parameter's own signatures resolve both names to the inner one, so none would pair.
    if (hidesAnEnclosingTypeParameter(sourceElement, typeElement)) {
      return;
    }

    TypeAnalysis analysis = typeAnalyser.analyseType(typeElement);
    if (!Reachability.check(
        processingEnv,
        "@ImportOptics",
        sourceElement,
        Reachability.companion(
            targetPackage,
            processingEnv
                .getElementUtils()
                .getPackageOf(sourceElement)
                .getQualifiedName()
                .toString()),
        importedCrossings(typeElement, analysis))) {
      return;
    }

    switch (analysis.typeKind()) {
      case RECORD -> lensGenerator.generateForRecord(analysis, targetPackage, sourceElement);

      case SEALED_INTERFACE ->
          prismGenerator.generateForSealedInterface(analysis, targetPackage, sourceElement);

      case ENUM -> prismGenerator.generateForEnum(analysis, targetPackage, sourceElement);

      case WITHER_CLASS -> {
        if (analysis.hasMutableFields() && !allowMutable) {
          Diagnostics.error(
              processingEnv.getMessager(),
              sourceElement,
              "@ImportOptics",
              "type '" + typeElement.getQualifiedName() + "' has mutable fields (setters).",
              "Lens laws may not hold for mutable types.",
              "Use allowMutable = true to acknowledge the limitation, or create an OpticsSpec"
                  + " interface for explicit control.");
          return;
        }
        lensGenerator.generateForWitherClass(analysis, targetPackage, sourceElement);
      }

      case UNSUPPORTED -> {
        if (analysis.hasMutableFields()) {
          Diagnostics.error(
              processingEnv.getMessager(),
              sourceElement,
              "@ImportOptics",
              "type '"
                  + typeElement.getQualifiedName()
                  + "' is a mutable class without wither"
                  + " methods.",
              "Lenses require immutable updates, and no copy mechanism was found. "
                  + WITHER_METHODS_ARE,
              "Define an OpticsSpec interface with custom copy logic, or add wither methods.");
        } else {
          Diagnostics.error(
              processingEnv.getMessager(),
              sourceElement,
              "@ImportOptics",
              "type '"
                  + typeElement.getQualifiedName()
                  + "' is not a record, sealed interface, enum, or class with wither methods.",
              "The processor cannot determine how to generate optics for this shape. "
                  + WITHER_METHODS_ARE,
              Diagnostics.fixAtJavaLevel(
                  processingEnv.getSourceVersion(),
                  "Make the type one of those shapes, or define an OpticsSpec interface for it."));
        }
      }
    }
  }

  /**
   * The class literals an {@code @ImportOptics} lists, as written, or none where it lists none.
   *
   * <p>The literals are read through the mirror API, since a {@code Class} object for a type being
   * compiled does not exist yet, and reading the annotation reflectively fails outright on one that
   * does not resolve.
   */
  private static List<AnnotationValue> listedClasses(AnnotationMirror importOptics) {
    AnnotationValue value = ProcessorUtils.getAnnotationValue(importOptics, "value");
    // A Class<?>[] value is a list of its entries, even when written as a single literal.
    return value == null
        ? List.of()
        : ((List<?>) value.getValue()).stream().map(AnnotationValue.class::cast).toList();
  }

  /**
   * The types an importer's class list names, in the order it lists them. An entry naming no class,
   * interface, record or enum is reported where it is written.
   */
  private List<TypeElement> typesToImport(
      Element importer, AnnotationMirror importOptics, List<AnnotationValue> listed) {
    List<TypeElement> types = new ArrayList<>();
    for (AnnotationValue entry : listed) {
      // Every literal resolves by now: an importer listing one that does not waits.
      TypeMirror type = (TypeMirror) entry.getValue();
      if (processingEnv.getTypeUtils().asElement(type) instanceof TypeElement typeElement) {
        types.add(typeElement);
      } else {
        String literal = ProcessorUtils.simpleTypeName(type) + ".class";
        String names =
            switch (type.getKind()) {
              case ARRAY -> "an array type";
              case VOID -> "void";
              default -> "a primitive type";
            };
        Diagnostics.reportAt(
            processingEnv.getMessager(),
            Diagnostic.Kind.ERROR,
            importer,
            importOptics,
            entry,
            "@ImportOptics",
            "'" + literal + "' names " + names + ", which has no optics to import.",
            "Optics are generated from the declaration of a class, interface, record or enum.",
            "Remove '" + literal + "' from the list.");
      }
    }
    return List.copyOf(types);
  }

  /**
   * Warns that an importer lists no classes. Nothing is generated for it, and silence would leave
   * the author to find that out from a missing class.
   */
  private void reportNothingImported(Element importer, AnnotationMirror importOptics) {
    boolean anInterface = importer.getKind() == ElementKind.INTERFACE;
    String name =
        importer instanceof PackageElement pkg
            ? "package '" + pkg.getQualifiedName() + "'"
            : "'" + importer.getSimpleName() + "'";
    Diagnostics.reportAt(
        processingEnv.getMessager(),
        Diagnostic.Kind.WARNING,
        importer,
        importOptics,
        null,
        "@ImportOptics",
        name + " lists no classes to import, so nothing is generated.",
        anInterface
            ? "Optics are generated for each class the annotation lists, and for the source type"
                + " of an interface extending OpticsSpec<S>."
            : "Optics are generated for each class the annotation lists.",
        anInterface
            ? "List the classes to import, as @ImportOptics({Order.class}), extend OpticsSpec<S>"
                + " to make it a spec interface, or remove the annotation."
            : "List the classes to import, as @ImportOptics({Order.class}), or remove the"
                + " annotation.");
  }

  /**
   * Refuses an interface carrying {@code @ImportOptics} that javac hides from the processors (see
   * {@link HiddenTypes}): it may be a spec, read from the {@code OpticsSpec} it extends and its
   * methods, or list classes, and javac shows none of the supertypes that tell the two apart. It is
   * named in full, as javac gives it no position.
   */
  private void refuseHiddenInterface(TypeElement type) {
    Diagnostics.error(
        processingEnv.getMessager(),
        type,
        "@ImportOptics",
        "the importer '" + type.getQualifiedName() + "' cannot be read in this compilation.",
        HiddenTypes.why(
            "none of its supertypes or methods, which tell a spec from an interface listing"
                + " classes"),
        HiddenTypes.fix("it", type));
  }

  /**
   * Refuses a spec that reads a type javac hides from the processors though a round brought it (see
   * {@link HiddenTypes}), and says whether it refused it: an interface it extends, whose optic
   * methods are the spec's too, the source type its {@code OpticsSpec} clause names, whose methods
   * or constructors each copy strategy reads, or a type an {@code @InstanceOf} on one of its
   * methods names, whose supertypes the prism is checked against. javac shows none of them.
   */
  private boolean refusesHiddenRead(TypeElement spec) {
    Optional<Refused> refused =
        Stream.of(
                hiddenMixins(spec)
                    .map(
                        mixin ->
                            new Refused(
                                mixin,
                                "none of the supertypes or methods of '"
                                    + mixin.getQualifiedName()
                                    + "', which it extends")),
                sourceTypes(spec)
                    .flatMap(source -> hiding(source).stream())
                    .map(
                        source ->
                            new Refused(
                                source,
                                "none of the methods or constructors of its source type '"
                                    + source.getQualifiedName()
                                    + "'")),
                instanceOfTargets(spec)
                    .flatMap(target -> hiding(target).stream())
                    .map(
                        target ->
                            new Refused(
                                target,
                                "none of the supertypes of its @InstanceOf target '"
                                    + target.getQualifiedName()
                                    + "'")))
            .flatMap(Function.identity())
            .findFirst();
    refused.ifPresent(hidden -> refuseSpec(spec, hidden));
    return refused.isPresent();
  }

  /**
   * Refuses a spec that cannot be read without a supertype javac hides, of its source type, of an
   * {@code @InstanceOf} target or of a type it compares, and says whether it refused it. The spec's
   * own reading would blame the type for the members or supertypes javac does not show of it. One
   * that reads without error needs nothing the hidden supertype declares, and is generated.
   */
  private boolean refusesHiddenSupertype(TypeElement spec, String targetPackage) {
    if (readable(spec, targetPackage)) {
      return false;
    }
    Optional<Refused> refused =
        Stream.of(
                sourceTypes(spec)
                    .flatMap(
                        source ->
                            hiddenAbove(source)
                                .map(
                                    above ->
                                        new Refused(
                                            above,
                                            "none of the members its source type '"
                                                + ProcessorUtils.qualifiedTypeName(source)
                                                + "' inherits from '"
                                                + above.getQualifiedName()
                                                + "'"))),
                instanceOfTargets(spec)
                    .flatMap(
                        target ->
                            hiddenAbove(target)
                                .map(
                                    above ->
                                        new Refused(
                                            above,
                                            "none of the supertypes its @InstanceOf target '"
                                                + ProcessorUtils.qualifiedTypeName(target)
                                                + "' has through '"
                                                + above.getQualifiedName()
                                                + "'"))),
                comparedTypes(spec)
                    .flatMap(
                        compared ->
                            hiddenAbove(compared)
                                .map(
                                    above ->
                                        new Refused(
                                            above,
                                            "none of the supertypes '"
                                                + ProcessorUtils.qualifiedTypeName(compared)
                                                + "' has through '"
                                                + above.getQualifiedName()
                                                + "'"))))
            .flatMap(Function.identity())
            .findFirst();
    refused.ifPresent(hidden -> refuseSpec(spec, hidden));
    return refused.isPresent();
  }

  /**
   * Whether a spec is to wait for a supertype a source file names of a type the spec compares (see
   * {@link WaitingImporters#comparesUnresolved}), where the spec cannot be read without it. One
   * that can is read at once: the supertype may be written from the class it generates. Whether it
   * can is asked outright, and not of {@link #readable}, as {@link Types} leaves an interface that
   * does not resolve out of the supertypes of a class declared in source.
   */
  private boolean waitsForCompared(
      WaitingImporters waiting, Element importer, AnnotationMirror importOptics) {
    return waiting.comparesUnresolved(importer)
        // Only a spec compares types, and a spec is an interface.
        && !readsSilently((TypeElement) importer, targetPackage(importOptics, packageOf(importer)));
  }

  /**
   * Whether a spec is to wait for a supertype of a type it reads: one a class file names that javac
   * could not find, which a later round may bring, where the spec cannot be read without it. One
   * that can is not held for it. {@link WaitingImporters} holds a spec for what a source file
   * names.
   */
  private boolean waitsForSupertype(Element importer, AnnotationMirror importOptics) {
    return importer instanceof TypeElement type
        && SpecHierarchy.isSpecInterface(type)
        && typesRead(type)
            .flatMap(read -> HiddenTypes.hierarchyOf(processingEnv.getTypeUtils(), read).stream())
            .anyMatch(met -> met.getKind() == TypeKind.ERROR && !hidden(met))
        && !readable(type, targetPackage(importOptics, packageOf(type)));
  }

  /**
   * Whether a spec reads without error, asked silently. Only where javac may hide a supertype of a
   * type the spec reads is it asked at all: any other spec is read once, reporting as it goes.
   */
  private boolean readable(TypeElement spec, String targetPackage) {
    Types types = processingEnv.getTypeUtils();
    return typesRead(spec).noneMatch(read -> HiddenTypes.hidesMethods(types, read))
        || readsSilently(spec, targetPackage);
  }

  /** Whether a spec reads without error as things stand, reporting nothing. */
  private boolean readsSilently(TypeElement spec, String targetPackage) {
    SilentEnvironment env = new SilentEnvironment(processingEnv);
    CompanionAwareTypes companionAwareTypes =
        new CompanionAwareTypes(env.getTypeUtils(), this::generated, comparisons()::answer);
    CompanionAwareEnvironment companionAwareEnvironment =
        new CompanionAwareEnvironment(env, companionAwareTypes);
    return new SpecInterfaceAnalyser(companionAwareEnvironment)
        .analyse(spec, targetPackage)
        .isPresent();
  }

  /** The types whose supertypes a spec is read with. */
  private Stream<TypeMirror> typesRead(TypeElement spec) {
    return Stream.of(sourceTypes(spec), instanceOfTargets(spec), comparedTypes(spec))
        .flatMap(Function.identity());
  }

  private WaitingImporters waitingImporters() {
    return new WaitingImporters(
        processingEnv.getElementUtils(), processingEnv.getTypeUtils(), companions, this::hidden);
  }

  private SpecComparisons comparisons() {
    return new SpecComparisons(
        processingEnv.getElementUtils(), processingEnv.getTypeUtils(), waitingImporters());
  }

  /** The types a spec compares (see {@link WaitingImporters#comparedTypes}). */
  private Stream<TypeMirror> comparedTypes(TypeElement spec) {
    // Walking a pending comparison for a hidden supertype spoils the later read too.
    WaitingImporters waiting = waitingImporters();
    return WaitingImporters.comparedTypes(
            processingEnv.getElementUtils(), processingEnv.getTypeUtils(), spec)
        .filter(type -> !waiting.missingSupertype(type));
  }

  /** The source type the {@code OpticsSpec} a spec reaches names, or none for a raw clause. */
  private Stream<TypeMirror> sourceTypes(TypeElement spec) {
    return SpecHierarchy.opticsSpecOf(processingEnv.getTypeUtils(), spec).stream()
        .flatMap(clause -> clause.getTypeArguments().stream());
  }

  /** The classes the {@code @InstanceOf} annotations on a spec's methods, inherited too, name. */
  private Stream<TypeMirror> instanceOfTargets(TypeElement spec) {
    return InterfaceMembers.methodsOf(processingEnv.getElementUtils(), spec).stream()
        .map(method -> ProcessorUtils.findAnnotation(method, INSTANCE_OF_FQN))
        .filter(Objects::nonNull)
        .map(instanceOf -> ProcessorUtils.getAnnotationTypeMirror(instanceOf, "value"))
        .filter(Objects::nonNull);
  }

  /** The supertypes of a type a spec reads that javac hides, nearest first. */
  private Stream<TypeElement> hiddenAbove(TypeMirror read) {
    return HiddenTypes.hierarchyOf(processingEnv.getTypeUtils(), read).stream()
        .flatMap(supertype -> hiding(supertype).stream());
  }

  /** Refuses a spec for what javac does not show of a type it reads. */
  private void refuseSpec(TypeElement spec, Refused hidden) {
    Diagnostics.error(
        processingEnv.getMessager(),
        spec,
        "@ImportOptics",
        "the spec '" + spec.getQualifiedName() + "' cannot be read in this compilation.",
        HiddenTypes.why(hidden.shown()),
        HiddenTypes.fix("the spec", hidden.type()));
  }

  /** A type javac hides that a spec reads, with what javac does not show of it. */
  private record Refused(TypeElement type, String shown) {}

  /**
   * The type javac hides from the processors though a round brought it, where it hides {@code type}
   * (see {@link HiddenTypes#hiding}).
   */
  private Optional<TypeElement> hiding(TypeMirror type) {
    return HiddenTypes.hiding(
        type, outermost -> brought.contains(outermost.getQualifiedName().toString()));
  }

  /** Whether a type javac has not resolved is named as a class this processor generates. */
  private boolean generated(TypeMirror type) {
    return type.getKind() == TypeKind.ERROR
        && companions.contains(
            ((TypeElement) ((DeclaredType) type).asElement()).getQualifiedName().toString());
  }

  /** Whether javac hides a type from the processors though a round brought it. */
  private boolean hidden(TypeMirror type) {
    return hiding(type).isPresent();
  }

  /**
   * Refuses to import a type javac hides from the processors though a round brought it, where the
   * import reads more of it than javac shows (see {@link HiddenTypes#unreadableAsRecord}), and says
   * whether it refused it. A record whose components are enough is imported from them.
   */
  private boolean refusesHidden(TypeElement type, Element importer) {
    Optional<String> shown =
        hidden(type.asType()) ? HiddenTypes.unreadableAsRecord(type, false) : Optional.empty();
    shown.ifPresent(
        what ->
            Diagnostics.error(
                processingEnv.getMessager(),
                importer,
                "@ImportOptics",
                "the optics of '"
                    + type.getQualifiedName()
                    + "' cannot be imported in this compilation.",
                HiddenTypes.why(what),
                HiddenTypes.fix("the import", type)));
    return shown.isPresent();
  }

  /**
   * Reports an inner class that declares a type parameter under a name one of its enclosing classes
   * already uses, and returns whether it did.
   *
   * <p>Inside the inner class the enclosing parameter is hidden, which is harmless there. The
   * generated lenses name the class under both, {@code Outer<T>.In<T>}, and declare every parameter
   * in scope on each method, where one method cannot declare two of the same name. A top-level or
   * static type has only its own parameters in scope, whose names are distinct.
   *
   * @param sourceElement the annotated element, for error reporting
   * @param type the imported type
   * @return true when a parameter hides another and an error was reported
   */
  private boolean hidesAnEnclosingTypeParameter(Element sourceElement, TypeElement type) {
    List<TypeParameterElement> inScope = ProcessorUtils.typeParametersInScope(type);
    for (int later = 1; later < inScope.size(); later++) {
      TypeParameterElement inner = inScope.get(later);
      for (int earlier = 0; earlier < later; earlier++) {
        TypeParameterElement outer = inScope.get(earlier);
        if (outer.getSimpleName().contentEquals(inner.getSimpleName())) {
          Diagnostics.error(
              processingEnv.getMessager(),
              sourceElement,
              "@ImportOptics",
              "type '"
                  + type.getQualifiedName()
                  + "' names the type parameter '"
                  + inner.getSimpleName()
                  + "' of '"
                  + inner.getGenericElement().getSimpleName()
                  + "', which hides the '"
                  + outer.getSimpleName()
                  + "' of its enclosing class '"
                  + outer.getGenericElement().getSimpleName()
                  + "'.",
              "The generated lenses name it as '"
                  + ProcessorUtils.simpleTypeName(type.asType())
                  + "' and declare every one of those parameters on each method, and a method"
                  + " cannot declare two type parameters with the same name.",
              "Import it through an OpticsSpec interface instead, which names the type under type"
                  + " parameters of its own, and give each field a @Wither lens.");
          return true;
        }
      }
    }
    return false;
  }
}
