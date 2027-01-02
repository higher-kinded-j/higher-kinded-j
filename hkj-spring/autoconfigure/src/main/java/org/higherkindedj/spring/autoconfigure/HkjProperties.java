// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.autoconfigure;

import java.util.HashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration properties for the higher-kinded-j Spring Boot integration.
 *
 * <p>Configure via application.yml/properties with the prefix "hkj":
 *
 * <pre>
 * hkj:
 *   web:
 *     either-path-enabled: true
 *     maybe-path-enabled: true
 *     try-path-enabled: true
 *     validation-path-enabled: true
 *     io-path-enabled: true
 *     completable-future-path-enabled: true
 *     default-error-status: 400
 *     maybe-nothing-status: 404
 *     validation-field-error-status: 422
 *     try-include-exception-details: false
 *   json:
 *     custom-serializers-enabled: true
 * </pre>
 */
@ConfigurationProperties(prefix = "hkj")
public class HkjProperties {

  private Web web = new Web();
  private Jackson json = new Jackson();
  private Async async = new Async();
  private Actuator actuator = new Actuator();
  private Security security = new Security();
  private VirtualThreads virtualThreads = new VirtualThreads();
  private EffectConfig effectBoundary = new EffectConfig();
  private Propagation propagation = new Propagation();

  /** Creates a new HkjProperties with default values. */
  public HkjProperties() {}

  /**
   * Returns the web configuration.
   *
   * @return the web configuration
   */
  public Web getWeb() {
    return web;
  }

  /**
   * Sets the web configuration.
   *
   * @param web the web configuration
   */
  public void setWeb(Web web) {
    this.web = web;
  }

  /**
   * Returns the JSON configuration.
   *
   * @return the JSON configuration
   */
  public Jackson getJson() {
    return json;
  }

  /**
   * Sets the JSON configuration.
   *
   * @param json the JSON configuration
   */
  public void setJson(Jackson json) {
    this.json = json;
  }

  /**
   * Returns the async configuration.
   *
   * @return the async configuration
   */
  public Async getAsync() {
    return async;
  }

  /**
   * Sets the async configuration.
   *
   * @param async the async configuration
   */
  public void setAsync(Async async) {
    this.async = async;
  }

  /**
   * Returns the actuator configuration.
   *
   * @return the actuator configuration
   */
  public Actuator getActuator() {
    return actuator;
  }

  /**
   * Sets the actuator configuration.
   *
   * @param actuator the actuator configuration
   */
  public void setActuator(Actuator actuator) {
    this.actuator = actuator;
  }

  /**
   * Returns the security configuration.
   *
   * @return the security configuration
   */
  public Security getSecurity() {
    return security;
  }

  /**
   * Sets the security configuration.
   *
   * @param security the security configuration
   */
  public void setSecurity(Security security) {
    this.security = security;
  }

  /**
   * Returns the virtual threads configuration.
   *
   * @return the virtual threads configuration
   */
  public VirtualThreads getVirtualThreads() {
    return virtualThreads;
  }

  /**
   * Sets the virtual threads configuration.
   *
   * @param virtualThreads the virtual threads configuration
   */
  public void setVirtualThreads(VirtualThreads virtualThreads) {
    this.virtualThreads = virtualThreads;
  }

  /**
   * Returns the effect boundary configuration.
   *
   * @return the effect boundary configuration
   */
  public EffectConfig getEffectBoundary() {
    return effectBoundary;
  }

  /**
   * Sets the effect boundary configuration.
   *
   * @param effectBoundary the effect boundary configuration
   */
  public void setEffectBoundary(EffectConfig effectBoundary) {
    this.effectBoundary = effectBoundary;
  }

  /**
   * Returns the configuration of what forks carry.
   *
   * @return the propagation configuration
   */
  public Propagation getPropagation() {
    return propagation;
  }

  /**
   * Sets the configuration of what forks carry.
   *
   * @param propagation the propagation configuration
   */
  public void setPropagation(Propagation propagation) {
    this.propagation = propagation;
  }

  /** Web/MVC configuration properties for Effect Path API handlers. */
  public static class Web {
    /** Enable EitherPath return value handler. Default: true */
    private boolean eitherPathEnabled = true;

    /** Enable MaybePath return value handler. Default: true */
    private boolean maybePathEnabled = true;

    /** Enable TryPath return value handler. Default: true */
    private boolean tryPathEnabled = true;

    /** Enable ValidationPath return value handler. Default: true */
    private boolean validationPathEnabled = true;

    /** Enable EitherOrBothPath return value handler. Default: true */
    private boolean eitherOrBothPathEnabled = true;

    /**
     * The most bytes the {@code X-Hkj-Warnings} header may hold. Warnings that do not fit are left
     * out and counted in {@code X-Hkj-Warnings-Omitted}. Keep it below the server's own limit on
     * response headers, and that of any proxy in front of it. Default: 4096
     */
    private int warningsHeaderMaxBytes = 4096;

    /** Enable IOPath return value handler. Default: true */
    private boolean ioPathEnabled = true;

    /** Enable CompletableFuturePath return value handler. Default: true */
    private boolean completableFuturePathEnabled = true;

    /** Enable VTaskPath return value handler (virtual threads). Default: true */
    private boolean vtaskPathEnabled = true;

