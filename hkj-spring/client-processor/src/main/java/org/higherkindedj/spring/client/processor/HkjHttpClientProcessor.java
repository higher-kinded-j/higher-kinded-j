// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.client.processor;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.AnnotationSpec;
import com.palantir.javapoet.ArrayTypeName;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.FieldSpec;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import com.palantir.javapoet.TypeVariableName;
import com.palantir.javapoet.WildcardTypeName;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.FilerException;
import javax.annotation.processing.Processor;
import javax.annotation.processing.RoundEnvironment;
import javax.annotation.processing.SupportedAnnotationTypes;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.Name;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.TypeParameterElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.IntersectionType;
import javax.lang.model.type.MirroredTypeException;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.TypeVariable;
import javax.lang.model.type.WildcardType;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import javax.tools.Diagnostic;
import org.higherkindedj.spring.client.OnStatus;
import org.jspecify.annotations.Nullable;

/**
 * Generates an Effect-Path HTTP client for each interface annotated with {@code @HkjHttpClient}.
 *
 * <p>For an interface {@code UserApi} whose methods return Effect Paths (e.g. {@code
 * EitherPath<UserError, UserDto>}) alongside Spring {@code @HttpExchange} annotations, three
 * sources are generated in the same package:
 *
 * <ul>
 *   <li>{@code UserApiHttpExchange} — a native {@code @HttpExchange} interface with the same
 *       methods, the return type unwrapped to {@code ResponseEntity<T>} and the mapping annotations
 *       copied through, wherever the client's package can write them. This is the piece Spring's
 *       {@code HttpServiceProxyFactory} proxies.
 *   <li>{@code UserApiClient} — implements {@code UserApi} by delegating to the proxied native
 *       interface and folding each outcome into the declared Path via {@code HkjClientExchange},
 *       with a typed error decoded by an injected {@code ResponseErrorDecoderFactory}.
 *   <li>{@code UserApiClientConfiguration} — a {@code @Configuration} that registers the native
 *       interface as an {@code @ImportHttpServices} group and exposes the client as a bean. Base
 *       URL, timeouts and API versioning come from {@code spring.http.serviceclient.<group>.*}.
 * </ul>
 *
 * <p>Supported return types: {@code EitherPath<E, T>}, {@code VTaskPath<Either<E, T>>}, and {@code
 * MaybePath<T>}. For an endpoint that sends no body, {@code T} is {@code Unit}: the body is ignored
 * and a 2xx gives {@code Right(Unit.INSTANCE)}, or {@code Just(Unit.INSTANCE)} on a {@code
 * MaybePath}. For an endpoint whose errors carry nothing, {@code E} is {@code Unit}: the default
 * decoder reads no error body and gives {@code Left(Unit.INSTANCE)}. {@code Void} is refused as
 * either type, and as an {@code @OnStatus} error type, since a success and an error always hold a
 * value. Where {@code E} marks a method {@code @OnUndecodable}, the client asks it for the error of
 * a response its decoder cannot decode, as {@link Fallback} says. Where {@code T} is itself a
 * {@code ResponseEntity<B>}, the success keeps the response's status and headers beside its body; a
 * {@code MaybePath} or a {@code Maybe} refuses one.
 */
@AutoService(Processor.class)
@SupportedAnnotationTypes({
  "org.higherkindedj.spring.client.HkjHttpClient",
  "org.higherkindedj.spring.client.OnUndecodable"
})
public class HkjHttpClientProcessor extends AbstractProcessor {

  private static final String EITHER_PATH = "org.higherkindedj.hkt.effect.EitherPath";
  private static final String MAYBE_PATH = "org.higherkindedj.hkt.effect.MaybePath";
  private static final String VTASK_PATH = "org.higherkindedj.hkt.effect.VTaskPath";
  private static final String VSTREAM_PATH = "org.higherkindedj.hkt.effect.VStreamPath";
  private static final String EITHER = "org.higherkindedj.hkt.either.Either";
  private static final String MAYBE = "org.higherkindedj.hkt.maybe.Maybe";
  private static final String UNIT = "org.higherkindedj.hkt.Unit";
  private static final String VOID = "java.lang.Void";
  private static final String HKJ_HTTP_CLIENT = "org.higherkindedj.spring.client.HkjHttpClient";

  /** How a type javac could not resolve is reported, as the processor's other diagnostics say. */
  private static final String NOT_ON_CLASSPATH =
      " is not on this compilation's classpath; add the dependency that declares it";

  /** Marks generated types so HKJ tooling (the compile checker, JaCoCo) can skip them. */
  private static final ClassName GENERATED =
      ClassName.get("org.higherkindedj.optics.annotations", "Generated");

  private static final ClassName HKJ_CLIENT_EXCHANGE =
      ClassName.get("org.higherkindedj.spring.client", "HkjClientExchange");
  private static final ClassName DECODER_FACTORY =
      ClassName.get("org.higherkindedj.spring.client", "ResponseErrorDecoderFactory");
  private static final ClassName EXCHANGE_RETRY =
      ClassName.get("org.higherkindedj.spring.client", "ExchangeRetry");
  private static final ClassName GENERATED_HTTP_CLIENT =
      ClassName.get("org.higherkindedj.spring.client", "GeneratedHttpClient");
  private static final ClassName RESPONSE_ENTITY =
      ClassName.get("org.springframework.http", "ResponseEntity");
  private static final ClassName CONFIGURATION =
      ClassName.get("org.springframework.context.annotation", "Configuration");
  private static final ClassName BEAN =
      ClassName.get("org.springframework.context.annotation", "Bean");
  private static final ClassName IMPORT_HTTP_SERVICES =
      ClassName.get("org.springframework.web.service.registry", "ImportHttpServices");
  private static final ClassName RESPONSE_ERROR_DECODERS =
      ClassName.get("org.higherkindedj.spring.client", "ResponseErrorDecoders");
  private static final ClassName RESPONSE_ERROR_DECODER =
      ClassName.get("org.higherkindedj.spring.client", "ResponseErrorDecoder");

  /**
   * Spring binding annotations whose parameter-name attribute the processor makes explicit in
   * generated code, so the native interface works without {@code -parameters}.
   */
  private static final Set<String> NAME_BINDING_ANNOTATIONS =
      Set.of(
          "org.springframework.web.bind.annotation.PathVariable",
          "org.springframework.web.bind.annotation.RequestParam",
          "org.springframework.web.bind.annotation.RequestHeader",
          "org.springframework.web.bind.annotation.CookieValue");

  /** The two aliases a name-binding annotation's name is written in. */
  private static final Set<String> BINDING_NAME_MEMBERS = Set.of("value", "name");

  /**
   * The flavour of Effect Path a client method returns, with where its error and success types sit
   * in it: the type-argument index at each level, outermost first.
   */
  private enum PathKind {
    /** {@code EitherPath<E, T>}. */
    EITHER(List.of(0), List.of(1)),
    /** {@code VTaskPath<Either<E, T>>}. */
    EITHER_VTASK(List.of(0, 0), List.of(0, 1)),
    /** {@code EitherPath<E, Maybe<T>>}, whose success type is {@code T}. */
    EITHER_MAYBE(List.of(0), List.of(1, 0)),
    /** {@code VTaskPath<Either<E, Maybe<T>>>}, whose success type is {@code T}. */
    EITHER_VTASK_MAYBE(List.of(0, 0), List.of(0, 1, 0)),
    /** {@code MaybePath<T>}, which has no error channel, so its error path is never read. */
    MAYBE(List.of(), List.of(0));

    private final List<Integer> errorPath;
    private final List<Integer> successPath;

    PathKind(List<Integer> errorPath, List<Integer> successPath) {
      this.errorPath = errorPath;
      this.successPath = successPath;
    }

    /** Whether the method holds a {@code Maybe} beside its error, so that it can find nothing. */
    boolean looksUp() {
      return this == EITHER_MAYBE || this == EITHER_VTASK_MAYBE;
    }
  }

  /**
   * A client method's analysed return type: its path flavour, its error type argument, and the type
   * of the body a success carries. That is the success type argument, or, where {@code entity} says
   * the argument is a {@code ResponseEntity}, the entity's own type argument.
   */
  private record ReturnInfo(
      PathKind kind, @Nullable TypeMirror error, TypeMirror success, boolean entity) {

    /**
     * Whether the method's success type is {@code Unit}, so the body is ignored: the native method
     * returns {@code ResponseEntity<Void>} and a 2xx gives {@code Right(Unit.INSTANCE)} or {@code
     * Just(Unit.INSTANCE)}.
     */
    boolean ignoresBody() {
      return success instanceof DeclaredType declared && qualifiedName(declared).equals(UNIT);
    }

    /**
     * The body type's name, read out of the return type's name: the shape is the one the analysis
     * matched, and the return type's name already carries every annotation the declaration wrote on
     * a variable the client binds.
     */
    TypeName successNameIn(TypeName returnName) {
      TypeName name = returnName;
      for (int index : kind.successPath) {
        name = ((ParameterizedTypeName) name).typeArguments().get(index);
      }
      return entity ? ((ParameterizedTypeName) name).typeArguments().getFirst() : name;
    }

    /** The {@code HkjClientExchange} method for this return type, given its flavour's plain one. */
    String translator(String plain) {
      return plain + (entity ? "Entity" : "") + (ignoresBody() ? "Unit" : "");
    }
  }

  /** A validated {@link OnStatus} override: a status code mapped to an error subtype. */
  private record StatusOverride(int status, TypeMirror errorType) {}

  /**
   * How a method's error responses are decoded, beyond its declared error type.
   *
   * @param overrides the method's own {@link OnStatus} mappings
   * @param fallback what the error type says a response becomes that cannot be decoded
   */
  private record ErrorDecoding(List<StatusOverride> overrides, Optional<Fallback> fallback) {}

  /** The clients waiting for a later round. */
  private final WaitingClients waiting = new WaitingClients();

  /** The types javac hides though a round has brought them. */
  private final HiddenTypes hidden = new HiddenTypes();

  /** What there is to say of the client being decided. */
  private final Reports reports = new Reports();

  /**
   * The check of each {@code @OnUndecodable} method where it is declared, in a compilation that
   * holds no client too: a client that declares a type this has reported says nothing more of it.
   */
  private final MarkedMethods marked = new MarkedMethods();

  /** Creates a new processor. */
  public HkjHttpClientProcessor() {}

  @Override
  public SourceVersion getSupportedSourceVersion() {
    return SourceVersion.latestSupported();
  }

