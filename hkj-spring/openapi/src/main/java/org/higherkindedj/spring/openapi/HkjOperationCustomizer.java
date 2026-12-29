// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.openapi;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.SpecVersion;
import io.swagger.v3.oas.models.headers.Header;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import java.lang.annotation.Annotation;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.effect.CompletableFuturePath;
import org.higherkindedj.hkt.effect.EitherOrBothPath;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.FreePath;
import org.higherkindedj.hkt.effect.IOPath;
import org.higherkindedj.hkt.effect.MaybePath;
import org.higherkindedj.hkt.effect.TryPath;
import org.higherkindedj.hkt.effect.VStreamPath;
import org.higherkindedj.hkt.effect.VTaskPath;
import org.higherkindedj.hkt.effect.ValidationPath;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.eitherorboth.EitherOrBoth;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.validated.FieldError;
import org.higherkindedj.hkt.validated.Validated;
import org.higherkindedj.spring.autoconfigure.HkjProperties;
import org.higherkindedj.spring.openapi.DeclaredResponses.Declared;
import org.higherkindedj.spring.openapi.FailureGroups.FailureGroup;
import org.higherkindedj.spring.web.returnvalue.EitherOrBothPathReturnValueHandler;
import org.higherkindedj.spring.web.returnvalue.ErrorStatusCodeStrategy;
import org.higherkindedj.spring.web.returnvalue.ErrorStatusResolver;
import org.higherkindedj.spring.web.returnvalue.ErrorTypeStatus;
import org.higherkindedj.spring.web.returnvalue.SuccessStatusResolver;
import org.jspecify.annotations.Nullable;
import org.springdoc.core.customizers.GlobalOperationComponentsCustomizer;
import org.springdoc.core.utils.SpringDocAnnotationsUtils;
import org.springframework.core.GenericTypeResolver;
import org.springframework.core.ResolvableType;
import org.springframework.http.HttpStatus;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.method.HandlerMethod;

/**
 * Describes, in the OpenAPI document springdoc builds, the responses the Effect Path return-value
 * handlers write for a controller method, in place of the declared return type springdoc reads.
 *
 * <p>A method that returns {@code Either<DomainError, User>} never sends that shape: the handler
 * writes the {@code User} for a {@code Right}, and for a {@code Left} an error body at a status
 * resolved from the error. For each handled return type this customiser writes:
 *
 * <ul>
 *   <li>the success response at the status the handler uses, {@code @ResponseStatus} or {@code
 *       200}, with the unwrapped value as the body, and none for {@code Unit} or a status that
 *       carries no body;
 *   <li>for an {@code Either} or {@code EitherOrBoth} {@code Left}, one response per status its
 *       values can be written with, each naming the error types that produce it. The statuses are
 *       resolved from the types by the rules the handler applies to values: {@code @ErrorStatus},
 *       the {@code ErrorStatusResolver} beans, the {@code hkj.web.error-status-mappings} table, the
 *       class-name heuristic and the configured default. An error type whose status depends on the
 *       value is described under the {@code default} response, and the {@value #CHOSEN_BY}
 *       extension there says what chooses each one;
 *   <li>for a {@code Validated} {@code Invalid}, a status its errors declare, else for {@code
 *       FieldError}s the 422 leg's body at {@code hkj.web.validation-field-error-status}, and for
 *       any other {@code Invalid} the accumulated errors at {@code
 *       hkj.web.validation-invalid-status};
 *   <li>for an {@code EitherOrBoth}, the {@value
 *       EitherOrBothPathReturnValueHandler#WARNINGS_HEADER} header on the success response;
 *   <li>for a {@code MaybePath}, the {@code Nothing} response, and for a path that runs an effect,
 *       its configured failure status and, where it can time out, the {@code 504} it writes then.
 * </ul>
 *
 * <p>Whatever the return type, a method whose parameters Spring validates before it runs, such as a
 * {@code @Valid @RequestBody}, gets the 422 leg the bean validation bridge writes for a failed one,
 * when the bridge answers for it: at {@code hkj.web.validation-field-error-status}, with the body a
 * returned {@code Invalid} of {@code FieldError}s gets. A method that renders a view is left to
 * springdoc.
 *
 * <p>A response written by hand with {@code @ApiResponse} for a status this customiser also derives
 * keeps its description and, when it gives one, its body; a body it leaves out is filled in. A
 * return type whose handler is switched off by its {@code hkj.web.*-enabled} property is left to
 * springdoc and {@link HkjModelConverter}.
 *
 * <p>The customiser is global, so springdoc applies it to every group of a grouped API.
 */