    /** Enable VStreamPath return value handler (SSE streaming on virtual threads). Default: true */
    private boolean vstreamPathEnabled = true;

    /** Enable FreePath return value handler (effect boundary interpretation). Default: true */
    private boolean freePathEnabled = true;

    /**
     * Write a failed {@code @Valid} parameter as the {@code FieldError} 422, with the status {@code
     * validation-field-error-status}, instead of Spring's 400 (or 500 for a {@code @Validated}
     * controller). Covers {@code MethodArgumentNotValidException}, {@code
     * HandlerMethodValidationException}, and a {@code ConstraintViolationException} or {@code
     * MethodValidationException} of a handler's own parameters, for handlers that write a body.
     * Takes effect only when Jakarta Bean Validation is on the classpath. Default: true
     */
    private boolean beanValidationBridgeEnabled = true;

    /**
     * EitherPath-specific configuration, including default error status for Left values.
     *
     * <p>Bound from {@code hkj.web.either.*} properties. The flat {@code
     * hkj.web.default-error-status} property is preserved as a backward-compatible alias; see
     * {@link #getDefaultErrorStatus()}.
     */
    private Either either = new Either();

    /** HTTP status code for MaybePath Nothing values. Default: 404 (Not Found) */
    private int maybeNothingStatus = 404;

    /** HTTP status code for TryPath Failure values. Default: 500 (Internal Server Error) */
    private int tryFailureStatus = 500;

    /** HTTP status code for ValidationPath Invalid values. Default: 400 (Bad Request) */
    private int validationInvalidStatus = 400;

    /**
     * HTTP status code for ValidationPath Invalid values consisting entirely of located {@code
     * FieldError}s — the shape produced by a mapper {@code parse}, {@code Path.fields()} or
     * {@code @GenerateAssembly}. Default: 422 (Unprocessable Content)
     */
    private int validationFieldErrorStatus = 422;

    /** HTTP status code for IOPath execution failures. Default: 500 (Internal Server Error) */
    private int ioFailureStatus = 500;

    /** HTTP status code for CompletableFuturePath failures. Default: 500 (Internal Server Error) */
    private int asyncFailureStatus = 500;

    /** HTTP status code for VTaskPath failures. Default: 500 (Internal Server Error) */
    private int vtaskFailureStatus = 500;

    /** HTTP status code for VStreamPath failures. Default: 500 (Internal Server Error) */
    private int vstreamFailureStatus = 500;

    /**
     * HTTP status code for FreePath interpretation failures. Default: 500 (Internal Server Error)
     */
    private int freePathFailureStatus = 500;

    /** Include exception details in TryPath failure responses. Default: false (production safe) */
    private boolean tryIncludeExceptionDetails = false;

    /** Include exception details in IOPath failure responses. Default: false (production safe) */
    private boolean ioIncludeExceptionDetails = false;

    /**
     * Include exception details in CompletableFuturePath failure responses. Default: false
     * (production safe)
     */
    private boolean asyncIncludeExceptionDetails = false;

    /**
     * Include exception details in VTaskPath failure responses. Default: false (production safe)
     */
    private boolean vtaskIncludeExceptionDetails = false;

    /** Include exception details in VStreamPath error events. Default: false (production safe) */
    private boolean vstreamIncludeExceptionDetails = false;

    /** Include exception details in FreePath failure responses. Default: false (production safe) */
    private boolean freePathIncludeExceptionDetails = false;

    /**
     * Custom error status code mappings.
     *
     * <p>Maps error class names (simple name) to HTTP status codes. For example:
     * UserNotFoundError=404, ValidationError=400
     *
     * <p>A status the error declares itself, with {@code @ErrorStatus} on its type or by
     * implementing {@code HttpStatusCarrier}, and an {@code ErrorStatusResolver} bean's answer come
     * before this table. Prefer {@code @ErrorStatus} for an error type you own.
     *
     * <p>Example in YAML:
     *
     * <pre>
     * hkj:
     *   web:
     *     error-status-mappings:
     *       UserNotFoundError: 404
     *       ValidationError: 400
     *       AuthorizationError: 403
     * </pre>
     */
    private Map<String, Integer> errorStatusMappings = new HashMap<>();

    /** Creates a new Web configuration with default values. */
    public Web() {}

    /**
     * Returns whether EitherPath handler is enabled.
     *
     * @return whether EitherPath handler is enabled
     */
    public boolean isEitherPathEnabled() {
      return eitherPathEnabled;
    }

    /**
     * Sets whether EitherPath handler is enabled.
     *
     * @param eitherPathEnabled whether EitherPath handler is enabled
     */
    public void setEitherPathEnabled(boolean eitherPathEnabled) {
      this.eitherPathEnabled = eitherPathEnabled;
    }

    /**
     * Returns whether MaybePath handler is enabled.
     *
     * @return whether MaybePath handler is enabled
     */
    public boolean isMaybePathEnabled() {
      return maybePathEnabled;
    }

    /**
     * Sets whether MaybePath handler is enabled.
     *
     * @param maybePathEnabled whether MaybePath handler is enabled
     */
    public void setMaybePathEnabled(boolean maybePathEnabled) {
      this.maybePathEnabled = maybePathEnabled;
    }