  /**
   * Processes each client this round can: one whose annotations, interfaces or signatures name in
   * source a type javac could not resolve waits for the round that brings it, as {@link
   * WaitingClients} says, and one refused only for such a type a class file names waits too, as
   * {@link Restating.Refuse} says. Nothing is written in the last round. Where the rounds ran out,
   * a client still waiting is reported for the types source names that no round brought, and
   * refused for those a class file names. Where an error ended them, only a client waiting for no
   * type source names is refused so. A client javac hides, or one that reads more than the name of
   * a type javac hides, is refused with the cause, as {@link HiddenTypes} says.
   */
  @Override
  public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
    hidden.bring(roundEnv);
    marked.check(roundEnv, processingEnv);
    TypeElement marker = processingEnv.getElementUtils().getTypeElement(HKJ_HTTP_CLIENT);
    if (marker == null) {
      return false;
    }
    List<TypeElement> waited = waiting.resume(processingEnv);
    if (roundEnv.processingOver()) {
      // After an error too, for a client that waits for no type source names: javac says nothing of
      // one only a class file names.
      waited.forEach(client -> settle(client, roundEnv));
      if (!roundEnv.errorRaised()) {
        WaitingClients.reportStillWaiting(waited, processingEnv, hidden);
      }
      return true;
    }
    List<TypeElement> clients =
        Stream.concat(
                waited.stream(),
                ElementFilter.typesIn(roundEnv.getElementsAnnotatedWith(marker)).stream())
            .distinct()
            .toList();
    for (TypeElement type : clients) {
      if (!settle(type, roundEnv)) {
        waiting.hold(type, processingEnv.getElementUtils());
      }
    }
    return true;
  }

  /**
   * Generates a client, or reports why it cannot be, and returns whether this round settled it:
   * false where it waits for another round.
   *
   * @param roundEnv the round the client is decided in; in the last, nothing is written
   */
  private boolean settle(TypeElement type, RoundEnvironment roundEnv) {
    boolean settled = true;
    if (type.getKind() != ElementKind.INTERFACE) {
      error("@HkjHttpClient can only be applied to interfaces.", type);
    } else if (HiddenTypes.hidden(type)) {
      refuseHiddenClient(type);
    } else {
      try {
        settled = generateClient(type, roundEnv);
      } catch (RuntimeException e) {
        // Never abort the whole round with an internal stack trace: report and move on.
        error("Failed to generate @HkjHttpClient client: " + e, type);
      }
    }
    reports.sendTo(
        processingEnv.getMessager(), roundEnv.processingOver() && !roundEnv.errorRaised());
    return settled;
  }

  /** Decides a client as {@link #settle} says, once it is known to be one javac shows. */
  private boolean generateClient(TypeElement iface, RoundEnvironment roundEnv) {
    String packageName =
        processingEnv.getElementUtils().getPackageOf(iface).getQualifiedName().toString();
    List<ReturnInfo> infos = new ArrayList<>();
    List<ErrorDecoding> decodings = new ArrayList<>();
    Map<TypeElement, Optional<Fallback>> fallbacks = new HashMap<>();
    HttpExchanges.Inherited inherited =
        HttpExchanges.inheritedBy(iface, copyingInto(packageName)::springCouldRead);
    List<Copying.Carried> typeLevel = typeLevelOf(iface, inherited);
    List<AnnotationMirror> typeLevelAnnotations =
        typeLevel.stream().map(Copying.Carried::annotation).toList();
    List<List<ClientMethod>> groups =
        ClientMethods.inheritedBy(
            iface, processingEnv.getElementUtils(), processingEnv.getTypeUtils());
    List<ClientMethod> methods = groups.stream().map(List::getFirst).toList();
    WaitingClients.Searched searched =
        WaitingClients.searched(
            iface,
            inherited,
            groups.stream().flatMap(List::stream).toList(),
            processingEnv,
            hidden);
    if (refusesHiddenTypes(iface, searched.unshown(), groups)) {
      return true;
    }
    if (!searched.awaited().isEmpty()) {
      if (roundEnv.processingOver() && !roundEnv.errorRaised()) {
        refuseForCompiledNames(iface, inherited, methods, packageName);
      }
      return false;
    }
    boolean valid = !refusesTypeLevelAnnotations(iface, inherited, packageName);
    for (List<ClientMethod> declarations : groups) {
      boolean namesLost = false;
      for (ClientMethod declaration : declarations) {
        namesLost |= refusesLostBindingNames(iface, declaration);
      }
      // A lost name makes two declarations differ; its own refusal says why.
      if (namesLost
          || refusesDivergentDeclarations(iface, declarations, typeLevelAnnotations, packageName)) {
        valid = false;
      }
    }
    for (ClientMethod method : methods) {
      // refuseForCompiledNames makes each check that can refuse for a type a class file names.
      if (refusesUnwritableAnnotations(iface, method, packageName)) {
        valid = false;
      }
      ReturnInfo info = readReturnType(iface, method);
      if (info == null) {
        valid = false;
      }
      if (refusesMissingTypes(iface, method, info)) {
        valid = false;
      }
      infos.add(info);
      decodings.add(
          new ErrorDecoding(
              readStatusOverrides(iface, method.element(), info),
              readFallback(iface, method.element(), info, packageName, fallbacks)));
    }
    // An @OnStatus refused for a class that may yet come holds the client too; any other, and an
    // @OnUndecodable method, is left out of the client, beside its error.
    if (!valid || reports.refusesForAType()) {
      if (!roundEnv.processingOver() && reports.mayLift()) {
        reports.drop();
        return false;
      }
      // Each offending method has its errors; skip generating an incomplete client.
      return true;
    }
    if (roundEnv.processingOver()) {
      // An error elsewhere ended the build as the client's types came: too late to write it.
      return true;
    }
    warnOfIneffectiveOverrides(iface, groups, infos);

    String simpleName = iface.getSimpleName().toString();
    List<TypeVariableName> typeVars =
        iface.getTypeParameters().stream()
            .map(
                parameter ->
                    TypeNames.typeVariableOf(
                        parameter,
                        packageName,
                        processingEnv.getElementUtils(),
                        processingEnv.getTypeUtils()))
            .toList();
    boolean generic = !typeVars.isEmpty();

    ClassName nativeName = ClassName.get(packageName, nativeNameOf(iface));
    ClassName facadeName = ClassName.get(packageName, facadeNameOf(iface));
    TypeName nativeType = parameterise(nativeName, typeVars);
    List<ClassName> written =
        generatedNamesOf(iface).stream().map(name -> ClassName.get(packageName, name)).toList();
    if (refusesTaken(iface, written)) {
      return true;
    }

    if (!writeFile(
            packageName,
            buildNativeInterface(iface, nativeName, typeVars, groups, infos, typeLevel),
            iface)
        || !writeFile(
            packageName,
            buildFacade(
                iface,
                nativeName,
                nativeType,
                facadeName,
                typeVars,
                groups,
                infos,
                decodings,
                typeLevelAnnotations),
            iface)) {
      return true;
    }

    // A generic client cannot be a singleton bean (no concrete type argument), so the
    // @ImportHttpServices + @Bean wiring is only generated for non-generic interfaces. Generic
    // clients are codegen-only: the user instantiates the facade for a concrete type.
    if (generic) {
      note(
          "Generic @HkjHttpClient '"
              + simpleName
              + "': bean wiring skipped (a generic client cannot be a singleton bean). Instantiate "
              + facadeName.simpleName()
              + " for a concrete type argument, or declare a non-generic @HkjHttpClient interface"
              + " that extends '"
              + simpleName
              + "' with concrete type arguments; that interface gets a bean. See the Generic"
              + " Clients section of the docs.",
          iface);
    } else {
      String group = groupName(iface, simpleName);
      writeFile(
          packageName, buildConfiguration(iface, nativeName, facadeName, simpleName, group), iface);
    }
    return true;
  }

  /**
   * Refuses, in the last round, a client that still waits for a type source names, for each type a
   * class file names that no round brought either. {@link WaitingClients} reports only what the
   * client waits for, and javac reports nothing about a type source does not name, so the author
   * would otherwise hear of that one only once the other had come. It is for rounds that ran out:
   * where an error ended them, the client may lack nothing, and {@link WaitingClients} is silent
   * there too.
   *
   * <p>Only the checks that can refuse for such a type are made, and only those refusals are kept,
   * as a check can misread a type that never came: an unresolved return type reads as one the
   * client does not support. An {@code @OnStatus} that source writes is not read. A class it names
   * is waited for, never refused, and javac throws where its status is a constant that never came.
   */
  private void refuseForCompiledNames(
      TypeElement iface,
      HttpExchanges.Inherited inherited,
      List<ClientMethod> methods,
      String packageName) {
    refusesTypeLevelAnnotations(iface, inherited, packageName);
    for (ClientMethod method : methods) {
      refusesUnwritableAnnotations(iface, method, packageName);
      ReturnInfo info = readReturnType(iface, method);
      refusesMissingTypes(iface, method, info);
      if (classFiles().readFrom(method.element())) {
        readStatusOverrides(iface, method.element(), info);
      }
    }
    reports.keepRefusalsForTypes();
  }

  /**
   * Refuses a client javac hides from the processors though a round brought it, as {@link
   * HiddenTypes} says: with none of its methods to read, the client would be written with nothing
   * to call, where a clean build writes each method. javac gives the hidden interface no position,
   * so it is named in full.
   */
  private void refuseHiddenClient(TypeElement client) {
    error(
        "@HkjHttpClient cannot generate the client for '"
            + client.getQualifiedName()
            + "' in this compilation. "
            + HiddenTypes.why("none of its methods")
            + " "
            + HiddenTypes.fix(client),
        client);
  }

  /**
   * Reports each type javac hides that the client cannot be generated without, as {@link
   * HiddenTypes} says, and returns whether it reported any. A type the client only restates, in a
   * signature, is generated from its name, which javac shows, with one exception: the type of a
   * parameter whose binding annotation gives no name. Spring binds every pair of a {@code Map}
   * there, and one value of anything else under the parameter's name, and javac shows none of the
   * type's supertypes to tell them apart.
   */
  private boolean refusesHiddenTypes(
      TypeElement iface, List<WaitingClients.Unshown> unshown, List<List<ClientMethod>> groups) {
    String opening =
        "@HkjHttpClient cannot generate the client for '"
            + iface.getQualifiedName()
            + "' in this compilation: ";
    List<String> refusals =
        Stream.concat(
                unshown.stream()
                    .map(
                        one ->
                            opening
                                + one.use()
                                + " "
                                + HiddenTypes.why(
                                    "none of the type parameters, supertypes or members of '"
                                        + one.name()
                                        + "'")
                                + " "
                                + HiddenTypes.fix(one.written())),
                // Every declaration, as the client may follow any, and one that names the binding
                // would hide another that does not.
                groups.stream()
                    .flatMap(List::stream)
                    .flatMap(
                        method ->
                            method.parameters().stream()
                                .flatMap(
                                    parameter ->
                                        hiddenBindingRefusal(opening, method, parameter).stream())))
            .distinct()
            .toList();
    refusals.forEach(refusal -> error(refusal, iface));
    return !refusals.isEmpty();
  }

  /**
   * The refusal of a parameter of a type javac hides whose binding annotation gives no name, or
   * empty where the parameter is no such one.
   */
  private Optional<String> hiddenBindingRefusal(
      String opening, ClientMethod method, ClientMethod.Parameter parameter) {
    TypeMirror type = ClientMethods.erasureOf(parameter, processingEnv.getTypeUtils());
    return hidden
        .hiding(type)
        .flatMap(
            written ->
                parameter.element().getAnnotationMirrors().stream()
                    .filter(mirror -> needsExplicitName(mirror, parameter))
                    .findFirst()
                    .map(
                        mirror ->
                            opening
                                + "parameter '"
                                + parameter.name()
                                + "' of "
                                + method.element().getSimpleName()
                                + " carries "
                                + nameOf(mirror)
                                + " with no name, which binds every pair of a Map and one value"
                                + " of any other type. "
                                + HiddenTypes.why(
                                    "none of the supertypes of '"
                                        + processingEnv.getTypeUtils().asElement(type)
                                        + "'")
                                + " "
                                + HiddenTypes.fix(written)
                                + " Or give the annotation a name, which binds one value."));
  }

  /**
   * The type-level annotations the native interface is given, each with the declaration that
   * carries it: the client's own and, where it has no type-level {@code @HttpExchange}, those
   * Spring would have read from a base. Spring reads the type-level {@code @HttpExchange} from the
   * native interface, so a retrying client reads the HTTP method there too.
   */
  private static List<Copying.Carried> typeLevelOf(
      TypeElement iface, HttpExchanges.Inherited inherited) {
    List<Copying.Carried> own = Copying.Carried.by(iface, iface.getAnnotationMirrors());
    return inherited instanceof HttpExchanges.Found(TypeElement base, List<AnnotationMirror> found)
        ? Stream.concat(own.stream(), Copying.Carried.by(base, found).stream()).toList()
        : own;
  }

  /**
   * Parameterises {@code raw} with the given type variables, or returns it raw when there are none.
   */
  private static TypeName parameterise(ClassName raw, List<TypeVariableName> typeVars) {
    return typeVars.isEmpty()
        ? raw
        : ParameterizedTypeName.get(raw, typeVars.toArray(new TypeName[0]));
  }

  // ---- native @HttpExchange interface -------------------------------------------------------

  private TypeSpec buildNativeInterface(
      TypeElement iface,
      ClassName nativeName,
      List<TypeVariableName> typeVars,
      List<List<ClientMethod>> groups,
      List<ReturnInfo> infos,
      List<Copying.Carried> typeLevel) {
    String packageName = nativeName.packageName();
    TypeSpec.Builder builder =
        TypeSpec.interfaceBuilder(nativeName)
            .addOriginatingElement(iface)
            .addModifiers(Modifier.PUBLIC)
            .addAnnotation(GENERATED)
            .addTypeVariables(typeVars)
            .addJavadoc(
                "Native Spring {@link $T}-style interface proxied for {@link $T}. Generated; do not edit.\n",
                IMPORT_HTTP_SERVICES,
                ClassName.get(iface));

    // Spring proxies the native interface, which extends nothing, so a client with no type-level
    // @HttpExchange of its own is given those Spring would have read from its bases.
    Elements elements = processingEnv.getElementUtils();
    Types types = processingEnv.getTypeUtils();
    Copying copying = copyingInto(packageName);
    builder.addAnnotations(
        copying.copiesOf(
            typeLevel,
            AnnotationSpecs.Place.TYPE,
            AnnotationSpecs::copyOf,
            drawnByTypeParameters(iface)));

    for (int i = 0; i < groups.size(); i++) {
      ClientMethod clientMethod = groups.get(i).getFirst();
      ExecutableElement method = clientMethod.element();
      ReturnInfo info = infos.get(i);
      boolean varargs = ClientMethods.takesVarargs(groups.get(i));
      TypeName successType =
          info.ignoresBody()
              ? ClassName.get(Void.class)
              : info.successNameIn(clientMethod.returnTypeName(packageName, elements, types));
      MethodSpec.Builder nativeMethod =
          MethodSpec.methodBuilder(method.getSimpleName().toString())
              .addModifiers(Modifier.PUBLIC, Modifier.ABSTRACT)
              .returns(ParameterizedTypeName.get(RESPONSE_ENTITY, successType))
              .addTypeVariables(clientMethod.typeVariableNames(packageName, elements, types));
      // The native method writes the success type alone of the return type, and overrides
      // nothing, as the native interface extends nothing.
      List<TypeMirror> written =
          Stream.concat(
                  info.ignoresBody() ? Stream.<TypeMirror>empty() : Stream.of(info.success()),
                  clientMethod.parameterTypesAndBounds().stream())
              .toList();
      nativeMethod.addAnnotations(
          copying.copiesOf(
              Copying.Carried.by(method, method.getAnnotationMirrors()),
              AnnotationSpecs.Place.METHOD,
              AnnotationSpecs::copyOf,
              Stream.of(drawnByWriting(written), drawnByVarargs(clientMethod, varargs))
                  .flatMap(Set::stream)
                  .collect(Lint.inNameOrder())));
      // Copy parameters with their binding annotations (@PathVariable, @RequestBody, …).
      // ParameterSpec.get(VariableElement) drops annotations, so copy them explicitly.
      for (ClientMethod.Parameter parameter : clientMethod.parameters()) {
        nativeMethod.addParameter(copyParameter(parameter, method, copying));
      }
      builder.addMethod(nativeMethod.varargs(varargs).build());
    }
    return builder.build();
  }

  // ---- the …Client facade -------------------------------------------------------------------

  private TypeSpec buildFacade(
      TypeElement iface,
      ClassName nativeName,
      TypeName nativeType,
      ClassName facadeName,
      List<TypeVariableName> typeVars,
      List<List<ClientMethod>> groups,
      List<ReturnInfo> infos,
      List<ErrorDecoding> decodings,
      List<AnnotationMirror> typeLevel) {
    String packageName = facadeName.packageName();
    Elements elements = processingEnv.getElementUtils();
    List<ClientMethod> methods = groups.stream().map(List::getFirst).toList();
    // The facade implements the client and redeclares its type parameters, bounds and all, and a
    // deprecated client's native interface carries the copied @Deprecated it names in a field.
    Set<Lint> classDrawn =
        Stream.of(
                drawnByClient(iface),
                drawnByTypeParameters(iface),
                drawnByVarargsOverrides(iface, groups))
            .flatMap(Set::stream)
            .collect(Lint.inNameOrder());
    TypeName facadeType = parameterise(facadeName, typeVars);
    TypeSpec.Builder builder =
        TypeSpec.classBuilder(facadeName)
            .addOriginatingElement(iface)
            // The facade inherits the client's member types, so a top-level type it imports by the
            // same simple name, such as a nested Objects, is written qualified
            .avoidClashesWithNestedClasses(iface)
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addAnnotation(GENERATED)
            .addAnnotations(AnnotationSpecs.suppressing(classDrawn, List.of()))
            .addTypeVariables(typeVars)
            .addSuperinterface(parameterise(ClassName.get(iface), typeVars))
            .addSuperinterface(ParameterizedTypeName.get(GENERATED_HTTP_CLIENT, facadeType))
            .addJavadoc("Generated Effect-Path client. Do not edit.\n")
            .addField(nativeType, "http", Modifier.PRIVATE, Modifier.FINAL)
            .addField(EXCHANGE_RETRY, "retry", Modifier.PRIVATE, Modifier.FINAL);

    MethodSpec.Builder constructor =
        MethodSpec.constructorBuilder()
            .addModifiers(Modifier.PUBLIC)
            .addParameter(nativeType, "http")
            .addParameter(DECODER_FACTORY, "decoderFactory")
            .addStatement("this.http = http")
            .addStatement("this.retry = $T.none()", EXCHANGE_RETRY);
    // A copy that repeats as a retry says shares every other field with the client it copies
    MethodSpec.Builder copy =
        MethodSpec.constructorBuilder()
            .addModifiers(Modifier.PRIVATE)
            .addParameter(facadeType, "client")
            .addParameter(EXCHANGE_RETRY, "retry")
            .addStatement("this.http = client.http")
            .addStatement("this.retry = retry");

    // Decoders are constructor-initialised final fields so the (stateless, thread-safe)
    // facade does not rebuild the decoder chain on every HTTP call.
    Set<String> usedFieldNames = new HashSet<>();
    List<@Nullable String> decoderFields = new ArrayList<>();
    // Each decoder names its error classes, in its field's type and in the constructor that
    // builds it: as class literals, and, where it has overrides, the error type as the type
    // argument of the chain. The constructor names the error type's @OnUndecodable method too.
    Set<Lint> constructorDrawn = EnumSet.noneOf(Lint.class);
    for (int i = 0; i < methods.size(); i++) {
      ExecutableElement method = methods.get(i).element();
      ReturnInfo info = infos.get(i);
      if (info.kind() == PathKind.MAYBE) {
        decoderFields.add(null);
        continue;
      }
      String fieldName = method.getSimpleName() + "Decoder";
      int suffix = 2;
      while (!usedFieldNames.add(fieldName)) {
        fieldName = method.getSimpleName() + "Decoder" + suffix++;
      }
      TypeMirror error = Objects.requireNonNull(info.error());
      ErrorDecoding decoding = decodings.get(i);
      List<StatusOverride> overrides = decoding.overrides();
      builder.addField(
          FieldSpec.builder(
                  ParameterizedTypeName.get(RESPONSE_ERROR_DECODER, rawClass(error)),
                  fieldName,
                  Modifier.PRIVATE,
                  Modifier.FINAL)
              .addAnnotations(
                  AnnotationSpecs.suppressing(drawnByWriting(List.of(error)), List.of()))
              .build());
      constructorDrawn.addAll(
          drawnByClassLiterals(
              Stream.concat(Stream.of(error), overrides.stream().map(StatusOverride::errorType))));
      if (!overrides.isEmpty()) {
        constructorDrawn.addAll(drawnByWriting(List.of(error)));
      }
      constructorDrawn.addAll(
          Deprecations.drawnBy(decoding.fallback().stream().map(Fallback::method), elements));
      constructor.addStatement("this.$L = $L", fieldName, decoderExpression(error, decoding));
      copy.addStatement("this.$L = client.$L", fieldName, fieldName);
      decoderFields.add(fieldName);
    }

    builder.addMethod(
        constructor
            .addAnnotations(AnnotationSpecs.suppressing(constructorDrawn, List.of()))
            .build());
    builder.addMethod(copy.build());
    builder.addMethod(
        MethodSpec.methodBuilder("withExchangeRetry")
            .addAnnotation(Override.class)
            .addModifiers(Modifier.PUBLIC)
            .returns(facadeType)
            .addParameter(EXCHANGE_RETRY, "retry")
            .addStatement(
                "return new $T(this, $T.requireNonNull(retry, $S))",
                facadeType,
                Objects.class,
                "retry must not be null")
            .build());

    for (int i = 0; i < methods.size(); i++) {
      builder.addMethod(
          buildFacadeMethod(
              iface,
              groups.get(i),
              infos.get(i),
              decodings.get(i),
              decoderFields.get(i),
              typeLevel,
              packageName));
    }
    return builder.build();
  }

  /**
   * Warns of each {@code @OnStatus} on a {@code MaybePath} method, which has no error channel for
   * it to decode into. Every declaration the client inherits a method from is named, though the
   * client follows one, since none of them has an effect.
   */
  private void warnOfIneffectiveOverrides(
      TypeElement iface, List<List<ClientMethod>> groups, List<ReturnInfo> infos) {
    for (int i = 0; i < groups.size(); i++) {
      if (infos.get(i).kind() == PathKind.MAYBE) {
        for (ClientMethod declaration : groups.get(i)) {
          if (declaration.element().getAnnotationsByType(OnStatus.class).length > 0) {
            warn(
                "@OnStatus has no effect on a MaybePath method (it has no error channel).",
                iface,
                declaration.element());
          }
        }
      }
    }
  }

  /**
   * The facade's implementation of one method. It overrides each of the method's declarations, and
   * each method one of them overrides in turn, and calls the native method, which carries the first
   * declaration's annotations, {@code @Deprecated} among them; it writes the client's return type,
   * parameter types and type parameters, and is varargs where any declaration is. A deprecated one
   * among them is suppressed on it, as is a raw type it writes, and a varargs parameter of a type
   * javac does not reify.
   */
  private MethodSpec buildFacadeMethod(
      TypeElement iface,
      List<ClientMethod> declarations,
      ReturnInfo info,
      ErrorDecoding decoding,
      @Nullable String decoderField,
      List<AnnotationMirror> typeLevel,
      String packageName) {
    Elements elements = processingEnv.getElementUtils();
    Types types = processingEnv.getTypeUtils();
    ClientMethod clientMethod = declarations.getFirst();
    ExecutableElement method = clientMethod.element();
    String name = method.getSimpleName().toString();
    boolean varargs = ClientMethods.takesVarargs(declarations);
    Set<Lint> drawn =
        Stream.of(
                Deprecations.drawnBy(
                    ClientMethods.overriddenBy(iface, declarations, elements), elements),
                drawnByWriting(clientMethod.written()),
                drawnByVarargs(clientMethod, varargs))
            .flatMap(Set::stream)
            .collect(Lint.inNameOrder());
    MethodSpec.Builder facadeMethod =
        MethodSpec.methodBuilder(name)
            .addAnnotations(
                AnnotationSpecs.suppressing(
                    drawn, List.of(AnnotationSpec.builder(Override.class).build())))
            .addModifiers(Modifier.PUBLIC)
            .returns(clientMethod.returnTypeName(packageName, elements, types))
            .addTypeVariables(clientMethod.typeVariableNames(packageName, elements, types));
    List<ClientMethod.Parameter> parameters = clientMethod.parameters();
    String args =
        parameters.stream().map(ClientMethod.Parameter::name).collect(Collectors.joining(", "));
    for (ClientMethod.Parameter parameter : parameters) {
      facadeMethod.addParameter(
          ParameterSpec.builder(parameter.typeName(packageName, elements, types), parameter.name())
              .build());
    }
    facadeMethod.varargs(varargs);

    // An @OnStatus(404) says that a 404 is an error of this method, which then finds nothing only
    // where a success has no body
    boolean nothingOn404 =
        info.kind().looksUp()
            && decoding.overrides().stream().noneMatch(override -> override.status() == 404);
    // The client's retry repeats the exchange of a method that is safe to repeat, and of any other
    // only when its request never left, unless @Idempotent(false) rules that out
    CodeBlock exchange = CodeBlock.of("() -> this.http.$L($L)", name, args);
    CodeBlock call =
        switch (Idempotency.of(clientMethod, typeLevel, elements, types)) {
          case WHEN_SELECTED ->
              decoderField == null
                  ? CodeBlock.of("this.retry.repeating($L)", exchange)
                  : CodeBlock.of(
                      "this.retry.$L($L, this.$L)",
                      nothingOn404 ? "repeatingLookup" : "repeating",
                      exchange,
                      decoderField);
          case WHEN_UNSENT -> CodeBlock.of("this.retry.repeatingUnsent($L)", exchange);
          case NEVER -> exchange;
        };
    if (info.kind().looksUp()) {
      call =
          CodeBlock.of(
              "$T.$L($L)",
              HKJ_CLIENT_EXCHANGE,
              info.ignoresBody() ? "maybeUnitBody" : "maybeBody",
              call);
    }
    if (nothingOn404) {
      call = CodeBlock.of("$T.nothingOn404($L)", HKJ_CLIENT_EXCHANGE, call);
    }
    facadeMethod.addStatement(
        switch (info.kind()) {
          case EITHER ->
              CodeBlock.of(
                  "return $T.$L($L, this.$L)",
                  HKJ_CLIENT_EXCHANGE,
                  info.translator("either"),
                  call,
                  decoderField);
          case EITHER_VTASK ->
              CodeBlock.of(
                  "return $T.$L($L, this.$L)",
                  HKJ_CLIENT_EXCHANGE,
                  info.translator("eitherVTask"),
                  call,
                  decoderField);
          case EITHER_MAYBE ->
              CodeBlock.of(
                  "return $T.either($L, this.$L)", HKJ_CLIENT_EXCHANGE, call, decoderField);
          case EITHER_VTASK_MAYBE ->
              CodeBlock.of(
                  "return $T.eitherVTask($L, this.$L)", HKJ_CLIENT_EXCHANGE, call, decoderField);
          case MAYBE ->
              CodeBlock.of("return $T.$L($L)", HKJ_CLIENT_EXCHANGE, info.translator("maybe"), call);
        });
    return facadeMethod.build();
  }

  /**
   * Builds the {@link ResponseErrorDecoder} expression for a method: {@code
   * decoderFactory.create(E.class)} by default, or a {@code ResponseErrorDecoders} status-dispatch
   * chain when the method carries {@link org.higherkindedj.spring.client.OnStatus} overrides. The
   * error type's {@link Fallback}, where it has one, wraps the whole of either.
   */
  private static CodeBlock decoderExpression(TypeMirror error, ErrorDecoding decoding) {
    CodeBlock decoder = dispatchExpression(error, decoding.overrides());
    return decoding
        .fallback()
        .map(fallback -> CodeBlock.join(List.of(decoder, fallback.call(rawClass(error))), ""))
        .orElse(decoder);
  }

  private static CodeBlock dispatchExpression(TypeMirror error, List<StatusOverride> overrides) {
    ClassName errorRaw = rawClass(error);
    if (overrides.isEmpty()) {
      return CodeBlock.of("decoderFactory.create($T.class)", errorRaw);
    }
    CodeBlock.Builder builder =
        CodeBlock.builder()
            .add(
                "$T.<$T>forDefault(decoderFactory, $T.class)",
                RESPONSE_ERROR_DECODERS,
                errorRaw,
                errorRaw);
    for (StatusOverride override : overrides) {
      builder.add(".on($L, $T.class)", override.status(), rawClass(override.errorType()));
    }
    return builder.add(".build()").build();
  }

  /**
   * Reads valid {@link org.higherkindedj.spring.client.OnStatus} overrides off a method, reporting
   * each that is not, so it is read once per method. It reads none where the method has no error
   * type to check them against: its return type is refused, or is a {@code MaybePath}.
   *
   * @param info the method's return type as the analysis matched it, or null where it did not
   */
  private List<StatusOverride> readStatusOverrides(
      TypeElement iface, ExecutableElement method, @Nullable ReturnInfo info) {
    if (info == null || info.kind() == PathKind.MAYBE) {
      return List.of();
    }
    reportUnmatchedStatuses(iface, method);
    TypeMirror methodError = Objects.requireNonNull(info.error());
    List<StatusOverride> result = new ArrayList<>();
    Set<Integer> seen = new HashSet<>();
    for (OnStatus annotation : method.getAnnotationsByType(OnStatus.class)) {
      TypeMirror errorType = onStatusErrorType(annotation);
      // Checked first: the assignability check below would call a missing type not assignable.
      Optional<Reports.Refusal> refusal =
          missingTypeRefusal("@OnStatus error type", errorType, method);
      if (refusal.isPresent()) {
        refuse(refusal.get(), iface, method);
        continue;
      }
      if (!isConcreteClass(errorType)) {
        error(
            "@OnStatus error type must be a concrete, non-generic class (so the decoder can bind it "
                + "with E.class); found: "
                + errorType,
            iface,
            method);
        continue;
      }
      // javac shows no supertypes where it hides the method's error type, so its compile of the
      // generated client checks the class against it.
      if (hidden.hiding(methodError).isEmpty()
          && !processingEnv.getTypeUtils().isSubtype(errorType, methodError)) {
        error(
            "@OnStatus error type "
                + errorType
                + " is not assignable to the method's error type "
                + methodError
                + ".",
            iface,
            method);
        continue;
      }
      // After the assignability check, so the fix line names Unit only where a Unit fits: Void is
      // assignable only to Object, which takes a Unit too.
      if (isVoid(errorType)) {
        error(
            voidErrorMessage("@OnStatus", "every " + annotation.value() + " response"),
            iface,
            method);
        continue;
      }
      if (!seen.add(annotation.value())) {
        warn(
            "Duplicate @OnStatus for status " + annotation.value() + "; the last one wins.",
            iface,
            method);
      }
      if (isStatusCode(annotation.value())) {
        result.add(new StatusOverride(annotation.value(), errorType));
      }
    }
    return List.copyOf(result);
  }

  /**
   * Reports each status an {@code @OnStatus} of the method names, once, that no error response has:
   * one outside 100 to 999 is refused, since no response carries it, and one outside 400 to 599 is
   * warned of, since only a status handler of the application's own makes an error of it.
   */
  private void reportUnmatchedStatuses(TypeElement iface, ExecutableElement method) {
    Arrays.stream(method.getAnnotationsByType(OnStatus.class))
        .mapToInt(OnStatus::value)
        .distinct()
        .forEach(
            status -> {
              if (!isStatusCode(status)) {
                error(
                    "@OnStatus("
                        + status
                        + ") can never match: a status code is a three-digit number from 100 to"
                        + " 999.",
                    iface,
                    method);
              } else if (status < 400 || status > 599) {
                warn(
                    "@OnStatus("
                        + status
                        + ") has no effect unless the application adds its own status handler:"
                        + " Spring's RestClient treats only 400 to 599 as errors.",
                    iface,
                    method);
              }
            });
  }

  /** Whether a response can carry the status: a three-digit number from 100 to 999. */
  private static boolean isStatusCode(int status) {
    return status >= 100 && status <= 999;
  }

  /**
   * The method the error type marks {@code @OnUndecodable}, reporting one the generated client
   * cannot use, unless it is already reported where it is declared. It reads none where the method
   * has no error type: its return type is refused, or is a {@code MaybePath}.
   *
   * @param info the method's return type as the analysis matched it, or null where it did not
   * @param read what each error type of this client was read as, so that one is reported once,
   *     however many methods declare it
   */
  private Optional<Fallback> readFallback(
      TypeElement iface,
      ExecutableElement method,
      @Nullable ReturnInfo info,
      String packageName,
      Map<TypeElement, Optional<Fallback>> read) {
    if (info == null || info.kind() == PathKind.MAYBE) {
      return Optional.empty();
    }
    TypeMirror error = Objects.requireNonNull(info.error());
    return read.computeIfAbsent(
        (TypeElement) ((DeclaredType) error).asElement(),
        errorType ->
            switch (Fallback.of(
                error,
                packageName,
                processingEnv.getElementUtils(),
                processingEnv.getTypeUtils())) {
              case Fallback.None _ -> Optional.empty();
              case Fallback.Usable(Fallback fallback) -> Optional.of(fallback);
              case Fallback.Refused(String message, boolean ofTheType) -> {
                if (!(ofTheType && marked.reported(errorType))) {
                  error(message, iface, method);
                }
                yield Optional.empty();
              }
            });
  }

  /** Extracts the {@code error()} class of an {@link OnStatus} as a {@link TypeMirror}. */
  private static TypeMirror onStatusErrorType(OnStatus annotation) {
    try {
      annotation.error();
      throw new IllegalStateException("unreachable: Class member access should throw");
    } catch (MirroredTypeException e) {
      return e.getTypeMirror();
    }
  }

  // ---- the @Configuration wiring ------------------------------------------------------------

  private TypeSpec buildConfiguration(
      TypeElement iface,
      ClassName nativeName,
      ClassName facadeName,
      String simpleName,
      String group) {
    ClassName ifaceName = ClassName.get(iface);
    MethodSpec bean =
        MethodSpec.methodBuilder(decapitalise(simpleName) + "Client")
            .addAnnotation(BEAN)
            .addModifiers(Modifier.PUBLIC)
            .returns(ifaceName)
            .addParameter(nativeName, "http")
            .addParameter(DECODER_FACTORY, "decoderFactory")
            .addStatement("return new $T(http, decoderFactory)", facadeName)
            .build();

    // The configuration names the client, and the native interface, which carries a deprecated
    // client's copied @Deprecated, in its annotations as well as its bean method.
    return TypeSpec.classBuilder(configurationNameOf(iface))
        .addOriginatingElement(iface)
        .addModifiers(Modifier.PUBLIC)
        .addAnnotation(GENERATED)
        .addAnnotations(AnnotationSpecs.suppressing(drawnByClient(iface), List.of()))
        .addJavadoc(
            "Registers the {@link $T} HTTP Service group and the client bean. Generated; do not edit.\n",
            nativeName)
        .addAnnotation(
            AnnotationSpec.builder(CONFIGURATION)
                .addMember("proxyBeanMethods", "$L", false)
                .build())
        .addAnnotation(
            AnnotationSpec.builder(IMPORT_HTTP_SERVICES)
                // Not $S, which writes a character outside ASCII as it is
                .addMember(
                    "group", "$L", processingEnv.getElementUtils().getConstantExpression(group))
                .addMember("types", "$T.class", nativeName)
                .build())
        // A class in an exported package that declares no constructor exposes the default one,
        // which -Xlint:missing-explicit-ctor reports in a named module.
        .addMethod(
            MethodSpec.constructorBuilder()
                .addModifiers(Modifier.PUBLIC)
                .addJavadoc("Creates the configuration Spring instantiates.\n")
                .build())
        .addMethod(bean)
        .build();
  }

  // ---- analysis helpers ---------------------------------------------------------------------

  /**
   * Copies a parameter's type, name and binding annotations onto the native interface method. A
   * name-binding annotation ({@code @PathVariable}, {@code @RequestParam}, …) without an explicit
   * name gets one injected from the source parameter — the processor knows the name even when the
   * consuming build does not compile with {@code -parameters}. An empty name it was written with
   * gives way to the injected one, so the copy carries one name. Which annotations are copied is
   * {@link Copying}'s to say, as for the method itself, whose declaration carries them.
   *
   * <p>The parameter always keeps its own annotations; the type's name omits any annotation type
   * already written in front of the parameter from the part of the type that javac already
   * annotates through the parameter's copy (an array's component type, an inner class's enclosing
   * type, or the type itself otherwise), avoiding duplicate {@code TYPE_USE} annotations on static
   * nested types and preserving parameter annotations on compiled generic base methods.
   */
  private ParameterSpec copyParameter(
      ClientMethod.Parameter parameter, ExecutableElement method, Copying copying) {
    String parameterName = parameter.name();
    List<AnnotationSpec> annotations =
        copying.copiesOf(
            Copying.Carried.by(method, parameter.element().getAnnotationMirrors()),
            AnnotationSpecs.Place.PARAMETER,
            mirror ->
                needsExplicitName(mirror, parameter)
                    ? named(AnnotationSpecs.copyOf(mirror), parameterName)
                    : AnnotationSpecs.copyOf(mirror),
            Set.of());
    Set<TypeName> onParameter =
        annotations.stream().map(AnnotationSpec::type).collect(Collectors.toSet());
    return ParameterSpec.builder(
            parameter.typeName(
                copying.targetPackage(),
                processingEnv.getElementUtils(),
                processingEnv.getTypeUtils(),
                onParameter),
            parameterName)
        .addAnnotations(annotations)
        .build();
  }

  /**
   * A copied name-binding annotation with {@code name} as its {@code value}, in place of the empty
   * {@code value} or {@code name} it may have been written with: javapoet would write a second
   * {@code value} beside an empty one as an array, which does not compile.
   */
  private static AnnotationSpec named(AnnotationSpec copy, String name) {
    AnnotationSpec.Builder named = AnnotationSpec.builder((ClassName) copy.type());
    copy.members()
        .forEach(
            (member, blocks) -> {
              if (!BINDING_NAME_MEMBERS.contains(member)) {
                blocks.forEach(block -> named.addMember(member, block));
              }
            });
    return named.addMember("value", "$S", name).build();
  }

  /**
   * Refuses each name the client's generated classes would take that a class no HKJ generator wrote
   * already has, and returns whether it refused any, before any of them is written. javac's Filer
   * refuses a name a source of this compilation declares, but only once the files before it are
   * written, and writes over a class file with no more than a warning, and Gradle reads a
   * hand-written class it did not recompile with the client from its class file.
   */
  private boolean refusesTaken(TypeElement iface, List<ClassName> written) {
    List<String> taken =
        written.stream()
            .map(ClassName::canonicalName)
            .filter(classFiles()::takenByUngeneratedClass)
            .toList();
    for (String name : taken) {
      // Worded as hkj-processor's GeneratedNames.refusesTaken words it, so that one quoted
      // fragment finds both in the book.
      error(
          "@HkjHttpClient: the generated class '"
              + name
              + "' has the name of a class no HKJ generator wrote. That class is declared in this"
              + " compilation, or read from a class file without HKJ's @Generated, such as a"
              + " dependency's, another processor's output from an earlier build, or a"
              + " hand-written class Gradle's incremental build did not recompile. A generated"
              + " class cannot take its name. Rename that class where it is yours, or rebuild from"
              + " clean where it is an earlier build's output. Otherwise rename '"
              + iface.getSimpleName()
              + "', whose generated classes take their names from it.",
          iface);
    }
    return !taken.isEmpty();
  }

  /**
   * Refuses a method whose binding names would come from names its class file did not keep, and
   * returns whether it refused. A name-binding annotation written without a name takes the
   * parameter's (see {@link #copyParameter}), and in a class file compiled without {@code
   * -parameters} javac reads only {@code arg0}, {@code arg1}, which Spring would then bind. A
   * method is read from a class file where its interface is in a dependency, and, in Gradle's
   * incremental build, where a base interface of this compilation has not changed since the last
   * build.
   */
  private boolean refusesLostBindingNames(TypeElement iface, ClientMethod method) {
    if (classFiles().keepsParameterNames(method.element())) {
      return false;
    }
    List<String> unnamed =
        method.parameters().stream()
            .filter(
                parameter ->
                    parameter.element().getAnnotationMirrors().stream()
                        .anyMatch(mirror -> needsExplicitName(mirror, parameter)))
            .map(parameter -> "'" + parameter.name() + "'")
            .toList();
    if (unnamed.isEmpty()) {
      return false;
    }
    String base = method.declaring().getSimpleName().toString();
    error(
        "@HkjHttpClient cannot name the binding of "
            + (unnamed.size() == 1 ? "parameter " : "parameters ")
            + String.join(", ", unnamed)
            + ": "
            + base
            + " is read from a class file that records no parameter names, as one compiled without"
            + " -parameters does, whether it is a jar's or a base Gradle's incremental build did not"
            + " recompile. javac reads the names as 'arg0', 'arg1', and Spring would bind those."
            + " Compile "
            + base
            + " with -parameters, write each binding's name, as in @PathVariable(\"id\"), or"
            + " redeclare '"
            + method.element().getSimpleName()
            + "' on the client.",
        iface,
        method.element());
    return true;
  }

  /**
   * Reports each type-level annotation the native interface cannot carry, and returns whether it
   * reported any. One the client writes may name a type the generated interfaces cannot, such as
   * one nested privately where the client is. One it inherits may be written through an annotation
   * its package cannot write. Or the processor cannot see which it inherits, since a base carries
   * an annotation javac could not resolve, through which Spring may read one. The generated client
   * would then not compile, or would call another URL than Spring would, so the author says which
   * it is.
   */
  private boolean refusesTypeLevelAnnotations(
      TypeElement iface, HttpExchanges.Inherited inherited, String packageName) {
    String client = iface.getSimpleName().toString();
    String declare = "declare @HttpExchange on " + client + " as the client should have it.";
    Stream<Reports.Refusal> inheritedRefusals =
        switch (inherited) {
          case HttpExchanges.None _ -> Stream.empty();
          case HttpExchanges.Found(TypeElement base, List<AnnotationMirror> annotations) ->
              refusalsOf(
                  iface,
                  annotations,
                  AnnotationSpecs.Place.TYPE,
                  annotation ->
                      nameOf(annotation)
                          + ", the type-level @HttpExchange "
                          + client
                          + " inherits from "
                          + base.getSimpleName()
                          + ",",
                  base,
                  packageName,
                  _ -> declare);
          case HttpExchanges.Unreadable(
                  TypeElement base,
                  AnnotationMirror annotation,
                  DeclaredType missing,
                  TypeElement writer) ->
              switch (restating().decide(missing, writer)) {
                case Restating.Refuse _ ->
                    Stream.of(
                        new Reports.Refusal(
                            unreadableRefusal(iface, base, annotation, missing, writer, declare),
                            true));
                // In source the client waits for it, one javac hides has refused the client
                // already, and javac resolved nothing an Unreadable names.
                case Restating.Await _, Restating.Restate _, Restating.Hidden _ -> Stream.empty();
              };
        };
    List<Reports.Refusal> refusals =
        Stream.concat(
                refusalsOf(
                    iface,
                    iface.getAnnotationMirrors(),
                    AnnotationSpecs.Place.TYPE,
                    HkjHttpClientProcessor::nameOf,
                    iface,
                    packageName,
                    HkjHttpClientProcessor::ownRemedy),
                inheritedRefusals)
            .toList();
    refusals.forEach(refusal -> reports.refuse(refusal, refusal.message(), iface));
    return !refusals.isEmpty();
  }

  /**
   * The refusal of a type-level {@code @HttpExchange} the processor cannot see, as {@code base}
   * carries an annotation leading to a type javac could not resolve.
   */
  private static String unreadableRefusal(
      TypeElement iface,
      TypeElement base,
      AnnotationMirror annotation,
      DeclaredType missing,
      TypeElement writer,
      String remedy) {
    // The base names the missing type itself exactly when its own annotation is the one missing.
    String carried =
        writer.equals(base)
            ? nameOf(annotation) + ", which"
            : nameOf(annotation) + ", composed from @" + missing + ", which";
    return "@HkjHttpClient cannot tell whether "
        + iface.getSimpleName()
        + " inherits a type-level @HttpExchange from "
        + base.getSimpleName()
        + ": "
        + base.getSimpleName()
        + " carries "
        + carried
        + NOT_ON_CLASSPATH
        + ", or "
        + remedy;
  }

  /**
   * Reports each type a method restates that a class file names and this compilation's classpath
   * lacks, as {@link Restating} decides, and returns whether it reported any: one its success type
   * names, a parameter's type, or a bound of the method's own type parameter, at any depth. The
   * generated client would name it, and fail to compile there. A type a class file binds a base's
   * type variable to counts where the variable stands, as {@link ClientMethods#within(ClientMethod,
   * ClientMethods.Written)} follows it. The error type is read on its own, as {@link #eitherInfo}
   * reads it, and a type source names is one the client waits for. Each refusal names the method,
   * the place and the missing type; the remedy is the dependency, as a redeclared method could not
   * name the type either.
   *
   * @param info the method's return type as the analysis matched it, or null where it did not, and
   *     so no success type stands apart
   */
  private boolean refusesMissingTypes(
      TypeElement iface, ClientMethod method, @Nullable ReturnInfo info) {
    record Restated(String place, ClientMethods.Written written) {}
    ExecutableElement element = method.element();
    TypeElement declaring = method.declaring();
    Stream<Restated> success =
        info == null
            ? Stream.empty()
            : Stream.of(
                new Restated(
                    "the success type", ClientMethods.writtenAt(method, info.kind().successPath)));
    Stream<Restated> parameters =
        element.getParameters().stream()
            .map(
                parameter ->
                    new Restated(
                        "the type of parameter '" + parameter.getSimpleName() + "'",
                        new ClientMethods.Written(parameter.asType(), declaring)));
    Stream<Restated> bounds =
        element.getTypeParameters().stream()
            .flatMap(
                parameter ->
                    parameter.getBounds().stream()
                        .map(
                            bound ->
                                new Restated(
                                    "a bound of type parameter " + parameter.getSimpleName(),
                                    new ClientMethods.Written(bound, declaring))));
    List<Reports.Refusal> refusals =
        Stream.of(success, parameters, bounds)
            .flatMap(restated -> restated)
            .flatMap(
                restated ->
                    ClientMethods.within(method, restated.written())
                        .flatMap(
                            written ->
                                missingTypeRefusal(
                                    "@HkjHttpClient cannot restate " + restated.place() + ":",
                                    written.type(),
                                    written.writer())
                                    .stream()))
            .distinct()
            .toList();
    refusals.forEach(refusal -> refuse(refusal, iface, element));
    return !refusals.isEmpty();
  }

  /**
   * Reports each annotation a method carries, on itself or on a parameter, that its native
   * counterpart cannot carry, and returns whether it reported any. Spring reads each one retained
   * at run time on the request, so none of those can be left off. A method the client declares is
   * refused only for a type the generated interfaces cannot name, such as one nested privately
   * where the client is: javac reports any other name the client's own source cannot reach.
   */
  private boolean refusesUnwritableAnnotations(
      TypeElement iface, ClientMethod method, String packageName) {
    ExecutableElement element = method.element();
    String redeclare =
        "redeclare '"
            + element.getSimpleName()
            + "' on "
            + iface.getSimpleName()
            + " as the client should have it.";
    Function<AnnotationSpecs.Refusable, String> remedy =
        method.declaring().equals(iface) ? HkjHttpClientProcessor::ownRemedy : _ -> redeclare;
    List<Reports.Refusal> refusals =
        Stream.concat(
                refusalsOf(
                    iface,
                    element.getAnnotationMirrors(),
                    AnnotationSpecs.Place.METHOD,
                    HkjHttpClientProcessor::nameOf,
                    element,
                    packageName,
                    remedy),
                method.parameters().stream()
                    .flatMap(
                        parameter ->
                            refusalsOf(
                                iface,
                                parameter.element().getAnnotationMirrors(),
                                AnnotationSpecs.Place.PARAMETER,
                                annotation ->
                                    nameOf(annotation) + " on parameter '" + parameter.name() + "'",
                                element,
                                packageName,
                                remedy)))
            .toList();
    refusals.forEach(refusal -> refuse(refusal, iface, element));
    return !refusals.isEmpty();
  }

  /**
   * The remedy for an annotation the client writes itself that its package cannot name: one nested
   * privately where the client is needs package access, and one in another package, such as a
   * protected one a class the client is nested in inherits, needs to be public.
   */
  private static String ownRemedy(AnnotationSpecs.Refusable obstacle) {
    return switch (obstacle) {
      case AnnotationSpecs.NotPublic(String _, boolean inPackage) ->
          inPackage ? "make it package-private or public." : "make it public.";
      // The client is source, where it waits for a type javac could not resolve, or for another
      // version of one, and where javac refuses a @Target constant its JDK lacks itself, so none of
      // these is ever refused on the client's own annotation.
      case AnnotationSpecs.Missing _,
          AnnotationSpecs.Skewed _,
          AnnotationSpecs.UnknownTargetKind _ ->
          "add the dependency it names.";
    };
  }

  /**
   * The refusal of each of {@code annotations}, which {@code writer} carries, that the client's
   * package cannot write at {@code place} and Spring could read, each labelled as {@code label}
   * names it.
   */
  private Stream<Reports.Refusal> refusalsOf(
      TypeElement iface,
      List<? extends AnnotationMirror> annotations,
      AnnotationSpecs.Place place,
      Function<AnnotationMirror, String> label,
      Element writer,
      String packageName,
      Function<AnnotationSpecs.Refusable, String> remedy) {
    return annotations.stream()
        .flatMap(
            annotation ->
                obstacleTo(iface, annotation, place, writer, packageName, remedy)
                    .map(
                        obstacle ->
                            new Reports.Refusal(
                                "@HkjHttpClient cannot copy "
                                    + label.apply(annotation)
                                    + " onto "
                                    + nativeNameOf(iface)
                                    + ", the interface Spring proxies: "
                                    + obstacle.message(),
                                obstacle.mayCome()))
                    .stream());
  }

  /**
   * Why the client's package cannot write an annotation that {@code writer} carries, ending with
   * the remedy, or nothing where {@link Copying} does not refuse the client for it.
   */
  private Optional<Reports.Refusal> obstacleTo(
      TypeElement iface,
      AnnotationMirror annotation,
      AnnotationSpecs.Place place,
      Element writer,
      String packageName,
      Function<AnnotationSpecs.Refusable, String> remedy) {
    return switch (copyingInto(packageName).decide(annotation, place, writer)) {
      case Copying.Refuse(AnnotationSpecs.Refusable reason) ->
          Optional.of(
              new Reports.Refusal(
                  switch (reason) {
                    case AnnotationSpecs.NotPublic notPublic ->
                        itOr(notPublic.named(), annotation)
                            + " is not public, so "
                            + nativeNameOf(iface)
                            + " cannot name it; "
                            + remedy.apply(notPublic);
                    case AnnotationSpecs.Missing missing ->
                        itOr(missing.named(), annotation)
                            + missing.where().map(where -> ", " + where + ",").orElse("")
                            + NOT_ON_CLASSPATH
                            + ", or "
                            + remedy.apply(missing);
                    case AnnotationSpecs.Skewed skewed ->
                        skewed.type()
                            + " on this compilation's classpath "
                            + skewed.differs()
                            + "; build against the version of it "
                            + declaringTypeOf(writer).getSimpleName()
                            + " was compiled with, or "
                            + remedy.apply(skewed);
                    case AnnotationSpecs.UnknownTargetKind unknown ->
                        unknown.type()
                            + " names "
                            + unknown.kind()
                            + " in its @Target, an ElementType constant this JDK lacks; build"
                            + " against a version of it made for this JDK, or "
                            + remedy.apply(unknown);
                  },
                  reason instanceof AnnotationSpecs.Missing));
      // The client waits, or is refused whole for a type javac hides, or nothing stops the copy.
      case Copying.Await _, Copying.Copy _, Copying.LeaveOff _, Copying.Hidden _ ->
          Optional.empty();
    };
  }

  /** "it" for the annotation itself, since the refusal has just named it, or else the name. */
  private static String itOr(String named, AnnotationMirror annotation) {
    return named.equals(String.valueOf(annotation.getAnnotationType())) ? "it" : named;
  }

  /** An annotation's type as a diagnostic names it, such as {@code @com.upstream.LocalGet}. */
  private static String nameOf(AnnotationMirror annotation) {
    return "@" + annotation.getAnnotationType();
  }

  /**
   * The simple names of the classes a client is generated as, each in the client's package: the
   * native interface, the facade, and, for a client with no type parameters, the configuration.
   */
  static List<String> generatedNamesOf(TypeElement iface) {
    return iface.getTypeParameters().isEmpty()
        ? List.of(nativeNameOf(iface), facadeNameOf(iface), configurationNameOf(iface))
        : List.of(nativeNameOf(iface), facadeNameOf(iface));
  }

  private static String nativeNameOf(TypeElement iface) {
    return iface.getSimpleName() + "HttpExchange";
  }

  private static String facadeNameOf(TypeElement iface) {
    return iface.getSimpleName() + "Client";
  }

  private static String configurationNameOf(TypeElement iface) {
    return iface.getSimpleName() + "ClientConfiguration";
  }

  /** The type an element is declared in, or the type itself. */
  private static TypeElement declaringTypeOf(Element element) {
    return element instanceof TypeElement type ? type : (TypeElement) element.getEnclosingElement();
  }

  /** The compilation's class files, as {@link ClassFiles} reads them. */
  private ClassFiles classFiles() {
    return new ClassFiles(processingEnv.getElementUtils());
  }

  /** How the client treats each type javac could not resolve. */
  private Restating restating() {
    return new Restating(classFiles(), hidden);
  }

  /**
   * True for a name-binding annotation that names no binding and is not an <em>aggregate</em>
   * binder. One names none where it writes neither {@code value} nor {@code name}, or writes them
   * empty, which Spring reads as no name and binds by the parameter's. A {@code Map}/{@code
   * MultiValueMap} parameter on {@code @RequestParam}/{@code @RequestHeader}/{@code @CookieValue},
   * or a {@code Map} on {@code @PathVariable}, binds <em>every</em> name/value pair when left
   * unnamed — injecting a name would change it into a single-entry binder, so it must stay unnamed.
   * The parameter's type is the one the client has, so a base's {@code P} that the client binds to
   * a {@code Map} is an aggregate binder too.
   */
  private boolean needsExplicitName(AnnotationMirror mirror, ClientMethod.Parameter parameter) {
    String annotationType = mirror.getAnnotationType().toString();
    if (!NAME_BINDING_ANNOTATIONS.contains(annotationType)) {
      return false;
    }
    if (isMapType(ClientMethods.erasureOf(parameter, processingEnv.getTypeUtils()))) {
      return false;
    }
    return mirror.getElementValues().entrySet().stream()
        .noneMatch(
            member ->
                BINDING_NAME_MEMBERS.contains(member.getKey().getSimpleName().toString())
                    && !"".equals(member.getValue().getValue()));
  }

  /**
   * True when an erased type is (a subtype of) {@link java.util.Map} — including {@code
   * MultiValueMap}.
   */
  private boolean isMapType(TypeMirror erasure) {
    var types = processingEnv.getTypeUtils();
    TypeElement mapElement = processingEnv.getElementUtils().getTypeElement("java.util.Map");
    if (mapElement == null) {
      return false;
    }
    return types.isAssignable(erasure, types.erasure(mapElement.asType()));
  }

  /**
   * Reports a method the client inherits from declarations the generated client would write
   * differently, and returns whether it did. The client implements such a method once, so it could
   * follow only one of them: call one of the endpoints they map, decode with one set of overrides,
   * or promise one contract, and which one is the author's to say.
   */
  private boolean refusesDivergentDeclarations(
      TypeElement iface,
      List<ClientMethod> declarations,
      List<AnnotationMirror> typeLevel,
      String packageName) {
    ClientMethod first = declarations.getFirst();
    Map<String, String> written = writtenParts(first, typeLevel, packageName);
    for (ClientMethod other : declarations.subList(1, declarations.size())) {
      Map<String, String> otherWritten = writtenParts(other, typeLevel, packageName);
      Set<String> parts = new TreeSet<>(written.keySet());
      parts.addAll(otherWritten.keySet());
      Optional<String> differing =
          parts.stream()
              .filter(part -> !Objects.equals(written.get(part), otherWritten.get(part)))
              .findFirst();
      if (differing.isPresent()) {
        String name = first.element().getSimpleName().toString();
        error(
            "@HkjHttpClient implements '"
                + name
                + "' once for two methods "
                + iface.getSimpleName()
                + " inherits, "
                + qualifiedMethodName(first)
                + " and "
                + qualifiedMethodName(other)
                + ", which the generated client would write differently: "
                + differing.get()
                + " differs. Redeclare '"
                + name
                + "' on "
                + iface.getSimpleName()
                + " as the client should have it.",
            iface);
        return true;
      }
    }
    return false;
  }

  /**
   * What the generated client writes for a method, part by part: its annotations, its
   * {@code @OnStatus} overrides, whether a retrying client repeats it, its return type, its type
   * parameters, and each parameter's type and annotations.
   *
   * <p>Each part is read as the generated client means it rather than as it is spelt. A parameter's
   * name counts only where the processor injects it into a binding annotation. The overrides count
   * as the status-to-error map the decoder builds, the last one for a status winning, whatever
   * order they are written in, and not at all on a {@code MaybePath}, which builds no decoder. An
   * {@code @Idempotent} counts as what it makes of the method, so one that says what the HTTP
   * method already does is no part. The method's own type variables count by position, so {@code
   * <X> X get()} and {@code <Y> Y get()}, one method to javac, are alike. Whether the last
   * parameter is varargs is no part: the generated methods take varargs where any declaration does,
   * as {@link ClientMethods#takesVarargs} says, and that accepts a call written for either. A
   * {@code @SuppressWarnings} on the method or a parameter is no part, as an {@code @Override} is
   * none: each generated declaration suppresses what it draws.
   */
  private Map<String, String> writtenParts(
      ClientMethod method, List<AnnotationMirror> typeLevel, String packageName) {
    Map<String, String> parts = new TreeMap<>();
    List<? extends AnnotationMirror> methodAnnotations =
        method.element().getAnnotationMirrors().stream()
            .filter(
                mirror ->
                    isCopied(mirror, AnnotationSpecs.Place.METHOD, method.element(), packageName))
            .toList();
    for (AnnotationMirror mirror : methodAnnotations) {
      parts.put("the method's " + labelOf(mirror, methodAnnotations), normalised(mirror, null));
    }
    if (!returnsMaybePath(method)) {
      Map<Integer, String> overrides = new TreeMap<>();
      for (OnStatus annotation : method.element().getAnnotationsByType(OnStatus.class)) {
        overrides.put(annotation.value(), onStatusErrorType(annotation).toString());
      }
      parts.put("the method's @OnStatus overrides", overrides.toString());
    }
    Elements elements = processingEnv.getElementUtils();
    Types types = processingEnv.getTypeUtils();
    parts.put(
        "whether a retrying client repeats the method",
        String.valueOf(Idempotency.of(method, typeLevel, elements, types)));
    List<String> ownVariables =
        method.element().getTypeParameters().stream()
            .map(parameter -> parameter.getSimpleName().toString())
            .toList();
    parts.put(
        "the method's return type",
        positional(method.returnTypeName(packageName, elements, types), ownVariables));
    List<TypeVariableName> typeVariables = method.typeVariableNames(packageName, elements, types);
    for (int index = 0; index < typeVariables.size(); index++) {
      TypeVariableName variable = typeVariables.get(index);
      parts.put(
          "the method's type parameter " + (index + 1),
          positionalParameter(variable, ownVariables));
    }
    List<ClientMethod.Parameter> parameters = method.parameters();
    for (int index = 0; index < parameters.size(); index++) {
      ClientMethod.Parameter parameter = parameters.get(index);
      String label = "parameter " + (index + 1) + "'s ";
      parts.put(
          label + "type",
          positional(parameter.typeName(packageName, elements, types), ownVariables));
      List<? extends AnnotationMirror> parameterAnnotations =
          parameter.element().getAnnotationMirrors().stream()
              .filter(
                  mirror ->
                      isCopied(
                          mirror, AnnotationSpecs.Place.PARAMETER, method.element(), packageName))
              .toList();
      for (AnnotationMirror mirror : parameterAnnotations) {
        parts.put(
            label + labelOf(mirror, parameterAnnotations),
            normalised(mirror, needsExplicitName(mirror, parameter) ? parameter.name() : null));
      }
    }
    return parts;
  }

  /**
   * Whether the generated client copies an annotation onto {@code place}, as {@link Copying}
   * decides: one it copies, or one it refuses the client for. One it leaves off plays no part in
   * what the client writes. One it waits for never reaches this, as the client is compared only
   * once it waits for nothing; it counts as copied.
   */
  private boolean isCopied(
      AnnotationMirror annotation,
      AnnotationSpecs.Place place,
      Element writer,
      String packageName) {
    return switch (copyingInto(packageName).decide(annotation, place, writer)) {
      case Copying.Copy _, Copying.Refuse _, Copying.Await _, Copying.Hidden _ -> true;
      case Copying.LeaveOff _ -> false;
    };
  }

  /** How the client generated in {@code packageName} treats each annotation it restates. */
  private Copying copyingInto(String packageName) {
    return new Copying(
        packageName, processingEnv.getElementUtils(), processingEnv.getTypeUtils(), hidden);
  }

  /**
   * An annotation as a part's label names it: by its simple name, or by its qualified name where
   * another the client copies from the same declaration shares the simple name, so neither takes
   * the other's place. One left off is not counted, or it would label the same copy differently on
   * two declarations.
   */
  private static String labelOf(AnnotationMirror mirror, List<? extends AnnotationMirror> beside) {
    Name simpleName = mirror.getAnnotationType().asElement().getSimpleName();
    long sharing =
        beside.stream()
            .filter(
                other ->
                    other.getAnnotationType().asElement().getSimpleName().contentEquals(simpleName))
            .count();
    return "@"
        + (sharing > 1 ? qualifiedName((DeclaredType) mirror.getAnnotationType()) : simpleName);
  }

  /** Whether a method returns a {@code MaybePath}, which has no error channel to decode into. */
  private static boolean returnsMaybePath(ClientMethod method) {
    return method.returnType().getKind() == TypeKind.DECLARED
        && qualifiedName((DeclaredType) method.returnType()).equals(MAYBE_PATH);
  }

  /**
   * An annotation as the generated client applies it, for comparison: every attribute, defaults
   * included, in name order. A name-binding annotation's {@code value} and {@code name} are one
   * attribute, and a name the processor injects fills it.
   */
  private String normalised(AnnotationMirror mirror, @Nullable String injectedName) {
    Map<String, String> values = new TreeMap<>();
    processingEnv
        .getElementUtils()
        .getElementValuesWithDefaults(mirror)
        .forEach(
            (member, value) -> values.put(member.getSimpleName().toString(), value.toString()));
    String type = mirror.getAnnotationType().toString();
    if (NAME_BINDING_ANNOTATIONS.contains(type)) {
      String unnamed = "\"\"";
      String value = values.getOrDefault("value", unnamed);
      String name = values.getOrDefault("name", unnamed);
      String bound =
          !value.equals(unnamed)
              ? value
              : !name.equals(unnamed)
                  ? name
                  : injectedName == null ? unnamed : "\"" + injectedName + "\"";
      values.remove("value");
      values.put("name", bound);
    }
    return type + values;
  }

  /**
   * A type the generated client writes, for comparison, with each of the method's own type
   * variables written as its position, so a renamed variable reads the same. The type is walked,
   * not its text rewritten, so only a variable is renumbered: a name that merely matches one, in an
   * annotation or a qualified class name, is left as it is. Neither can hold a variable, as no
   * annotation can name one and a class name is a class's alone.
   */
  private static String positional(TypeName type, List<String> ownVariables) {
    String annotations =
        type.annotations().stream()
            .map(annotation -> annotation + " ")
            .collect(Collectors.joining());
    return switch (type) {
      case TypeVariableName variable -> annotations + positionOf(variable, ownVariables);
      case ParameterizedTypeName parameterised ->
          annotations
              + (parameterised.enclosingType() == null
                  ? parameterised.rawType().toString()
                  : positional(parameterised.enclosingType(), ownVariables)
                      + "."
                      + parameterised.rawType().simpleName())
              + parameterised.typeArguments().stream()
                  .map(argument -> positional(argument, ownVariables))
                  .collect(Collectors.joining(", ", "<", ">"));
      case WildcardTypeName wildcard ->
          annotations
              + (wildcard.lowerBounds().isEmpty()
                  ? "? extends " + positional(wildcard.upperBounds().getFirst(), ownVariables)
                  : "? super " + positional(wildcard.lowerBounds().getFirst(), ownVariables));
      case ArrayTypeName array ->
          positional(array.componentType(), ownVariables) + " " + annotations + "[]";
      // A class or a primitive, annotations included, holds no variable.
      default -> type.toString();
    };
  }

  /**
   * A type parameter of the method's own, for comparison: its position, its annotations and its
   * bounds, each bound as {@link #positional(TypeName, List)} writes it.
   */
  private static String positionalParameter(TypeVariableName parameter, List<String> ownVariables) {
    String bounds =
        parameter.bounds().stream()
            .map(bound -> positional(bound, ownVariables))
            .collect(Collectors.joining(" & "));
    return parameter.annotations().stream()
            .map(annotation -> annotation + " ")
            .collect(Collectors.joining())
        + positionOf(parameter, ownVariables)
        + (bounds.isEmpty() ? "" : " extends " + bounds);
  }

  private static String positionOf(TypeVariableName variable, List<String> ownVariables) {
    int index = ownVariables.indexOf(variable.name());
    return index < 0 ? variable.name() : "#" + (index + 1);
  }

  /** A method as its interface declares it, such as {@code Repo.get(ID)}, for a diagnostic. */
  private static String qualifiedMethodName(ClientMethod method) {
    return method.declaring().getSimpleName() + "." + method.element();
  }

  /** A method's return type as the client reads it, or null where the client is refused for it. */
  private @Nullable ReturnInfo readReturnType(TypeElement iface, ClientMethod method) {
    return refusesRawRead(iface, method) || refusesShadowedTypeParameter(iface, method)
        ? null
        : analyseReturnType(iface, method);
  }

  private @Nullable ReturnInfo analyseReturnType(TypeElement iface, ClientMethod clientMethod) {
    ExecutableElement method = clientMethod.element();
    TypeMirror returnType = clientMethod.returnType();
    if (!(returnType instanceof DeclaredType declared)) {
      return unsupported(iface, method);
    }
    String qualified = qualifiedName(declared);
    List<? extends TypeMirror> args = declared.getTypeArguments();
    switch (qualified) {
      case EITHER_PATH:
        if (args.size() == 2) {
          return eitherInfo(PathKind.EITHER, PathKind.EITHER_MAYBE, iface, clientMethod);
        }
        break;
      case MAYBE_PATH:
        if (args.size() == 1) {
          TypeMirror success = typeAt(returnType, PathKind.MAYBE.successPath);
          return refusesVoidSuccess(success, iface, method)
                  || refusesEntity(PathKind.MAYBE, success, iface, method)
              ? null
              : new ReturnInfo(PathKind.MAYBE, null, success, false);
        }
        break;
      case VTASK_PATH:
        if (args.size() == 1 && args.get(0).getKind() == TypeKind.DECLARED) {
          DeclaredType inner = (DeclaredType) args.get(0);
          if (qualifiedName(inner).equals(EITHER) && inner.getTypeArguments().size() == 2) {
            return eitherInfo(
                PathKind.EITHER_VTASK, PathKind.EITHER_VTASK_MAYBE, iface, clientMethod);
          }
        }
        break;
      case VSTREAM_PATH:
        error(
            "VStreamPath is not generated automatically. Consume the server's SSE stream directly "
                + "with HkjClientExchange.vstream(source, ElementType.class, jsonMapper).",
            iface,
            method);
        return null;
      default:
        break;
    }
    return unsupported(iface, method);
  }

  /**
   * The type at a position of a type the analysis has matched: the type-argument index at each
   * level, outermost first.
   */
  private static TypeMirror typeAt(TypeMirror type, List<Integer> path) {
    TypeMirror current = type;
    for (int index : path) {
      current = ((DeclaredType) current).getTypeArguments().get(index);
    }
    return current;
  }

  /**
   * Builds an Either-flavoured {@link ReturnInfo}, rejecting an error type that is itself a type
   * variable — the decoder needs a concrete {@code E.class}, which a type variable cannot provide —
   * and a {@code Void} on either side, which no {@code Left} or {@code Right} can hold. The error
   * and success types are the client's: a base's type variable the client binds to a concrete class
   * passes, and one a generic client leaves a type variable of its own is refused.
   *
   * @param plain the method's kind where its success type is not a {@code Maybe}
   * @param lookup its kind where it is one, whose type argument is then the success type
   */
  private @Nullable ReturnInfo eitherInfo(
      PathKind plain, PathKind lookup, TypeElement iface, ClientMethod clientMethod) {
    ExecutableElement method = clientMethod.element();
    TypeMirror declared = typeAt(clientMethod.returnType(), plain.successPath);
    if (refusesUnnamedLookup(declared, iface, method)) {
      return null;
    }
    PathKind kind = isMaybe(declared) ? lookup : plain;
    TypeMirror error = typeAt(clientMethod.returnType(), kind.errorPath);
    TypeMirror success = typeAt(clientMethod.returnType(), kind.successPath);
    Optional<Reports.Refusal> refusal =
        missingTypeRefusal(
            "@HkjHttpClient error type",
            error,
            ClientMethods.writerOf(clientMethod, kind.errorPath));
    if (refusal.isPresent()) {
      refuse(refusal.get(), iface, method);
      return null;
    }
    if (error.getKind() == TypeKind.TYPEVAR) {
      error(
          "@HkjHttpClient error type cannot be a type variable; it must be a concrete class so the "
              + "decoder can bind it.",
          iface,
          method);
      return null;
    }
    // The decoder binds the error via E.class, so the error type must be a concrete, non-generic
    // class — not an array, wildcard, or parameterised type (which would crash rawClass or emit an
    // uncompilable create(Raw.class) call).
    if (!isConcreteClass(error)) {
      error(
          "@HkjHttpClient error type must be a concrete, non-generic class (so the decoder can bind "
              + "it with E.class); found: "
              + error,
          iface,
          method);
      return null;
    }
    // Both are checked, so a method that declares Void on each side hears about each.
    boolean voidError = refusesVoidError(error, iface, method);
    boolean voidSuccess = refusesVoidSuccess(success, iface, method);
    if (voidError || voidSuccess || refusesEntity(kind, success, iface, method)) {
      return null;
    }
    return namesEntity(success)
        ? new ReturnInfo(kind, error, typeAt(success, List.of(0)), true)
        : new ReturnInfo(kind, error, success, false);
  }

  private static boolean isMaybe(TypeMirror type) {
    return type instanceof DeclaredType declared && qualifiedName(declared).equals(MAYBE);
  }

  /**
   * Reports a {@code Maybe} beside an error that does not name the type to read a body as: a raw
   * one, one of a wildcard, or a wildcard bounded by one. Spring would be asked for the {@code
   * Maybe} itself, which Jackson cannot construct, or the generated call would not compile.
   */
  private boolean refusesUnnamedLookup(
      TypeMirror success, TypeElement iface, ExecutableElement method) {
    TypeMirror bound =
        success instanceof WildcardType wildcard ? wildcard.getExtendsBound() : success;
    if (bound == null || !isMaybe(bound)) {
      return false;
    }
    List<? extends TypeMirror> held = ((DeclaredType) bound).getTypeArguments();
    if (bound == success && held.size() == 1 && held.getFirst().getKind() != TypeKind.WILDCARD) {
      return false;
    }
    error(
        "@HkjHttpClient cannot tell which type to read the response body as from the success type "
            + success
            + ". Write it as a Maybe that names the type, such as Maybe<UserDto>.",
        iface,
        method);
    return true;
  }

  /**
   * Reports a {@code Void} success type, which has no value for a {@code Right} or a {@code Just}
   * to hold, and names {@code Unit} as the type that says the endpoint sends no body.
   */
  private boolean refusesVoidSuccess(
      TypeMirror success, TypeElement iface, ExecutableElement method) {
    if (onlyVoidFits(success)) {
      error(
          "@HkjHttpClient success type Void cannot hold a value, but a success always holds one."
              + " Replace Void with org.higherkindedj.hkt.Unit: the client then ignores the response"
              + " body and gives Right(Unit.INSTANCE), or Just(Unit.INSTANCE) for a Maybe or a"
              + " MaybePath.",
          iface,
          method);
      return true;
    }
    return false;
  }

  /**
   * Reports a {@code ResponseEntity} success type the client cannot give: any on a {@code
   * MaybePath} or in a {@code Maybe}, whose {@code Nothing} has nowhere to keep the headers, one
   * that does not write its body type or writes a {@code Maybe}, which Jackson cannot construct,
   * and one whose body type is {@code Void}. Any other success type passes.
   */
  private boolean refusesEntity(
      PathKind kind, TypeMirror success, TypeElement iface, ExecutableElement method) {
    TypeMirror entity =
        switch (success) {
          case WildcardType wildcard when wildcard.getExtendsBound() != null ->
              wildcard.getExtendsBound();
          case TypeVariable variable -> variable.getUpperBound();
          default -> success;
        };
    if (!namesEntity(entity)) {
      return false;
    }
    List<? extends TypeMirror> body = ((DeclaredType) entity).getTypeArguments();
    if (kind == PathKind.MAYBE || kind.looksUp()) {
      error(
          "@HkjHttpClient success type ResponseEntity is not supported on a MaybePath or in a Maybe,"
              + " whose Nothing has nowhere to keep the response's headers. Return EitherPath<E,"
              + " ResponseEntity<T>> or VTaskPath<Either<E, ResponseEntity<T>>>, with"
              + " org.higherkindedj.hkt.Unit as E where the error carries nothing.",
          iface,
          method);
      return true;
    }
    if (entity != success
        || body.isEmpty()
        || body.getFirst().getKind() == TypeKind.WILDCARD
        || isMaybe(body.getFirst())) {
      error(
          "@HkjHttpClient success type "
              + success
              + " does not say what the body is read as. Write the body's type out, as in"
              + " ResponseEntity<UserDto>, or ResponseEntity<Unit> for an endpoint that sends none.",
          iface,
          method);
      return true;
    }
    if (onlyVoidFits(body.getFirst())) {
      error(
          "@HkjHttpClient success type ResponseEntity<Void> has no body value to give. Replace Void"
              + " with org.higherkindedj.hkt.Unit: the client then ignores the response body, and"
              + " keeps the status and headers.",
          iface,
          method);
      return true;
    }
    return false;
  }

  /** Whether a type is Spring's {@code ResponseEntity}, whatever its type argument. */
  private static boolean namesEntity(TypeMirror type) {
    return type.getKind() == TypeKind.DECLARED
        && qualifiedName((DeclaredType) type).equals(RESPONSE_ENTITY.canonicalName());
  }

  /**
   * Reports a {@code Void} error type, which has no value for a {@code Left} to hold, and names
   * {@code Unit} as the type that says the endpoint's errors carry nothing.
   */
  private boolean refusesVoidError(TypeMirror error, TypeElement iface, ExecutableElement method) {
    if (isVoid(error)) {
      error(voidErrorMessage("@HkjHttpClient", "every error response"), iface, method);
      return true;
    }
    return false;
  }

  private static String voidErrorMessage(String annotation, String responses) {
    return annotation
        + " error type Void cannot hold a value, but a Left always holds one. Replace Void with"
        + " org.higherkindedj.hkt.Unit: the default decoder then reads no error body, and "
        + responses
        + " gives Left(Unit.INSTANCE).";
  }

  /**
   * Whether only {@code Void} fits a success type: {@code Void} itself, a wildcard whose upper
   * bound only {@code Void} fits, or a type variable whose bound only {@code Void} fits.
   */
  private static boolean onlyVoidFits(TypeMirror type) {
    return switch (type.getKind()) {
      case WILDCARD -> {
        TypeMirror bound = ((WildcardType) type).getExtendsBound();
        yield bound != null && onlyVoidFits(bound);
      }
      case TYPEVAR -> onlyVoidFits(((TypeVariable) type).getUpperBound());
      case INTERSECTION ->
          ((IntersectionType) type)
              .getBounds().stream().anyMatch(HkjHttpClientProcessor::onlyVoidFits);
      default -> isVoid(type);
    };
  }

  private static boolean isVoid(TypeMirror type) {
    return type.getKind() == TypeKind.DECLARED && qualifiedName((DeclaredType) type).equals(VOID);
  }

  /**
   * A concrete, non-generic class/interface — bindable as {@code E.class} by the decoder. An inner
   * class of a parameterised type, such as {@code Outer<String>.Problem}, has no type arguments of
   * its own but is not one: {@code Outer.Problem.class} names the raw {@code Outer}'s.
   */
  private static boolean isConcreteClass(TypeMirror type) {
    return type instanceof DeclaredType declared
        && declared.getTypeArguments().isEmpty()
        && !insideAParameterisedType(declared);
  }

  private static boolean insideAParameterisedType(DeclaredType type) {
    // A static member, or a top-level type, has no enclosing instance type: javac reports NONE.
    return type.getEnclosingType() instanceof DeclaredType enclosing
        && enclosing.getKind() == TypeKind.DECLARED
        && (!enclosing.getTypeArguments().isEmpty() || insideAParameterisedType(enclosing));
  }

  /**
   * The refusal of a type that {@code writer} names at {@code place}, where {@link Restating}
   * refuses the client for it: a class file names it and no round has brought it. Whether the
   * client is told so now or waits is decided once all its refusals are known, as {@link
   * Reports#mayLift} says. Empty where javac resolved the type, where source names one it could
   * not, as the client then waits for a round to bring it, and for one javac hides, which the
   * client restates by name.
   *
   * @param place how the refusal opens, naming where the type stands
   */
  private Optional<Reports.Refusal> missingTypeRefusal(
      String place, TypeMirror type, Element writer) {
    return switch (restating().decide(type, writer)) {
      case Restating.Refuse(DeclaredType missing) ->
          Optional.of(new Reports.Refusal(place + " " + missing + NOT_ON_CLASSPATH + ".", true));
      case Restating.Await _, Restating.Restate _, Restating.Hidden _ -> Optional.empty();
    };
  }

  private @Nullable ReturnInfo unsupported(TypeElement iface, ExecutableElement method) {
    error(
        "Unsupported @HkjHttpClient return type. Expected EitherPath<E, T>, "
            + "VTaskPath<Either<E, T>>, or MaybePath<T>.",
        iface,
        method);
    return null;
  }

  /**
   * Reports a method the client reaches through a raw type that the generated client cannot
   * restate, and returns whether it did. javac reads such a member erased, and the generated client
   * restates the declaration, which overrides the erased member only where nothing in it needed the
   * erasure: no type variable of an interface, which nothing binds, no type parameter of the
   * method's own, and no parameter type that differs from its erasure. A return type may stay
   * parameterised, as it overrides covariantly.
   */
  private boolean refusesRawRead(TypeElement iface, ClientMethod method) {
    if (method.rawClause().isEmpty()) {
      return false;
    }
    Types types = processingEnv.getTypeUtils();
    Optional<String> reason =
        ClientMethods.interfaceVariableIn(method)
            .map(
                variable ->
                    "which leaves "
                        + variable.asElement().getEnclosingElement().getSimpleName()
                        + "'s type variable "
                        + variable.asElement().getSimpleName()
                        + " unbound")
            .or(
                () ->
                    method.element().getTypeParameters().isEmpty()
                            && method.parameters().stream()
                                .allMatch(
                                    parameter ->
                                        types.isSameType(
                                            parameter.type(), types.erasure(parameter.type())))
                        ? Optional.empty()
                        : Optional.of(
                            "which erases its signature, so the generated client could not"
                                + " override it"));
    if (reason.isEmpty()) {
      return false;
    }
    ClientMethod.RawClause clause = method.rawClause().get();
    error(
        "@HkjHttpClient reads this method through the raw type "
            + clause.raw().getSimpleName()
            + ", named in "
            + clause.writer().getSimpleName()
            + "'s extends clause, "
            + reason.get()
            + ". Give "
            + clause.raw().getSimpleName()
            + " its type arguments there, or redeclare '"
            + method.element().getSimpleName()
            + "' on "
            + iface.getSimpleName()
            + ".",
        iface,
        method.element());
    return true;
  }

  /**
   * Reports a type parameter of the method's own that hides one of the client's its signature
   * needs, and returns whether it did. The generated client declares both in one scope, where the
   * method's wins, so a signature that names the client's would come to mean the method's.
   */
  private boolean refusesShadowedTypeParameter(TypeElement iface, ClientMethod method) {
    Optional<TypeParameterElement> hidden = ClientMethods.hiddenClientParameter(method, iface);
    if (hidden.isEmpty()) {
      return false;
    }
    String name = hidden.get().getSimpleName().toString();
    String client = iface.getSimpleName().toString();
    error(
        "@HkjHttpClient cannot restate this method: its type parameter "
            + name
            + " hides "
            + client
            + "'s "
            + name
            + ", which the method's signature names once the type arguments "
            + client
            + " gives "
            + method.declaring().getSimpleName()
            + " are in place. Rename "
            + client
            + "'s type parameter "
            + name
            + ", or the method's.",
        iface,
        method.element());
    return true;
  }

  private static String qualifiedName(DeclaredType type) {
    return ((TypeElement) type.asElement()).getQualifiedName().toString();
  }

  /**
   * The raw {@link ClassName} of an error type, for use in {@code decoderFactory.create(E.class)}.
   */
  private static ClassName rawClass(TypeMirror error) {
    // Not TypeNames.typeNameOf: this name is emitted as a class literal, and `@Nullable E.class`
    // does not compile. The raw class is the whole point here, annotations included.
    TypeName name = TypeName.get(error);
    if (name instanceof ParameterizedTypeName parameterized) {
      return parameterized.rawType();
    }
    return (ClassName) name;
  }

  /**
   * What naming the client draws: the client, or a class it is nested in, deprecated. The facade
   * implements it and the configuration names it.
   */
  private Set<Lint> drawnByClient(TypeElement iface) {
    return Deprecations.drawnBy(
        Deprecations.enclosingTypes(iface), processingEnv.getElementUtils());
  }

  /**
   * What redeclaring the client's type parameters draws: a deprecated class or a raw type among
   * their bounds. The facade and the native interface both declare them.
   */
  private Set<Lint> drawnByTypeParameters(TypeElement iface) {
    return drawnByWriting(
        iface.getTypeParameters().stream()
            .flatMap(parameter -> parameter.getBounds().stream())
            .toList());
  }

  /** What writing these types out draws: a deprecated class they name, or a raw type. */
  private Set<Lint> drawnByWriting(List<? extends TypeMirror> written) {
    return Stream.of(
            Deprecations.namedBy(written.stream(), processingEnv.getElementUtils()),
            RawTypes.namedBy(written.stream()))
        .flatMap(Set::stream)
        .collect(Lint.inNameOrder());
  }

  /**
   * What declaring a method's last parameter varargs draws: {@link Lint#UNCHECKED} where javac does
   * not reify the type of its elements, for the heap pollution it reports at the declaration. The
   * elements' type is the client's, so a base's {@code T...} that the client binds to {@code
   * UserDto} draws nothing.
   */
  private static Set<Lint> drawnByVarargs(ClientMethod method, boolean varargs) {
    // Cast, not a pattern: a varargs method's last parameter is an array by definition, and so is
    // that of every method with its erasure.
    return varargs
            && !RawTypes.isReifiable(
                ((ArrayType) method.signature().getParameterTypes().getLast()).getComponentType())
        ? Set.of(Lint.UNCHECKED)
        : Set.of();
  }

  /**
   * What the facade class draws where one of its methods is varargs and a method it overrides is
   * not, or the other way round: {@link Lint#OVERRIDES}. Where the method overridden is an
   * interface's, as each of the facade's is, javac reads that suppression from the class alone.
   */
  private Set<Lint> drawnByVarargsOverrides(TypeElement iface, List<List<ClientMethod>> groups) {
    Elements elements = processingEnv.getElementUtils();
    return groups.stream().anyMatch(group -> ClientMethods.differsInVarargs(iface, group, elements))
        ? Set.of(Lint.OVERRIDES)
        : Set.of();
  }

  /** What writing each type as a class literal draws, as {@link #rawClass} writes it. */
  private Set<Lint> drawnByClassLiterals(Stream<? extends TypeMirror> types) {
    Types typeUtils = processingEnv.getTypeUtils();
    return Deprecations.namedBy(types.map(typeUtils::erasure), processingEnv.getElementUtils());
  }

  private String groupName(TypeElement iface, String simpleName) {
    for (AnnotationMirror mirror : iface.getAnnotationMirrors()) {
      if (isMarker(mirror)) {
        for (var entry : mirror.getElementValues().entrySet()) {
          if (entry.getKey().getSimpleName().contentEquals("group")) {
            String value = entry.getValue().getValue().toString();
            if (!value.isBlank()) {
              return value;
            }
          }
        }
      }
    }
    return decapitalise(simpleName);
  }

  private static boolean isMarker(AnnotationMirror mirror) {
    return qualifiedName((DeclaredType) mirror.getAnnotationType()).equals(HKJ_HTTP_CLIENT);
  }

  /**
   * Decapitalises following the JavaBeans rule ({@code java.beans.Introspector.decapitalize}): a
   * name whose first two characters are both upper case (an acronym like {@code URLClientApi}) is
   * left unchanged, so the derived group/bean name matches what Spring would compute.
   */
  private static String decapitalise(String value) {
    if (value.isEmpty()
        || (value.length() > 1
            && Character.isUpperCase(value.charAt(0))
            && Character.isUpperCase(value.charAt(1)))) {
      return value;
    }
    return Character.toLowerCase(value.charAt(0)) + value.substring(1);
  }

  /**
   * Writes one generated type, which names the client it was generated from as its only originating
   * element, and says whether it wrote it: Gradle registers this processor as isolating, and
   * recompiling the client is then what regenerates the type. javac says {@code Attempt to
   * recreate} or {@code Attempt to reopen} for a name it had already given out, as to two clients
   * of one simple name in one package, which is reported as hkj-processor's {@code GeneratedNames}
   * reports it.
   */
  private boolean writeFile(String packageName, TypeSpec type, TypeElement originating) {
    try {
      JavaFile.builder(packageName, type)
          .addFileComment("Generated by hkj-spring-client-processor. Do not edit.")
          .build()
          .writeTo(processingEnv.getFiler());
      return true;
    } catch (IOException e) {
      String name = ClassName.get(packageName, type.name()).canonicalName();
      String message = Objects.toString(e.getMessage(), e.getClass().getSimpleName()).trim();
      String said = message.endsWith(".") ? message.substring(0, message.length() - 1) : message;
      String prefix = "@HkjHttpClient: could not write the generated class '" + name + "'";
      error(
          !(e instanceof FilerException)
              ? prefix
                  + ". The filer reported: "
                  + said
                  + ". Check build-output permissions and free disk space, then rebuild."
              : said.startsWith("Attempt to recreate") || said.startsWith("Attempt to reopen")
                  ? prefix
                      + ": a generated class of that name already exists. It was generated earlier"
                      + " in this compilation, for another client of that simple name or by another"
                      + " processor, or it is an earlier build's output compiled again as a source."
                      + " The filer reported: "
                      + said
                      + ". Rename '"
                      + originating.getSimpleName()
                      + "', whose generated classes take their names from it."
                  : prefix
                      + ". The Filer refused it: "
                      + said
                      + ". Where another class has that name, rename '"
                      + originating.getSimpleName()
                      + "'; otherwise check the package the class is written into against the"
                      + " packages and modules being compiled, then rebuild.",
          originating);
      return false;
    }
  }

  private void error(String message, TypeElement type) {
    reports.add(Diagnostic.Kind.ERROR, message, type);
  }

  private void error(String message, TypeElement iface, ExecutableElement method) {
    reports.add(Diagnostic.Kind.ERROR, wordedAt(message, iface, method), placeOf(iface, method));
  }

  private void refuse(Reports.Refusal refusal, TypeElement iface, ExecutableElement method) {
    reports.refuse(refusal, wordedAt(refusal.message(), iface, method), placeOf(iface, method));
  }

  private void warn(String message, TypeElement iface, ExecutableElement method) {
    reports.add(Diagnostic.Kind.WARNING, wordedAt(message, iface, method), placeOf(iface, method));
  }

  /**
   * Where a problem with one of a client's methods is reported, somewhere the author can navigate
   * to.
   *
   * <p>A method the client declares is reported at its declaration. An inherited method is reported
   * on the client interface, naming the method and the interface it came from, as {@link #wordedAt}
   * does: one read from a compiled dependency has no file and no line of its own, and a base
   * compiled alongside follows the same rule, so where an inherited method's problem appears never
   * depends on how its base was built.
   */
  private static Element placeOf(TypeElement iface, ExecutableElement method) {
    return iface.equals(method.getEnclosingElement()) ? method : iface;
  }

  /** A problem with one of a client's methods, as it is worded at {@link #placeOf}. */
  private static String wordedAt(String message, TypeElement iface, ExecutableElement method) {
    Element declaring = method.getEnclosingElement();
    return iface.equals(declaring)
        ? message
        : "'"
            + method.getSimpleName()
            + "', inherited from '"
            + declaring.getSimpleName()
            + "': "
            + message;
  }

  private void note(String message, TypeElement type) {
    reports.add(Diagnostic.Kind.NOTE, message, type);
  }
}