public final class HkjOperationCustomizer implements GlobalOperationComponentsCustomizer {

  /** The component schema of one located error in the 422 leg's body. */
  public static final String FIELD_ERROR_SCHEMA = "HkjFieldErrorItem";

  /**
   * The extension on a {@code default} response that names, for each error type there, what chooses
   * its status.
   */
  public static final String CHOSEN_BY = "x-hkj-status-chosen-by";

  private static final String JSON = org.springframework.http.MediaType.APPLICATION_JSON_VALUE;
  private static final String EVENT_STREAM =
      org.springframework.http.MediaType.TEXT_EVENT_STREAM_VALUE;
  private static final Annotation[] NO_ANNOTATIONS = new Annotation[0];
  private static final int MAX_BODY_DEPTH = 4;
  private static final String DECLARED_BY_EXCEPTION =
      ". Some failures carry a status of their own, and are written with it instead";
  private static final String LOCATED = "Validation failed; each error names the path of its field";

  private final HkjProperties properties;
  private final ErrorStatusCodeStrategy errorStatuses;
  private final Schemas schemas;
  private final HandlerAnswers handlers;

  /**
   * What Spring MVC does with a handler method that its declaration alone does not say. The
   * auto-configuration asks the application's request mapping adapters and exception handlers.
   *
   * @param writesBody whether a method's response is a body rather than a rendered view, as the
   *     return-value handler Spring MVC chooses for it says; a method that renders a view is left
   *     to springdoc
   * @param validationBridge whether the bean validation bridge writes a failed parameter of a
   *     method that writes a body: Spring validates one of its parameters before it runs, the
   *     bridge is on, and no {@code @ExceptionHandler} takes the failure first
   */
  public record HandlerAnswers(
      Predicate<? super HandlerMethod> writesBody,
      Predicate<? super HandlerMethod> validationBridge) {

    /**
     * Checks the answers.
     *
     * @throws NullPointerException if an answer is null
     */
    public HandlerAnswers {
      Objects.requireNonNull(writesBody, "writesBody must not be null");
      Objects.requireNonNull(validationBridge, "validationBridge must not be null");
    }
  }

  /**
   * Creates a customiser that reads the configuration and the status rules the return-value
   * handlers are built from.
   *
   * @param properties the HKJ configuration, for the handlers' switches and statuses
   * @param errorStatusCodeStrategy the strategy that places a {@code Left} no earlier rule places
   * @param errorStatusResolvers the resolvers asked, in order, before the strategy, as the handlers
   *     ask them; copied
   * @param specVersion the document's OpenAPI version
   * @param handlers what Spring MVC does with a handler method beyond its declaration
   */
  public HkjOperationCustomizer(
      HkjProperties properties,
      ErrorStatusCodeStrategy errorStatusCodeStrategy,
      List<? extends ErrorStatusResolver> errorStatusResolvers,
      SpecVersion specVersion,
      HandlerAnswers handlers) {
    this.properties = Objects.requireNonNull(properties, "properties must not be null");
    Objects.requireNonNull(errorStatusCodeStrategy, "errorStatusCodeStrategy must not be null");
    Objects.requireNonNull(errorStatusResolvers, "errorStatusResolvers must not be null");
    // As the handlers compose them; with no resolver this still names a strategy answering null
    this.errorStatuses =
        ErrorStatusResolver.firstOf(errorStatusResolvers).orElse(errorStatusCodeStrategy);
    this.schemas = new Schemas(Objects.requireNonNull(specVersion, "specVersion must not be null"));
    this.handlers = Objects.requireNonNull(handlers, "handlers must not be null");
  }