    /**
     * Returns whether TryPath handler is enabled.
     *
     * @return whether TryPath handler is enabled
     */
    public boolean isTryPathEnabled() {
      return tryPathEnabled;
    }

    /**
     * Sets whether TryPath handler is enabled.
     *
     * @param tryPathEnabled whether TryPath handler is enabled
     */
    public void setTryPathEnabled(boolean tryPathEnabled) {
      this.tryPathEnabled = tryPathEnabled;
    }

    /**
     * Returns whether ValidationPath handler is enabled.
     *
     * @return whether ValidationPath handler is enabled
     */
    public boolean isValidationPathEnabled() {
      return validationPathEnabled;
    }

    /**
     * Sets whether ValidationPath handler is enabled.
     *
     * @param validationPathEnabled whether ValidationPath handler is enabled
     */
    public void setValidationPathEnabled(boolean validationPathEnabled) {
      this.validationPathEnabled = validationPathEnabled;
    }

    /**
     * Returns whether EitherOrBothPath handler is enabled.
     *
     * @return whether EitherOrBothPath handler is enabled
     */
    public boolean isEitherOrBothPathEnabled() {
      return eitherOrBothPathEnabled;
    }

    /**
     * Sets whether EitherOrBothPath handler is enabled.
     *
     * @param eitherOrBothPathEnabled whether EitherOrBothPath handler is enabled
     */
    public void setEitherOrBothPathEnabled(boolean eitherOrBothPathEnabled) {
      this.eitherOrBothPathEnabled = eitherOrBothPathEnabled;
    }

    /**
     * Returns the most bytes the {@code X-Hkj-Warnings} header may hold.
     *
     * @return the most bytes the warnings header may hold
     */
    public int getWarningsHeaderMaxBytes() {
      return warningsHeaderMaxBytes;
    }

    /**
     * Sets the most bytes the {@code X-Hkj-Warnings} header may hold.
     *
     * @param warningsHeaderMaxBytes the most bytes the warnings header may hold
     */
    public void setWarningsHeaderMaxBytes(int warningsHeaderMaxBytes) {
      this.warningsHeaderMaxBytes = warningsHeaderMaxBytes;
    }

    /**
     * Returns whether IOPath handler is enabled.
     *
     * @return whether IOPath handler is enabled
     */
    public boolean isIoPathEnabled() {
      return ioPathEnabled;
    }

    /**
     * Sets whether IOPath handler is enabled.
     *
     * @param ioPathEnabled whether IOPath handler is enabled
     */
    public void setIoPathEnabled(boolean ioPathEnabled) {
      this.ioPathEnabled = ioPathEnabled;
    }

    /**
     * Returns whether CompletableFuturePath handler is enabled.
     *
     * @return whether CompletableFuturePath handler is enabled
     */
    public boolean isCompletableFuturePathEnabled() {
      return completableFuturePathEnabled;
    }

    /**
     * Sets whether CompletableFuturePath handler is enabled.
     *
     * @param completableFuturePathEnabled whether CompletableFuturePath handler is enabled
     */
    public void setCompletableFuturePathEnabled(boolean completableFuturePathEnabled) {
      this.completableFuturePathEnabled = completableFuturePathEnabled;
    }

    /**
     * Returns whether a failed {@code @Valid} parameter is written as the {@code FieldError} 422.
     *
     * @return whether the bean validation bridge is enabled
     */
    public boolean isBeanValidationBridgeEnabled() {
      return beanValidationBridgeEnabled;
    }

    /**
     * Sets whether a failed {@code @Valid} parameter is written as the {@code FieldError} 422.
     *
     * @param beanValidationBridgeEnabled whether the bean validation bridge is enabled
     */
    public void setBeanValidationBridgeEnabled(boolean beanValidationBridgeEnabled) {
      this.beanValidationBridgeEnabled = beanValidationBridgeEnabled;
    }

    /**
     * Returns the default error HTTP status code for Left values whose class name matches none of
     * the {@code ErrorStatusCodeMapper} heuristics.
     *
     * <p>Reads from the nested {@link Either#getDefaultErrorStatus()}. Both {@code
     * hkj.web.default-error-status} (flat, legacy) and {@code hkj.web.either.default-error-status}
     * (nested, preferred) are bound to the same underlying value.
     *
     * @return the default error HTTP status code
     */
    public int getDefaultErrorStatus() {
      return either.getDefaultErrorStatus();
    }

    /**
     * Sets the default error HTTP status code. Delegates to {@link
     * Either#setDefaultErrorStatus(int)} so that both {@code hkj.web.default-error-status} and
     * {@code hkj.web.either.default-error-status} converge on the same value.
     *
     * @param defaultErrorStatus the default error HTTP status code
     */
    public void setDefaultErrorStatus(int defaultErrorStatus) {
      this.either.setDefaultErrorStatus(defaultErrorStatus);
    }

    /**
     * Returns the nested EitherPath configuration.
     *
     * @return the EitherPath configuration
     */
    public Either getEither() {
      return either;
    }

    /**
     * Sets the nested EitherPath configuration. A {@code null} argument is ignored so that the
     * {@link #getDefaultErrorStatus()} / {@link #setDefaultErrorStatus(int)} delegation cannot
     * produce a {@link NullPointerException}.
     *
     * @param either the EitherPath configuration; ignored if {@code null}
     */
    public void setEither(Either either) {
      if (either != null) {
        this.either = either;
      }
    }

