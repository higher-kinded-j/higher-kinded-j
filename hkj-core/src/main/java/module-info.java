@org.jspecify.annotations.NullMarked
module org.higherkindedj.core {
  // This module requires jspecify and makes it available to its users.
  requires transitive org.jspecify;
  requires transitive org.higherkindedj.api;
  requires org.higherkindedj.annotations;

  exports org.higherkindedj.hkt.constant;
  exports org.higherkindedj.hkt.coyoneda;
  exports org.higherkindedj.hkt.tuple;
  exports org.higherkindedj.hkt.effect;
  exports org.higherkindedj.hkt.effect.boundary;
  exports org.higherkindedj.hkt.effect.capability;
  exports org.higherkindedj.hkt.effect.context;
  exports org.higherkindedj.hkt.effect.spi;
  exports org.higherkindedj.hkt.util.validation;

  uses org.higherkindedj.hkt.effect.spi.PathProvider;

  // On the module path, ServiceLoader reads this clause and ignores META-INF/services, so every
  // provider that file registers is listed here too, in its order; a test holds the two together.
  provides org.higherkindedj.hkt.effect.spi.PathProvider with
      org.higherkindedj.hkt.effect.VStreamPathProvider;

  exports org.higherkindedj.hkt.resilience;
  exports org.higherkindedj.hkt.either;
  exports org.higherkindedj.hkt.eitherf;
  exports org.higherkindedj.hkt.eitherorboth;
  exports org.higherkindedj.hkt.error;
  exports org.higherkindedj.hkt.inject;
  exports org.higherkindedj.hkt.either_t;
  exports org.higherkindedj.hkt.exception;
  exports org.higherkindedj.hkt.expression;
  exports org.higherkindedj.hkt.free;
  exports org.higherkindedj.hkt.free_ap;
  exports org.higherkindedj.hkt.future;
  exports org.higherkindedj.hkt.func;
  exports org.higherkindedj.hkt.id;
  exports org.higherkindedj.hkt.instances;
  exports org.higherkindedj.hkt.io;
  exports org.higherkindedj.hkt.lazy;
  exports org.higherkindedj.hkt.list;
  exports org.higherkindedj.hkt.maybe;
  exports org.higherkindedj.hkt.maybe_t;
  exports org.higherkindedj.hkt.nonemptylist;
  exports org.higherkindedj.hkt.optional;
  exports org.higherkindedj.hkt.optional_t;
  exports org.higherkindedj.hkt.reader;
  exports org.higherkindedj.hkt.reader_t;
  exports org.higherkindedj.hkt.state;
  exports org.higherkindedj.hkt.state_op;
  exports org.higherkindedj.hkt.state_t;
  exports org.higherkindedj.hkt.stream;
  exports org.higherkindedj.hkt.time;
  exports org.higherkindedj.hkt.trampoline;
  exports org.higherkindedj.hkt.trymonad;
  exports org.higherkindedj.hkt.validated;
  exports org.higherkindedj.hkt.writer;
  exports org.higherkindedj.hkt.writer_t;
  exports org.higherkindedj.optics.util;
  exports org.higherkindedj.optics.extensions;
  exports org.higherkindedj.optics.each;
  exports org.higherkindedj.optics.at;
  exports org.higherkindedj.optics.ixed;
  exports org.higherkindedj.optics.free;
  exports org.higherkindedj.optics.fluent;
  exports org.higherkindedj.optics.focus;
  exports org.higherkindedj.optics.fetch;
  exports org.higherkindedj.optics.edit;
  exports org.higherkindedj.optics.validated;
  exports org.higherkindedj.hkt.vtask;
  exports org.higherkindedj.hkt.vtask.spi;
  exports org.higherkindedj.hkt.propagation;

  uses org.higherkindedj.hkt.vtask.spi.ScopeEngine;

  exports org.higherkindedj.hkt.vstream;
  exports org.higherkindedj.hkt.context;
}