  /**
   * Leaves the operation as it is: springdoc calls {@link #customize(Operation, Components,
   * HandlerMethod)} on a {@link GlobalOperationComponentsCustomizer}, which can register the
   * schemas the responses refer to.
   *
   * @param operation the operation
   * @param handlerMethod the handler method
   * @return {@code operation}
   */
  @Override
  public Operation customize(Operation operation, HandlerMethod handlerMethod) {
    return operation;
  }

  @Override
  public Operation customize(
      Operation operation, Components components, HandlerMethod handlerMethod) {
    if (handlers.writesBody().test(handlerMethod)) {
      describe(handlerMethod, components)
          .ifPresent(described -> merge(operation, described, handlerMethod));
    }
    return operation;
  }

  /**
   * The responses the handler for one method writes. Each placement of a body outside them is built
   * afresh: no {@code Content}, {@code MediaType} or envelope is shared, and a reference schema is
   * copied. An inline schema springdoc resolves, such as an array or a string, is springdoc's
   * cached instance, shared as springdoc shares it.
   */
  private record Described(
      boolean describesSuccess,
      String successCode,
      ApiResponse success,
      List<String> successNotes,
      Map<String, ApiResponse> failures,
      Supplier<@Nullable Content> freshSuccess,
      List<Supplier<Schema<?>>> failureBodies) {

    /** Returns content allowing any body a failure can have, for a status declared by hand. */
    @Nullable Content anyFailure(Schemas schemas) {
      List<Schema<?>> alternatives = new ArrayList<>();
      for (Supplier<Schema<?>> body : failureBodies) {
        Schema<?> schema = body.get();
        if (!alternatives.contains(schema)) {
          alternatives.add(schema);
        }
      }
      return alternatives.isEmpty() ? null : json(schemas.anyOf(alternatives));
    }
  }

  // ---------------------------------------------------------------------------------------------
  // What the handler writes
  // ---------------------------------------------------------------------------------------------

  private Optional<Described> describe(HandlerMethod handlerMethod, Components components) {
    // Resolved against the controller class, so a generic base controller's T becomes the class
    ResolvableType returnType =
        ResolvableType.forType(
            GenericTypeResolver.resolveType(
                handlerMethod.getMethod().getGenericReturnType(), handlerMethod.getBeanType()));
    int successStatus =
        SuccessStatusResolver.resolveSuccessStatus(
            handlerMethod.getReturnType(), HttpStatus.OK.value());
    Responses responses = new Responses(components, successStatus);
    describeReturnType(returnType, responses);
    if (handlers.validationBridge().test(handlerMethod)) {
      responses.rejectedParameters();
    }
    Described described = responses.described();
    return described.describesSuccess() || !described.failures().isEmpty()
        ? Optional.of(described)
        : Optional.empty();
  }