    /**
     * Returns the HTTP status code for MaybePath Nothing values.
     *
     * @return the HTTP status code for MaybePath Nothing values
     */
    public int getMaybeNothingStatus() {
      return maybeNothingStatus;
    }

    /**
     * Sets the HTTP status code for MaybePath Nothing values.
     *
     * @param maybeNothingStatus the HTTP status code for MaybePath Nothing values
     */
    public void setMaybeNothingStatus(int maybeNothingStatus) {
      this.maybeNothingStatus = maybeNothingStatus;
    }

    /**
     * Returns the HTTP status code for TryPath Failure values.
     *
     * @return the HTTP status code for TryPath Failure values
     */
    public int getTryFailureStatus() {
      return tryFailureStatus;
    }

    /**
     * Sets the HTTP status code for TryPath Failure values.
     *
     * @param tryFailureStatus the HTTP status code for TryPath Failure values
     */
    public void setTryFailureStatus(int tryFailureStatus) {
      this.tryFailureStatus = tryFailureStatus;
    }

    /**
     * Returns the HTTP status code for ValidationPath Invalid values.
     *
     * @return the HTTP status code for ValidationPath Invalid values
     */
    public int getValidationInvalidStatus() {
      return validationInvalidStatus;
    }

    /**
     * Sets the HTTP status code for ValidationPath Invalid values.
     *
     * @param validationInvalidStatus the HTTP status code for ValidationPath Invalid values
     */
    public void setValidationInvalidStatus(int validationInvalidStatus) {
      this.validationInvalidStatus = validationInvalidStatus;
    }

    /**
     * Returns the HTTP status code for Invalid values consisting entirely of located {@code
     * FieldError}s.
     *
     * @return the HTTP status code for FieldError-shaped Invalid values
     */
    public int getValidationFieldErrorStatus() {
      return validationFieldErrorStatus;
    }

    /**
     * Sets the HTTP status code for Invalid values consisting entirely of located {@code
     * FieldError}s.
     *
     * @param validationFieldErrorStatus the HTTP status code for FieldError-shaped Invalid values
     */
    public void setValidationFieldErrorStatus(int validationFieldErrorStatus) {
      this.validationFieldErrorStatus = validationFieldErrorStatus;
    }

    /**
     * Returns the HTTP status code for IOPath failures.
     *
     * @return the HTTP status code for IOPath failures
     */
    public int getIoFailureStatus() {
      return ioFailureStatus;
    }

    /**
     * Sets the HTTP status code for IOPath failures.
     *
     * @param ioFailureStatus the HTTP status code for IOPath failures
     */
    public void setIoFailureStatus(int ioFailureStatus) {
      this.ioFailureStatus = ioFailureStatus;
    }

    /**
     * Returns the HTTP status code for async failures.
     *
     * @return the HTTP status code for async failures
     */
    public int getAsyncFailureStatus() {
      return asyncFailureStatus;
    }

    /**
     * Sets the HTTP status code for async failures.
     *
     * @param asyncFailureStatus the HTTP status code for async failures
     */
    public void setAsyncFailureStatus(int asyncFailureStatus) {
      this.asyncFailureStatus = asyncFailureStatus;
    }

    /**
     * Returns whether TryPath responses include exception details.
     *
     * @return whether TryPath responses include exception details
     */
    public boolean isTryIncludeExceptionDetails() {
      return tryIncludeExceptionDetails;
    }

    /**
     * Sets whether TryPath responses include exception details.
     *
     * @param tryIncludeExceptionDetails whether TryPath responses include exception details
     */
    public void setTryIncludeExceptionDetails(boolean tryIncludeExceptionDetails) {
      this.tryIncludeExceptionDetails = tryIncludeExceptionDetails;
    }

    /**
     * Returns whether IOPath responses include exception details.
     *
     * @return whether IOPath responses include exception details
     */
    public boolean isIoIncludeExceptionDetails() {
      return ioIncludeExceptionDetails;
    }

    /**
     * Sets whether IOPath responses include exception details.
     *
     * @param ioIncludeExceptionDetails whether IOPath responses include exception details
     */
    public void setIoIncludeExceptionDetails(boolean ioIncludeExceptionDetails) {
      this.ioIncludeExceptionDetails = ioIncludeExceptionDetails;
    }

    /**
     * Returns whether async responses include exception details.
     *
     * @return whether async responses include exception details
     */
    public boolean isAsyncIncludeExceptionDetails() {
      return asyncIncludeExceptionDetails;
    }

    /**
     * Sets whether async responses include exception details.
     *
     * @param asyncIncludeExceptionDetails whether async responses include exception details
     */
    public void setAsyncIncludeExceptionDetails(boolean asyncIncludeExceptionDetails) {
      this.asyncIncludeExceptionDetails = asyncIncludeExceptionDetails;
    }

    /**
     * Returns whether VTaskPath handler is enabled.
     *
     * @return whether VTaskPath handler is enabled
     */
    public boolean isVtaskPathEnabled() {
      return vtaskPathEnabled;
    }

    /**
     * Sets whether VTaskPath handler is enabled.
     *
     * @param vtaskPathEnabled whether VTaskPath handler is enabled
     */
    public void setVtaskPathEnabled(boolean vtaskPathEnabled) {
      this.vtaskPathEnabled = vtaskPathEnabled;
    }

