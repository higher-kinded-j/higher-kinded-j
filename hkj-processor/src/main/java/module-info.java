/**
 * Defines the annotation processor for generating optics code and Effect Path bridges. This module
 * is intended for use during compilation and is not a runtime dependency.
 */
module org.higherkindedj.processor {
  uses org.higherkindedj.optics.processing.spi.TraversableGenerator;

  requires org.higherkindedj.annotations;
  requires org.higherkindedj.api;

  // Requires build tools for annotation processing and code generation. javapoet is in the SPI's
  // signatures, and the build declares it as api, so a plugin's compile classpath has it; it is not
  // required transitively, since javapoet is an automatic module and javac warns on that, which
  // -Werror fails.
  requires java.compiler;
  requires com.palantir.javapoet;
  // @AutoService is read only while this module compiles, so a module path need not carry it.
  requires static com.google.auto.service;

  // Registers the processors javac loads from --processor-module-path. The processor path reads
  // META-INF/services instead, which @AutoService writes sorted by fully qualified name, so every
  // processor carrying @AutoService is listed here too, in that order; a test holds the two
  // together.
  provides javax.annotation.processing.Processor with
      org.higherkindedj.optics.processing.AccumulatorProcessor,
      org.higherkindedj.optics.processing.AssemblyProcessor,
      org.higherkindedj.optics.processing.CompanionAnnotationProcessor,
      org.higherkindedj.optics.processing.ErrorEnvelopeProcessor,
      org.higherkindedj.optics.processing.FocusProcessor,
      org.higherkindedj.optics.processing.FoldProcessor,
      org.higherkindedj.optics.processing.ForComprehensionProcessor,
      org.higherkindedj.optics.processing.GetterProcessor,
      org.higherkindedj.optics.processing.ImportOpticsProcessor,
      org.higherkindedj.optics.processing.IsoProcessor,
      org.higherkindedj.optics.processing.LensProcessor,
      org.higherkindedj.optics.processing.MappingProcessor,
      org.higherkindedj.optics.processing.MergeProcessor,
      org.higherkindedj.optics.processing.PrismProcessor,
      org.higherkindedj.optics.processing.SetterProcessor,
      org.higherkindedj.optics.processing.TraversalProcessor,
      org.higherkindedj.optics.processing.effect.ComposeEffectsProcessor,
      org.higherkindedj.optics.processing.effect.EffectAlgebraProcessor,
      org.higherkindedj.optics.processing.effect.PathProcessor,
      org.higherkindedj.optics.processing.effect.PathSourceProcessor;

  // It exports only what a generator plugin compiles against: spi, the interface a plugin
  // implements; generator, the base class it may extend; and util, whose ProcessorUtils names a
  // type the way the built-in generators do, with the Lint constants its suppression methods take.
  // The processors' packages are not exported, since the service loader reaches each processor
  // through provides above, and nor is internal, which holds what only hkj's own processors call.
  // ProcessorArchitectureRules holds the exports to this list.
  exports org.higherkindedj.optics.processing.spi;
  exports org.higherkindedj.optics.processing.generator;
  exports org.higherkindedj.optics.processing.util;
}