  /** Describes what the handler for a return type writes; nothing for a type none handles. */
  private void describeReturnType(ResolvableType returnType, Responses responses) {
    Class<?> raw = returnType.toClass();
    HkjProperties.Web web = properties.getWeb();
    // In the order the auto-configuration registers the handlers, each behind its switch
    if (web.isEitherPathEnabled() && isAny(raw, EitherPath.class, Either.class)) {
      ResolvableType either = asAny(returnType, EitherPath.class, Either.class);
      responses.success(either.getGeneric(1), JSON);
      responses.leftFailures(either.getGeneric(0));
    } else if (web.isMaybePathEnabled() && MaybePath.class.isAssignableFrom(raw)) {
      responses.success(returnType.as(MaybePath.class).getGeneric(0), JSON);
      responses.messageFailure(web.getMaybeNothingStatus(), "No value");
    } else if (web.isTryPathEnabled() && TryPath.class.isAssignableFrom(raw)) {
      responses.success(returnType.as(TryPath.class).getGeneric(0), JSON);
      responses.thrownFailure(
          web.getTryFailureStatus(), web.isTryIncludeExceptionDetails(), "The request failed");
    } else if (web.isValidationPathEnabled() && isAny(raw, ValidationPath.class, Validated.class)) {
      ResolvableType validated = asAny(returnType, ValidationPath.class, Validated.class);
      responses.success(validated.getGeneric(1), JSON);
      responses.invalidFailures(validated.getGeneric(0));
    } else if (web.isEitherOrBothPathEnabled()
        && isAny(raw, EitherOrBothPath.class, EitherOrBoth.class)) {
      ResolvableType eob = asAny(returnType, EitherOrBothPath.class, EitherOrBoth.class);
      responses.success(eob.getGeneric(1), JSON);
      responses.warningsHeader();
      responses.leftFailures(eob.getGeneric(0));
    } else if (web.isIoPathEnabled() && IOPath.class.isAssignableFrom(raw)) {
      responses.success(returnType.as(IOPath.class).getGeneric(0), JSON);
      responses.thrownFailure(
          web.getIoFailureStatus(), web.isIoIncludeExceptionDetails(), "The request failed");
    } else if (web.isCompletableFuturePathEnabled()
        && CompletableFuturePath.class.isAssignableFrom(raw)) {
      responses.success(returnType.as(CompletableFuturePath.class).getGeneric(0), JSON);
      responses.thrownFailure(
          web.getAsyncFailureStatus(), web.isAsyncIncludeExceptionDetails(), "The request failed");
      responses.timeout();
    } else if (web.isVtaskPathEnabled() && VTaskPath.class.isAssignableFrom(raw)) {
      responses.success(returnType.as(VTaskPath.class).getGeneric(0), JSON);
      responses.thrownFailure(
          web.getVtaskFailureStatus(), web.isVtaskIncludeExceptionDetails(), "The request failed");
      responses.timeout();
    } else if (web.isVstreamPathEnabled() && VStreamPath.class.isAssignableFrom(raw)) {
      responses.success(eventData(returnType.as(VStreamPath.class).getGeneric(0)), EVENT_STREAM);
      responses.thrownFailure(
          web.getVstreamFailureStatus(),
          web.isVstreamIncludeExceptionDetails(),
          "The stream failed before its first element");
      responses.timeout();
    } else if (web.isFreePathEnabled() && FreePath.class.isAssignableFrom(raw)) {
      responses.success(returnType.as(FreePath.class).getGeneric(1), JSON);
      responses.thrownFailure(
          web.getFreePathFailureStatus(),
          web.isFreePathIncludeExceptionDetails(),
          "The request failed");
    }
  }

  private static boolean isAny(Class<?> raw, Class<?> path, Class<?> carrier) {
    return path.isAssignableFrom(raw) || carrier.isAssignableFrom(raw);
  }

  private static ResolvableType asAny(ResolvableType type, Class<?> path, Class<?> carrier) {
    return path.isAssignableFrom(type.toClass()) ? type.as(path) : type.as(carrier);
  }

  /** Builds the responses of one method. */
  private final class Responses {

    private final Components components;
    private final int successStatus;
    private final ApiResponse success = new ApiResponse();
    private final List<String> successNotes = new ArrayList<>();
    private final Map<String, ApiResponse> failures = new LinkedHashMap<>();
    private final List<Supplier<Schema<?>>> failureBodies = new ArrayList<>();
    private Supplier<@Nullable Content> freshSuccess = () -> null;
    private boolean describesSuccess;

    Responses(Components components, int successStatus) {
      this.components = components;
      this.successStatus = successStatus;
      success.setDescription(reasonPhrase(successStatus));
    }