    /**
     * Returns whether VStreamPath handler is enabled.
     *
     * @return whether VStreamPath handler is enabled
     */
    public boolean isVstreamPathEnabled() {
      return vstreamPathEnabled;
    }

    /**
     * Sets whether VStreamPath handler is enabled.
     *
     * @param vstreamPathEnabled whether VStreamPath handler is enabled
     */
    public void setVstreamPathEnabled(boolean vstreamPathEnabled) {
      this.vstreamPathEnabled = vstreamPathEnabled;
    }

    /**
     * Returns the HTTP status code for VTaskPath failures.
     *
     * @return the HTTP status code for VTaskPath failures
     */
    public int getVtaskFailureStatus() {
      return vtaskFailureStatus;
    }

    /**
     * Sets the HTTP status code for VTaskPath failures.
     *
     * @param vtaskFailureStatus the HTTP status code for VTaskPath failures
     */
    public void setVtaskFailureStatus(int vtaskFailureStatus) {
      this.vtaskFailureStatus = vtaskFailureStatus;
    }

    /**
     * Returns the HTTP status code for VStreamPath failures.
     *
     * @return the HTTP status code for VStreamPath failures
     */
    public int getVstreamFailureStatus() {
      return vstreamFailureStatus;
    }

    /**
     * Sets the HTTP status code for VStreamPath failures.
     *
     * @param vstreamFailureStatus the HTTP status code for VStreamPath failures
     */
    public void setVstreamFailureStatus(int vstreamFailureStatus) {
      this.vstreamFailureStatus = vstreamFailureStatus;
    }

    /**
     * Returns whether VTaskPath responses include exception details.
     *
     * @return whether VTaskPath responses include exception details
     */
    public boolean isVtaskIncludeExceptionDetails() {
      return vtaskIncludeExceptionDetails;
    }

    /**
     * Sets whether VTaskPath responses include exception details.
     *
     * @param vtaskIncludeExceptionDetails whether VTaskPath responses include exception details
     */
    public void setVtaskIncludeExceptionDetails(boolean vtaskIncludeExceptionDetails) {
      this.vtaskIncludeExceptionDetails = vtaskIncludeExceptionDetails;
    }

    /**
     * Returns whether VStreamPath responses include exception details.
     *
     * @return whether VStreamPath responses include exception details
     */
    public boolean isVstreamIncludeExceptionDetails() {
      return vstreamIncludeExceptionDetails;
    }

    /**
     * Sets whether VStreamPath responses include exception details.
     *
     * @param vstreamIncludeExceptionDetails whether VStreamPath responses include exception details
     */
    public void setVstreamIncludeExceptionDetails(boolean vstreamIncludeExceptionDetails) {
      this.vstreamIncludeExceptionDetails = vstreamIncludeExceptionDetails;
    }

    /**
     * Returns whether FreePath handler is enabled.
     *
     * @return whether FreePath handler is enabled
     */
    public boolean isFreePathEnabled() {
      return freePathEnabled;
    }

    /**
     * Sets whether FreePath handler is enabled.
     *
     * @param freePathEnabled whether FreePath handler is enabled
     */
    public void setFreePathEnabled(boolean freePathEnabled) {
      this.freePathEnabled = freePathEnabled;
    }

    /**
     * Returns the HTTP status code for FreePath failures.
     *
     * @return the HTTP status code for FreePath failures
     */
    public int getFreePathFailureStatus() {
      return freePathFailureStatus;
    }

    /**
     * Sets the HTTP status code for FreePath failures.
     *
     * @param freePathFailureStatus the HTTP status code for FreePath failures
     */
    public void setFreePathFailureStatus(int freePathFailureStatus) {
      this.freePathFailureStatus = freePathFailureStatus;
    }

    /**
     * Returns whether FreePath responses include exception details.
     *
     * @return whether FreePath responses include exception details
     */
    public boolean isFreePathIncludeExceptionDetails() {
      return freePathIncludeExceptionDetails;
    }

    /**
     * Sets whether FreePath responses include exception details.
     *
     * @param freePathIncludeExceptionDetails whether FreePath responses include exception details
     */
    public void setFreePathIncludeExceptionDetails(boolean freePathIncludeExceptionDetails) {
      this.freePathIncludeExceptionDetails = freePathIncludeExceptionDetails;
    }

    /**
     * Returns the custom error status code mappings.
     *
     * @return the custom error status code mappings
     */
    public Map<String, Integer> getErrorStatusMappings() {
      return errorStatusMappings;
    }

    /**
     * Sets the custom error status code mappings.
     *
     * @param errorStatusMappings the custom error status code mappings
     */
    public void setErrorStatusMappings(Map<String, Integer> errorStatusMappings) {
      this.errorStatusMappings = errorStatusMappings;
    }

