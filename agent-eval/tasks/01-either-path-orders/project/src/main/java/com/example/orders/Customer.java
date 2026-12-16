package com.example.orders;

/** A customer; {@code address} is null when none is on file. */
public record Customer(String id, String name, Address address) {}