    /**
     * Describes the success body: none for a status that carries none, or for a {@code Unit} that
     * is not streamed, as the handlers decide, and otherwise the value. A stream writes each
     * element as an event, a {@code Unit} included.
     */
    void success(ResolvableType value, String mediaType) {
      boolean empty =
          isBodiless(successStatus)
              || (value.resolve() == Unit.class && !mediaType.equals(EVENT_STREAM));
      freshSuccess = () -> empty ? null : content(mediaType, schemaOf(value));
      success.setContent(freshSuccess.get());
      describesSuccess = true;
    }

    void warningsHeader() {
      Header header = new Header();
      header.setDescription(
          "The warnings of a result that carries them beside its value, as JSON."
              + " Absent when there are none. Those that do not fit are left out, and counted in "
              + EitherOrBothPathReturnValueHandler.WARNINGS_OMITTED_HEADER
              + ".");
      header.setSchema(schemas.string());
      success.addHeaderObject(EitherOrBothPathReturnValueHandler.WARNINGS_HEADER, header);
    }

    void leftFailures(ResolvableType left) {
      int defaultStatus = properties.getWeb().getDefaultErrorStatus();
      for (FailureGroup group :
          FailureGroups.of(left, type -> errorStatuses.statusCodeForType(type, defaultStatus))) {
        add(
            group,
            () -> envelope(schemas.anyOf(group.bodies().stream().map(this::bodySchema).toList())),
            describeGroup(group));
      }
    }

    void invalidFailures(ResolvableType invalid) {
      HkjProperties.Web web = properties.getWeb();
      boolean located = isFieldErrorShaped(invalid);
      ErrorTypeStatus fallback =
          ErrorTypeStatus.fixed(
              located ? web.getValidationFieldErrorStatus() : web.getValidationInvalidStatus());
      for (FailureGroup group : FailureGroups.of(invalid, _ -> fallback)) {
        Supplier<Schema<?>> body =
            () ->
                invalidBody(
                    located
                        ? fieldErrorItems()
                        : schemas.anyOf(group.bodies().stream().map(this::bodySchema).toList()));
        add(group, body, located ? LOCATED : "Validation failed");
      }
    }

    /**
     * The 422 leg the bean validation bridge writes for a parameter that fails validation, the
     * response a returned {@code Invalid} of {@code FieldError}s gets.
     */
    void rejectedParameters() {
      int status = properties.getWeb().getValidationFieldErrorStatus();
      put(String.valueOf(status), status, () -> invalidBody(fieldErrorItems()), LOCATED);
    }

    void messageFailure(int status, String description) {
      put(String.valueOf(status), status, () -> envelope(schemas.string()), description);
    }

    void thrownFailure(int status, boolean includeDetails, String description) {
      Supplier<Schema<?>> body =
          () -> {
            if (!includeDetails) {
              return envelope(schemas.string());
            }
            Map<String, Schema<?>> details = new LinkedHashMap<>();
            details.put("type", schemas.string());
            details.put("message", schemas.string());
            return envelope(schemas.object(details));
          };
      put(String.valueOf(status), status, body, description + DECLARED_BY_EXCEPTION);
    }

    void timeout() {
      int status = HttpStatus.GATEWAY_TIMEOUT.value();
      put(String.valueOf(status), status, () -> envelope(schemas.string()), "Timed out");
    }

    Described described() {
      return new Described(
          describesSuccess,
          String.valueOf(successStatus),
          success,
          List.copyOf(successNotes),
          Collections.unmodifiableMap(new LinkedHashMap<>(failures)),
          freshSuccess,
          List.copyOf(failureBodies));
    }

    private void add(FailureGroup group, Supplier<Schema<?>> body, String description) {
      String text =
          group.headerCarriers().isEmpty()
              ? description
              : description
                  + ". "
                  + Names.either(group.headerCarriers())
                  + " may set response headers";
      if (group.status().isPresent()) {
        int status = group.status().getAsInt();
        put(String.valueOf(status), status, body, text);
      } else {
        ApiResponse response = put(ApiResponses.DEFAULT, -1, body, text);
        if (response != null) {
          response.addExtension(CHOSEN_BY, group.chosenBy());
        }
      }
    }