    /**
     * EitherPath-specific configuration properties.
     *
     * <p>Bound from {@code hkj.web.either.*}. Example:
     *
     * <pre>
     * hkj:
     *   web:
     *     either:
     *       default-error-status: 500
     * </pre>
     *
     * <p>The legacy flat property {@code hkj.web.default-error-status} is bound to the same
     * underlying value via {@link Web#setDefaultErrorStatus(int)}, so either form works.
     */
    public static class Either {
      /**
       * Default HTTP status code for Left values when the error declares no status, no {@code
       * ErrorStatusResolver} answers, and its simple class name matches no mapping and none of the
       * {@code ErrorStatusCodeMapper} heuristics (NotFound, Validation/Invalid, Forbidden/{@code
       * Authorization}, Authentication/Unauthorized). Default: 400 (Bad Request).
       */
      private int defaultErrorStatus = 400;

      /**
       * The view a {@code Left} renders when the handler returns a view ({@code Either<E, String>},
       * {@code Either<E, ModelAndView>}, {@code Either<E, View>} or {@code Either<E,
       * FragmentsRendering>}, without {@code @ResponseBody}) and the {@code Left} does not name one
       * by implementing {@code ViewCarrier}. The model holds the {@code Left} as {@code left}, the
       * status as {@code status} and its reason phrase as {@code error}. Default: error, the view
       * Spring Boot renders for its own error page.
       */
      private String errorView = "error";

      /** Creates a new Either configuration with default values. */
      public Either() {}

      /**
       * Returns the view a view-returning handler's {@code Left} renders when it names none.
       *
       * @return the error view name
       */
      public String getErrorView() {
        return errorView;
      }

      /**
       * Sets the view a view-returning handler's {@code Left} renders when it names none.
       *
       * @param errorView the error view name
       */
      public void setErrorView(String errorView) {
        this.errorView = errorView;
      }

      /**
       * Returns the default error HTTP status code for unmatched Left values.
       *
       * @return the default error HTTP status code
       */
      public int getDefaultErrorStatus() {
        return defaultErrorStatus;
      }

      /**
       * Sets the default error HTTP status code for unmatched Left values.
       *
       * @param defaultErrorStatus the default error HTTP status code
       */
      public void setDefaultErrorStatus(int defaultErrorStatus) {
        this.defaultErrorStatus = defaultErrorStatus;
      }
    }
  }

  /** Jackson JSON serialisation configuration properties. */
  public static class Jackson {
    /**
     * Enable custom Jackson serialisers for Either, Validated, EitherOrBoth, NonEmptyList and Unit.
     * Default: true
     */
    private boolean customSerializersEnabled = true;

    /** Creates a new Jackson configuration with default values. */
    public Jackson() {}

    /**
     * Returns whether custom serialisers are enabled.
     *
     * @return whether custom serialisers are enabled
     */
    public boolean isCustomSerializersEnabled() {
      return customSerializersEnabled;
    }

    /**
     * Sets whether custom serialisers are enabled.
     *
     * @param customSerializersEnabled whether custom serialisers are enabled
     */
    public void setCustomSerializersEnabled(boolean customSerializersEnabled) {
      this.customSerializersEnabled = customSerializersEnabled;
    }
  }

  /**
   * Async configuration properties for the {@code CompletableFuturePath} handler. The starter does
   * not create an executor; applications define their own bean when they need one.
   */
  public static class Async {
    /**
     * Default timeout for async operations (milliseconds). Default: 30000 (30 seconds). Set to 0
     * for no timeout.
     */
    private long defaultTimeoutMs = 30000;

    /** Creates a new Async configuration with default values. */
    public Async() {}

    /**
     * Returns the default timeout in milliseconds.
     *
     * @return the default timeout in milliseconds
     */
    public long getDefaultTimeoutMs() {
      return defaultTimeoutMs;
    }

    /**
     * Sets the default timeout in milliseconds.
     *
     * @param defaultTimeoutMs the default timeout in milliseconds
     */
    public void setDefaultTimeoutMs(long defaultTimeoutMs) {
      this.defaultTimeoutMs = defaultTimeoutMs;
    }
  }

  /** Actuator configuration properties. */
  public static class Actuator {
    /**
     * Enable the Micrometer metrics for HKJ handlers, effect boundaries, circuit breakers,
     * bulkheads and retries. Default: true
     */
    private boolean metricsEnabled = true;

    /**
     * The health status to report while a circuit breaker is open, such as OUT_OF_SERVICE or DOWN.
     * Default: UP, so an open breaker shows in the details without failing the health check.
     */
    private String circuitBreakerOpenStatus = "UP";

    /** Creates a new Actuator configuration with default values. */
    public Actuator() {}

    /**
     * Returns whether metrics are enabled.
     *
     * @return whether metrics are enabled
     */
    public boolean isMetricsEnabled() {
      return metricsEnabled;
    }

    /**
     * Sets whether metrics are enabled.
     *
     * @param metricsEnabled whether metrics are enabled
     */
    public void setMetricsEnabled(boolean metricsEnabled) {
      this.metricsEnabled = metricsEnabled;
    }

    /**
     * Returns the health status to report while a circuit breaker is open.
     *
     * @return the status code, such as UP, OUT_OF_SERVICE or DOWN
     */
    public String getCircuitBreakerOpenStatus() {
      return circuitBreakerOpenStatus;
    }

    /**
     * Sets the health status to report while a circuit breaker is open.
     *
     * @param circuitBreakerOpenStatus the status code, such as UP, OUT_OF_SERVICE or DOWN
     */
    public void setCircuitBreakerOpenStatus(String circuitBreakerOpenStatus) {
      this.circuitBreakerOpenStatus = circuitBreakerOpenStatus;
    }
  }

