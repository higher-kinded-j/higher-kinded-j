// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect;

/** The payment gateway's own refusal, with the gateway's code for the reason. */
public record GatewayDeclined(String code) {}