    /**
     * Adds a failure response, joining it to one already at the same status: two error types, or a
     * failure and the success, can share a status.
     *
     * @return the failure response, or null when the failure joined the success response
     */
    private @Nullable ApiResponse put(
        String code, int status, Supplier<Schema<?>> body, String description) {
      boolean bodiless = status >= 0 && isBodiless(status);
      Content content = bodiless ? null : json(body.get());
      if (!bodiless) {
        failureBodies.add(body);
      }
      if (describesSuccess && code.equals(String.valueOf(successStatus))) {
        success.setContent(joined(success.getContent(), content));
        successNotes.add(description);
        return null;
      }
      ApiResponse existing = failures.get(code);
      if (existing == null) {
        ApiResponse response = new ApiResponse();
        response.setDescription(description);
        response.setContent(content);
        failures.put(code, response);
        return response;
      }
      existing.setDescription(joinDescriptions(existing.getDescription(), description));
      existing.setContent(joined(existing.getContent(), content));
      return existing;
    }

    /** The body the handlers write for an {@code Invalid}, around its errors. */
    private Schema<?> invalidBody(Schema<?> errors) {
      Map<String, Schema<?>> fields = new LinkedHashMap<>();
      fields.put("valid", schemas.booleanTag(false));
      fields.put("errors", errors);
      fields.put("errorCount", schemas.typed("integer"));
      return schemas.object(fields);
    }

    private Schema<?> envelope(Schema<?> error) {
      Map<String, Schema<?>> body = new LinkedHashMap<>();
      body.put("success", schemas.booleanTag(false));
      body.put("error", error);
      return schemas.object(body);
    }

    private Schema<?> fieldErrorItems() {
      if (components.getSchemas() == null
          || !components.getSchemas().containsKey(FIELD_ERROR_SCHEMA)) {
        Map<String, Schema<?>> item = new LinkedHashMap<>();
        item.put("path", schemas.string());
        item.put("segments", schemas.arrayOf(schemas.string()));
        item.put("message", schemas.string());
        Schema<Object> schema = schemas.object(item);
        schema.setDescription(
            "One located validation error: the dot-joined path of its field, the exact path"
                + " segments, outermost first, and the message");
        components.addSchemas(FIELD_ERROR_SCHEMA, schema);
      }
      Schema<Object> reference = schemas.any();
      reference.set$ref("#/components/schemas/" + FIELD_ERROR_SCHEMA);
      Schema<Object> items = schemas.arrayOf(reference);
      items.setMinItems(1);
      return items;
    }

    /**
     * Describes one possible {@code error}: a collection or an array as the JSON array the handlers
     * write, whose items are any of a sealed element type's variants, and any other type as its
     * schema.
     */
    private Schema<?> bodySchema(ResolvableType type) {
      return bodySchema(type, 0);
    }

    /** Describes a body, its collections nested at most a few deep, as {@link Names} does. */
    private Schema<?> bodySchema(ResolvableType type, int depth) {
      Class<?> raw = type.toClass();
      boolean wireArray =
          !NonEmptyList.class.isAssignableFrom(raw)
              || properties.getJson().isCustomSerializersEnabled();
      ResolvableType element =
          depth >= MAX_BODY_DEPTH || !wireArray
              ? null
              : raw.isArray()
                  ? type.getComponentType()
                  : Iterable.class.isAssignableFrom(raw)
                      ? type.as(Iterable.class).getGeneric(0)
                      : null;
      if (element == null) {
        return schemaOf(type);
      }
      Class<?> elementClass = element.toClass();
      Schema<?> items =
          elementClass.isSealed() && !elementClass.isEnum()
              ? schemas.anyOf(
                  FailureGroups.leaves(elementClass).stream()
                      .map(leaf -> bodySchema(Types.asSubtype(element, leaf), depth + 1))
                      .toList())
              : bodySchema(element, depth + 1);
      Schema<Object> array = schemas.arrayOf(items);
      if (NonEmptyList.class.isAssignableFrom(raw)) {
        array.setMinItems(1);
      }
      return array;
    }