  /** Security configuration properties. */
  public static class Security {
    /** Enable HKJ Spring Security integration. Default: false (opt-in) */
    private boolean enabled = false;

    /**
     * Enable the ValidatedUserDetailsService bean. Opt-in (default: false): the bean implements
     * UserDetailsService, so once unique it becomes the application-wide user store — it must only
     * exist when the application intends to populate and use it.
     */
    private boolean validatedUserDetails = false;

    /** Enable EitherAuthenticationConverter for JWT processing. Default: true */
    private boolean eitherAuthentication = true;

    /** Enable EitherAuthorizationManager for functional authorisation. Default: true */
    private boolean eitherAuthorization = true;

    /** JWT claim name containing user authorities/roles. Default: "roles" */
    private String jwtAuthoritiesClaim = "roles";

    /** Prefix to add to JWT authorities (e.g., "ROLE_"). Default: "ROLE_" */
    private String jwtAuthorityPrefix = "ROLE_";

    /**
     * Reject a JWT whose authorities claim is absent. Default: true (safe). Set false to let a
     * legitimately role-less token (e.g. client-credentials) authenticate with no authorities; a
     * malformed (wrong-type) claim is always rejected regardless.
     */
    private boolean rejectMissingAuthoritiesClaim = true;

    /** Creates a new Security configuration with default values. */
    public Security() {}

    /**
     * Returns whether security integration is enabled.
     *
     * @return whether security integration is enabled
     */
    public boolean isEnabled() {
      return enabled;
    }

    /**
     * Sets whether security integration is enabled.
     *
     * @param enabled whether security integration is enabled
     */
    public void setEnabled(boolean enabled) {
      this.enabled = enabled;
    }

    /**
     * Returns whether ValidatedUserDetailsService is enabled.
     *
     * @return whether ValidatedUserDetailsService is enabled
     */
    public boolean isValidatedUserDetails() {
      return validatedUserDetails;
    }

    /**
     * Sets whether ValidatedUserDetailsService is enabled.
     *
     * @param validatedUserDetails whether ValidatedUserDetailsService is enabled
     */
    public void setValidatedUserDetails(boolean validatedUserDetails) {
      this.validatedUserDetails = validatedUserDetails;
    }

    /**
     * Returns whether EitherAuthenticationConverter is enabled.
     *
     * @return whether EitherAuthenticationConverter is enabled
     */
    public boolean isEitherAuthentication() {
      return eitherAuthentication;
    }

    /**
     * Sets whether EitherAuthenticationConverter is enabled.
     *
     * @param eitherAuthentication whether EitherAuthenticationConverter is enabled
     */
    public void setEitherAuthentication(boolean eitherAuthentication) {
      this.eitherAuthentication = eitherAuthentication;
    }

    /**
     * Returns whether EitherAuthorizationManager is enabled.
     *
     * @return whether EitherAuthorizationManager is enabled
     */
    public boolean isEitherAuthorization() {
      return eitherAuthorization;
    }

    /**
     * Sets whether EitherAuthorizationManager is enabled.
     *
     * @param eitherAuthorization whether EitherAuthorizationManager is enabled
     */
    public void setEitherAuthorization(boolean eitherAuthorization) {
      this.eitherAuthorization = eitherAuthorization;
    }

    /**
     * Returns the JWT authorities claim name.
     *
     * @return the JWT authorities claim name
     */
    public String getJwtAuthoritiesClaim() {
      return jwtAuthoritiesClaim;
    }

    /**
     * Sets the JWT authorities claim name.
     *
     * @param jwtAuthoritiesClaim the JWT authorities claim name
     */
    public void setJwtAuthoritiesClaim(String jwtAuthoritiesClaim) {
      this.jwtAuthoritiesClaim = jwtAuthoritiesClaim;
    }

    /**
     * Returns the JWT authority prefix.
     *
     * @return the JWT authority prefix
     */
    public String getJwtAuthorityPrefix() {
      return jwtAuthorityPrefix;
    }

    /**
     * Sets the JWT authority prefix.
     *
     * @param jwtAuthorityPrefix the JWT authority prefix
     */
    public void setJwtAuthorityPrefix(String jwtAuthorityPrefix) {
      this.jwtAuthorityPrefix = jwtAuthorityPrefix;
    }

    /**
     * Returns whether a missing authorities claim is rejected.
     *
     * @return whether a missing authorities claim is rejected
     */
    public boolean isRejectMissingAuthoritiesClaim() {
      return rejectMissingAuthoritiesClaim;
    }

    /**
     * Sets whether a missing authorities claim is rejected.
     *
     * @param rejectMissingAuthoritiesClaim whether a missing authorities claim is rejected
     */
    public void setRejectMissingAuthoritiesClaim(boolean rejectMissingAuthoritiesClaim) {
      this.rejectMissingAuthoritiesClaim = rejectMissingAuthoritiesClaim;
    }
  }

