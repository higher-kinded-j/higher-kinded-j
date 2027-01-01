// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.client.autoconfigure;

import org.higherkindedj.spring.client.ResponseErrorDecoder;
import org.higherkindedj.spring.client.ResponseErrorDecoderFactory;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.ResolvableType;

/**
 * Uses the application's {@code ResponseErrorDecoder<E>} bean for an error type that has one, and
 * another factory for every other.
 *
 * <p>{@link #plain} never looks for a bean, so an {@code @OnStatus} type still binds exactly, and a
 * decoder bean can call it for the bodies it leaves to the default.
 *
 * @param beans where the decoder beans are looked up
 * @param fallback the factory for an error type with no decoder bean
 */
record BeanFirstResponseErrorDecoderFactory(
    ListableBeanFactory beans, ResponseErrorDecoderFactory fallback)
    implements ResponseErrorDecoderFactory {

  @Override
  public <E> ResponseErrorDecoder<E> create(Class<E> errorType) {
    ObjectProvider<ResponseErrorDecoder<E>> decoders =
        beans.getBeanProvider(
            ResolvableType.forClassWithGenerics(ResponseErrorDecoder.class, errorType));
    return decoders.getIfAvailable(() -> fallback.create(errorType));
  }

  @Override
  public <E> ResponseErrorDecoder<E> plain(Class<E> errorType) {
    return fallback.plain(errorType);
  }
}