    /**
     * Resolves a type's schema through springdoc, registering the models it refers to. springdoc
     * keeps one resolution context per thread and hands back the same reference schema each time,
     * so a reference is copied, and each placement owns its own.
     */
    private Schema<?> schemaOf(ResolvableType type) {
      Schema<?> schema =
          type.resolve() == null
              ? null
              : SpringDocAnnotationsUtils.extractSchema(
                  components, Types.concrete(type), null, NO_ANNOTATIONS, schemas.specVersion());
      if (schema == null) {
        return schemas.any();
      }
      if (schema.get$ref() != null) {
        Schema<Object> reference = schemas.any();
        reference.set$ref(schema.get$ref());
        return reference;
      }
      return schemas.untaggedAsAnyOf(schema);
    }
  }

  // ---------------------------------------------------------------------------------------------
  // Merging into what springdoc built
  // ---------------------------------------------------------------------------------------------

  private void merge(Operation operation, Described described, HandlerMethod handlerMethod) {
    ApiResponses responses =
        operation.getResponses() == null ? new ApiResponses() : operation.getResponses();
    Map<String, Declared> declared = DeclaredResponses.of(handlerMethod.getMethod());

    Map<String, ApiResponse> derived = new LinkedHashMap<>();
    if (described.describesSuccess()) {
      derived.put(described.successCode(), described.success());
    }
    described.failures().forEach(derived::putIfAbsent);

    derived.forEach(
        (code, response) -> {
          ApiResponse existing = responses.get(code);
          Declared byHand = declared.get(code);
          if (existing == null) {
            responses.addApiResponse(code, response);
            return;
          }
          if (byHand != null) {
            // Written by hand: its description and any body it gives win
            if (!byHand.writesContent()) {
              existing.setContent(response.getContent());
            }
          } else if (described.describesSuccess() && code.equals(described.successCode())) {
            // springdoc's own success response, built from the declared return type
            existing.setContent(response.getContent());
            for (String note : described.successNotes()) {
              existing.setDescription(joinDescriptions(existing.getDescription(), note));
            }
          } else {
            // Contributed by something else, such as an @ExceptionHandler advice
            existing.setDescription(
                joinDescriptions(existing.getDescription(), response.getDescription()));
            existing.setContent(joined(existing.getContent(), response.getContent()));
          }
          addMissing(existing, response);
        });

    // A status written by hand that the handler does not derive: springdoc filled its body from
    // the declared return type, which the handler never writes. A 2xx that carries a body is given
    // the success body, an error status or default any of the failure bodies, and any other
    // status none. A return type no handler here writes keeps springdoc's bodies.
    declared.values().stream()
        .filter(
            byHand ->
                described.describesSuccess()
                    && !byHand.writesContent()
                    && !derived.containsKey(byHand.code()))
        .forEach(
            byHand -> {
              ApiResponse existing = responses.get(byHand.code());
              if (existing != null) {
                existing.setContent(
                    switch (statusClass(byHand.code())) {
                      case '2' -> isBodiless(byHand.code()) ? null : described.freshSuccess().get();
                      case '4', '5', 'd' -> described.anyFailure(schemas);
                      default -> null;
                    });
              }
            });
    operation.setResponses(responses);
  }

  /** Copies the headers and extensions a derived response has that an existing one lacks. */
  private static void addMissing(ApiResponse existing, ApiResponse derived) {
    if (derived.getHeaders() != null) {
      derived
          .getHeaders()
          .forEach(
              (name, header) -> {
                if (existing.getHeaders() == null || !existing.getHeaders().containsKey(name)) {
                  existing.addHeaderObject(name, header);
                }
              });
    }
    if (derived.getExtensions() != null) {
      derived
          .getExtensions()
          .forEach(
              (name, value) -> {
                if (existing.getExtensions() == null
                    || !existing.getExtensions().containsKey(name)) {
                  existing.addExtension(name, value);
                }
              });
    }
  }