  /**
   * Virtual thread configuration properties for VTask and VStream integration.
   *
   * <p>These properties control the behaviour of virtual-thread-based handlers. Unlike the {@link
   * Async} configuration, which only tunes timeouts (the starter creates no executor — the
   * application supplies its own), virtual threads require no pool sizing at all: they scale
   * automatically with the JVM.
   *
   * <p>Example configuration:
   *
   * <pre>
   * hkj:
   *   virtual-threads:
   *     default-timeout-ms: 30000
   *     stream-timeout-ms: 60000
   * </pre>
   */
  public static class VirtualThreads {

    /**
     * Default timeout for VTaskPath responses in milliseconds. Default: 30000 (30 seconds). Set to
     * 0 for no timeout.
     */
    private long defaultTimeoutMs = 30000;

    /**
     * Default timeout for VStreamPath streaming responses in milliseconds. Default: 60000 (60
     * seconds). Set to 0 for no timeout.
     */
    private long streamTimeoutMs = 60000;

    /**
     * Whether open VStreamPath streams end as soon as the application starts to shut down, so they
     * do not hold up a graceful shutdown. Default: true. Set to false to let a stream run on until
     * the shutdown's own time limit.
     */
    private boolean endStreamsOnShutdown = true;

    /** Error rate threshold for virtual thread health indicator (0.0 to 1.0). Default: 0.5 */
    private double healthErrorThreshold = 0.5;

    /** Creates a new VirtualThreads configuration with default values. */
    public VirtualThreads() {}

    /**
     * Returns the default timeout in milliseconds.
     *
     * @return the default timeout in milliseconds
     */
    public long getDefaultTimeoutMs() {
      return defaultTimeoutMs;
    }

    /**
     * Sets the default timeout in milliseconds.
     *
     * @param defaultTimeoutMs the default timeout in milliseconds
     */
    public void setDefaultTimeoutMs(long defaultTimeoutMs) {
      this.defaultTimeoutMs = defaultTimeoutMs;
    }

    /**
     * Returns the stream timeout in milliseconds.
     *
     * @return the stream timeout in milliseconds
     */
    public long getStreamTimeoutMs() {
      return streamTimeoutMs;
    }

    /**
     * Sets the stream timeout in milliseconds.
     *
     * @param streamTimeoutMs the stream timeout in milliseconds
     */
    public void setStreamTimeoutMs(long streamTimeoutMs) {
      this.streamTimeoutMs = streamTimeoutMs;
    }

    /**
     * Returns whether open streams end when the application starts to shut down.
     *
     * @return {@code true} if they end at once
     */
    public boolean isEndStreamsOnShutdown() {
      return endStreamsOnShutdown;
    }

    /**
     * Sets whether open streams end when the application starts to shut down.
     *
     * @param endStreamsOnShutdown {@code true} to end them at once
     */
    public void setEndStreamsOnShutdown(boolean endStreamsOnShutdown) {
      this.endStreamsOnShutdown = endStreamsOnShutdown;
    }

    /**
     * Returns the health error threshold.
     *
     * @return the health error threshold
     */
    public double getHealthErrorThreshold() {
      return healthErrorThreshold;
    }

    /**
     * Sets the health error threshold.
     *
     * @param healthErrorThreshold the health error threshold
     */
    public void setHealthErrorThreshold(double healthErrorThreshold) {
      this.healthErrorThreshold = healthErrorThreshold;
    }
  }

  /**
   * Effect boundary configuration properties.
   *
   * <p>Configure via application.yml:
   *
   * <pre>
   * hkj:
   *   effect-boundary:
   *     enabled: true
   * </pre>
   *
   * <p>Missing-interpreter validation is always fail-fast; profile-restricted interpreters are
   * selected via {@code @Interpreter(profile = "...")}.
   */
  public static class EffectConfig {

    /** Enable EffectBoundary auto-configuration. Default: true */
    private boolean enabled = true;

    /** Creates a new EffectConfig with default values. */
    public EffectConfig() {}

    /**
     * Returns whether EffectBoundary auto-configuration is enabled.
     *
     * @return whether enabled
     */
    public boolean isEnabled() {
      return enabled;
    }

    /**
     * Sets whether EffectBoundary auto-configuration is enabled.
     *
     * @param enabled whether enabled
     */
    public void setEnabled(boolean enabled) {
      this.enabled = enabled;
    }
  }

  /**
   * Which thread-locals the starter registers, so that a returned path and each task it forks hold
   * the values of the thread that started it.
   */
  public static class Propagation {

    /** Carry the logging MDC. Default: true */
    private boolean mdc = true;

    /** Carry Spring Security's SecurityContextHolder. Default: true */
    private boolean securityContext = true;

    /** Creates a new Propagation configuration with default values. */
    public Propagation() {}

    /**
     * Returns whether forks carry the logging MDC.
     *
     * @return whether forks carry the logging MDC
     */
    public boolean isMdc() {
      return mdc;
    }

    /**
     * Sets whether forks carry the logging MDC.
     *
     * @param mdc whether forks carry the logging MDC
     */
    public void setMdc(boolean mdc) {
      this.mdc = mdc;
    }

    /**
     * Returns whether forks carry Spring Security's context.
     *
     * @return whether forks carry Spring Security's context
     */
    public boolean isSecurityContext() {
      return securityContext;
    }

    /**
     * Sets whether forks carry Spring Security's context.
     *
     * @param securityContext whether forks carry Spring Security's context
     */
    public void setSecurityContext(boolean securityContext) {
      this.securityContext = securityContext;
    }
  }
}