  /**
   * Joins two descriptions with a semicolon, leaving out a blank one and one already there, so a
   * second pass over the same operation adds nothing.
   */
  private static String joinDescriptions(@Nullable String theirs, @Nullable String mine) {
    if (mine == null || mine.isBlank()) {
      return theirs == null ? "" : theirs;
    }
    if (theirs == null || theirs.isBlank()) {
      return mine;
    }
    return ("; " + theirs + "; ").contains("; " + mine + "; ") ? theirs : theirs + "; " + mine;
  }

  // ---------------------------------------------------------------------------------------------
  // Helpers
  // ---------------------------------------------------------------------------------------------

  private static Content json(Schema<?> schema) {
    return content(JSON, schema);
  }

  private static Content content(String mediaType, Schema<?> schema) {
    MediaType media = new MediaType();
    media.setSchema(schema);
    return new Content().addMediaType(mediaType, media);
  }

  /** Returns content that allows either body, keeping any media type only one of them has. */
  private @Nullable Content joined(@Nullable Content first, @Nullable Content second) {
    if (first == null || first.isEmpty()) {
      return second;
    }
    if (second == null || second.isEmpty()) {
      return first;
    }
    Content content = new Content();
    first.forEach(content::addMediaType);
    second.forEach(
        (type, media) -> {
          MediaType existing = content.get(type);
          if (existing == null || existing.getSchema() == null) {
            content.addMediaType(type, media);
          } else if (media.getSchema() != null && !media.getSchema().equals(existing.getSchema())) {
            MediaType both = new MediaType();
            both.setSchema(
                schemas.anyOf(List.<Schema<?>>of(existing.getSchema(), media.getSchema())));
            content.addMediaType(type, both);
          }
        });
    return content;
  }

  /** What an event's {@code data:} holds: the element, or a {@link ServerSentEvent}'s own data. */
  private static ResolvableType eventData(ResolvableType element) {
    return element.toClass() == ServerSentEvent.class ? element.getGeneric(0) : element;
  }

  /**
   * Whether the payload is located field errors, as {@code
   * ValidationPathReturnValueHandler.fieldErrorItems} decides from the value; change both together.
   */
  private static boolean isFieldErrorShaped(ResolvableType errors) {
    Class<?> raw = errors.toClass();
    if (raw == FieldError.class) {
      return true;
    }
    ResolvableType element =
        raw.isArray()
            ? errors.getComponentType()
            : Iterable.class.isAssignableFrom(raw)
                ? errors.as(Iterable.class).getGeneric(0)
                : ResolvableType.NONE;
    return element.resolve() == FieldError.class;
  }

  private static String describeGroup(FailureGroup group) {
    String variants = group.describeVariants();
    return group.status().isPresent()
        ? capitalised(variants)
        : "Status chosen per error: " + variants;
  }

  private static String capitalised(String text) {
    return text.isEmpty() ? text : Character.toUpperCase(text.charAt(0)) + text.substring(1);
  }

  /** Whether a response code, as written in the document, is a status that carries no body. */
  private static boolean isBodiless(String code) {
    return code.matches("\\d{3}") && isBodiless(Integer.parseInt(code));
  }

  /** The statuses that carry no body, as {@code JsonResponses.isBodilessStatus}; change both. */
  private static boolean isBodiless(int status) {
    return status == HttpStatus.NO_CONTENT.value()
        || status == HttpStatus.RESET_CONTENT.value()
        || status == HttpStatus.NOT_MODIFIED.value();
  }

  /**
   * Returns the first character of a response code: its status class, such as {@code '2'} for
   * {@code 201} or {@code 2XX}, and {@code 'd'} for {@code default}.
   */
  private static char statusClass(String code) {
    return code.isEmpty() ? ' ' : Character.toLowerCase(code.charAt(0));
  }

  private static String reasonPhrase(int status) {
    HttpStatus known = HttpStatus.resolve(status);
    return known == null ? String.valueOf(status) : known.getReasonPhrase();
  }
}
